package com.nexus.os.assistant

import android.accessibilityservice.AccessibilityService
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.agent.AgentAction
import com.nexus.os.core.agent.AgentEnvironment
import com.nexus.os.core.agent.AgentPrompt
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.agent.AgentRunner
import com.nexus.os.core.agent.LocalPlanner
import com.nexus.os.core.agent.Planner
import com.nexus.os.core.agent.ScreenSerializer
import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.core.agent.Simulation
import com.nexus.os.core.agent.Supervisor
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.Role
import com.nexus.os.core.safety.ActionPolicy
import com.nexus.os.core.safety.UserRules
import com.nexus.os.data.EventLog
import com.nexus.os.data.NexusDao
import com.nexus.os.data.SettingsStore
import com.nexus.os.data.TaskRecord
import com.nexus.os.device.PowerMeter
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class AgentState(
    val running: Boolean = false,
    val task: String = "",
    val steps: List<String> = emptyList(),
    val plan: List<String> = emptyList(),
    /** Etapa en curso, desde 1. */
    val stage: Int = 0,
    /** Se encontró en pantalla un texto que intentaba dar órdenes a la IA. */
    val alert: Boolean = false,
    /** Una habilidad se puede pausar para corregirla; el agente, no. */
    val pausable: Boolean = false,
    /** Está tocando, escribiendo o abriendo algo en este momento. Mientras decide o pide permiso, no. */
    val acting: Boolean = false,
    /** Conversación que la pidió, si fue una. */
    val chat: Long? = null,
)

/** Une el bucle del agente con el teléfono real. Solo hay una tarea a la vez y siempre con el panel visible. */
class AgentController(
    private val scope: CoroutineScope,
    private val screen: ScreenReader,
    private val ai: AiEngine,
    private val hasKey: () -> Boolean,
    private val settings: SettingsStore,
    private val dao: NexusDao,
    private val power: PowerMeter,
    private val log: EventLog,
    private val session: SessionNotice,
    private val ownPackage: String,
    private val open: (AgentAction, NexusAccessibilityService) -> String?,
) {
    private val _state = MutableStateFlow(AgentState())
    val state: StateFlow<AgentState> = _state.asStateFlow()
    private var job: Job? = null
    private var stopReason: String? = null

    /** Motivo por el que no puede empezar, o null si empezó. [onFinish] recibe siempre el resultado real. */
    fun start(task: String, chat: Long? = null, onFinish: suspend (AgentResult) -> Unit): String? {
        if (_state.value.running) return BUSY
        if (NexusAccessibilityService.current.value == null) return NEEDS_ACCESS
        val remote = if (hasKey()) aiPlanner() else null
        val local = LocalPlanner.forTask(task, remote)
        val planner = local ?: remote
            ?: return "Esa tarea necesita la IA y falta tu clave de OpenUncensored. Sin clave puedo hacer tareas como «abre YouTube y busca huaynos»."
        return session(AgentState(running = true, task = task, chat = chat, plan = local?.plan.orEmpty(), stage = if (local != null) 1 else 0), onFinish) { execute(task, planner, it) }
    }

    /**
     * Toma el control del teléfono con todas las garantías: una sola tarea a la vez, panel y aviso visibles, parada de emergencia y registro.
     * La usan el agente y las habilidades aprendidas.
     */
    @Synchronized
    fun session(initial: AgentState, onFinish: suspend (AgentResult) -> Unit, body: suspend (NexusAccessibilityService) -> AgentResult): String? {
        if (_state.value.running) return BUSY
        val service = NexusAccessibilityService.current.value ?: return NEEDS_ACCESS
        val task = initial.task
        stopReason = null
        _state.value = initial.copy(running = true)
        job = scope.launch(Dispatchers.Main.immediate) {
            val started = System.currentTimeMillis()
            val charge = power.chargeMah()
            var broken = false
            val result = try {
                screen.newTask()
                session.show(task)
                service.overlay.working(_state.value)
                service.setEmergencyKey(true)
                log.add(EventLog.AGENT, "Tarea: $task")
                withContext(Dispatchers.Default) { body(service) }
            } catch (e: CancellationException) {
                AgentResult.Stopped(stopReason ?: "Tarea cancelada")
            } catch (e: Exception) {
                broken = true; log.error("Agente", e)
                AgentResult.Stopped(if (e is AiException) e.message!! else "Error inesperado: ${e.message ?: e.javaClass.simpleName}")
            }
            withContext(NonCancellable) {
                val steps = _state.value.steps
                _state.update { it.copy(running = false, acting = false) }
                session.hide()
                runCatching { service.setEmergencyKey(false); service.pointer.remove(); service.overlay.finished(result) }
                log.add(EventLog.AGENT, "Resultado: $result")
                dao.insert(
                    TaskRecord(
                        at = started, task = task, status = if (broken) "error" else status(result), result = text(result), steps = steps.joinToString("\n"),
                        seconds = ((System.currentTimeMillis() - started) / 1000).toInt(), tokens = dao.tokensSince(started), costUsd = dao.costSince(started),
                        batteryMah = power.usedSince(charge),
                    ),
                )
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

    private fun aiPlanner(): Planner {
        val profile = settings.value.profile
        var jsonMode = true
        return Planner { t, s, history ->
            val messages = listOf(
                ChatMessage("system", AgentPrompt.SYSTEM),
                ChatMessage("user", AgentPrompt.user(t, ScreenSerializer.serialize(s, profile.screenChars), history), s.imageJpegBase64),
            )
            val role = if (s.imageJpegBase64 != null) Role.VISION else Role.AGENT
            if (role == Role.VISION) screen.imageSent()
            try {
                ai.complete(role, messages, maxTokens = profile.agentTokens, json = jsonMode, temperature = 0.1).text
            } catch (e: AiException) {
                // Algunos proveedores internos no admiten response_format: se repite sin él y no se vuelve a pedir.
                if (e.status != 400 || !jsonMode) throw e
                jsonMode = false
                ai.complete(role, messages, maxTokens = profile.agentTokens, temperature = 0.1).text
            }
        }
    }

    private suspend fun execute(task: String, planner: Planner, service: NexusAccessibilityService): AgentResult {
        val detector = screen.detector()
        val s = settings.value
        return AgentRunner(
            PhoneEnvironment(service), planner, policy(), detector, OverlaySupervisor(service),
            maxSteps = s.agentMaxSteps, historySize = s.profile.agentHistory,
        ).run(task)
    }

    /** Las protecciones de fábrica más las reglas que añadió el usuario, que solo pueden endurecerlas. */
    fun policy() = ActionPolicy(screen.detector(), ownPackage, settings.value.let { UserRules(it.askWords, it.askApps) })

    /** Qué haría con una tarea, sin tocar nada ni gastar. */
    fun simulate(task: String): String = Simulation.of(task, policy())?.let(Simulation::text)
        ?: ("Esa tarea no la entiendo sin la IA, así que no puedo saber los pasos por adelantado sin gastar. Si me la pides de verdad, verás cada paso en el panel, te pediré permiso en lo sensible y podrás detenerme.")

    fun environment(service: NexusAccessibilityService): AgentEnvironment = PhoneEnvironment(service)
    fun supervisor(service: NexusAccessibilityService): Supervisor = OverlaySupervisor(service)

    private inner class PhoneEnvironment(private val service: NexusAccessibilityService) : AgentEnvironment {
        override suspend fun observe(): ScreenSnapshot? = screen.observe()

        override suspend fun perform(action: AgentAction, on: ScreenSnapshot): String? = withContext(Dispatchers.Main) {
            fun result(ok: Boolean, error: String) = if (ok) null else error
            _state.update { it.copy(acting = action != AgentAction.Wait) }
            try {
            val target = when (action) { is AgentAction.Tap -> on.node(action.id); is AgentAction.TypeText -> on.node(action.id); else -> null }
            if (target != null) { service.pointer.target(target.box); delay(350) }
            when (action) {
                is AgentAction.Tap -> if (on.node(action.id)?.ocr == true) {
                    val box = on.node(action.id)!!.box
                    result(service.tapAt(box.centerX, box.centerY), "no se pudo tocar esa zona")
                } else result(service.click(action.id), "el elemento ya no responde")
                is AgentAction.TypeText -> result(service.type(action.id, action.text, action.submit), "el campo no aceptó el texto")
                is AgentAction.Scroll -> result(service.scroll(action.down), "no se puede desplazar más")
                AgentAction.Back -> result(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK), "Android rechazó volver atrás")
                AgentAction.Home -> result(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME), "Android rechazó ir al inicio")
                AgentAction.Wait -> { delay(1_500); null }
                is AgentAction.OpenApp, is AgentAction.WebSearch, is AgentAction.OpenUrl -> open(action, service)
                is AgentAction.Done, is AgentAction.Ask -> null
            }.also { if (target != null) service.pointer.pressed() }
            } finally { _state.update { it.copy(acting = false) } }
        }
    }

    private inner class OverlaySupervisor(private val service: NexusAccessibilityService) : Supervisor {
        /** Comienzo del paso en curso: así se ve qué parte de una tarea fue lenta. */
        private var since = System.currentTimeMillis()

        /** Sin respuesta en un minuto cuenta como «no». */
        override suspend fun confirm(description: String, reason: String): Boolean = withContext(Dispatchers.Main) {
            val answer = CompletableDeferred<Boolean>()
            service.overlay.confirm(description, reason) { answer.complete(it) }
            val allowed = withTimeoutOrNull(60_000) { answer.await() } ?: false
            log.add(EventLog.AGENT, (if (allowed) "Autorizado: " else "No autorizado: ") + description)
            service.overlay.working(_state.value)
            allowed
        }

        /** Mientras la persona entra no se lee ni se captura nada. Cinco minutos sin respuesta cuentan como «no». */
        override suspend fun takeOver(reason: String): Boolean = withContext(Dispatchers.Main) {
            val answer = CompletableDeferred<Boolean>()
            log.add(EventLog.AGENT, "En pausa: $reason")
            service.overlay.choose("Te toca a ti", "Me detuve porque $reason. Hazlo tú: no miro mientras tanto. Cuando termines, toca SEGUIR.", listOf("SEGUIR" to { answer.complete(true); Unit }))
            val go = withTimeoutOrNull(300_000) { answer.await() } ?: false
            log.add(EventLog.AGENT, if (go) "Sigue después del paso privado" else "Nadie respondió: termina")
            service.overlay.working(_state.value)
            go
        }

        override fun onStep(number: Int, description: String) {
            _state.update { it.copy(steps = it.steps + description) }
            log.add(EventLog.AGENT, "Paso $number: $description")
            refresh()
        }

        /** El historial guarda cómo acabó cada paso, no solo que se intentó. */
        override fun onOutcome(note: String) {
            val mark = when { "→ comprobado" in note -> "✓"; "→ FALLÓ" in note -> "✗"; "→ NO se" in note -> "⛔"; "SIN EFECTO" in note -> "∅"; else -> "·" }
            val took = " (${"%.1f".format((System.currentTimeMillis() - since) / 1000.0)} s)"
            _state.update { s -> s.copy(steps = s.steps.toMutableList().also { l -> val i = l.indexOfLast { note.startsWith(it) }; if (i >= 0) l[i] = "$mark $note$took" else l += "$mark $note$took" }) }
            since = System.currentTimeMillis()
        }

        override fun onPlan(plan: List<String>, stage: Int) {
            _state.update { it.copy(plan = plan.ifEmpty { it.plan }, stage = if (stage > 0) stage else it.stage) }
            if (plan.isNotEmpty()) log.add(EventLog.AGENT, "Plan: ${plan.joinToString(" → ")}")
        }

        override fun onAlert() {
            _state.update { it.copy(alert = true) }
            log.add(EventLog.SECURITY, "En pantalla había un texto que intentaba dar órdenes a la IA. Se retiró y cada acción pide permiso.")
            refresh()
        }

        private fun refresh() { scope.launch(Dispatchers.Main) { if (_state.value.running) service.overlay.step(_state.value) } }
    }

    companion object {
        private const val BUSY = "Ya hay una tarea en marcha."
        private const val NEEDS_ACCESS = "Para manejar aplicaciones activa el servicio de accesibilidad de NEXUS en Ajustes → Permisos."

        fun status(r: AgentResult) = when (r) {
            is AgentResult.Completed -> if (r.verified) "completada" else "sin comprobar"
            is AgentResult.NeedsUser -> "necesita ayuda"
            is AgentResult.Stopped -> "detenida"
        }

        fun text(r: AgentResult) = when (r) {
            is AgentResult.Completed -> r.message + if (r.verified) "\n✓ Comprobado en pantalla." else "\nNo pude comprobar el resultado en pantalla: revísalo."
            is AgentResult.NeedsUser -> r.question
            is AgentResult.Stopped -> "Tarea detenida. ${r.reason.trimEnd('.')}."
        }
    }
}
