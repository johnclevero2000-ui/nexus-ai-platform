package com.nexus.os.assistant

import com.nexus.os.ai.AiEngine
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.CacheKey
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.Compressor
import com.nexus.os.core.ai.ContextBuilder
import com.nexus.os.core.ai.Role
import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.memory.MemoryExtractor
import com.nexus.os.core.memory.MemoryRanker
import com.nexus.os.core.research.Depth
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import com.nexus.os.data.Conversation
import com.nexus.os.data.EventLog
import com.nexus.os.data.Memory
import com.nexus.os.data.Message
import com.nexus.os.data.NexusDao
import com.nexus.os.data.SettingsStore
import com.nexus.os.core.radar.RadarCommands
import com.nexus.os.radar.RadarTools
import com.nexus.os.research.ResearchEngine
import com.nexus.os.skills.Learned
import com.nexus.os.skills.SkillManager
import com.nexus.os.voice.Speaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime

enum class Mode { AUTO, CHAT, TASK }

data class TurnState(val busy: Boolean = false, val streaming: String = "", /** Conversación que espera la respuesta. */ val chat: Long? = null)

/** Decide cómo atender cada mensaje, de lo más barato a lo más caro: orden local → caché → conversación o agente. */
class AssistantEngine(
    private val scope: CoroutineScope,
    private val dao: NexusDao,
    private val ai: AiEngine,
    private val commands: CommandExecutor,
    private val agent: AgentController,
    private val research: ResearchEngine,
    private val skills: SkillManager,
    private val radar: RadarTools,
    private val code: com.nexus.os.code.CodeTools,
    private val agents: com.nexus.os.agents.AgentTools,
    private val settings: SettingsStore,
    private val speaker: Speaker,
    private val log: EventLog,
    private val overlayMessage: (String) -> Unit,
) {
    private val _turn = MutableStateFlow(TurnState())
    val turn: StateFlow<TurnState> = _turn.asStateFlow()
    private val _conversation = MutableStateFlow<Long?>(null)
    val conversation: StateFlow<Long?> = _conversation.asStateFlow()
    private var job: Job? = null

    /** Se puede mirar otra conversación mientras una espera respuesta: la respuesta va siempre a la suya. */
    fun open(id: Long?) { _conversation.value = id }

    /** Borra una conversación. Si estaba esperando una respuesta, se detiene antes: si no, llegaría a un sitio que ya no existe. */
    suspend fun delete(id: Long) {
        if (_conversation.value == id) _conversation.value = null
        if (_turn.value.chat == id) job?.let { it.cancel(); it.join() }
        dao.deleteConversation(id)
    }

    fun stop() { job?.cancel(); code.stop(); agents.stop(); agent.stop("Detenido por ti"); research.cancel(); speaker.stop() }

    /** [spoken] indica que la orden llegó por voz: entonces se contesta también en voz alta. */
    fun send(input: String, mode: Mode = Mode.AUTO, spoken: Boolean = false, fromOverlay: Boolean = false) {
        val text = input.trim()
        if (text.isEmpty()) return
        // Un secreto escrito por descuido no se guarda en el historial ni sale del teléfono.
        val safe = Redactor.redact(text)
        val parsed = if (mode == Mode.CHAT) null else LocalCommandParser.parse(text, LocalDateTime.now())
        val stopping = parsed == LocalCommand.Stop
        // Lo que enseñaste tiene preferencia: es más concreto que una orden general.
        val skill = if (mode == Mode.CHAT || stopping) null else skills.match(safe)
        val expert = if (mode == Mode.CHAT || stopping || skill != null || !agents.enabled) null else com.nexus.os.core.agents.AgentOrders.parse(safe)
        val coding = if (mode == Mode.CHAT || stopping || skill != null || expert != null) null else com.nexus.os.core.code.CodeOrders.parse(safe)
        // «Abre mi proyecto de Android» es de CODE, no una aplicación llamada «mi proyecto».
        val local = if (coding != null || expert != null) null else parsed
        val asked = if (mode == Mode.CHAT || stopping || skill != null || expert != null || coding != null) null else RadarCommands.parse(safe)
        val wasActive = _turn.value.busy || code.running() || agents.running() || agent.state.value.running || research.state.value.running
        if (stopping) stop() else if (_turn.value.busy) {
            // Sin esto, una orden dictada sobre otra aplicación se perdía en silencio.
            if (fromOverlay) scope.launch { show("Todavía estoy con lo anterior. Di «para» si quieres detenerlo.") }
            return
        }
        val previous = job
        _turn.value = TurnState(busy = true)
        job = scope.launch {
            previous?.join()
            _turn.value = TurnState(busy = true); var chat: Long? = null
            try {
                val id = _conversation.value?.takeIf { dao.conversation(it) != null } ?: dao.insert(Conversation(title = safe.clip(48), updatedAt = now())).also { _conversation.value = it }
                chat = id; _turn.value = _turn.value.copy(chat = id)
                val userMessage = dao.add(Message(conversationId = id, role = "user", text = safe, createdAt = now()))
                when {
                    stopping -> reply(id, if (wasActive) "Detenido." else "No había nada en marcha.", "local", false)
                    skill != null -> skill(id, skill.first, skill.second, spoken, fromOverlay)
                    expert != null -> agents.run(expert).let { a -> reply(id, a.text, if (a.ok) "local" else "error", spoken); if (fromOverlay) show(a.text) }
                    coding != null -> code.run(coding).let { a -> reply(id, a.text, if (a.ok) "local" else "error", spoken); if (fromOverlay) show(a.text) }
                    asked != null -> radar.run(asked).let { a ->
                        reply(id, a.text, if (!a.ok) "error" else if (a.ids.isEmpty()) "local" else RADAR + a.ids.joinToString(","), spoken)
                        if (fromOverlay) show(a.text)
                    }
                    local is LocalCommand.Research -> investigate(id, safe, spoken, fromOverlay)
                    local != null -> commands.run(local, background = fromOverlay).let {
                        reply(id, it.text, it.source, it.speak || spoken)
                        if (fromOverlay) show(it.text)
                    }
                    mode == Mode.TASK || mode == Mode.AUTO && LocalCommandParser.looksLikeTask(text) -> task(id, safe, spoken)
                    else -> chat(id, userMessage, safe, spoken).also { if (fromOverlay) show(it) }
                }
            } catch (e: CancellationException) {
                val partial = _turn.value.streaming
                withContext(NonCancellable) { chat?.let { if (partial.isNotEmpty()) reply(it, "$partial\n(detenido)", "detenido", false) } }
                throw e
            } catch (e: Exception) {
                log.error("Asistente", e)
                chat?.let { reply(it, if (e is AiException) e.message!! else "Algo falló: ${e.message ?: e.javaClass.simpleName}", "error", false) }
            } finally {
                _turn.value = TurnState()
            }
        }
    }

    /** El tema se vuelve a sacar del texto ya sin secretos: es lo que saldrá hacia el buscador. */
    private suspend fun investigate(id: Long, text: String, spoken: Boolean, fromOverlay: Boolean) {
        val topic = (LocalCommandParser.parse(text, LocalDateTime.now()) as? LocalCommand.Research)?.topic ?: text
        val wide = Regex("\\b(detallad[oa]|complet[oa]|profund[oa]|a fondo)\\b").containsMatchIn(text.fold())
        val depth = if (wide) Depth.DEEP else if (settings.value.saver) Depth.QUICK else Depth.NORMAL
        val error = research.start(topic, depth) { report, problem ->
            val message = if (report != null) "Informe listo: ${report.title}" + (if (report.model.isEmpty()) "\nLo hice sin IA: son fragmentos de cada fuente." else "") else problem
            reply(id, message, if (report != null) "$REPORT${report.id}" else "error", spoken)
            if (fromOverlay) show(message)
        }
        val answer = error ?: "Investigo «${topic.clip(80)}» en ${depth.sources} fuentes. Tardaré entre uno y tres minutos; puedes seguir usando el teléfono."
        reply(id, answer, if (error == null) "local" else "error", false)
        if (fromOverlay) show(answer)
    }

    private suspend fun skill(id: Long, s: Learned, given: Map<String, String>, spoken: Boolean, fromOverlay: Boolean) {
        val used = skills.values(s, given)
        val error = skills.run(s, given) { result -> reply(id, AgentController.text(result), "agente", spoken) }
        val shown = s.skill.variables.filter { it.remember }.joinToString(", ") { "${it.name.replace('_', ' ')} «${used[it.name].orEmpty()}»" }
        val help = if (s.skill.variables.isEmpty()) "" else "\nDímelo así: «ejecuta la habilidad ${s.skill.name} con ${s.skill.variables.joinToString(" y ") { it.name.replace('_', ' ') + " …" }}»."
        val answer = if (error == null) "Ejecuto «${s.skill.name}»" + (if (shown.isEmpty()) "" else " con $shown") + ". Sin gastar tokens." else error + if (error.startsWith("Falta") || error.startsWith("«")) help else ""
        reply(id, answer, if (error == null) "agente" else "error", false)
        if (error != null && fromOverlay) show(answer)
    }

    private suspend fun task(id: Long, text: String, spoken: Boolean) {
        val error = agent.start(text, id) { result ->
            reply(id, AgentController.text(result), "agente", spoken)
        }
        reply(id, error ?: "Empiezo. Verás cada paso en el panel flotante; puedes pararme con DETENER o bajando el volumen.", if (error == null) "agente" else "error", false)
    }

    private suspend fun chat(id: Long, userMessage: Long, text: String, spoken: Boolean): String {
        val c = dao.conversation(id) ?: return ""
        val profile = settings.value.profile
        val history = dao.messagesAfter(id, c.summarizedUpTo).filter { it.id != userMessage && inContext(it) }
        val memories = dao.allMemories().let { all -> MemoryRanker.rank(text, all.map { it.text }, profile.memories).map { all[it].text } }
        val messages = ContextBuilder.build(
            system = SYSTEM + (if (settings.value.saver) " Contesta en menos de 80 palabras salvo que pidan detalle." else "") + " Hoy es ${LocalDate.now()}.",
            memories = memories,
            summary = c.summary,
            history = history.map { ChatMessage(it.role, it.text) },
            user = ChatMessage("user", text),
            maxTokens = profile.contextTokens,
        )
        // Sin conversación previa, la misma pregunta escrita de otra forma también vale.
        val cacheAs = if (!CacheKey.cacheable(text.fold())) null else if (history.isEmpty() && c.summary == null) CacheKey.normalize(text) else ""
        val answer = ai.complete(Role.CHAT, messages, maxTokens = profile.answerTokens, cacheAs = cacheAs) { delta ->
            _turn.value = _turn.value.let { it.copy(streaming = it.streaming + delta) }
        }
        val learned = remember(text)
        val full = answer.text + (if (answer.truncated) "\n\n(Respuesta recortada por longitud: di «continúa».)" else "") + learned
        reply(id, full, if (answer.fromCache) "caché" else answer.model, spoken || settings.value.speakReplies)
        compress(id)
        return full
    }

    /** Memoria sin tokens: reconoce datos inequívocos, sustituye los que quedaron viejos y lo dice para que se pueda corregir. */
    private suspend fun remember(text: String): String {
        if (!settings.value.autoMemory) return ""
        val facts = MemoryExtractor.extract(text)
        val saved = facts.filter { f ->
            val all = dao.allMemories()
            if (all.any { it.text.equals(f.text, ignoreCase = true) }) return@filter false
            MemoryExtractor.replaced(f.text, all.map { it.text }).forEach { dao.deleteMemory(all[it].id) }
            dao.insert(Memory(text = f.text, createdAt = now()))
            true
        }
        return if (saved.isEmpty()) "" else "\n\n🧠 Guardado en la memoria: ${saved.joinToString("; ") { it.text }}."
    }

    private suspend fun show(text: String) = withContext(Dispatchers.Main) { overlayMessage(text) }

    /** Cuando la conversación crece, sustituye lo antiguo por un resumen. Si falla se intenta en el siguiente turno. */
    private suspend fun compress(id: Long) {
        val c = dao.conversation(id) ?: return
        val pending = dao.messagesAfter(id, c.summarizedUpTo).filter { inContext(it) }
        val n = Compressor.countToCompress(pending.map { ChatMessage(it.role, it.text) }, settings.value.profile.compressAt)
        if (n == 0) return
        try {
            val old = pending.take(n)
            val request = Compressor.request("", c.summary, old.map { ChatMessage(it.role, it.text) })
            val summary = ai.complete(Role.CHAT, request.messages, request.maxTokens, temperature = request.temperature)
            if (!summary.truncated) dao.setSummary(id, summary.text, old.last().id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Compresión", e)
        }
    }

    private suspend fun reply(id: Long, text: String, source: String, speak: Boolean) {
        // Una tarea o un informe pueden terminar después de que borres su conversación.
        if (dao.conversation(id) == null) return
        dao.add(Message(conversationId = id, role = "assistant", text = text, createdAt = now(), source = source))
        if (speak) withContext(Dispatchers.Main) { speaker.speak(text) }
    }

    private fun inContext(m: Message) = m.source !in NOT_CONTEXT && !m.source.startsWith(REPORT) && !m.source.startsWith(RADAR)
    private fun now() = System.currentTimeMillis()

    companion object {
        /** Prefijo del origen de un mensaje que enlaza con un informe. */
        const val REPORT = "informe:"
        /** Prefijo del origen de un mensaje con proyectos del radar. Lleva datos de internet: nunca pasa al contexto de la IA. */
        const val RADAR = "radar:"
        private val NOT_CONTEXT = setOf("error", "local", "agente")
        private const val SYSTEM = "Eres NEXUS, asistente personal en un teléfono Android. Responde en español, claro y breve, sin tablas. " +
            "No afirmes haber hecho acciones en el teléfono: desde esta conversación no puedes. Si no sabes algo o puede haber cambiado, dilo."
    }
}
