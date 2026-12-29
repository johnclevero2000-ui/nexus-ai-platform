package com.nexus.os.research

import com.nexus.os.ai.AiEngine
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.Role
import com.nexus.os.core.research.CitationChecker
import com.nexus.os.core.research.Depth
import com.nexus.os.core.research.Hit
import com.nexus.os.core.research.Passages
import com.nexus.os.core.research.PlainReport
import com.nexus.os.core.research.ReportFormat
import com.nexus.os.core.research.ResearchPrompts
import com.nexus.os.core.research.Source
import com.nexus.os.core.research.SourcePicker
import com.nexus.os.core.research.WebSafety
import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.util.clip
import com.nexus.os.data.EventLog
import com.nexus.os.data.NexusDao
import com.nexus.os.data.Report
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

/** [status] es "leyendo", "leída" o el motivo por el que se descartó. */
data class Visit(val title: String, val domain: String, val status: String)
data class ResearchState(val running: Boolean = false, val topic: String = "", val stage: String = "", val visits: List<Visit> = emptyList(), val reportId: Long? = null, val error: String? = null)
data class SourceRef(val number: Int, val title: String, val url: String)

/** Buscar → leer → (completar) → redactar → comprobar. Todo menos planificar y redactar ocurre en el teléfono. */
class ResearchEngine(
    private val scope: CoroutineScope,
    private val reader: WebReader,
    private val provider: SearchProvider,
    private val ai: AiEngine,
    private val hasKey: () -> Boolean,
    private val dao: NexusDao,
    private val log: EventLog,
    /** Páginas por sitio, para no depender de una sola voz. */
    private val perDomain: Int = 2,
    /** Mantiene viva la app mientras trabaja, aunque el usuario cambie a otra. */
    private val keepAlive: (Boolean) -> Unit,
) {
    private val _state = MutableStateFlow(ResearchState())
    val state: StateFlow<ResearchState> = _state.asStateFlow()
    private var job: Job? = null

    /** Motivo por el que no empieza, o null. [onFinish] recibe el informe, o null y el motivo. */
    @Synchronized
    fun start(topic: String, depth: Depth, onFinish: suspend (Report?, String) -> Unit = { _, _ -> }): String? {
        if (_state.value.running) return "Ya hay una investigación en marcha."
        val clean = topic.trim().clip(400)
        if (clean.length < 3) return "Dime sobre qué quieres el informe."
        _state.value = ResearchState(running = true, topic = clean, stage = "Preparando las búsquedas")
        keepAlive(true)
        job = scope.launch {
            var report: Report? = null
            var error = ""
            try {
                report = investigate(clean, depth)
            } catch (e: CancellationException) {
                error = "Investigación cancelada."
                throw e
            } catch (e: Exception) {
                log.error("Investigación", e)
                error = e.message ?: "No se pudo completar la investigación"
            } finally {
                withContext(NonCancellable) {
                    keepAlive(false)
                    _state.update { it.copy(running = false, reportId = report?.id, error = error.ifEmpty { null }) }
                    onFinish(report, error)
                }
            }
        }
        return null
    }

    fun cancel(): Boolean = _state.value.running.also { if (it) job?.cancel() }
    fun dismiss() { if (!_state.value.running) _state.value = ResearchState() }

    private suspend fun investigate(topic: String, depth: Depth): Report {
        val started = System.currentTimeMillis()
        val today = LocalDate.now().toString()
        var noAi = if (hasKey()) null else "falta tu clave de OpenUncensored"
        log.add(EventLog.RESEARCH, "Tema: $topic (${depth.label})")

        val planned = if (noAi != null) emptyList() else try {
            ResearchPrompts.queries(ask(ResearchPrompts.plan(topic, depth.queries, today), 180), depth.queries)
        } catch (e: AiException) {
            noAi = e.message
            emptyList()
        }
        val queries = (listOf(topic.clip(120)) + planned).distinctBy { it.lowercase() }.take(depth.queries)
        val about = (listOf(topic) + planned).joinToString(" ")
        val engines = linkedSetOf<String>()

        val sources = reader.session {
            val found = mutableListOf<Source>()
            val visited = mutableSetOf<String>()
            suspend fun round(list: List<String>, target: Int) {
                val searches = list.map { q ->
                    stage("Buscando «${q.clip(60)}»")
                    provider.search(this, q).also { if (it.engine.isNotEmpty()) engines += it.engine }.hits
                }
                val candidates = SourcePicker.pick(searches, target * 2 + 2, perDomain, visited)
                for (h in candidates) {
                    if (found.size >= target) break
                    visited += h.url
                    read(this, h, found.size + 1)?.let { found += it }
                }
            }
            round(queries, depth.sources)
            if (depth == Depth.DEEP && noAi == null && found.isNotEmpty()) {
                stage("Buscando lo que falta")
                val more = try { ResearchPrompts.queries(ask(ResearchPrompts.gaps(topic, found, about), 160), 2) } catch (e: AiException) { emptyList() }
                if (more.isNotEmpty()) round(more, found.size + 3)
            }
            found.toList()
        }
        if (sources.isEmpty()) error(if (engines.isEmpty()) "No pude buscar en internet. Comprueba tu conexión e inténtalo de nuevo" else "Encontré resultados, pero ninguna página se pudo leer. Prueba con otras palabras")

        val notes = mutableListOf<String>()
        if (sources.any { it.suspicious }) notes += "Una fuente contenía texto que intentaba dar órdenes a la IA. Se retiró."
        if (sources.size < 3) notes += "Fuentes leídas: ${sources.size}. Son pocas: toma el informe con cautela."
        var model = ""
        val markdown = if (noAi == null) try {
            stage("Redactando con ${sources.size} fuentes")
            val a = ai.complete(Role.CHAT, ResearchPrompts.report(topic, sources, about, depth, today), depth.answerTokens, temperature = 0.2)
            model = a.model
            stage("Comprobando citas y cifras")
            val c = CitationChecker.check(a.text, sources)
            if (c.sentences > 0 && c.cited * 2 < c.sentences) notes += "Más de la mitad de las frases no citan ninguna fuente."
            if (a.truncated) notes += "El modelo cortó el informe por longitud. Prueba con más profundidad o un tema más concreto."
            notes += c.warnings
            c.markdown
        } catch (e: AiException) {
            noAi = e.message
            null
        } else null
        val text = markdown ?: PlainReport.build(topic, sources, about).also { notes.add(0, "Hecho sin IA: ${noAi?.trimEnd('.')}.") }

        val report = Report(
            at = started, topic = topic, title = ReportFormat.title(text, topic), markdown = text, sources = encode(sources), notes = notes.joinToString("\n"), model = model,
            engines = engines.joinToString(", "), seconds = ((System.currentTimeMillis() - started) / 1000).toInt(), tokens = dao.tokensSince(started), costUsd = dao.costSince(started),
        )
        log.add(EventLog.RESEARCH, "Informe con ${sources.size} fuentes (${engines.joinToString()}) en ${report.seconds} s, ${report.tokens} tokens")
        return report.copy(id = dao.insert(report))
    }

    private suspend fun read(session: WebReader.Session, h: Hit, number: Int): Source? {
        val domain = WebSafety.domain(h.url)
        stage("Leyendo $domain")
        _state.update { it.copy(visits = it.visits + Visit(h.title.clip(90), domain, READING)) }
        val page = session.read(h.url)
        val problem = page.exceptionOrNull()?.message ?: if (page.getOrThrow().text.length < 400) "tiene muy poco texto" else null
        _state.update { s -> s.copy(visits = s.visits.dropLast(1) + s.visits.last().copy(status = problem ?: READ)) }
        if (problem != null) return null
        val p = page.getOrThrow()
        val title = InjectionGuard.clean(p.title)
        // Las llamadas a notas de la propia página («[3]») se confundirían con las citas del informe.
        val text = InjectionGuard.clean(Passages.withoutNotes(p.text))
        return Source(number, if (title.suspicious) domain else p.title, p.url, text.text, text.suspicious || title.suspicious)
    }

    private suspend fun ask(messages: List<ChatMessage>, maxTokens: Int) = ai.complete(Role.CHAT, messages, maxTokens, temperature = 0.2).text
    private fun stage(text: String) = _state.update { it.copy(stage = text) }

    /** Prueba real para el diagnóstico: busca y lee, sin guardar nada ni gastar. */
    suspend fun probe(query: String): Triple<String, Int, Int> = reader.session {
        val r = provider.search(this, query)
        var read = 0
        for (h in SourcePicker.pick(listOf(r.hits), 4)) { if (read == 2) break; if (read(h.url).getOrNull()?.text.orEmpty().length > 400) read++ }
        Triple(r.engine, r.hits.size, read)
    }

    companion object {
        const val READING = "leyendo"
        const val READ = "leída"

        private fun encode(sources: List<Source>) = buildJsonArray { sources.forEach { s -> addJsonObject { put("n", s.number); put("title", s.title); put("url", s.url) } } }.toString()
        fun sources(r: Report): List<SourceRef> = runCatching {
            (Json.parseToJsonElement(r.sources) as JsonArray).map { e -> e.jsonObject.let { o -> SourceRef((o["n"] as JsonPrimitive).content.toInt(), (o["title"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (o["url"] as JsonPrimitive).content) } }
        }.getOrDefault(emptyList())
    }
}
