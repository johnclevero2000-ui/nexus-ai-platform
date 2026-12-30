package com.nexus.os.radar

import com.nexus.os.ai.AiEngine
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.radar.Ago
import com.nexus.os.core.radar.BadResponse
import com.nexus.os.core.radar.Blurb
import com.nexus.os.core.radar.NoConnection
import com.nexus.os.core.radar.RadarCommand
import com.nexus.os.core.radar.RadarFilter
import com.nexus.os.core.radar.RadarWait
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import com.nexus.os.data.RadarDao
import com.nexus.os.data.RadarRepository
import kotlinx.coroutines.flow.first

/** [ids]: proyectos que acompañan a la respuesta. [ok] falso = no se pudo. */
data class RadarAnswer(val text: String, val ids: List<Long> = emptyList(), val ok: Boolean = true)

/**
 * El radar como herramienta del asistente. Recibe solo órdenes de la lista cerrada [RadarCommand], ya validadas. No descarga, no instala y no
 * gasta tokens, salvo el análisis rápido, que respeta el presupuesto del radar y dice lo que costó.
 */
class RadarTools(private val dao: RadarDao, private val engine: RadarEngine, private val analyst: RadarAnalyst, private val hasKey: () -> Boolean, private val appOnScreen: () -> String?, private val openRadar: () -> Unit) {
    /** Últimos proyectos que se mostraron: «compara estos tres». */
    private var last = emptyList<Long>()

    suspend fun run(c: RadarCommand): RadarAnswer = try { answer(c).also { if (it.ids.isNotEmpty()) last = it.ids } }
        catch (e: RadarWait) { RadarAnswer(e.message!!, ok = false) } catch (e: NoConnection) { RadarAnswer(e.message!!, ok = false) } catch (e: BadResponse) { RadarAnswer(e.message!!.replaceFirstChar(Char::uppercase), ok = false) } catch (e: AiException) { RadarAnswer(e.message!!, ok = false) }

    private suspend fun answer(c: RadarCommand): RadarAnswer = when (c) {
        is RadarCommand.Search -> search(c)
        is RadarCommand.Watch -> {
            val f = RadarFilter(name = c.name, icon = "star", keywords = c.words, androidOnly = c.android, apkOnly = c.apk, alert = com.nexus.os.core.radar.Alert.HIGH)
            engine.saveFilter(f)?.let { RadarAnswer(it, ok = false) } ?: run {
                val now = dao.best(c.words.first().fold(), 0, false, 3)
                RadarAnswer("Listo. Creé el radar «${c.name}»: busca «${c.words.joinToString("», «")}»${if (c.android) " para Android" else ""} y te avisará de lo nuevo. ${rhythm()} Puedes cambiarlo en Radar, Mis radares." + if (now.isEmpty()) "" else "\n\nDe momento ya conozco:\n" + lines(now), now.map { it.id })
            }
        }
        is RadarCommand.FollowProject -> one(c.ref)?.let { RadarAnswer(engine.followProject(it.id) + ". " + rhythm(), listOf(it.id)) } ?: which("seguir")
        is RadarCommand.FollowUser -> RadarAnswer(engine.followUser(c.login))
        is RadarCommand.Improvements -> {
            engine.seed()
            val terms = c.topic.split(' ').filter { it.length > 2 }
            var found = terms.flatMap { dao.best(it.fold(), 0, true, 5) }.distinctBy { it.id }.sortedByDescending { it.score }.ifEmpty { if (terms.isEmpty()) dao.best("", 0, true, 5) else emptyList() }
            // Si todavía no hay nada guardado de ese tema, una búsqueda en GitHub.
            if (found.isEmpty()) found = engine.search(if ("memory" in c.topic) listOf("agent memory") else listOf(c.topic.ifEmpty { "android agent" }), 60).filter { it.nexusPart.isNotEmpty() }
            if (found.isEmpty()) RadarAnswer("No encontré proyectos que encajen con esa parte de NEXUS.", ok = false)
            else RadarAnswer("Podrían servir para NEXUS:\n" + found.take(5).joinToString("\n") { "• ${it.fullName} (${it.score}): mejoraría ${it.nexusPart.replaceFirstChar(Char::lowercase)}" } + "\n\nÁbrelos para ver la propuesta y generar la instrucción para Claude.", found.take(5).map { it.id })
        }
        is RadarCommand.Analyze -> one(c.ref)?.let { analyze(it) } ?: which("analizar")
        is RadarCommand.Compare -> {
            val ids = if (c.refs.isNotEmpty()) c.refs.take(5).map { engine.fetch(it).id } else last.take(c.count)
            if (ids.size < 2) RadarAnswer("Dime cuáles comparar: pega sus enlaces de GitHub, o busca primero y después di «compara estos tres proyectos».", ok = false) else RadarAnswer(analyst.compare(ids), ids)
        }
        is RadarCommand.Best -> engine.top(c.kind).let { l ->
            if (l.isEmpty()) RadarAnswer("Todavía no tengo proyectos para esa lista. Pídeme «actualiza el radar» y vuelve a intentarlo.", ok = false)
            else RadarAnswer("Lo mejor para ti (${c.kind.label.lowercase()}):\n" + l.take(5).mapIndexed { i, (r, why) -> "${i + 1}. ${r.fullName}: ${r.spanish.ifEmpty { Blurb.of(r.project(), r.hasApk == true) }.clip(110)} ($why)" }.joinToString("\n") + if (l.size > 5) "\n\nEn Radar, Para ti, están los ${l.size}." else "", l.take(5).map { it.first.id })
        }
        is RadarCommand.NewModels -> models(c)
        RadarCommand.NewApks -> {
            val l = dao.apkRows("").first().distinctBy { it.repo.id }.take(5)
            if (l.isEmpty()) RadarAnswer("Todavía no encontré ninguna APK.", ok = false)
            else RadarAnswer("Las APK más recientes que encontré:\n" + l.joinToString("\n") { "• ${it.repo.fullName} ${it.tag}: ${it.file}, ${com.nexus.os.core.radar.gb(it.size)}" + (it.born?.let { b -> ", publicada hace ${Ago.text(System.currentTimeMillis() - b)}" } ?: "") } + "\n\nQue exista no significa que sea segura. No descargo ni instalo nada.", l.map { it.repo.id })
        }
        is RadarCommand.ClaudeBrief -> one(c.ref)?.let { RadarAnswer(analyst.brief(it.id), listOf(it.id)) } ?: which("convertir en una instrucción")
        RadarCommand.WhileAway -> since("Mientras no estabas", System.currentTimeMillis() - 10 * 3_600_000L)
        RadarCommand.Summary -> since("Resumen del radar", System.currentTimeMillis() - 24 * 3_600_000L)
        RadarCommand.Status -> {
            val at = dao.state(RadarEngine.LAST)?.at
            val s = engine.state.value
            RadarAnswer((if (s.running) "El radar está buscando: ${s.phase.lowercase()}." else if (at == null) "El radar todavía no hizo su primera búsqueda." else "Última búsqueda: hace ${Ago.text(System.currentTimeMillis() - at)}.") + " " + rhythm() + " Tengo ${dao.repoCount()} proyectos guardados." + s.notes.joinToString("") { "\n• $it" })
        }
        RadarCommand.SyncNow -> { engine.start(); RadarAnswer("Busco novedades ahora. Puedes verlo en la pantalla Radar.") }
        RadarCommand.Open -> { openRadar(); RadarAnswer("Abro el radar.") }
    }

    private suspend fun search(c: RadarCommand.Search): RadarAnswer {
        var words = c.words; var intro = ""
        if (c.note == "alternativa") {
            val app = appOnScreen() ?: engine.current.value?.let { dao.repo(it)?.name }
            if (app == null && words.isEmpty()) return RadarAnswer("Abre la aplicación, toca la burbuja de NEXUS y pídemelo ahí, o dime su nombre.", ok = false)
            if (app != null) { words = listOf(app, "alternative"); intro = "Alternativas de código abierto a $app. " }
        }
        val phrase = if ("ai" in words && words.size > 1) words else words
        val found = engine.search(phrase, c.days).let { l -> if (l.isEmpty() && phrase.size > 2) engine.search(phrase.take(2), c.days) else l }
            .filter { !c.android || it.compat != "NO" }
        if (found.isEmpty()) return RadarAnswer("${intro}No encontré proyectos con «${words.joinToString(" ")}»${if (c.days == 1) " creados hoy" else ""}. Prueba con otras palabras.", ok = false)
        val note = if (c.note == "ram") "\n\nQue funcione con tu RAM depende del tamaño del modelo: en 8 GB suelen caber modelos de 1 a 4 mil millones de parámetros en formato GGUF Q4 (estimación). Abre la ficha para ver lo que dice cada uno." else ""
        return RadarAnswer("${intro}Encontré ${found.size}${if (c.days == 1) " de las últimas 24 horas" else ""}. Los que más encajan:\n${lines(found)}$note", found.take(5).map { it.id })
    }

    private suspend fun models(c: RadarCommand.NewModels): RadarAnswer {
        val ask = com.nexus.os.core.radar.Ask("", c.words, models = true, ramGb = if (c.fit) engine.phone().ramClass else null)
        suspend fun online() = engine.search(ask.copy(gguf = c.fit, maxAge = if (c.online && c.words.isEmpty() && !c.fit) 7 * 86_400_000L else null))
        suspend fun saved() = dao.modelRows("").first().map { it to it.model.info(it.repo.fullName) }
            .filter { (r, m) -> c.words.all { w -> w in r.repo.search } && (!c.fit || r.repo.light == "GREEN" || r.repo.light == "YELLOW" && r.model.filesAt != null) && (c.fit || !m.lineage.derived || m.lineage == com.nexus.os.core.radar.Lineage.FINETUNE) }
            .sortedWith(compareBy({ if (c.fit && it.first.repo.light == "GREEN") 0 else 1 }, { -it.first.repo.score })).take(5)
        if (c.online) online()
        // Si entre lo guardado no hay ninguno, se pregunta una vez a Hugging Face.
        val l = saved().ifEmpty { if (!c.online) { online(); saved() } else emptyList() }
        if (l.isEmpty()) return RadarAnswer(if (c.fit) "No encontré modelos de los que pueda comprobar que caben en tu teléfono. Prueba en Radar, Modelos IA." else "No encontré modelos nuevos con eso.", ok = false)
        val d = engine.phone()
        return RadarAnswer((if (c.fit) "Modelos que podrían funcionar en tu ${d.model} (${d.ramClass} GB). Es una estimación de memoria, no de velocidad:\n" else "Modelos recientes en Hugging Face:\n") + l.joinToString("\n") { (r, m) -> "• ${r.repo.fullName}: ${m.lineage.label.lowercase()}" + (m.paramsText?.let { ", $it de parámetros" } ?: "") + (if (c.fit) ". ${r.repo.lightWhy}" + (if (r.model.bestFile.isNotEmpty()) " (${r.model.bestFile.substringAfterLast('/')})" else "") else "") } + "\n\nNo descargo modelos: ábrelos para ver sus archivos.", l.map { it.first.repo.id })
    }

    private suspend fun analyze(r: RadarRepository): RadarAnswer {
        val v = analyst.review(r.id)
        val sheet = v.data.facts.filter { it.label in setOf("Compatible con Android", "APK oficial", "Root", "Licencia", "Última actualización") }.joinToString("\n") { "${it.origin.mark} ${it.label}: ${it.value.clip(110)}" }
        val base = "${r.fullName} · ${r.score}/100\n$sheet\nRiesgos: ${v.data.risk.level.label}"
        if (!hasKey()) return RadarAnswer("$base\n\nPara una opinión redactada falta tu clave de OpenUncensored.\n${r.url}", listOf(r.id))
        val a = try { analyst.run(analyst.plan(r.id, full = false)) } catch (e: AiException) { return RadarAnswer("$base\n\n${e.message}\n${r.url}", listOf(r.id)) }
        return RadarAnswer("${a.text}\n\n$base\n${r.url}\n(${if (a.costUsd > 0) "Costó ${AiEngine.usd(a.costUsd)}" else "Sin gasto"})", listOf(r.id))
    }

    private suspend fun since(title: String, at: Long): RadarAnswer {
        val seen = dao.newsSince(at).sortedByDescending { it.score }
        return RadarAnswer(engine.digest(title, at), seen.map { it.repoId }.distinct().take(5))
    }

    private suspend fun one(ref: String?): RadarRepository? = if (ref != null) engine.fetch(ref) else (engine.current.value ?: last.singleOrNull())?.let { dao.repo(it) }
    private fun which(what: String) = RadarAnswer("No sé qué proyecto quieres $what. Ábrelo primero en Radar, o pega su enlace de GitHub.", ok = false)
    private fun lines(l: List<RadarRepository>) = l.take(5).joinToString("\n") { "• ${it.fullName} (${it.score}): ${it.spanish.ifEmpty { Blurb.of(it.project(), it.hasApk == true) }}${it.stars?.let { s -> ", $s ★" } ?: ""}" }
    private fun rhythm() = engine.settings.value.mode.let { if (it == RadarMode.MANUAL) "Ahora solo buscas a mano; cambia el modo en la configuración del radar para recibir avisos." else "Busco cada ${it.minutes} minutos, aproximadamente." }
}
