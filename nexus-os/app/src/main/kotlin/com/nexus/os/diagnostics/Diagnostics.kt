package com.nexus.os.diagnostics

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.nexus.os.AppGraph
import com.nexus.os.BuildConfig
import com.nexus.os.MainActivity
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.Role
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.terminal.CommandReviewer
import com.nexus.os.core.terminal.Review
import com.nexus.os.core.skill.AppRef
import com.nexus.os.core.skill.Skill
import com.nexus.os.core.skill.SkillStep
import com.nexus.os.core.skill.StepKind
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.words
import com.nexus.os.data.EventLog
import com.nexus.os.device.NotificationReader
import com.nexus.os.screen.CaptureService
import com.nexus.os.screen.NexusAccessibilityService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import kotlin.random.Random

enum class Level(val mark: String) { OK("✓"), WARN("!"), FAIL("✗"), SKIPPED("–"), RUNNING("…") }

data class Outcome(val level: Level, val detail: String, val seconds: Double = 0.0)

/** [ai] gasta tokens; [hands] necesita que el usuario hable o escuche. Ninguna de las dos se lanza sin pedirla. */
enum class Check(val title: String, val about: String, val ai: Boolean = false, val hands: Boolean = false) {
    PERMISSIONS("Permisos", "Estado de cada permiso"),
    CATALOG("Catálogo de OpenUncensored", "Conexión y modelos disponibles, sin gastar"),
    OCR("OCR dentro del teléfono", "Lee una imagen de prueba"),
    ACCESSIBILITY("Accesibilidad y lectura de pantalla", "Abre los ajustes de Android, los lee y vuelve"),
    AGENT("Agente sin IA", "Tarea real de dos pasos, sin tokens"),
    SKILLS("Habilidades sin IA", "Repite una rutina de prueba en los ajustes de Android y comprueba que no gasta"),
    WEB("Navegación web", "Abre example.com y comprueba que lo lee"),
    RESEARCH("Búsqueda para informes", "Busca en internet y lee dos páginas, sin gastar"),
    RADAR("Radar", "Pregunta a GitHub sin gastar cuota y revisa el trabajo en segundo plano"),
    CAPTURE("Captura de pantalla", "Si iniciaste una sesión de captura"),
    TERMUX("Termux", "Ejecuta una orden inofensiva y recoge la salida"),
    CORE("Motor Agent Core", "Versión de Hermes, memoria que usa y si responde. No gasta"),
    SPEECH("Voz de salida", "Genera audio y mide el resultado"),
    USAGE("Tokens y batería", "Gasto registrado y consumo medido durante 15 segundos"),
    INSTALL("Instalación y firma", "Versión, firma y restricciones de batería"),
    CHAT("Respuesta de un modelo real", "Saldo y una respuesta mínima", ai = true),
    VISION("Modelo de visión", "Envía una imagen de prueba, no tu pantalla", ai = true),
    AGENT_AI("Agente con IA", "Busca la versión de Android en los ajustes", ai = true),
    LISTEN("Reconocimiento de voz", "Lee en voz alta la frase que aparece", hands = true),
    HEAR("¿Se escucha?", "Reproduce una frase por el altavoz", hands = true),
}

/** Comprueba cada pieza en este teléfono, con acciones reales. Lo que no se pudo ejecutar sale como «sin probar», nunca como correcto. */
class Diagnostics(private val context: Context, private val graph: AppGraph) {
    private val state = MutableStateFlow<Map<Check, Outcome>>(emptyMap())
    val results: StateFlow<Map<Check, Outcome>> = state.asStateFlow()
    private var job: Job? = null
    val running: Boolean get() = job?.isActive == true

    fun start(checks: List<Check>) {
        if (running) return
        job = graph.scope.launch { checks.forEach { run(it) } }
    }

    fun cancel() { job?.cancel(); graph.listener.stop(); graph.agent.stop("Diagnóstico cancelado"); state.update { m -> m.filterValues { it.level != Level.RUNNING } } }

    /** Respuesta del usuario a «¿se escucha?». */
    fun heard(yes: Boolean) = set(Check.HEAR, if (yes) Outcome(Level.OK, "Confirmaste que se escucha") else Outcome(Level.FAIL, "No se escucha: revisa el volumen multimedia y el motor en Ajustes → Texto a voz"))

    suspend fun run(check: Check): Outcome {
        set(check, Outcome(Level.RUNNING, "Probando…"))
        val start = System.nanoTime()
        val r = try {
            when (check) {
                Check.PERMISSIONS -> permissions()
                Check.CATALOG -> catalog()
                Check.OCR -> ocr()
                Check.ACCESSIBILITY -> accessibility()
                Check.AGENT -> agent("abre Ajustes y baja")
                Check.WEB -> web()
                Check.SKILLS -> skills()
                Check.CAPTURE -> capture()
                Check.RESEARCH -> research()
                Check.TERMUX -> termux()
                Check.SPEECH -> speech()
                Check.USAGE -> usage()
                Check.INSTALL -> install()
                Check.RADAR -> radar()
                Check.CORE -> core()
                Check.CHAT -> chat()
                Check.VISION -> vision()
                Check.AGENT_AI -> if (needsKey()) noKey else agent("averigua en los ajustes de Android qué versión de Android tiene este teléfono")
                Check.LISTEN -> listen()
                Check.HEAR -> hear()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome(Level.FAIL, e.message ?: e.javaClass.simpleName)
        }
        val done = r.copy(detail = Redactor.redact(r.detail), seconds = (System.nanoTime() - start) / 1e9)
        set(check, done)
        graph.log.add(EventLog.DIAGNOSTIC, "${done.level.mark} ${check.title}: ${done.detail}")
        return done
    }

    private fun set(c: Check, o: Outcome) = state.update { it + (c to o) }

    // --- Pruebas ---

    fun permissionList(): List<Pair<String, Boolean>> {
        fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        return buildList {
            add("Controlar la pantalla" to (NexusAccessibilityService.current.value != null))
            add("Capturar la pantalla (sesión activa)" to (CaptureService.current.value != null))
            add("Micrófono" to has(Manifest.permission.RECORD_AUDIO))
            add("Mostrar avisos" to has(Manifest.permission.POST_NOTIFICATIONS))
            add("Leer notificaciones" to NotificationReader.isEnabled(context))
            add("Alarmas exactas" to context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms())
            add("Sin restricciones de batería" to graph.power.unrestricted())
            add("Carpetas autorizadas" to graph.files.folders().isNotEmpty())
            if (graph.termux.installed()) add("Usar Termux" to graph.termux.permitted())
        }
    }

    private fun permissions(): Outcome {
        val list = permissionList()
        val needed = setOf("Controlar la pantalla", "Micrófono", "Mostrar avisos", "Alarmas exactas")
        val missing = list.filter { !it.second && it.first in needed }
        val text = list.joinToString("\n") { (name, ok) -> (if (ok) "✓ " else "– ") + name }
        return Outcome(if (missing.isEmpty()) Level.OK else Level.WARN, text)
    }

    private suspend fun catalog(): Outcome {
        val models = graph.catalog.refresh()
        val usable = models.filter { it.available && it.priced }
        return Outcome(Level.OK, "Modelos disponibles: ${usable.size}. Con visión: ${usable.count { it.vision }}." + if (needsKey()) "\nFalta tu clave para conversar." else "")
    }

    private suspend fun chat(): Outcome {
        if (needsKey()) return noKey
        val balance = graph.client.remainingUsd()
        val before = System.currentTimeMillis()
        val a = graph.ai.complete(Role.CHAT, listOf(ChatMessage("user", "Responde únicamente con la palabra: funciona")), maxTokens = 30, temperature = 0.0)
        val ms = System.currentTimeMillis() - before
        return Outcome(
            if ("funciona" in a.text.lowercase()) Level.OK else Level.WARN,
            "${a.model} respondió «${a.text.clip(60)}» en ${ms} ms.\nCoste: ${AiEngine.usd(graph.dao.costSince(before))}. Saldo: ${balance?.let(AiEngine::usd) ?: "no informado"}.",
        )
    }

    private suspend fun vision(): Outcome {
        if (needsKey()) return noKey
        val number = Random.nextInt(1_000, 9_999).toString()
        val before = System.currentTimeMillis()
        val a = graph.ai.complete(
            Role.VISION, maxTokens = 60, temperature = 0.0,
            messages = listOf(ChatMessage("user", "¿Qué número y qué figura geométrica ves? Responde solo: número, figura.", CaptureService.encode(picture(number), 512))),
        )
        val sawNumber = number in a.text.filter { it.isDigit() }
        val sawShape = Regex("tri[aá]ng", RegexOption.IGNORE_CASE).containsMatchIn(a.text)
        val cost = AiEngine.usd(graph.dao.costSince(before))
        return Outcome(
            when { sawNumber && sawShape -> Level.OK; sawNumber || sawShape -> Level.WARN; else -> Level.FAIL },
            "${a.model} respondió «${a.text.clip(80)}». Se esperaba $number y triángulo.\nCoste: $cost.",
        )
    }

    private fun picture(text: String): Bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this)
        c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 150f; textAlign = Paint.Align.CENTER; textSize *= minOf(1f, 700f / measureText(text)) }
        c.drawText(text, 400f, 200f, p)
        p.color = Color.RED
        c.drawPath(android.graphics.Path().apply { moveTo(400f, 290f); lineTo(580f, 560f); lineTo(220f, 560f); close() }, p)
    }

    private suspend fun ocr(): Outcome {
        val word = "MOQUEGUA " + Random.nextInt(100, 999)
        val read = graph.ocr.read(picture(word)).joinToString(" ") { it.label }
        return if (word.words().all { it in read.words() }) Outcome(Level.OK, "Leyó «$read» sin conexión") else Outcome(Level.FAIL, "Leyó «$read» en lugar de «$word»")
    }

    private suspend fun capture(): Outcome {
        val service = CaptureService.current.value ?: return Outcome(Level.SKIPPED, "Sin probar: inicia la captura en Ajustes → Permisos y repite")
        val b = service.grab() ?: return Outcome(Level.FAIL, "Android no entregó ninguna imagen")
        return Outcome(Level.OK, "Imagen de ${b.width}×${b.height}, ${graph.ocr.read(b).size} líneas leídas. En esta sesión: ${graph.screen.ocrRuns} lecturas y ${graph.screen.ocrReused} reutilizadas")
    }

    private suspend fun accessibility(): Outcome {
        val service = NexusAccessibilityService.current.value ?: return Outcome(Level.FAIL, "El servicio está apagado. Actívalo en Ajustes → Permisos → Controlar la pantalla")
        val result = withContext(Dispatchers.Main) {
            service.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            val seen = withTimeoutOrNull(8_000) { var s = service.snapshot(); while (s == null || "settings" !in s.packageName || s.nodes.size < 5) { delay(400); s = service.snapshot() }; s }
            val moved = seen != null && service.scroll(true)
            seen to moved
        }
        comeBack()
        val (seen, moved) = result
        return when {
            seen == null -> Outcome(Level.FAIL, "No pude leer los ajustes de Android")
            !moved -> Outcome(Level.WARN, "Leí ${seen.nodes.size} elementos, pero no pude desplazarme")
            else -> Outcome(Level.OK, "Leí ${seen.nodes.size} elementos y me desplacé")
        }
    }

    private suspend fun agent(task: String): Outcome {
        val done = CompletableDeferred<AgentResult>()
        graph.agent.start(task) { done.complete(it) }?.let { return Outcome(Level.FAIL, it) }
        val r = withTimeoutOrNull(150_000) { done.await() } ?: run { graph.agent.stop("El diagnóstico superó su tiempo"); done.await() }
        comeBack()
        val t = withTimeoutOrNull(3_000) { graph.dao.tasks().first { it.isNotEmpty() }.first() }
        val cost = t?.let { "\n${it.steps.lines().size} pasos, ${it.seconds} s, ${it.tokens} tokens, ${AiEngine.usd(it.costUsd)}." }.orEmpty()
        return when (r) {
            is AgentResult.Completed -> Outcome(Level.OK, r.message + (if (r.verified) " Comprobado en pantalla." else "") + cost)
            is AgentResult.NeedsUser -> Outcome(Level.WARN, r.question + cost)
            is AgentResult.Stopped -> Outcome(Level.FAIL, r.reason + cost)
        }
    }

    private suspend fun web(): Outcome {
        val service = NexusAccessibilityService.current.value ?: return Outcome(Level.FAIL, "Necesita el servicio de accesibilidad")
        if (!withContext(Dispatchers.Main) { graph.device.openUrl("https://example.com", service) }) return Outcome(Level.FAIL, "No hay ningún navegador")
        val seen = withTimeoutOrNull(25_000) {
            var s = service.snapshot(true)
            while (s == null || s.packageName == context.packageName || s.nodes.none { it.label.contains("domain", true) && it.label.length > 30 }) { delay(700); s = service.snapshot(true) }
            s
        }
        comeBack()
        return if (seen != null) Outcome(Level.OK, "Abrí y leí la página en ${seen.appLabel}")
        else Outcome(Level.FAIL, "Se abrió el navegador, pero no pude leer la página en 25 s. Si apareció una bienvenida o un aviso, acéptalo tú y repite")
    }

    private suspend fun core(): Outcome { val c = graph.core
        when (c.box.missing()) { "TERMUX" -> return Outcome(Level.SKIPPED, "Falta Termux. Es opcional: solo lo usa Agent Core"); "PERMISO" -> return Outcome(Level.WARN, "Falta el permiso «Usar Termux»") }
        val s = c.box.state(); if (s.version != com.nexus.os.core.hermes.HermesSetup.COMMIT) return Outcome(Level.SKIPPED, if (s.version.isEmpty()) "Sin instalar. Es opcional: Más → Agent Core" else "Instalada una versión anterior: actualízala en Más → Agent Core")
        val v = c.client.version(); val mb = c.box.processes().filter { it.engine }.sumOf { it.mb }; val next = graph.coreSettings.wakeAt
        val more = (if (next > 0) "; próxima tarea programada en ${com.nexus.os.core.radar.Ago.text(maxOf(0, next - System.currentTimeMillis()))}" else "") + "; hoy gastó ${com.nexus.os.ai.AiEngine.usd(graph.dao.costOf(com.nexus.os.hermes.CoreSettings.ROLE, com.nexus.os.ai.AiEngine.startOfDay()))}"
        return if (v != null) Outcome(Level.OK, "Hermes $v responde y usa $mb MB$more") else if (s.alive) Outcome(Level.WARN, "El proceso vive pero no responde. Apágalo y enciéndelo$more") else Outcome(Level.OK, "Instalado y apagado: se enciende al pedirle algo$more") }

    private suspend fun radar(): Outcome {
        if (!graph.network.online()) return Outcome(Level.FAIL, "No hay conexión")
        // GitHub no descuenta esta consulta de la cuota.
        val q = try { withContext(Dispatchers.IO) { graph.radar.sources.tokenScopes() }; graph.radar.gate.quota(com.nexus.os.core.radar.Service.GITHUB_CORE) } catch (e: CancellationException) { throw e } catch (e: Exception) { return Outcome(Level.FAIL, "GitHub: ${e.message}") }
        val s = graph.radarSettings.value
        val last = graph.radarDao.state(com.nexus.os.radar.RadarEngine.LAST)?.at?.let { "última búsqueda hace ${com.nexus.os.core.radar.Ago.text(System.currentTimeMillis() - it)}" } ?: "todavía sin búsquedas"
        val next = if (s.mode == com.nexus.os.radar.RadarMode.MANUAL) "modo manual" else withTimeoutOrNull(3_000) { graph.radarSchedule.next().first() }?.let { "próxima en ${com.nexus.os.core.radar.Ago.text(it - System.currentTimeMillis())}" } ?: "Android no tiene programada la próxima"
        val text = "GitHub responde (${q.remaining ?: "?"} de ${q.limit ?: "?"} consultas); $last; $next; ${graph.radarDao.repoCount()} proyectos guardados"
        return Outcome(if (!graph.radarNotifier.allowed()) Level.WARN else Level.OK, text + if (graph.radarNotifier.allowed()) "" else ". Los avisos están desactivados")
    }

    private suspend fun skills(): Outcome {
        val settings = "com.android.settings"
        val s = Skill("Prueba de habilidades", apps = listOf(AppRef(settings, "Ajustes")), steps = listOf(SkillStep(StepKind.OPEN_APP, settings), SkillStep(StepKind.SCROLL, settings), SkillStep(StepKind.SCROLL, settings, down = false)))
        val done = CompletableDeferred<AgentResult>()
        val start = System.currentTimeMillis()
        graph.skills.trial(s) { done.complete(it) }?.let { return Outcome(Level.FAIL, it) }
        val r = withTimeoutOrNull(60_000) { done.await() } ?: run { graph.agent.stop("El diagnóstico superó su tiempo"); done.await() }
        comeBack()
        val tokens = graph.dao.tokensSince(start)
        return if (r is AgentResult.Completed && tokens == 0) Outcome(Level.OK, "Tres pasos repetidos sin IA. 0 tokens.") else Outcome(Level.FAIL, com.nexus.os.assistant.AgentController.text(r) + " $tokens tokens.")
    }

    private suspend fun research(): Outcome {
        val (engine, hits, read) = graph.research.probe("historia de Moquegua")
        return when {
            hits == 0 -> Outcome(Level.FAIL, "Ningún buscador respondió. Comprueba tu conexión")
            read == 0 -> Outcome(Level.FAIL, "$engine dio $hits resultados, pero no pude leer ninguna página")
            engine == "Wikipedia" -> Outcome(Level.WARN, "Solo respondió Wikipedia; los buscadores no. Los informes tendrán menos fuentes")
            else -> Outcome(Level.OK, "$engine: $hits resultados. Páginas leídas: $read")
        }
    }

    private suspend fun termux(): Outcome {
        if (!graph.termux.installed()) return Outcome(Level.SKIPPED, "Sin probar: Termux no está instalado")
        if (!graph.termux.permitted()) return Outcome(Level.FAIL, "Falta el permiso «Usar Termux» en Ajustes → Permisos")
        val mark = "nexus-" + Random.nextInt(10_000)
        val r = withTimeoutOrNull(20_000) { graph.termux.run(CommandReviewer.review("echo $mark") as Review.Accepted, "~") }
            ?: return Outcome(Level.FAIL, "Termux no respondió en 20 s. Ábrelo una vez y repite. Si sigue igual:\n\n${com.nexus.os.terminal.Termux.HELP}")
        if (r.exitCode != 0 || mark !in r.output) return Outcome(Level.FAIL, if (r.exitCode == null) r.output else r.output.clip(300))
        val tools = listOf("git --version", "python --version", "node --version").mapNotNull { line ->
            val t = withTimeoutOrNull(15_000) { graph.termux.run(CommandReviewer.review(line) as Review.Accepted, "~") }
            t?.takeIf { it.exitCode == 0 }?.output?.lines()?.first()
        }
        return Outcome(Level.OK, "Ejecutó la orden y devolvió su salida." + if (tools.isEmpty()) "\nNo tienes git, python ni node: pkg install git python nodejs" else "\n" + tools.joinToString(", "))
    }

    private suspend fun speech(): Outcome {
        val r = graph.speaker.measure("Hola. Soy NEXUS y esta es una prueba de voz.")
        return if (r.bytes > 8_000) Outcome(Level.OK, "${r.engine} generó ${r.bytes / 1024} KB de audio en ${r.language}") else Outcome(Level.FAIL, "El motor de voz no generó audio: ${r.engine}")
    }

    private suspend fun hear(): Outcome {
        graph.speaker.speak("Hola. Si me escuchas, toca Sí.")
        return Outcome(Level.WARN, "¿Me escuchaste? Responde abajo")
    }

    private suspend fun listen(): Outcome {
        val heard = CompletableDeferred<String?>()
        val before = graph.listener.flow.value
        withContext(Dispatchers.Main) { graph.listener.start { heard.complete(it) } }
        val watcher = graph.scope.launch { graph.listener.flow.first { it !== before && it.error != null }; heard.complete(null) }
        val text = withTimeoutOrNull(20_000) { heard.await() }
        watcher.cancel()
        val error = graph.listener.flow.value.error
        withContext(Dispatchers.Main) { graph.listener.stop() }
        if (text == null) return Outcome(Level.FAIL, error ?: "No llegó ningún texto en 20 s")
        val expected = PHRASE.words().toSet()
        val hits = text.words().toSet().intersect(expected).size
        return Outcome(if (hits * 10 >= expected.size * 7) Level.OK else Level.WARN, "Entendí «$text» ($hits de ${expected.size} palabras)" + if (graph.listener.offline) ", sin conexión" else "")
    }

    private suspend fun usage(): Outcome {
        val s = graph.settings.value
        val today = graph.dao.costSince(AiEngine.startOfDay())
        val month = graph.dao.costSince(AiEngine.startOfMonth())
        val lines = mutableListOf(
            "Hoy: ${AiEngine.usd(today)} de ${AiEngine.usd(s.dailyUsd)} · Mes: ${AiEngine.usd(month)} de ${AiEngine.usd(s.monthlyUsd)}",
            "Tokens este mes: ${graph.dao.tokensSince(AiEngine.startOfMonth())} · Respuestas gratis: ${graph.dao.freeAnswersSince(AiEngine.startOfMonth()).first()}",
            "Ahorro extremo: ${if (s.saver) "activado" else "apagado"}",
        )
        graph.dao.lastTask()?.let { t -> lines += "Última tarea: ${t.seconds} s, ${t.tokens} tokens" + (t.batteryMah?.let { ", %.1f mAh de todo el teléfono".format(it) } ?: "") }
        val battery = context.getSystemService(BatteryManager::class.java)
        val samples = List(15) { delay(1_000); battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.filter { it != 0 && it != Int.MIN_VALUE }
        lines += when {
            graph.power.charging() -> "Batería al ${graph.power.percent()} %, cargando: desconecta el cable para medir el consumo"
            samples.isEmpty() -> "Batería al ${graph.power.percent()} %. Este teléfono no informa la corriente"
            else -> {
                // Android pide microamperios, pero algunos Samsung informan miliamperios.
                val avg = samples.map { kotlin.math.abs(it) }.average().let { if (it > 10_000) it / 1000 else it }
                "Batería al ${graph.power.percent()} %. Consumo del teléfono con NEXUS en reposo: ${avg.toInt()} mA"
            }
        }
        return Outcome(if (month > s.monthlyUsd * 0.85) Level.WARN else Level.OK, lines.joinToString("\n"))
    }

    private fun install(): Outcome {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val cert = info.signingInfo!!.apkContentsSigners.first().toByteArray()
        val print = MessageDigest.getInstance("SHA-256").digest(cert).take(8).joinToString(":") { "%02X".format(it) }
        val notes = listOf(
            "Versión ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
            "Firma ${if (BuildConfig.PERMANENT_SIGNATURE) "permanente" else "PROVISIONAL: una actualización con otra firma obligará a desinstalar"} ($print…)",
            if (graph.power.unrestricted()) "Sin restricciones de batería" else "Android puede retrasar rutinas: Ajustes → Aplicaciones → NEXUS OS → Batería → Sin restricciones",
        )
        return Outcome(if (BuildConfig.PERMANENT_SIGNATURE) Level.OK else Level.WARN, notes.joinToString("\n"))
    }

    // --- Apoyo ---

    private fun needsKey() = !graph.secrets.hasApiKey()
    private val noKey = Outcome(Level.SKIPPED, "Sin probar: añade tu clave en Ajustes")

    private suspend fun comeBack() = withContext(Dispatchers.Main) {
        val from = NexusAccessibilityService.current.value ?: context
        from.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        withTimeoutOrNull(5_000) { graph.visible.isShown.first { it } }
        Unit
    }

    /** Respuesta corta a la orden «diagnóstico»: solo lo inmediato y gratuito. */
    suspend fun quickSummary(): String = listOf(Check.PERMISSIONS, Check.CATALOG, Check.OCR, Check.INSTALL).map { it to run(it) }
        .joinToString("\n\n") { (c, r) -> "${r.level.mark} ${c.title}\n${r.detail}" } + "\n\nEl diagnóstico completo está en Ajustes → Diagnóstico."

    /** Informe para compartir. Sin clave, conversaciones ni recuerdos. */
    fun report(): String = buildString {
        append("NEXUS OS ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n\n")
        Check.entries.forEach { c ->
            val r = state.value[c]
            append("${r?.level?.mark ?: "–"} ${c.title}")
            append(if (r == null) ": sin probar\n" else " (${"%.1f".format(r.seconds)} s)\n   ${r.detail.replace("\n", "\n   ")}\n")
        }
    }

    companion object {
        const val PHRASE = "mañana voy a caminar por la plaza de Moquegua"
        val AUTOMATIC = Check.entries.filter { !it.ai && !it.hands }
        val WITH_AI = Check.entries.filter { it.ai }
    }
}
