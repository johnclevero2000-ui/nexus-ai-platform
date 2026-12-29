package com.nexus.os.assistant

import com.nexus.os.ai.AiEngine
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.CacheKey
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.Compressor
import com.nexus.os.core.ai.ContextBuilder
import com.nexus.os.core.ai.Role
import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.memory.MemoryRanker
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import com.nexus.os.data.Conversation
import com.nexus.os.data.EventLog
import com.nexus.os.data.Message
import com.nexus.os.data.NexusDao
import com.nexus.os.data.SettingsStore
import com.nexus.os.voice.Speaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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

data class TurnState(val busy: Boolean = false, val streaming: String = "")

/** Decide cómo atender cada mensaje, de lo más barato a lo más caro: orden local → caché → conversación o agente. */
class AssistantEngine(
    private val scope: CoroutineScope,
    private val dao: NexusDao,
    private val ai: AiEngine,
    private val commands: CommandExecutor,
    private val agent: AgentController,
    private val settings: SettingsStore,
    private val speaker: Speaker,
    private val log: EventLog,
) {
    private val _turn = MutableStateFlow(TurnState())
    val turn: StateFlow<TurnState> = _turn.asStateFlow()
    private val _conversation = MutableStateFlow<Long?>(null)
    val conversation: StateFlow<Long?> = _conversation.asStateFlow()
    private var job: Job? = null

    fun open(id: Long?) { if (!_turn.value.busy) _conversation.value = id }

    fun stop() { job?.cancel(); agent.stop("Detenido por ti"); speaker.stop() }

    /** [spoken] indica que la orden llegó por voz: entonces se contesta también en voz alta. */
    fun send(input: String, mode: Mode = Mode.AUTO, spoken: Boolean = false) {
        val text = input.trim()
        if (text.isEmpty()) return
        // Un secreto escrito por descuido no se guarda en el historial ni sale del teléfono.
        val safe = Redactor.redact(text)
        val local = if (mode == Mode.CHAT) null else LocalCommandParser.parse(text, LocalDateTime.now())
        val stopping = local == LocalCommand.Stop
        val wasActive = _turn.value.busy || agent.state.value.running
        if (stopping) stop() else if (_turn.value.busy) return
        val previous = job
        _turn.value = TurnState(busy = true)
        job = scope.launch {
            previous?.join()
            _turn.value = TurnState(busy = true)
            try {
                val id = _conversation.value ?: dao.insert(Conversation(title = safe.clip(48), updatedAt = now())).also { _conversation.value = it }
                val userMessage = dao.add(Message(conversationId = id, role = "user", text = safe, createdAt = now()))
                when {
                    stopping -> reply(id, if (wasActive) "Detenido." else "No había nada en marcha.", "local", false)
                    local != null -> commands.run(local).let { reply(id, it.text, "local", it.speak || spoken) }
                    mode == Mode.TASK || mode == Mode.AUTO && LocalCommandParser.looksLikeTask(text) -> task(id, safe, spoken)
                    else -> chat(id, userMessage, safe, spoken)
                }
            } catch (e: CancellationException) {
                val partial = _turn.value.streaming
                withContext(NonCancellable) { _conversation.value?.let { if (partial.isNotEmpty()) reply(it, "$partial\n(detenido)", "detenido", false) } }
                throw e
            } catch (e: Exception) {
                log.error("Asistente", e)
                _conversation.value?.let { reply(it, if (e is AiException) e.message!! else "Algo falló: ${e.message ?: e.javaClass.simpleName}", "error", false) }
            } finally {
                _turn.value = TurnState()
            }
        }
    }

    private suspend fun task(id: Long, text: String, spoken: Boolean) {
        val error = agent.start(text) { result ->
            val message = when (result) {
                is AgentResult.Completed -> result.message + if (result.verified) "\n✓ Comprobado en pantalla." else "\nNo pude comprobar el resultado en pantalla: revísalo."
                is AgentResult.NeedsUser -> result.question
                is AgentResult.Stopped -> "Tarea detenida. ${result.reason}."
            }
            reply(id, message, "agente", spoken)
        }
        reply(id, error ?: "Empiezo. Verás cada paso en el panel flotante; puedes pararme con DETENER o bajando el volumen.", if (error == null) "agente" else "error", false)
    }

    private suspend fun chat(id: Long, userMessage: Long, text: String, spoken: Boolean) {
        val c = dao.conversation(id) ?: return
        val history = dao.messagesAfter(id, c.summarizedUpTo).filter { it.id != userMessage && it.source !in NOT_CONTEXT }
        val memories = dao.allMemories().let { all -> MemoryRanker.rank(text, all.map { it.text }, 5).map { all[it].text } }
        val messages = ContextBuilder.build(
            system = SYSTEM + " Hoy es ${LocalDate.now()}.",
            memories = memories,
            summary = c.summary,
            history = history.map { ChatMessage(it.role, it.text) },
            user = ChatMessage("user", text),
            maxTokens = 3_000,
        )
        val answer = ai.complete(Role.CHAT, messages, maxTokens = 700, cacheable = CacheKey.cacheable(text.fold())) { delta ->
            _turn.value = _turn.value.let { it.copy(streaming = it.streaming + delta) }
        }
        reply(id, answer.text + if (answer.truncated) "\n\n(Respuesta recortada por longitud: di «continúa».)" else "", if (answer.fromCache) "caché" else answer.model, spoken || settings.value.speakReplies)
        compress(id)
    }

    /** Cuando la conversación crece, sustituye lo antiguo por un resumen. Si falla se intenta en el siguiente turno. */
    private suspend fun compress(id: Long) {
        val c = dao.conversation(id) ?: return
        val pending = dao.messagesAfter(id, c.summarizedUpTo).filter { it.source !in NOT_CONTEXT }
        val n = Compressor.countToCompress(pending.map { ChatMessage(it.role, it.text) })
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
        dao.add(Message(conversationId = id, role = "assistant", text = text, createdAt = now(), source = source))
        if (speak) withContext(kotlinx.coroutines.Dispatchers.Main) { speaker.speak(text) }
    }

    private fun now() = System.currentTimeMillis()

    private companion object {
        val NOT_CONTEXT = setOf("error", "local", "agente")
        const val SYSTEM = "Eres NEXUS, asistente personal en un teléfono Android. Responde en español, claro y breve, sin tablas. " +
            "No afirmes haber hecho acciones en el teléfono: desde esta conversación no puedes. Si no sabes algo o puede haber cambiado, dilo."
    }
}
