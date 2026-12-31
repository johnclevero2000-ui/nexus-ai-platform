package com.nexus.os.agents

import com.nexus.os.ai.AiEngine
import com.nexus.os.core.agents.AgentCatalog
import com.nexus.os.core.agents.AgentException
import com.nexus.os.core.agents.AgentFilter
import com.nexus.os.core.agents.AgentAnswer
import com.nexus.os.core.agents.AgentMessages
import com.nexus.os.core.agents.AgentNeed
import com.nexus.os.core.agents.AgentPower
import com.nexus.os.core.agents.AgentModes
import com.nexus.os.core.agents.AgentResource
import com.nexus.os.core.agents.AgentStatus
import com.nexus.os.core.agents.ChargeStatus
import com.nexus.os.core.agents.Micros
import com.nexus.os.core.ai.Budget
import com.nexus.os.core.ai.ModelInfo
import com.nexus.os.core.ai.Role
import com.nexus.os.core.ai.Tokens
import com.nexus.os.core.memory.MemoryRanker
import com.nexus.os.data.AgentCharge
import com.nexus.os.data.AgentDao
import com.nexus.os.data.AgentMemory
import com.nexus.os.data.AgentProject
import com.nexus.os.data.AgentShare
import com.nexus.os.data.AgentTask
import com.nexus.os.data.EventLog
import com.nexus.os.data.NexusDao
import com.nexus.os.data.SettingsStore
import com.nexus.os.data.Usage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pe.nexus.agents.Agents
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/** Material que el usuario añadió a la consulta, ya filtrado. */
data class AgentPiece(val resource: AgentResource, val title: String, val text: String, val suspicious: Boolean = false, val cut: Boolean = false, val id: Long = System.nanoTime())

/** Lo que hay escrito en la pantalla. Vive aquí para no perderse al girar el teléfono. */
data class AgentForm(val question: String = "", val manual: String? = null, val pieces: List<AgentPiece> = emptyList(), /** Recuerdos que no quieres enviar esta vez. */ val without: Set<Long> = emptySet(), /** Repetir una vez con un modelo mayor. */ val better: Boolean = false)

/** Lo que recibiría un especialista, palabra por palabra. */
class Outgoing(val agent: String, val context: String, val memories: List<AgentMemory>, val pieces: List<AgentPiece>, val cut: Boolean)
/** Modelo de cada especialista. [why] explica por qué es el mayor; vacío si es el económico o uno fijado por ti. */
class AgentPick(val agent: String, val model: ModelInfo, val why: String)
class AgentPlan(val project: AgentProject, val question: String, val manual: String?, val mode: Agents.Mode, val team: List<String>, val candidates: List<String>, val out: List<Outgoing>, val picks: List<AgentPick>, val capMicros: Long, val maxMicros: Long, val notes: List<String>, /** La consulta cambió al filtrarla. */ val filtered: Boolean)

/** Una pregunta al usuario. Vale para esta vez y para nada más. */
sealed interface AgentAsk {
    val answer: CompletableDeferred<Boolean>
    class Start(val plan: AgentPlan, override val answer: CompletableDeferred<Boolean>) : AgentAsk
    class Transfer(val from: String, val to: String, val text: String, override val answer: CompletableDeferred<Boolean>) : AgentAsk
}

data class AgentLive(
    val taskId: Long = 0, val running: Boolean = false, val status: AgentStatus = AgentStatus.DONE, val mode: Agents.Mode = Agents.Mode.ECO, val question: String = "", val team: List<String> = emptyList(), val current: String = "", val model: String = "",
    val capMicros: Long = 0, val spentMicros: Long = 0, val heldMicros: Long = 0, val streaming: String = "",
    /** Último texto terminado y de quién es. Solo en memoria: sirve para no perderlo si se para a medias. */
    val draft: String = "", val draftFrom: String = "", val problem: String = "",
)

/**
 * NEXUS AGENTS en Android: pone al núcleo [Agents] la cuenta, el filtro, las autorizaciones y el libro de gastos de la aplicación.
 * Una tarea a la vez. El texto de un modelo nunca concede permisos, cambia límites ni ejecuta nada.
 */
class AgentEngine(
    private val scope: CoroutineScope, val dao: AgentDao, private val usage: NexusDao, val settings: AgentSettingsStore, private val app: SettingsStore, private val ai: AiEngine, private val hasKey: () -> Boolean, private val log: EventLog,
    private val transaction: suspend (suspend () -> Unit) -> Unit, private val keepAlive: (Boolean) -> Unit,
) {
    private val _live = MutableStateFlow(AgentLive()); val live: StateFlow<AgentLive> = _live.asStateFlow()
    private val _ask = MutableStateFlow<AgentAsk?>(null); val ask: StateFlow<AgentAsk?> = _ask.asStateFlow()
    val form = MutableStateFlow(AgentForm())
    private var job: Job? = null
    @Volatile private var host: Bridge? = null

    /** Al abrir la aplicación: lo reservado y no enviado se libera; lo enviado sin respuesta queda por revisar. Nada se repite solo. */
    private val ready: Job = scope.launch {
        runCatching { recover() }.onFailure { log.error("NEXUS AGENTS", it) }
    }
    init { ai.outstanding = { since -> Micros.usd(dao.heldSince(since)) } }

    internal suspend fun recover() { val freed = dao.releaseUnsent(); val unsure = dao.reviewUncertain(); dao.interrupt("Se cerró la aplicación. La consulta no se repite sola"); if (freed + unsure > 0) log.add(EventLog.AGENTS, "Al abrir: $freed reservas liberadas y $unsure por revisar") }

    // --- Proyectos y permisos ---

    suspend fun project(): AgentProject = dao.project(settings.value.active) ?: dao.allProjects().firstOrNull() ?: AgentProject(name = "General", createdAt = now()).let { it.copy(id = dao.insert(it)) }
    suspend fun createProject(name: String): AgentProject { val n = AgentFilter.clean(name.trim()).take(60); if (n.isEmpty()) throw AgentException("Escribe un nombre"); val id = dao.insert(AgentProject(name = n, createdAt = now())); select(id); return dao.project(id)!! }
    fun select(id: Long) { if (_live.value.running) throw AgentException("Espera a que termine la consulta en marcha"); settings.update { it.copy(active = id) }; form.update { it.copy(pieces = emptyList(), without = emptySet()) } }
    suspend fun deleteProject(p: AgentProject) { if (_live.value.running) throw AgentException("Espera a que termine la consulta en marcha"); transaction { dao.deleteMemoriesOf(p.id); dao.deleteTasksOf(p.id); dao.deleteProject(p.id) }; if (settings.value.active == p.id) settings.update { it.copy(active = 0) } }
    fun grants(p: AgentProject) = AgentResource.decode(p.grants)
    suspend fun grant(p: AgentProject, r: AgentResource, on: Boolean) { val now = dao.project(p.id) ?: return; dao.update(now.copy(grants = AgentResource.encode(grants(now).let { if (on) it + r else it - r }))) }

    // --- Preparar ---

    /** Quién participaría, qué saldría del teléfono y cuánto podría costar. No envía ni gasta. */
    suspend fun prepare(f: AgentForm, mode: Agents.Mode): AgentPlan = withContext(Dispatchers.Default) {
        val raw = f.question.trim(); if (raw.isEmpty()) throw AgentException("Escribe tu consulta"); if (raw.length > MAX_QUESTION) throw AgentException("La consulta pasa de 12 000 caracteres. Recórtala")
        val q = AgentFilter.clean(raw); val p = project(); val team = Agents.plan(q, f.manual, mode); val rank = Agents.rank(q); val cap = Micros.of(settings.value.taskUsd)
        if (mode == Agents.Mode.LOCAL) return@withContext AgentPlan(p, q, f.manual, mode, emptyList(), if (f.manual != null) listOf(f.manual) else rank, emptyList(), emptyList(), cap, 0, emptyList(), q != raw)
        val g = grants(p); val out = team.map { outgoing(p, it, q, f, g) }; val max = AgentModes.maxOutput(mode); val notes = ArrayList<String>()
        f.pieces.filter { x -> out.none { o -> x in o.pieces } }.forEach { notes += "Nadie del equipo usa «${it.title}»: no se envía" }
        if (out.any { it.cut }) notes += "El material no cabe entero: se envía recortado"
        val worst = out.mapIndexed { i, o -> AgentMessages.worstCase(o.agent, q, o.context, i, max) }; val tokens = worst.map { Tokens.estimate(it) }; val s = settings.value; val basic = ai.pick(Role.CHAT, tokens.max() + max, s.purse(s.model))
        fun cost(m: List<AgentPick>) = m.mapIndexed { i, x -> Micros.upper(Budget.cost(x.model, tokens[i], max)) }
        fun sum(l: List<Long>) = if (l.any { it < 0 }) Micros.UNKNOWN else l.sum()
        val plain = team.map { AgentPick(it, basic, "") }; var picks = plain
        val reasons = team.mapIndexed { i, a -> when { s.model != null -> null; f.better -> "lo pediste tú"; s.power == AgentPower.LOW -> null; s.power == AgentPower.HIGH -> "lo tienes fijado en Ajustes"; else -> AgentNeed.reason(a, q, out[i].context.length, i > 0 && a == "qa") } }
        val big = if (reasons.any { it != null }) ai.stronger(Role.CHAT, tokens.max() + max, basic) else null
        if (big != null) {
            val wanted = team.mapIndexed { i, a -> reasons[i]?.let { w -> AgentPick(a, big, w) } ?: plain[i] }; val price = sum(cost(wanted)); val auto = !f.better && s.power == AgentPower.AUTO
            // Por su cuenta nunca gasta la última quinta parte del mes: queda para consultas económicas.
            if (price < 0 || price > cap) notes += "Convendría un modelo mayor, pero no cabe en el tope de ${AiEngine.usd(s.taskUsd)}: se usa el económico"
            else if (ai.left(s.purse(null)) - Micros.usd(price) < (if (auto) s.monthlyUsd * KEEP else 0.0)) notes += "Queda poco presupuesto: se usa el modelo económico"
            else picks = wanted
        } else if (s.model == null && (f.better || s.power == AgentPower.HIGH)) notes += "No hay otro modelo mejor puntuado a un precio razonable: se usa el mismo"
        val each = cost(picks); val total = sum(each)
        if (total > cap) notes += if (each[0] > cap) "Ni la primera consulta cabe en el tope de ${AiEngine.usd(settings.value.taskUsd)}. Súbelo en Ajustes o acorta el material" else "El tope de ${AiEngine.usd(settings.value.taskUsd)} puede no alcanzar para todos: se parará antes de pasarlo"
        AgentPlan(p, q, f.manual, mode, team, rank, out, picks, cap, total, notes, q != raw)
    }

    private suspend fun outgoing(p: AgentProject, agent: String, q: String, f: AgentForm, granted: Set<AgentResource>): Outgoing {
        val seen = dao.visible(p.id, agent).filter { it.id !in f.without }; val pinned = seen.filter { it.pinned }; val rest = seen.filter { !it.pinned }
        var room = MEMORY_CHARS; val memories = (pinned + MemoryRanker.rank(q, rest.map { it.text }, 4).map { rest[it] }).filter { m -> (m.text.length + 3 <= room).also { if (it) room -= m.text.length + 3 } }
        val pieces = f.pieces.filter { AgentResource.allowed(agent, it.resource, granted) }; val head = if (memories.isEmpty()) "" else "RECUERDOS APROBADOS\n" + memories.joinToString("\n") { "- ${it.text}" } + "\n\n"
        var left = MAX_CONTEXT - head.length; var cut = false; val b = StringBuilder(head)
        pieces.forEachIndexed { i, x -> val title = "${x.title.uppercase()}\n"; val share = left / (pieces.size - i) - title.length - 2; val t = if (x.text.length > share) { cut = true; x.text.take(maxOf(0, share - 12)) + "\n[recortado]" } else x.text; b.append(title).append(t).append("\n\n"); left -= title.length + t.length + 2 }
        return Outgoing(agent, AgentFilter.clean(b.toString().trim()).take(MAX_CONTEXT), memories, pieces, cut || pieces.any { it.cut })
    }

    // --- Ejecutar ---

    /** Empieza la tarea. Lo primero que hace es pedir permiso enseñando lo que saldrá. */
    suspend fun start(f: AgentForm = form.value, mode: Agents.Mode = settings.value.mode): Long {
        ready.join(); if (!settings.value.enabled) throw AgentException("NEXUS AGENTS está apagado. Enciéndelo en sus ajustes"); if (_live.value.running) throw AgentException("Ya hay una consulta en marcha. Espera a que termine o detenla")
        if (mode != Agents.Mode.LOCAL && !hasKey()) throw AgentException("Falta tu clave de OpenUncensored, en Ajustes. El modo Local no la necesita")
        val plan = prepare(f, mode); val at = now()
        if (mode == Agents.Mode.LOCAL) { val text = Agents.run(null, ACCOUNT, plan.project.key, plan.question, plan.manual, mode, 0); val who = plan.candidates.take(4)
            val answer = who.joinToString("\n") { "• ${AgentCatalog.name(it)}: ${AgentCatalog.find(it)!!.output}" } + "\n\nElegido en el teléfono, sin IA ni consumo."; check(text.isNotEmpty())
            val id = dao.insert(AgentTask(projectId = plan.project.id, at = at, question = plan.question, mode = mode.name, team = who.joinToString(","), status = AgentStatus.LOCAL.name, answer = answer)); _live.value = AgentLive(id, status = AgentStatus.LOCAL, mode = mode, question = plan.question, team = who, draft = answer); return id }
        if (plan.maxMicros < 0) throw AgentException("No conozco el precio de ese modelo, así que no lo uso. Elige otro en los ajustes de Agentes")
        val used = plan.picks.map { it.model.id }.distinct().joinToString(MODELS); val id = dao.insert(AgentTask(projectId = plan.project.id, at = at, question = plan.question, mode = mode.name, team = plan.team.joinToString(","), status = AgentStatus.WAITING.name, model = used, capMicros = plan.capMicros))
        _live.value = AgentLive(id, true, AgentStatus.WAITING, mode, plan.question, plan.team, model = used, capMicros = plan.capMicros); val h = Bridge(id, plan); host = h; form.update { it.copy(better = false) }; log.add(EventLog.AGENTS, "Consulta ${AgentModes.label(mode)}: ${plan.team.joinToString()}")
        job = scope.launch {
            keepAlive(true); var status = AgentStatus.ERROR; var answer = ""; var problem = ""
            try { answer = runInterruptible(Dispatchers.IO) { Agents.run(h, ACCOUNT, plan.project.key, plan.question, plan.manual, mode, plan.capMicros) }; answer = AgentAnswer.noted(answer, plan.question + "\n" + plan.out.joinToString("\n") { it.context }); status = AgentStatus.DONE }
            catch (e: CancellationException) { status = AgentStatus.STOPPED; problem = "Detenido por ti" }
            catch (e: InterruptedException) { status = AgentStatus.STOPPED; problem = "Detenido por ti" }
            catch (e: SecurityException) { status = AgentStatus.DENIED; problem = if (_live.value.draft.isEmpty()) "No autorizaste la consulta. No se envió nada" else "No autorizaste el traspaso. No se envió a nadie más" }
            catch (e: Exception) { problem = h.why.ifEmpty { e.message ?: "No se pudo completar" }; if (h.why.isEmpty() && e !is IllegalStateException && e !is AgentException) log.error("NEXUS AGENTS", e) }
            finally { withContext(NonCancellable) {
                // El cobro de lo que ya salió se anota aunque la tarea se haya parado.
                withTimeoutOrNull(8_000) { h.settling?.join() }; _ask.value?.answer?.cancel(); _ask.value = null; totals(id)
                if (status == AgentStatus.STOPPED && _live.value.heldMicros > 0) problem = "Detenido por ti. Una consulta ya había salido: su coste queda por revisar en Ajustes"
                dao.finish(id, status.name, answer, problem); _live.update { it.copy(running = false, status = status, streaming = "", problem = problem, draft = answer.ifEmpty { it.draft }, draftFrom = if (answer.isEmpty()) it.draftFrom else plan.team.last()) }
                log.add(EventLog.AGENTS, "Consulta: ${status.label.lowercase()}, ${AiEngine.usd(Micros.usd(_live.value.spentMicros))}"); keepAlive(false); if (host === h) host = null
            } }
        }
        return id
    }

    fun stop() { host?.stopped = true; job?.cancel() }
    /** Se retira la pregunta antes de contestarla: así nunca se borra la siguiente. */
    fun reply(a: AgentAsk, yes: Boolean) { if (_ask.compareAndSet(a, null)) a.answer.complete(yes) }
    /** El modelo mayor con el que se podría repetir [t], o null si ya lo usó o no hay. No gasta. */
    suspend fun bigger(t: AgentTask): String? = if (settings.value.model != null || t.status != AgentStatus.DONE.name || t.model.isEmpty()) null else try { val basic = ai.pick(Role.CHAT, 4_000, settings.value.purse(null)); ai.stronger(Role.CHAT, 4_000, basic)?.id?.takeIf { it !in t.model.split(MODELS) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    fun clear() { if (!_live.value.running) _live.value = AgentLive() }

    private suspend fun totals(id: Long) { val all = dao.charges(id); _live.update { it.copy(spentMicros = all.sumOf { c -> c.costMicros }, heldMicros = all.filter { c -> ChargeStatus.valueOf(c.status).holds }.sumOf { c -> c.maxMicros }) } }
    private suspend fun state(id: Long, s: AgentStatus) { dao.status(id, s.name); _live.update { it.copy(status = s) }; keepAlive(true) }

    /** Lo que el núcleo pide a la aplicación. Sus llamadas llegan en un hilo de fondo y esperan ahí. */
    private inner class Bridge(private val task: Long, private val plan: AgentPlan) : Agents.Host {
        @Volatile var stopped = false; @Volatile var why = ""; @Volatile var settling: Job? = null
        private var step = 0; private val purse = settings.value.purse(null)
        /** El modelo que se enseñó al pedir permiso: no cambia a mitad de la tarea. */
        private fun modelOf(agent: String) = plan.picks.first { it.agent == agent }.model

        /** Espera sin bloquear nada más. Al detener, el trabajo se cancela y termina por su cuenta de anotar lo que haga falta. */
        private fun <T> wait(track: Boolean = false, f: suspend () -> T): T {
            val r = CompletableFuture<T>(); val j = scope.launch { try { r.complete(f()) } catch (e: Throwable) { r.completeExceptionally(e) } }; if (track) settling = j
            try { return r.get() } catch (e: InterruptedException) { stopped = true; j.cancel(); throw e } catch (e: ExecutionException) { val c = e.cause!!; if (c is CancellationException) throw InterruptedException(); if (c is com.nexus.os.core.ai.AiException || c is AgentException) why = c.message.orEmpty(); throw c }
        }
        private suspend fun question(make: (CompletableDeferred<Boolean>) -> AgentAsk): Boolean { val d = CompletableDeferred<Boolean>(); val a = make(d); state(task, AgentStatus.WAITING); _ask.value = a; try { return d.await() } finally { _ask.compareAndSet(a, null) } }

        override fun cancelled() = stopped
        override fun approvePlan(agents: List<String>, mode: Agents.Mode, cap: Long): Boolean = agents == plan.team && cap == plan.capMicros && wait { question { AgentAsk.Start(plan, it) } }
        override fun approveTransfer(from: String, to: String, text: String): Boolean = wait { question { AgentAsk.Transfer(from, to, text, it) } }
        override fun approvedContext(key: String): String = plan.out.firstOrNull { Agents.scope(ACCOUNT, plan.project.key, it.agent) == key }?.context ?: throw AgentException("Ese espacio de memoria no es de esta tarea")
        override fun sanitize(data: String): String = AgentFilter.clean(data)
        override fun upperCostMicros(r: Agents.Request): Long { _live.update { it.copy(current = r.agent, streaming = "") }; val m = AgentMessages.build(r); val v = Micros.upper(Budget.cost(modelOf(r.agent), Tokens.estimate(m), r.maxOutput))
            why = if (v < 0) "No conozco el precio de ese modelo, así que no lo uso" else if (_live.value.draft.isEmpty()) "El tope de la tarea no alcanza para la consulta. Súbelo en Ajustes" else "Se alcanzó el tope de la tarea antes de consultar a ${AgentCatalog.name(r.agent)}. Abajo está lo último que se terminó"; return v }
        override fun reserve(r: Agents.Request, max: Long): String? = wait {
            why = ""; val model = modelOf(r.agent); val id = UUID.randomUUID().toString(); val c = AgentCharge(id, task, step++, r.agent, model.id, model.inputPerMTok ?: 0.0, model.outputPerMTok ?: 0.0, r.maxOutput, max, 0, ChargeStatus.RESERVED.name, now())
            try { ai.hold(Micros.usd(max), purse) { dao.insert(c) }; totals(task); id } catch (e: com.nexus.os.core.ai.AiException) { why = e.message.orEmpty(); null } }

        override fun completeAndSettle(ticket: String, r: Agents.Request): String = wait(track = true) {
            val model = modelOf(r.agent)
            suspend fun move(from: ChargeStatus, to: ChargeStatus) = ai.reconcile { dao.move(ticket, from.name, to.name) }
            try {
                state(task, AgentStatus.RUNNING); if (stopped) throw CancellationException()
                if (dao.move(ticket, ChargeStatus.RESERVED.name, ChargeStatus.SENT.name) != 1) throw AgentException("La reserva ya se usó")
            } catch (e: Throwable) { withContext(NonCancellable) { move(ChargeStatus.RESERVED, ChargeStatus.RELEASED); totals(task) }; throw e }
            try {
                val a = ai.once(model, AgentMessages.build(r), r.maxOutput) { d -> _live.update { it.copy(streaming = it.streaming + d) } }
                // Sin tokens ni coste del proveedor no se inventa una cifra: queda por revisar.
                if (a.estimated && a.costUsd == null) move(ChargeStatus.SENT, ChargeStatus.REVIEW)
                else { val usd = a.costUsd ?: Budget.cost(model, a.promptTokens, a.completionTokens); ai.reconcile { transaction { if (dao.move(ticket, ChargeStatus.SENT.name, ChargeStatus.SETTLED.name, Micros.of(usd)) == 1) { usage.insert(Usage(at = now(), model = model.id, role = AgentSettings.ROLE, promptTokens = a.promptTokens, completionTokens = a.completionTokens, costUsd = usd, estimated = a.costUsd == null)); dao.spent(task, Micros.of(usd)) } } } }
                totals(task); val text = AgentAnswer.tidy(a.text) + if (a.truncated) "\n\n(Respuesta recortada por el límite de longitud.)" else ""
                if (a.text.isNotBlank()) _live.update { it.copy(draft = AgentFilter.clean(text), draftFrom = r.agent, streaming = "") } else why = "El modelo devolvió una respuesta vacía"
                text.trim().take(MAX_ANSWER)
            } catch (e: Throwable) { withContext(NonCancellable) { move(ChargeStatus.SENT, ChargeStatus.after(e)); totals(task) }; throw e }
        }
    }

    /** Cierra a mano una reserva dudosa, después de mirar tu saldo en el proveedor. */
    suspend fun resolve(c: AgentCharge, charged: Boolean) = ai.reconcile { transaction {
        if (dao.move(c.id, ChargeStatus.REVIEW.name, (if (charged) ChargeStatus.SETTLED else ChargeStatus.RELEASED).name, if (charged) c.maxMicros else 0) == 1 && charged) {
            usage.insert(Usage(at = c.at, model = c.model, role = AgentSettings.ROLE, promptTokens = 0, completionTokens = 0, costUsd = Micros.usd(c.maxMicros), estimated = true)); dao.spent(c.taskId, c.maxMicros) }
    } }

    // --- Memoria. Solo guarda lo que el usuario pide guardar ---

    suspend fun remember(p: AgentProject, agent: String, text: String): Long { Agents.get(agent); val t = AgentFilter.data(text, MAX_MEMORY); if (t.text.isBlank()) throw AgentException("Escribe qué debe recordar"); if (t.suspicious) throw AgentException("Ese texto intenta dar órdenes a la IA. No se guarda como recuerdo"); return dao.insert(AgentMemory(projectId = p.id, agent = agent, text = t.text, at = now())) }
    suspend fun edit(m: AgentMemory, text: String) { val t = AgentFilter.data(text, MAX_MEMORY); if (t.text.isBlank() || t.suspicious) throw AgentException("Ese texto no se puede guardar"); dao.update((dao.memory(m.id) ?: return).copy(text = t.text)) }
    suspend fun pin(m: AgentMemory, on: Boolean) { dao.update((dao.memory(m.id) ?: return).copy(pinned = on)) }
    /** Con quién se comparte este recuerdo, dentro de su proyecto. Vacío = vuelve a ser privado. */
    suspend fun share(m: AgentMemory, agents: Set<String>) = transaction { dao.unshare(m.id); agents.filter { it != m.agent }.forEach { Agents.get(it); dao.insert(AgentShare(m.id, it)) } }

    companion object {
        /** La aplicación tiene una sola cuenta: la de este teléfono. */
        const val ACCOUNT = "local"; const val PROVIDER = "OpenUncensored"
        const val MAX_QUESTION = 12_000; const val MAX_CONTEXT = 4_000; const val MAX_ANSWER = 5_800; const val MEMORY_CHARS = 1_200; const val MAX_MEMORY = 600
        /** Entre los nombres de los modelos de una misma tarea. */
        const val MODELS = " + "
        /** Parte del mes que nunca se gasta sola en modelos mayores. */
        private const val KEEP = 0.2
        private fun now() = System.currentTimeMillis()
    }
}
