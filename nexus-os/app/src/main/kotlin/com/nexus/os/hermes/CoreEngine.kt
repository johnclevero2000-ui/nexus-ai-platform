package com.nexus.os.hermes

import android.content.Context
import com.nexus.os.ai.AiEngine
import com.nexus.os.ai.CatalogRepository
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.ModelInfo
import com.nexus.os.core.ai.OpenUncensoredClient
import com.nexus.os.core.ai.Role
import com.nexus.os.core.hermes.AiProvider
import com.nexus.os.core.hermes.Approval
import com.nexus.os.core.hermes.CoreAgent
import com.nexus.os.core.hermes.CoreAgents
import com.nexus.os.core.hermes.Gate
import com.nexus.os.core.hermes.GateResult
import com.nexus.os.core.hermes.HermesClient
import com.nexus.os.core.hermes.HermesEvent
import com.nexus.os.core.hermes.HermesException
import com.nexus.os.core.hermes.HermesSetup
import com.nexus.os.core.hermes.LlmRelay
import com.nexus.os.core.hermes.LocalReply
import com.nexus.os.core.hermes.LocalRequest
import com.nexus.os.core.hermes.LocalServer
import com.nexus.os.core.hermes.McpServer
import com.nexus.os.core.hermes.OwnTool
import com.nexus.os.core.hermes.Permit
import com.nexus.os.core.hermes.RelayDesk
import com.nexus.os.core.hermes.RelayDiet
import com.nexus.os.core.hermes.RelayTicket
import com.nexus.os.core.hermes.RelayUsage
import com.nexus.os.core.hermes.RunStatus
import com.nexus.os.core.hermes.ToolGroup
import com.nexus.os.core.safety.Redactor
import com.nexus.os.data.EventLog
import com.nexus.os.data.SecretStore
import com.nexus.os.terminal.Termux
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.security.SecureRandom

enum class Phase(val label: String) {
    UNKNOWN("Comprobando…"), NO_TERMUX("Falta Termux"), NO_PERMIT("Falta un permiso"), ABSENT("Sin instalar"), INSTALLING("Instalando"), OFF("Apagado"), STARTING("Encendiendo"), ON("Encendido"), STOPPING("Apagando"), BROKEN("Con problemas");
    val moving get() = this == INSTALLING || this == STARTING || this == STOPPING
}
/** Una línea de lo que va haciendo. [ok] null: en marcha. */
data class Step(val id: String, val title: String, val detail: String, val ok: Boolean?, val result: String = "")
data class Question(val approval: Approval, val group: ToolGroup?, val title: String, val detail: String, /** Lo que cubriría «en esta conversación», o vacío. */ val rule: String)
data class Turn(val text: String, val answer: String = "", val steps: List<Step> = emptyList(), val state: String = "running", val note: String = "", val tokens: Int = 0, val usd: Double = 0.0, val at: Long = System.currentTimeMillis(), val run: String = "", /** El especialista que la hizo. */ val agent: String = "") { val running get() = state == "running" }
data class CoreLive(val phase: Phase = Phase.UNKNOWN, val detail: String = "", val version: String = "", val turns: List<Turn> = emptyList(), val question: Question? = null) {
    val busy get() = turns.lastOrNull()?.running == true
    fun headline() = when { question != null -> "Espera tu permiso"; busy -> "Trabajando"; else -> phase.label }
}

/**
 * NEXUS AGENT CORE: une la aplicación con el motor original de Hermes Agent, que corre en Termux. NEXUS lo instala, lo enciende, le da los modelos, le
 * presta el teléfono y decide qué puede hacer. Hermes piensa, usa sus herramientas, recuerda y aprende.
 */
class CoreEngine(private val context: Context, private val scope: CoroutineScope, private val settings: CoreSettings, private val secrets: SecretStore, private val ai: AiEngine, private val catalog: CatalogRepository, private val log: EventLog, termux: Termux, private val tools: CoreTools,
    /** Dirección de OpenUncensored; las pruebas ponen la suya. */ private val baseUrl: String, private val stopPhone: () -> Unit, private val looking: () -> Boolean) {
    val box = CoreBox(termux)
    val shell = CoreShell(box, scope, settings, log)
    private val state = MutableStateFlow(CoreLive()); val live: StateFlow<CoreLive> = state.asStateFlow()
    private val gear = Mutex(); private var work: Job? = null; private var server: LocalServer? = null; private var idle: Job? = null
    private val json = Json { ignoreUnknownKeys = true }; private val random = SecureRandom()

    private fun secret(name: String): String = secrets.extra(name) ?: ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it) }.also { secrets.setExtra(name, it) }
    private val token by lazy { secret("nucleo_nexus") }; private val key by lazy { secret("nucleo_motor") }
    val client = HermesClient({ "http://127.0.0.1:${HermesSetup.PORT}" }, { key })

    private fun phase(p: Phase, detail: String = "") { state.update { it.copy(phase = p, detail = detail) }; CoreService.refresh(context, state.value.headline()) }

    // --- Encender y apagar ---

    /** Mira cómo está todo, sin cambiar nada. */
    fun look() = scope.launch(Dispatchers.Default) { gear.withLock { runCatching { inspect() }.onFailure { if (it is CancellationException) throw it; phase(Phase.BROKEN, it.message.orEmpty()) } } }

    private suspend fun inspect() {
        when (box.missing()) { "TERMUX" -> return phase(Phase.NO_TERMUX); "PERMISO" -> return phase(Phase.NO_PERMIT) }
        val s = box.state(); state.update { it.copy(version = s.version) }
        when {
            s.state == "instalando" && s.version != HermesSetup.COMMIT -> { phase(Phase.INSTALLING, s.step); watchInstall() }
            s.version != HermesSetup.COMMIT -> phase(if (s.state == "error") Phase.BROKEN else Phase.ABSENT, if (s.state == "error") "La instalación se cortó en «${s.step}». Puedes repetirla: sigue donde iba" else if (s.version.isNotEmpty()) "Hay una versión nueva del motor" else "")
            s.alive && client.version() != null && open() -> { phase(Phase.ON); CoreService.keepAlive(context, true); rest(); resume() }
            else -> phase(Phase.OFF)
        }
    }

    fun install() = scope.launch(Dispatchers.Default) {
        if (state.value.phase == Phase.INSTALLING) return@launch; phase(Phase.INSTALLING, "Empezando"); CoreService.keepAlive(context, true); log.add(EventLog.TERMINAL, "Instalando Hermes Agent ${HermesSetup.VERSION}"); val watch = watchInstall()
        try { box.install(); watch.cancel(); state.update { it.copy(version = HermesSetup.COMMIT) }; phase(Phase.OFF, "Instalado"); log.add(EventLog.TERMINAL, "Hermes Agent ${HermesSetup.VERSION} instalado") }
        catch (e: CancellationException) { throw e } catch (e: Exception) { watch.cancel(); phase(Phase.BROKEN, e.message.orEmpty()); log.error("Instalar el motor", e) } finally { if (state.value.phase != Phase.ON) CoreService.keepAlive(context, false) }
    }
    private fun watchInstall() = scope.launch(Dispatchers.Default) { while (isActive) { delay(5_000); val s = runCatching { box.state() }.getOrNull() ?: continue; if (state.value.phase != Phase.INSTALLING) break
        when { s.state == "listo" && s.version == HermesSetup.COMMIT -> { state.update { it.copy(version = s.version) }; phase(Phase.OFF, "Instalado"); break }; s.state == "error" -> { phase(Phase.BROKEN, "La instalación se cortó en «${s.step}»"); break }; else -> phase(Phase.INSTALLING, s.step) } } }

    fun uninstall() = scope.launch(Dispatchers.Default) { gear.withLock { try { shut(); phase(Phase.STOPPING, "Quitando el motor"); box.uninstall(); state.update { it.copy(version = "") }; settings.wakeAt = 0; CoreAlarm.set(context, 0); phase(Phase.ABSENT, "Quitado. Tu memoria, tus habilidades y tus archivos siguen en Termux") } catch (e: CancellationException) { throw e } catch (e: Exception) { phase(Phase.BROKEN, e.message.orEmpty()) } } }

    fun turnOn() = scope.launch(Dispatchers.Default) { runCatching { ready() }.onFailure { if (it is CancellationException) throw it } }
    fun turnOff() = scope.launch(Dispatchers.Default) { gear.withLock { shut() } }

    /** Abre la puerta por la que el motor nos habla. Falso si tuvo que cambiar de puerto: el motor encendido ya no nos encontraría. */
    private fun open(): Boolean { if (server != null) return true; val before = settings.port; val s = LocalServer(scope, token, before, ::serve); server = s; settings.port = s.port; return s.port == before }

    private suspend fun fingerprint(): Pair<Map<String, String>, String> { val c = settings.value; val size = runCatching { model(false, 20_000).contextLength }.getOrNull() ?: 131_072; val f = HermesSetup.files(c, settings.port, token, key, size, java.time.ZoneId.systemDefault().id); return f to com.nexus.os.core.code.Hash.of(f.toSortedMap().entries.joinToString("\u0000") { it.key + "=" + it.value } + "\u0000" + settings.tools.value.filter { it.on }.joinToString("\u0001") { it.name + it.about + it.fields }) }

    /** Deja el motor encendido y con los ajustes de ahora. */
    private suspend fun ready() = gear.withLock {
        try {
            when (box.missing()) { "TERMUX" -> { phase(Phase.NO_TERMUX); throw CoreException("Falta instalar Termux") }; "PERMISO" -> { phase(Phase.NO_PERMIT); throw CoreException("Falta el permiso «Usar Termux»") } }
            val same = open(); val (files, mark) = fingerprint(); if (same && state.value.phase == Phase.ON && settings.applied == mark && client.version() != null) return@withLock
            phase(Phase.STARTING, "Preparando"); CoreService.keepAlive(context, true); val s = box.state(); if (s.version != HermesSetup.COMMIT) { phase(Phase.ABSENT); throw CoreException("El motor no está instalado") }
            if (!(same && s.alive && settings.applied == mark && client.version() != null)) { if (s.alive || client.version() != null) box.stop(); settings.applied = ""; box.configure(files); phase(Phase.STARTING, "Arrancando Hermes"); box.start()
                var left = 120; while (client.version() == null) { if (left-- <= 0) throw CoreException("El motor no arrancó. Mira «Registro del motor»"); delay(1_000); if (left % 15 == 0 && !box.state().alive) throw CoreException("El motor se cerró al arrancar. Mira «Registro del motor»") }; settings.applied = mark }
            phase(Phase.ON); log.add(EventLog.AGENT, "Motor encendido: Hermes ${client.version()}"); rest()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (state.value.phase !in setOf(Phase.NO_TERMUX, Phase.NO_PERMIT, Phase.ABSENT)) phase(Phase.BROKEN, e.message.orEmpty()); CoreService.keepAlive(context, false); throw e }
    }

    private suspend fun shut() { idle?.cancel(); work?.cancel(); rules.clear(); if (box.missing() == null && state.value.version.isNotEmpty()) { phase(Phase.STOPPING); runCatching { box.stop() } }; server?.close(); server = null; if (state.value.phase == Phase.STOPPING) phase(Phase.OFF); CoreService.keepAlive(context, false) }

    /** Sin uso se apaga solo: encendido gasta memoria y batería. Con tareas programadas activas se queda. */
    private fun rest(minutes: Int = settings.value.idleMinutes) { idle?.cancel(); idle = scope.launch(Dispatchers.Default) { plan(); if (minutes <= 0) return@launch; delay(minutes * 60_000L)
        while (true) { val soon = plan().let { it > 0 && it - System.currentTimeMillis() < 20 * 60_000L }; if (!state.value.busy && !soon && System.currentTimeMillis() - lastAsk > 3 * 60_000L) break; delay(60_000) }
        log.add(EventLog.AGENT, "Motor apagado por inactividad"); scope.launch(Dispatchers.Default) { gear.withLock { shut() } } } }

    // --- Tareas programadas ---

    @Volatile private var lastAsk = 0L
    /** Apunta en Android la hora de la próxima, para encender el motor aunque esté apagado. Devuelve esa hora, o cero. */
    suspend fun plan(): Long { val next = runCatching { client.jobs() }.getOrElse { if (it is CancellationException) throw it; return settings.wakeAt }.filter { it.enabled }.mapNotNull { j -> j.next?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } }.minOrNull() ?: 0L
        settings.wakeAt = next; CoreAlarm.set(context, next); return next }
    /** Llegó la hora. Enciende el motor, que se pone al día solo, espera a que acabe y lo vuelve a apagar si nadie lo usa. */
    suspend fun wake() { val was = state.value.phase == Phase.ON; val due = settings.wakeAt; log.add(EventLog.AGENT, "Hora de una tarea programada")
        try { ready(); val limit = System.currentTimeMillis() + 20 * 60_000L; lastAsk = System.currentTimeMillis(); while (System.currentTimeMillis() < limit) { delay(10_000); if (plan() != due && System.currentTimeMillis() - lastAsk > 45_000) break }
            if (!looking()) CoreService.tell(context, "Terminó una tarea programada"); if (!was && !state.value.busy && settings.value.idleMinutes > 0) rest(1) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { log.error("Tarea programada", e); CoreService.tell(context, "No pude hacer tu tarea programada. Abre NEXUS para ver por qué") } }
    fun tired() { log.add(EventLog.AGENT, "Android pidió descansar: el motor se apaga"); halt(); turnOff() }

    /** Botón de emergencia: para la tarea, lo que esté haciendo en la pantalla y cualquier permiso pendiente. */
    fun halt() { stopPhone(); val t = state.value.turns.lastOrNull(); grants.clear(); waiting.clear(); if (t?.running == true) { work?.cancel(); scope.launch(Dispatchers.Default) { withContext(NonCancellable) { if (t.run.isNotEmpty()) runCatching { client.stop(t.run) }; finish("cancelled", note = "Detenido por ti") } } } }

    // --- Tareas ---

    fun newConversation() { if (state.value.busy) return; settings.session = ""; rules.clear(); state.update { it.copy(turns = emptyList()) } }
    fun openConversation(id: String) = scope.launch(Dispatchers.Default) { if (state.value.busy) return@launch; runCatching { ready(); val all = client.messages(id); settings.session = id; rules.clear(); val out = ArrayList<Turn>()
        for (m in all) when (m.role) { "user" -> out += Turn(m.text, state = "completed"); "assistant" -> if (m.text.isNotBlank()) out.lastOrNull()?.let { out[out.size - 1] = it.copy(answer = (it.answer + "\n\n" + m.text).trim()) } }; state.update { it.copy(turns = out.takeLast(30)) } } }

    /** Desde el chat o por voz. */
    fun order(text: String): Result<String> = when { state.value.busy -> Result.failure(CoreException("El motor está con otra tarea. Espera o detenla")); !(box.missing() == null) -> Result.failure(CoreException("El motor no está instalado. Entra en Más → Agent Core")); state.value.version.isNotEmpty() && state.value.version != HermesSetup.COMMIT -> Result.failure(CoreException("Falta instalar el motor en Más → Agent Core"))
        else -> { send(text); val t = state.value.turns.last(); if (t.running) Result.success("${t.agent} se pone con ello. Te aviso al terminar o si necesita tu permiso.") else Result.failure(CoreException(t.note)) } }

    fun send(text: String) { val t = text.trim().take(12_000); if (t.isEmpty() || state.value.busy) return; if (Redactor.hasSecret(t)) { state.update { it.copy(turns = it.turns + Turn(t.take(40) + "…", state = "failed", note = "Tu mensaje parece llevar una clave o una contraseña. Quítala: los modelos no deben recibirla")) }; return }
        idle?.cancel(); spentTokens = 0; spentUsd = 0.0; val a = settings.agent.value.let { id -> if (id == CoreAgents.AUTO) CoreAgents.pick(t) else settings.all().firstOrNull { it.id == id } ?: CoreAgents.GENERAL }; agent = a; state.update { it.copy(turns = it.turns + Turn(t, agent = a.name)) }; log.add(EventLog.AGENT, "Tarea para ${a.name}")
        work = scope.launch(Dispatchers.Default) { try { ready(); if (settings.session.isEmpty()) settings.session = "nexus-" + java.util.UUID.randomUUID(); val id = client.start(t, settings.session, a.guide.ifBlank { null }, java.util.UUID.randomUUID().toString()); last { it.copy(run = id) }; settings.pending = "$id|${System.currentTimeMillis()}"; follow(id) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { finish("failed", note = e.message ?: "No se pudo empezar") } } }

    /** El especialista de la tarea en curso. */
    @Volatile private var agent: CoreAgent = CoreAgents.GENERAL
    /** Añade algo a la tarea en marcha: el motor lo lee en su siguiente paso. */
    fun steer(text: String) { val t = text.trim().take(2_000); val run = state.value.turns.lastOrNull()?.takeIf { it.running }?.run.orEmpty(); if (t.isEmpty() || run.isEmpty()) return; if (Redactor.hasSecret(t)) return last { it.copy(note = "Ese mensaje parece llevar una clave y no se envió") }
        scope.launch(Dispatchers.Default) { runCatching { client.steer(run, t) }.onSuccess { last { it.copy(steps = it.steps + Step("", "Le dijiste", t, true)) } }.onFailure { if (it is CancellationException) throw it; last { x -> x.copy(note = "No se pudo añadir: ${it.message}") } } } }

    /** Al volver a abrir NEXUS: si el motor seguía con algo, se recupera. */
    private suspend fun resume() { val id = settings.pending.substringBefore('|'); if (id.isEmpty() || state.value.busy) return
        val s = try { client.status(id) } catch (_: IOException) { settings.pending = ""; return }; settings.pending = if (s.over) "" else settings.pending
        if (s.state == "unknown") { client.forget(s); settings.pending = ""; return state.update { it.copy(turns = it.turns + Turn("(tarea anterior)", state = "interrupted", note = "El motor se reinició a mitad. No se repite sola: pídela otra vez si hace falta")) } }
        state.update { it.copy(turns = it.turns + Turn("(tarea que seguía en marcha)", answer = s.output, state = if (s.over) s.state else "running", run = id)) }; if (!s.over) work = scope.launch(Dispatchers.Default) { runCatching { follow(id) }.onFailure { if (it is CancellationException) throw it; finish("failed", note = it.message.orEmpty()) } } }

    private suspend fun follow(id: String) { var seen = -1; var fails = 0
        while (true) { try { client.follow(id, seen) { e -> fails = 0; if (e.seq > seen) seen = e.seq; on(id, e) }; return } catch (e: HermesException) { if (e.status != 404) throw e } catch (e: IOException) { if (++fails > 40) throw CoreException("Se perdió la conexión con el motor") }
            val s = try { client.status(id) } catch (e: HermesException) { throw e } catch (_: IOException) { delay(1_500); continue }
            if (s.over) return close(s); s.approvals.firstOrNull()?.let { ask(id, it) }; delay(1_000) } }
    private suspend fun close(s: RunStatus) = finish(s.state, s.output, s.error.orEmpty())

    private suspend fun on(run: String, e: HermesEvent) { when (e) {
        is HermesEvent.Text -> last { it.copy(answer = (it.answer + e.delta).trimStart()) }
        is HermesEvent.ToolStart -> last { t -> t.copy(steps = t.steps.filterNot { it.id == e.id && e.id.isNotEmpty() } + Step(e.id, name(e.tool), Redactor.redact(e.preview), null)) }
        is HermesEvent.ToolEnd -> last { t -> val i = t.steps.indexOfLast { it.ok == null && (it.id == e.id || e.id.isEmpty()) }; val done = Step(e.id, name(e.tool), t.steps.getOrNull(i)?.detail.orEmpty(), !e.error, Redactor.redact(e.preview)); t.copy(steps = if (i >= 0) t.steps.toMutableList().also { it[i] = done } else t.steps + done) }
        is HermesEvent.Helper -> last { t -> t.copy(steps = t.steps + Step("", if (e.done) "Un ayudante terminó" else "Un ayudante empezó", Redactor.redact(e.text), true)) }
        is HermesEvent.Ask -> ask(run, e.approval)
        is HermesEvent.Settled -> if (state.value.question?.approval?.promptId == e.promptId) { state.update { it.copy(question = null) }; CoreService.hush(context) }
        is HermesEvent.End -> finish(e.state, e.output, e.error.orEmpty())
        is HermesEvent.Other -> Unit } }

    private fun last(change: (Turn) -> Turn) = state.update { s -> if (s.turns.isEmpty()) s else s.copy(turns = s.turns.dropLast(1) + change(s.turns.last())) }
    private fun finish(how: String, output: String = "", note: String = "") { settings.pending = ""; grants.clear(); waiting.clear()
        last { t -> if (!t.running) t else t.copy(state = how, answer = output.ifBlank { t.answer }.trim(), note = note.ifBlank { when (how) { "failed" -> "No terminó"; "interrupted" -> "Se interrumpió"; else -> "" } }, tokens = spentTokens, usd = spentUsd, steps = t.steps.map { if (it.ok == null) it.copy(ok = false) else it }) }
        state.update { it.copy(question = null) }; CoreService.hush(context); log.add(EventLog.AGENT, "Motor: $how, $spentTokens tokens, ${AiEngine.usd(spentUsd)}"); if (!looking()) CoreService.tell(context, if (how == "completed") "Terminó tu tarea" else "Tu tarea se detuvo"); CoreService.refresh(context, state.value.headline()); rest() }

    // --- Permisos: los decide NEXUS, no el motor ---

    private class Wait(val tool: String, val args: JsonObject, val group: ToolGroup?, val reason: String, val rule: String)
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, Wait>(); private val rules = java.util.concurrent.ConcurrentHashMap.newKeySet<String>(); private val count = java.util.concurrent.atomic.AtomicInteger()
    /** Autorizaciones de un solo uso para las funciones del teléfono. Sin una, no se ejecutan aunque alguien tenga la clave local. */
    private val grants = java.util.concurrent.ConcurrentLinkedQueue<String>(); @Volatile private var approved = ""
    private fun grant(tool: String, args: JsonObject) { if (tool.startsWith(MCP)) { while (grants.size > 30) grants.poll(); grants += tool + "|" + canon(args) } }
    private fun canon(o: JsonObject) = o.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${(it.value as? JsonPrimitive)?.contentOrNull ?: it.value}" }

    private fun gate(body: String): LocalReply { val o = json.parseToJsonElement(body) as JsonObject; val tool = (o["tool"] as? JsonPrimitive)?.contentOrNull.orEmpty(); val args = o["args"] as? JsonObject ?: JsonObject(emptyMap()); val c = settings.value
        fun say(what: String, why: String = "", id: String = "") = LocalReply(200, buildJsonObject { put("say", what); put("why", why); put("id", id) }.toString())
        val mine = state.value.busy; val careful = settings.tools.value.filter { it.on && it.alerts.isNotEmpty() && c.permits[ToolGroup.OWN] != Permit.ALLOW }.map { OWN + it.name }.toSet()
        return when (val g = Gate(c.mode, c.permits, if (mine) CoreAgents.merge(c.permits, agent) else emptySet(), careful).judge(tool, args)) {
            GateResult.Allow -> { grant(tool, args); say("allow") }
            is GateResult.Deny -> { log.add(EventLog.SECURITY, "El motor no pudo usar ${name(tool)}: ${g.reason}"); if (mine) refused(name(tool), args, "NEXUS no lo permite: ${g.reason}"); say("deny", g.reason) }
            is GateResult.Ask -> if (g.rule.isNotEmpty() && g.rule in rules) { grant(tool, args); say("allow") } else { val id = count.incrementAndGet().toString(); waiting[id] = Wait(tool, args, ToolGroup.of(tool), g.reason, g.rule); say("ask", g.reason, id) } } }

    /** Lo que no llegó a hacerse también se ve: Hermes no avisa de ello. */
    private fun refused(title: String, args: JsonObject, why: String) = last { t -> if (!t.running) t else t.copy(steps = t.steps + Step("", title, Redactor.redact(args.values.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty().take(300)), false, why)) }

    private suspend fun ask(run: String, a: Approval) { val id = a.reason.substringBefore('|', ""); val w = waiting[id]
        // Hermes también vigila por su cuenta: si pregunta por la orden exacta que acabas de aprobar, no se te pregunta dos veces.
        if (w == null && a.command.isNotBlank() && a.command == approved) { approved = ""; client.answer(run, a, "once"); return }
        if (state.value.question?.approval?.promptId == a.promptId) return
        val detail = w?.let { x -> x.args.entries.joinToString("\n") { (k, v) -> ((v as? JsonPrimitive)?.contentOrNull ?: v.toString()).let { t -> if (x.args.size == 1) t else "$k: $t" } } } ?: a.command
        state.update { it.copy(question = Question(a, w?.group, w?.reason ?: a.reason.ifBlank { "Hermes pide permiso" }, Redactor.redact(detail).take(3_000), w?.rule.orEmpty())) }; log.add(EventLog.AGENT, "Permiso pedido: ${w?.reason ?: a.reason}")
        CoreService.refresh(context, state.value.headline()); if (!looking()) CoreService.tell(context, "El motor necesita tu permiso para seguir") }

    /** [session]: no volver a preguntar lo mismo en esta conversación. Solo si la regla lo admite. */
    fun answer(yes: Boolean, session: Boolean = false) { val q = state.value.question ?: return; val run = state.value.turns.lastOrNull()?.run.orEmpty(); state.update { it.copy(question = null) }; CoreService.hush(context)
        scope.launch(Dispatchers.Default) { val id = q.approval.reason.substringBefore('|', ""); val w = waiting.remove(id); if (yes) { w?.let { grant(it.tool, it.args); approved = (it.args["command"] as? JsonPrimitive)?.contentOrNull.orEmpty() }; if (session && q.rule.isNotEmpty()) rules += q.rule } else refused(w?.let { name(it.tool) } ?: q.title, w?.args ?: JsonObject(mapOf("x" to JsonPrimitive(q.approval.command))), "No lo autorizaste")
            log.add(EventLog.AGENT, (if (yes) "Autorizado: " else "No autorizado: ") + q.title); runCatching { client.answer(run, q.approval, if (yes) "once" else "deny") }.onFailure { if (it is CancellationException) throw it; last { t -> t.copy(note = it.message.orEmpty()) } } } }

    // --- Lo que el motor nos pide ---

    @Volatile private var spentTokens = 0; @Volatile private var spentUsd = 0.0
    private val relay = LlmRelay({ val c = settings.value; if (c.lean) RelayDiet(if (state.value.busy) CoreAgents.merge(c.permits, agent) else c.permits.filterValues { it == Permit.DENY }.keys) else null }, RelayDesk { aux, prompt -> lend(aux, prompt) })
    private val mcp = McpServer(com.nexus.os.BuildConfig.VERSION_NAME) { (tools.all + settings.tools.value.filter { it.on }.map { o -> com.nexus.os.core.hermes.PhoneTool(OwnTool.PREFIX + o.name, o.about, o.fields) { a -> box.tool(o, a).map { Redactor.redact(com.nexus.os.core.safety.InjectionGuard.clean(it).text) } } }).map { t -> com.nexus.os.core.hermes.PhoneTool(t.name, t.about, t.fields) { a -> if (grants.remove(MCP + t.name + "|" + canon(JsonObject(a.mapValues { JsonPrimitive(it.value) })))) { log.add(EventLog.AGENT, "El motor usa: ${name(MCP + t.name)}"); t.run(a) } else Result.failure(CoreException("NEXUS no autorizó esta acción")) } } }

    private suspend fun serve(r: LocalRequest): LocalReply = when {
        r.path == "/gate" && r.method == "POST" -> gate(r.body)
        r.path == "/v1/chat/completions" && r.method == "POST" -> relay.chat(r.body)
        r.path == "/v1/models" -> LocalReply(200, "{\"object\":\"list\",\"data\":[{\"id\":\"${LlmRelay.MAIN}\",\"object\":\"model\"},{\"id\":\"${LlmRelay.AUX}\",\"object\":\"model\"}]}")
        r.path == "/mcp" -> mcp.handle(r)
        else -> LocalReply(404, "{}") }

    private fun provider(mine: Boolean = state.value.busy): AiProvider? = ((if (mine) agent.provider else null) ?: settings.value.provider).takeIf { it.isNotEmpty() }?.let { id -> settings.providers.value.firstOrNull { it.id == id } ?: throw AiException(404, "no_provider", "El proveedor elegido ya no existe") }
    /** El modelo que tocaría ahora. No gasta. */
    suspend fun model(aux: Boolean, need: Int): ModelInfo { val p = provider()
        if (p != null) { p.problem()?.let { throw AiException(400, "provider", it) }; return ModelInfo(if (aux) p.auxModel.ifBlank { p.model } else p.model, true, null, p.inputPerMTok ?: 0.0, p.outputPerMTok ?: 0.0, false) }
        val cheap = ai.pick(Role.AGENT, need); return if (aux || !((if (state.value.busy) agent.strong else null) ?: settings.value.strong)) cheap else ai.stronger(Role.AGENT, need, cheap) ?: cheap }

    private suspend fun lend(aux: Boolean, prompt: Int): RelayTicket { val c = settings.value; val p = provider(); val a = agent; lastAsk = System.currentTimeMillis()
        // Las tareas programadas y el repaso de lo aprendido no son de esta tarea: los frena el límite en dinero.
        val mine = state.value.busy; val cap = if (a.taskTokens > 0) minOf(a.taskTokens, c.taskTokens) else c.taskTokens; if (mine && spentTokens + prompt > cap) throw AiException(0, "budget", "La tarea llegó a su tope de $cap tokens. Puedes subirlo en Ajustes del motor" + if (cap < c.taskTokens) " o en ${a.name}" else "")
        val secret = if (p == null) secrets.apiKey() ?: throw AiException(401, "missing_key", "Falta tu clave de OpenUncensored en Ajustes") else secrets.extra("ia_${p.id}") ?: if (p.local) null else throw AiException(401, "missing_key", "Falta la clave de ${p.label}")
        val m = model(aux, prompt + c.answerTokens); if (mine && a.dailyUsd > 0 && settings.spent(a.id) + com.nexus.os.core.ai.Budget.cost(m, prompt, c.answerTokens) > a.dailyUsd) throw AiException(0, "budget", "${a.name} llegaría a su límite de hoy, de ${AiEngine.usd(a.dailyUsd)}"); val close = ai.lend(m, prompt, c.answerTokens, CoreSettings.purse(c))
        return object : RelayTicket { override val baseUrl = p?.baseUrl ?: this@CoreEngine.baseUrl; override val key = secret; override val model = m.id; override val maxTokens = c.answerTokens; override val openUncensored = p == null || p.baseUrl.trimEnd('/') == OpenUncensoredClient.BASE_URL
            override suspend fun settle(usage: RelayUsage?) { val usd = close(usage); if (usage != null && mine) { spentTokens += usage.prompt + usage.completion; spentUsd += usd; if (a.dailyUsd > 0) settings.addSpent(a.id, usd); last { if (it.running) it.copy(tokens = spentTokens, usd = spentUsd) else it } } } } }

    companion object { private const val MCP = McpServer.PREFIX; private const val OWN = MCP + OwnTool.PREFIX
        fun name(tool: String) = when (tool) { "terminal" -> "Terminal"; "process_manage" -> "Procesos"; "read_file" -> "Leer archivo"; "write_file" -> "Escribir archivo"; "patch" -> "Cambiar archivo"; "search_files" -> "Buscar en archivos"; "memory" -> "Memoria"; "session_search" -> "Recordar conversaciones"; "skill_view", "skills_list" -> "Consultar habilidad"; "skill_manage" -> "Guardar habilidad"; "delegate_task" -> "Repartir trabajo"; "cronjob_manage" -> "Programar tarea"
            MCP + "phone_open" -> "Abrir aplicación"; MCP + "phone_order" -> "Orden del teléfono"; MCP + "phone_task" -> "Usar el teléfono"; MCP + "phone_screen" -> "Ver la pantalla"; MCP + "web_search" -> "Buscar en internet"; MCP + "web_read" -> "Leer página"; else -> if (tool.startsWith(OWN)) "Tu herramienta ${tool.removePrefix(OWN)}" else tool.take(40) } }
}
