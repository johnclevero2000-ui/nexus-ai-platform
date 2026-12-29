package com.nexus.os.assistant

import com.nexus.os.ai.AiEngine
import com.nexus.os.core.agent.AgentAction
import com.nexus.os.core.agent.AgentEnvironment
import com.nexus.os.core.agent.AgentPrompt
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.agent.AgentRunner
import com.nexus.os.core.agent.Planner
import com.nexus.os.core.agent.ScreenSerializer
import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.core.agent.Supervisor
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.Role
import com.nexus.os.core.safety.ActionPolicy
import com.nexus.os.data.EventLog
import com.nexus.os.data.SettingsStore
import com.nexus.os.screen.NexusAccessibilityService
import com.nexus.os.screen.ScreenReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class AgentState(val running: Boolean = false, val task: String = "", val steps: List<String> = emptyList())

/** Une el bucle del agente con el teléfono real. Solo hay una tarea a la vez y siempre con el panel visible. */
class AgentController(
    private val scope: CoroutineScope,
    private val screen: ScreenReader,
    private val ai: AiEngine,
    private val settings: SettingsStore,
    private val log: EventLog,
    private val ownPackage: String,
    private val open: (AgentAction, NexusAccessibilityService) -> String?,
) {
    private val _state = MutableStateFlow(AgentState())
    val state: StateFlow<AgentState> = _state.asStateFlow()
    private var job: Job? = null
    private var stopReason: String? = null

    /** Motivo por el que no puede empezar, o null si empezó. [onFinish] recibe siempre el resultado real. */
    @Synchronized
    fun start(task: String, onFinish: suspend (AgentResult) -> Unit): String? {
        if (_state.value.running) return "Ya hay una tarea en marcha."
        val service = NexusAccessibilityService.current.value
            ?: return "Para manejar aplicaciones activa el servicio de accesibilidad de NEXUS en Ajustes → Permisos."
        stopReason = null
        _state.value = AgentState(running = true, task = task)
        job = scope.launch(Dispatchers.Main.immediate) {
            val result = try {
                service.overlay.working("Preparando: $task")
                service.setEmergencyKey(true)
                log.add(EventLog.AGENT, "Tarea: $task")
                withContext(Dispatchers.Default) { execute(task, service) }
            } catch (e: CancellationException) {
                AgentResult.Stopped(stopReason ?: "Tarea cancelada")
            } catch (e: Exception) {
                log.error("Agente", e)
                AgentResult.Stopped(if (e is AiException) e.message!! else "Error inesperado: ${e.message ?: e.javaClass.simpleName}")
            }
            withContext(NonCancellable) {
                _state.value = _state.value.copy(running = false)
                runCatching { service.setEmergencyKey(false); service.overlay.idle() }
                log.add(EventLog.AGENT, "Resultado: $result")
                onFinish(result)
            }
        }
        return null
    }

    /** Verdadero si había algo que detener. */
    fun stop(reason: String): Boolean {
        if (!_state.value.running) return false
        stopReason = reason
        job?.cancel()
        return true
    }

    private suspend fun execute(task: String, service: NexusAccessibilityService): AgentResult {
        val detector = screen.detector()
        var jsonMode = true
        val planner = Planner { t, s, history ->
            val messages = listOf(ChatMessage("system", AgentPrompt.SYSTEM), ChatMessage("user", AgentPrompt.user(t, ScreenSerializer.serialize(s), history), s.imageJpegBase64))
            val role = if (s.imageJpegBase64 != null) Role.VISION else Role.AGENT
            try {
                ai.complete(role, messages, maxTokens = 300, json = jsonMode, temperature = 0.1).text
            } catch (e: AiException) {
                // Algunos proveedores internos no admiten response_format: se repite sin él y no se vuelve a pedir.
                if (e.status != 400 || !jsonMode) throw e
                jsonMode = false
                ai.complete(role, messages, maxTokens = 300, temperature = 0.1).text
            }
        }
        return AgentRunner(
            PhoneEnvironment(service), planner, ActionPolicy(detector, ownPackage), detector, OverlaySupervisor(service), maxSteps = settings.value.agentMaxSteps,
        ).run(task)
    }

    private inner class PhoneEnvironment(private val service: NexusAccessibilityService) : AgentEnvironment {
        override suspend fun observe(): ScreenSnapshot? = screen.observe()

        override suspend fun perform(action: AgentAction, on: ScreenSnapshot): String? = withContext(Dispatchers.Main) {
            fun result(ok: Boolean, error: String) = if (ok) null else error
            when (action) {
                is AgentAction.Tap -> if (on.fromOcr) {
                    val box = on.node(action.id)!!.box
                    result(service.tapAt(box.centerX, box.centerY), "no se pudo tocar esa zona")
                } else result(service.click(action.id), "el elemento ya no responde")
                is AgentAction.TypeText -> result(service.type(action.id, action.text, action.submit), "el campo no aceptó el texto")
                is AgentAction.Scroll -> result(service.scroll(action.down), "no se puede desplazar más")
                AgentAction.Back -> result(service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK), "Android rechazó volver atrás")
                AgentAction.Home -> result(service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME), "Android rechazó ir al inicio")
                AgentAction.Wait -> { delay(1_500); null }
                is AgentAction.OpenApp, is AgentAction.WebSearch, is AgentAction.OpenUrl -> open(action, service).also { if (it == null) delay(1_200) }
                is AgentAction.Done, is AgentAction.Ask -> null
            }
        }
    }

    private inner class OverlaySupervisor(private val service: NexusAccessibilityService) : Supervisor {
        /** Sin respuesta en un minuto cuenta como «no». */
        override suspend fun confirm(description: String, reason: String): Boolean = withContext(Dispatchers.Main) {
            val answer = CompletableDeferred<Boolean>()
            service.overlay.confirm(description, reason) { answer.complete(it) }
            val allowed = withTimeoutOrNull(60_000) { answer.await() } ?: false
            log.add(EventLog.AGENT, (if (allowed) "Autorizado: " else "No autorizado: ") + description)
            service.overlay.working(if (allowed) description else "Cancelando…")
            allowed
        }

        override fun onStep(number: Int, description: String) {
            _state.value = _state.value.let { it.copy(steps = it.steps + description) }
            log.add(EventLog.AGENT, "Paso $number: $description")
            scope.launch(Dispatchers.Main) { if (_state.value.running) service.overlay.working("$number. $description") }
        }
    }
}
