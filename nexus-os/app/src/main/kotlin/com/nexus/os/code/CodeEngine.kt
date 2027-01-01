package com.nexus.os.code

import com.nexus.os.ai.AiEngine
import com.nexus.os.ai.CatalogRepository
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.Role
import com.nexus.os.core.code.*
import com.nexus.os.core.terminal.Review
import com.nexus.os.core.util.clip
import com.nexus.os.data.CodeDao
import com.nexus.os.data.CodeProject
import com.nexus.os.data.CodeRun
import com.nexus.os.data.CodeTask
import com.nexus.os.data.EventLog
import com.nexus.os.data.SecretStore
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lo que está haciendo el agente ahora. */
data class LiveTask(val taskId: Long = 0, val projectId: Long = 0, val goal: String = "", val mode: CodeMode = CodeMode.CHAT, val status: TaskStatus = TaskStatus.PENDING, val running: Boolean = false, val paused: Boolean = false, val costUsd: Double = 0.0, val steps: Int = 0)
class PendingApproval(val projectId: Long, val approval: Approval, internal val answer: CompletableDeferred<Decision>)
data class Estimate(val model: String, val tokens: Int, val firstUsd: Double, val taskUsd: Double, val simple: Boolean, val files: List<String>)

/**
 * El motor de NEXUS CODE en Android. Une el agente del núcleo con lo que hay en el teléfono: proyectos, OpenUncensored, GitHub y Termux. Una tarea a la vez.
 * Las autorizaciones se resuelven aquí, con un botón; nunca con un texto del modelo.
 */
class CodeEngine(
    private val scope: CoroutineScope, private val dao: CodeDao, val projects: Projects, val settings: CodeSettingsStore, private val ai: AiEngine, private val catalog: CatalogRepository,
    private val secrets: SecretStore, private val log: EventLog, val termux: CodeTermux, val sandbox: JsSandbox, web: Web, private val docs: suspend (String) -> String, private val keepAlive: (Boolean) -> Unit,
) {
    val github = GitHub(web, secrets::codeToken)
    private val _live = MutableStateFlow(LiveTask()); val live: StateFlow<LiveTask> = _live.asStateFlow()
    private val _pending = MutableStateFlow<PendingApproval?>(null); val pending: StateFlow<PendingApproval?> = _pending.asStateFlow()
    private val paused = MutableStateFlow(false); private var job: Job? = null

    init { scope.launch { // Lo que quedó a medias al cerrarse la aplicación se marca como interrumpido, listo para retomarse.
        dao.allProjects().forEach { p -> if (projects.plan(p.id).parts.any { it.status == PartStatus.RUNNING }) projects.plan(p.id) { b -> b.copy(parts = b.parts.map { if (it.status == PartStatus.RUNNING) it.copy(status = PartStatus.FAILED, note = "Se interrumpió al cerrarse la aplicación. Puedes repetirla") else it }) } }
        dao.openTasks().forEach { t -> TaskCodec.decode(t.json)?.let { s -> store(t.id, s.copy(status = TaskStatus.CANCELLED, problem = "Se interrumpió al cerrarse la aplicación. Puedes continuarla")) } } } }

    // --- Tareas ---

    suspend fun start(p: CodeProject, goal: String, mode: CodeMode, selected: List<String> = emptyList()): Long {
        val g = CodeRedactor.redact(goal.trim()).take(4_000); if (g.isEmpty()) throw CodeException("Escribe qué quieres hacer")
        if (mode == CodeMode.EDIT && selected.isEmpty()) throw CodeException("En el modo Edit, elige antes qué archivos se pueden tocar")
        check(); val s = TaskState(g, mode, selected, branch = p.branch); val now = System.currentTimeMillis()
        val id = dao.insert(CodeTask(projectId = p.id, goal = g, mode = mode.name, status = s.status.name, json = TaskCodec.encode(s), createdAt = now, updatedAt = now)); launch(p, id, s); return id
    }

    /** Qué cambió desde que se paró. Se enseña antes de continuar. */
    suspend fun changesSince(t: CodeTask): List<String> { val s = TaskCodec.decode(t.json) ?: return emptyList(); val p = dao.project(t.projectId) ?: return emptyList(); val w = projects.of(p.id).workspace; return withContext(Dispatchers.IO) { CodeAgent.changedSince(s, p.branch) { runCatching { w.textOrNull(it) }.getOrNull() } } }
    suspend fun resume(t: CodeTask) { check(); val s = TaskCodec.decode(t.json) ?: throw CodeException("Esa tarea no se puede leer"); val p = dao.project(t.projectId) ?: throw CodeException("Su proyecto ya no existe"); launch(p, t.id, CodeAgent.resume(s, changesSince(t), p.branch)) }

    private fun check() { if (_live.value.running) throw CodeException("Ya hay una tarea en marcha. Espera a que termine o cancélala"); if (!secrets.hasApiKey()) throw CodeException("Falta la clave de OpenUncensored: ponla en Ajustes. Editar, buscar y probar funcionan sin ella") }

    private fun launch(p: CodeProject, id: Long, s: TaskState) {
        paused.value = false; _live.value = LiveTask(id, p.id, s.goal, s.mode, s.status, true, costUsd = s.costUsd)
        job = scope.launch {
            keepAlive(true); log.add(EventLog.CODE, "Tarea (${s.mode.label}): ${s.goal.clip(120)}")
            try {
                projects.reindex(p); val memory = ContinuityDocs.forModel(projects.notes(p.id))
                val end = CodeAgent(World(p, id), ToolPolicy(s.mode, p.permissionMap(), s.selected.toSet(), p.external, p.self, projects.locked(p.id)), settings.value.limits, memory, guide(p, s.goal)).run(s)
                if (end.status == TaskStatus.DONE && end.changed.isNotEmpty()) projects.note(p, NoteKind.CHANGE, "${end.summary.lineSequence().firstOrNull().orEmpty().ifEmpty { end.goal }.clip(200)} (${end.changed.take(5).joinToString()})")
                if (end.status == TaskStatus.DONE) end.pending.take(4).filter { "no se han probado" !in it && "Las pruebas simuladas pasan" !in it && "La página se abre sin errores" !in it }.forEach { projects.note(p, NoteKind.TASK, it) }
                if (end.status == TaskStatus.DONE && s.mode == CodeMode.DEBUG && end.changed.isNotEmpty()) projects.note(p, NoteKind.FIXED, "${end.goal.lineSequence().first().clip(150)}: ${end.summary.clip(200)}")
                log.add(EventLog.CODE, "Tarea ${end.status.label.lowercase()}: ${end.changed.size} archivos, ${AiEngine.usd(end.costUsd)}")
            } catch (e: CancellationException) { throw e } catch (e: Exception) { log.error("NEXUS CODE", e); withContext(NonCancellable) { dao.task(id)?.let { t -> TaskCodec.decode(t.json)?.let { store(id, it.copy(status = TaskStatus.ERROR, problem = e.message ?: "Falló")) } } } }
            finally { _pending.value?.answer?.cancel(); _pending.value = null; _live.value = _live.value.copy(running = false, paused = false); keepAlive(false) }
        }
    }
    fun pause() { if (_live.value.running) { paused.value = true; _live.value = _live.value.copy(paused = true) } }
    fun unpause() { paused.value = false; _live.value = _live.value.copy(paused = false) }
    fun cancel() { val p = _live.value.projectId; job?.cancel(); builds.values.forEach { it.cancel() }; if (_live.value.running && _live.value.status in setOf(TaskStatus.RUNNING, TaskStatus.TESTING)) scope.launch { if (termux.ready() == null) termux.cancel(p) } }
    /** Primero se retira la pregunta y después se contesta: al revés, borraría la siguiente si el agente la hace enseguida, y esperaría para siempre. */
    fun answer(d: Decision) { val x = _pending.value ?: return; if (_pending.compareAndSet(x, null)) x.answer.complete(d) }

    private suspend fun store(id: Long, s: TaskState) = dao.saveTask(id, s.status.name, TaskCodec.encode(s), System.currentTimeMillis(), s.tokensIn, s.tokensOut, s.costUsd, s.saved?.let { (it * 100).toInt() })

    // --- Modelo y coste ---

    suspend fun model(role: AgentRole = AgentRole.CODER, need: Int = 20_000, profile: ModelProfile? = null): com.nexus.os.core.ai.ModelInfo {
        val s = settings.value; val all = catalog.current(); val main = profile ?: when (role) { AgentRole.CODER -> s.profile; AgentRole.ARCHITECT -> ModelProfile.REASONING; AgentRole.REVIEWER -> ModelProfile.REVIEW }
        s.models[main]?.let { id -> val m = all.firstOrNull { it.id == id && it.available }; if (m != null) { if (!m.priced) throw CodeException("No conozco el precio de «$id», así que no lo uso. Elige otro modelo en Configuración"); return m } }
        return ModelProfiles.pick(all, main, need, s.verified, s.failed, if (role == AgentRole.REVIEWER) runCatching { model(AgentRole.CODER, need).id }.getOrNull() else null) ?: throw CodeException("No hay ningún modelo con precio conocido. Las consultas de pago quedan detenidas hasta que se actualice el catálogo")
    }

    /** Lo que costaría, sin gastar. */
    suspend fun estimate(p: CodeProject, goal: String, mode: CodeMode, selected: List<String>): Estimate = withContext(Dispatchers.IO) {
        val o = projects.of(p.id); val pack = ContextEngine(o.index) { runCatching { o.workspace.textOrNull(it) }.getOrNull() }.build(goal, settings.value.contextTokens, selected); val m = model(need = pack.tokens + 4_000); val msg = listOf(ChatMessage("user", "x".repeat(3_000) + pack.text))
        Estimate(m.id, pack.tokens, ai.estimate(msg, settings.value.answerTokens, settings.value.purse(m.id), Role.AGENT).worstUsd, settings.value.taskUsd, Complexity.simple(goal) || !mode.changes, pack.fragments.map { it.path }.distinct())
    }

    /** Prueba corta y de pago mínimo: ¿este modelo sigue el formato que necesita el agente? El catálogo no lo dice. */
    suspend fun verify(id: String): Pair<Boolean, String> {
        val a = ai.complete(Role.AGENT, listOf(ChatMessage("system", "Responde SOLO con un objeto JSON: {\"note\":\"...\",\"actions\":[{\"tool\":\"read_file\",\"path\":\"...\"}]}"), ChatMessage("user", "Pide leer el archivo src/main.py")), 160, json = true, temperature = 0.0, purse = settings.value.purse(id))
        val ok = a.model == id && runCatching { Protocol.parse(a.text).calls.single().path == "src/main.py" }.getOrDefault(false)
        settings.update { if (ok) it.copy(verified = it.verified + id, failed = it.failed - id) else it.copy(failed = it.failed + id, verified = it.verified - id) }
        return ok to (if (ok) "Sigue el formato" else "No siguió el formato: se evitará en modo automático") + ". Costó ${AiEngine.usd(a.costUsd)}"
    }

    /** Continúa la línea que estás escribiendo. Solo si lo activas y lo pides. */
    suspend fun complete(p: CodeProject, path: String, before: String, after: String): String {
        val m = model(profile = ModelProfile.CODE, need = 4_000)
        val a = ai.complete(Role.AGENT, listOf(ChatMessage("system", "Completa el código en el punto <AQUI>. Devuelve solo lo que falta, sin explicaciones ni comillas invertidas, como mucho 12 líneas."), ChatMessage("user", "Archivo $path\n" + CodeRedactor.redact(before.takeLast(2_400)) + "<AQUI>" + CodeRedactor.redact(after.take(600)))), 220, temperature = 0.1, cacheAs = "", purse = settings.value.purse(m.id))
        return a.text.removePrefix("```").substringAfter('\n', a.text).takeIf { a.text.startsWith("```") }?.removeSuffix("```")?.trimEnd() ?: a.text
    }

    private inner class World(var project: CodeProject, private val taskId: Long) : AgentWorld {
        private val o = projects.of(project.id); private val w = o.workspace; private val readOnly get() = !_live.value.mode.changes
        override suspend fun ready() { paused.first { !it } }
        override suspend fun context(goal: String, budget: Int, focus: List<String>) = withContext(Dispatchers.IO) { ContextEngine(o.index, ::read).build(goal, budget, focus) }
        override fun read(path: String): String? = if (Exclusions.secret(path)) null else w.textOrNull(path)
        private suspend fun purse(role: AgentRole, messages: List<ChatMessage>, max: Int) = settings.value.purse(strong?.takeIf { role == AgentRole.CODER } ?: model(role, com.nexus.os.core.ai.Tokens.estimate(messages) + max).id)
        /** Modelo mejor para lo que queda de esta tarea, si el económico se atascó. */
        private var strong: String? = null
        override suspend fun stronger(messages: List<ChatMessage>, maxTokens: Int, leftUsd: Double): String? {
            val s = settings.value; if (s.profile !in setOf(ModelProfile.AUTO, ModelProfile.CODE) || s.models[s.profile] != null) return null
            val need = com.nexus.os.core.ai.Tokens.estimate(messages) + maxTokens + 2_000
            return try { val now = model(AgentRole.CODER, need); val m = model(need = need, profile = ModelProfile.REASONING).takeIf { it.id != now.id } ?: ModelProfiles.pick(catalog.current(), ModelProfile.REVIEW, need, s.verified, s.failed, now.id)?.takeIf { it.id != now.id } ?: return null
                // Tiene que alcanzar al menos para dos consultas con él.
                if (ai.estimate(messages, maxTokens, s.purse(m.id), Role.AGENT).worstUsd * 2 > leftUsd) null else { strong = m.id; com.nexus.os.core.ai.ModelNames.short(m.id) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        }
        override suspend fun worst(messages: List<ChatMessage>, maxTokens: Int, role: AgentRole) = ai.estimate(messages, maxTokens, purse(role, messages, maxTokens), Role.AGENT).worstUsd
        override suspend fun think(messages: List<ChatMessage>, maxTokens: Int, role: AgentRole): Thought {
            val purse = purse(role, messages, maxTokens); var wait = 2_000L; var tries = 0
            while (true) try {
                val a = ai.complete(Role.AGENT, messages, maxTokens, json = purse.model !in plain, cacheAs = if (readOnly) "" else null, temperature = 0.2, purse = purse)
                return Thought(a.text, a.model, a.promptTokens, a.tokens - a.promptTokens, a.costUsd, a.truncated)
            } catch (e: AiException) {
                // Algunos modelos no admiten pedir JSON: se repite sin pedirlo, porque el formato se valida igual.
                if (e.status in setOf(400, 422) && purse.model !in plain) { plain += purse.model!!; continue }
                if (!e.transient || ++tries > 2) throw e; delay(wait); wait *= 3
            }
        }
        override suspend fun approve(a: Approval): Decision { val d = CompletableDeferred<Decision>(); val x = PendingApproval(project.id, a, d); _pending.value = x; try { return d.await() } finally { if (_pending.value === x) _pending.value = null } }
        override suspend fun write(changes: List<FileChange>, label: String) = projects.apply(project, changes, label)
        override suspend fun mkdir(path: String) = projects.newFolder(project, path)
        override suspend fun save(s: TaskState) { store(taskId, s); _live.value = _live.value.copy(status = s.status, costUsd = s.costUsd, steps = s.steps.size); if (!s.finished) keepAlive(true) }
        /** La página se abre sola solo si el proyecto es tuyo: el código traído de fuera espera a que pulses «Ver página». */
        override suspend fun look(changed: Set<String>): Look? { if (project.external || project.self) return null; return try {
            if (changed.any { Paths.ext(it) in setOf("js", "json") } && withContext(Dispatchers.IO) { Bots.simulable(w.files().map { it.path }) }) return botTests(project)
            // Las rutas del servidor no se ven en la página: se comprueban con sus pruebas.
            if (changed.any { it.startsWith("servidor/") || it.startsWith("pruebas/") }) botTests(project)?.let { t -> if (!t.clean || changed.none { Paths.ext(it) in setOf("html", "css") }) return t }
            val page = withContext(Dispatchers.IO) { WebPages.of(w.files().map { it.path }, changed)?.takeUnless { WebPages.needsBuild(w.textOrNull(it).orEmpty()) } }
            page?.let { sandbox.look(it, w, sandbox.picture(taskId), hosts = projects.plan(project.id).hosts) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { log.error("Vista previa", e); null } }
        override suspend fun execute(c: Call, state: TaskState): Outcome { dao.project(project.id)?.let { project = it }; return tool(project, c) }
    }
    private val plain = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Las pruebas del bot, en el proceso aislado del navegador: sin red, sin Termux y sin tu cuenta. */
    private suspend fun botTests(p: CodeProject): Look? {
        val w = projects.of(p.id).workspace; val all = withContext(Dispatchers.IO) { w.files().map { it.path }.filter { Regex("\\.test\\.js$").containsMatchIn(it) }.take(20) }; if (all.isEmpty()) return null
        val r = all.map { it to sandbox.run(it, w, test = true) }; val bad = r.filter { !it.second.ok }.flatMap { (f, x) -> x.output.lines().filter { it.startsWith("✗") || it.startsWith("ERROR") }.ifEmpty { listOf("no terminó bien") }.take(4).map { "$f: ${CodeRedactor.redact(it).take(300)}" } }
        return Look("pruebas", bad, tests = r.sumOf { it.second.passed ?: 0 })
    }

    /** Lo que el agente debe saber según el tipo de proyecto. */
    private suspend fun guide(p: CodeProject, goal: String): String = withContext(Dispatchers.IO) { val f = projects.of(p.id).workspace.files().map { it.path }
        if (Bots.simulable(f)) Bots.guide(f) else if (WebPages.main(f) != null && f.none { it == "pubspec.yaml" || it.startsWith("app/build.gradle") } || f.size < 4 && Regex("(?i)p[aá]gina|web|tienda|cat[aá]logo").containsMatchIn(goal)) WebBrief.guide(settings.value.money, WebStudio.hasServer(f)) + "\nInternet permitido: ${projects.plan(p.id).hosts.sorted().joinToString().ifEmpty { "ninguno" }}. Claves permitidas: ${projects.plan(p.id).keys.sorted().joinToString().ifEmpty { "ninguna" }}." else "" }

    // --- Una parte, con IA ---

    class AssistCost(val model: String, val usd: Double, val letters: Int)
    private suspend fun assistPurse(kind: AssistKind, messages: List<ChatMessage>, part: String): Pair<com.nexus.os.ai.Purse, Int> { val max = Assist.answer(kind, part); val m = model(need = com.nexus.os.core.ai.Tokens.estimate(messages) + max + 500); return settings.value.purse(m.id) to max }
    suspend fun assistCost(p: CodeProject, kind: AssistKind, ask: String, path: String, text: String, from: Int, to: Int): AssistCost { val m = Assist.messages(kind, ask, path, text, from, to, guide(p, ask)); val (purse, max) = assistPurse(kind, m, text.substring(from, to)); return AssistCost(purse.model.orEmpty(), ai.estimate(m, max, purse, Role.AGENT).worstUsd, m.sumOf { it.text.length }) }
    /** Una consulta. Devuelve una propuesta; aplicarla es cosa tuya. */
    suspend fun assist(p: CodeProject, kind: AssistKind, ask: String, path: String, text: String, from: Int, to: Int): Proposal {
        if (!secrets.hasApiKey()) throw CodeException("Falta la clave de OpenUncensored: ponla en Ajustes. Editar a mano funciona sin ella"); if (kind.changes && ToolPolicy.locked(path, projects.locked(p.id))) throw CodeException("Protegiste «${Paths.name(path)}» de los cambios de la IA. Quita la protección en el Explorador si quieres cambiarlo con ella")
        if (_live.value.running) throw CodeException("El agente está trabajando. Espera a que termine"); val m = Assist.messages(kind, ask, path, text, from, to, guide(p, ask)); val part = text.substring(from, to); val (purse, max) = assistPurse(kind, m, part); val worst = ai.estimate(m, max, purse, Role.AGENT).worstUsd
        if (worst > settings.value.taskUsd) throw CodeException("Podría costar ${AiEngine.usd(worst)}, más que tu límite por tarea (${AiEngine.usd(settings.value.taskUsd)}). Elige un trozo más pequeño")
        val a = ai.complete(Role.AGENT, m, max, json = kind.changes && purse.model !in plain, temperature = 0.2, purse = purse); log.add(EventLog.CODE, "IA sobre un trozo de ${Paths.name(path)}: ${kind.label.lowercase()}, ${AiEngine.usd(a.costUsd)}")
        if (a.truncated) throw CodeException("La respuesta se cortó. No se cambió nada; prueba con un trozo más pequeño"); return Assist.read(kind, a.text, part)
    }

    // --- Construir por partes ---

    suspend fun building(p: CodeProject): Building = withContext(Dispatchers.IO) { val f = projects.of(p.id).workspace.files().map { it.path }; if (Bots.simulable(f)) Building.BOT else if (WebPages.main(f) != null && f.none { it == "pubspec.yaml" || it.startsWith("app/build.gradle") }) Building.WEB else Building.OTHER }
    private suspend fun planning(p: CodeProject, idea: String): Triple<Building, List<ChatMessage>, com.nexus.os.ai.Purse> { val kind = building(p); val spec = if (kind == Building.BOT) botSpec(p) else null
        val files = withContext(Dispatchers.IO) { projects.of(p.id).workspace.files().map { it.path }.filter { !Exclusions.secret(it) && !it.startsWith(".github/") } }; val done = projects.plan(p.id).parts.filter { it.status == PartStatus.DONE }.joinToString("; ") { it.title }
        val m = Blueprints.messages(kind, CodeRedactor.redact(idea), files, listOfNotNull(spec?.let { "Canal: ${it.channel.label}. ${BotFeature.entries.mapNotNull { f -> f.blocked(it.channel) }.distinct().joinToString(". ")}" }, if (done.isEmpty()) null else "Ya está hecho: $done").joinToString(" ").trim())
        return Triple(kind, m, settings.value.purse(model(AgentRole.ARCHITECT, com.nexus.os.core.ai.Tokens.estimate(m) + Blueprints.ANSWER + 500).id)) }
    suspend fun planCost(p: CodeProject, idea: String): AssistCost { val (_, m, purse) = planning(p, idea); return AssistCost(purse.model.orEmpty(), ai.estimate(m, Blueprints.ANSWER, purse, Role.AGENT).worstUsd, m.sumOf { it.text.length }) }
    /** Una consulta. Solo divide la idea: no cambia archivos ni da permisos. Lo ya construido se queda. */
    suspend fun makePlan(p: CodeProject, idea: String): Blueprint {
        if (!secrets.hasApiKey()) throw CodeException("Falta la clave de OpenUncensored: ponla en Ajustes. También puedes añadir las partes tú, sin gastar"); if (_live.value.running) throw CodeException("El agente está trabajando. Espera a que termine")
        val (_, m, purse) = planning(p, idea); val worst = ai.estimate(m, Blueprints.ANSWER, purse, Role.AGENT).worstUsd; if (worst > settings.value.taskUsd) throw CodeException("El plan podría costar ${AiEngine.usd(worst)}, más que tu límite por tarea (${AiEngine.usd(settings.value.taskUsd)})")
        val a = try { ai.complete(Role.AGENT, m, Blueprints.ANSWER, json = purse.model !in plain, temperature = 0.3, purse = purse) } catch (e: AiException) { if (e.status !in setOf(400, 422) || purse.model in plain) throw e; plain += purse.model!!; ai.complete(Role.AGENT, m, Blueprints.ANSWER, json = false, temperature = 0.3, purse = purse) }
        log.add(EventLog.CODE, "Plan de ${p.name}: ${AiEngine.usd(a.costUsd)}"); if (a.truncated) throw CodeException("El plan se cortó por largo. Cuenta la idea en menos pasos, o divídela en dos")
        return projects.plan(p.id) { Blueprints.read(a.text, it.copy(idea = idea.trim().take(4_000))) }
    }

    /** Tu respuesta a los permisos. Es el único sitio que los concede: se guardan fuera del proyecto y se escriben en su permisos.json. */
    suspend fun permit(p: CodeProject, hosts: Set<String> = emptySet(), keys: Set<String> = emptySet(), refuse: Set<String> = emptySet(), remove: Set<String> = emptySet()) {
        val h = hosts.map { Permits.host(it) ?: throw CodeException("«$it» no es un sitio de internet. Escríbelo así: api.ejemplo.com") }.toSet(); val k = keys.map { Permits.key(it) ?: throw CodeException("«$it» no sirve como nombre. Escríbelo así: CLIMA_CLAVE") }.toSet()
        val b = projects.plan(p.id) { it.copy(hosts = it.hosts + h - remove, keys = it.keys + k - remove, refused = it.refused + refuse - h - k) }; if (h.isNotEmpty() || k.isNotEmpty()) log.add(EventLog.CODE, "Permisos de ${p.name}: ${(h + k).joinToString()}"); writePermits(p, b)
    }
    private suspend fun writePermits(p: CodeProject, b: Blueprint) { val spec = botSpec(p)
        if (spec != null) { val u = botUpdate(p, spec.copy(hosts = b.hosts, keys = b.keys)); val now = withContext(Dispatchers.IO) { projects.of(p.id).workspace.textOrNull(Permits.FILE) }; val want = Permits.text(Bots.hosts(spec.copy(hosts = b.hosts)), b.keys)
            // Este archivo manda siempre lo que tú aprobaste, aunque alguien lo haya cambiado a mano o venga en un ZIP.
            val l = u.changes.filter { it.path != Permits.FILE } + (if (now == want) emptyList() else listOf(FileChange(Permits.FILE, now, want))); if (l.isNotEmpty()) projects.apply(p, l, "Permisos del bot") }
        else withContext(Dispatchers.IO) { val w = projects.of(p.id).workspace; if (!WebStudio.hasServer(w.files().map { it.path })) emptyList() else listOf(Permits.FILE to Permits.text(b.hosts, b.keys), ".env.example" to WebStudio.env(b.keys)).mapNotNull { (f, t) -> val now = if (w.exists(f)) w.text(f) else null; if (now == t) null else FileChange(f, now, t) } }.let { if (it.isNotEmpty()) projects.apply(p, it, "Permisos del servidor") } }
    /** Añade el servidor propio, sin tocar lo que ya exista. */
    suspend fun addServer(p: CodeProject) { val b = projects.plan(p.id); val l = withContext(Dispatchers.IO) { val w = projects.of(p.id).workspace; WebStudio.server(p.name, b.hosts, b.keys) { if (w.exists(it)) w.text(it) else null }.map { (f, t) -> FileChange(f, if (w.exists(f)) w.text(f) else null, t) } }; if (l.isNotEmpty()) projects.apply(p, l, "Servidor propio") }
    suspend fun installServer(p: CodeProject): String { termux.ready()?.let { throw CodeException(it) }; writePermits(p, projects.plan(p.id)); termux.send(p.id, projects.of(p.id).workspace, projects.exclusions(p)); return termux.install(p.id, botFolder(p), "webs").also { log.add(EventLog.CODE, "Servidor copiado a Termux: ${p.name}") } }

    private val _building = MutableStateFlow(0L); /** Proyecto cuyas partes se están construyendo; 0, ninguno. */ val buildingNow: StateFlow<Long> = _building.asStateFlow()
    /** Construye estas partes, una tras otra. Se detiene en la primera que no quede bien, y cada una respeta tu límite por tarea. */
    fun construct(p: CodeProject, ids: List<Int>) { check(); if (_building.value != 0L) throw CodeException("Ya se está construyendo un proyecto"); val first = projects.plan(p.id); ids.mapNotNull { i -> first.parts.firstOrNull { it.id == i } }.flatMap(first::missing).distinctBy { it.name }.let { if (it.isNotEmpty()) throw CodeException("Falta tu respuesta sobre: ${it.joinToString { n -> n.name }}") }
        _building.value = p.id
        scope.launch { try { for (id in ids) { val part = projects.plan(p.id).parts.firstOrNull { it.id == id } ?: continue; if (!constructOne(p, part)) break } } finally { _building.value = 0 } } }
    private suspend fun constructOne(p: CodeProject, part: Part): Boolean {
        suspend fun end(status: PartStatus, note: String, task: Long = part.task, cost: Double = 0.0, hosts: List<Need> = emptyList(), keys: List<Need> = emptyList()) { projects.plan(p.id) { b -> b.parts.firstOrNull { it.id == part.id }?.let { x -> b.set(x.copy(status = status, note = note.clip(400), task = task, costUsd = x.costUsd + cost, hosts = (x.hosts + hosts).distinctBy { it.name }, keys = (x.keys + keys).distinctBy { it.name })) } ?: b } }
        var task = part.task
        return try {
            projects.plan(p.id) { it.set(part.copy(status = PartStatus.RUNNING, note = "")) }; val kind = building(p); if (kind == Building.WEB && part.server) addServer(p); if (kind == Building.BOT) writePermits(p, projects.plan(p.id))
            task = start(dao.project(p.id) ?: throw CodeException("El proyecto ya no existe"), Blueprints.goal(projects.plan(p.id), part, kind), CodeMode.AGENT); live.first { it.taskId == task && !it.running }
            val s = dao.task(task)?.let { TaskCodec.decode(it.json) } ?: throw CodeException("No se pudo leer el resultado"); val b = projects.plan(p.id); val (h, k) = Blueprints.asks(s.pending).let { (x, y) -> x.filter { it.name !in b.hosts && it.name !in b.refused } to y.filter { it.name !in b.keys && it.name !in b.refused } }
            val seen = s.steps.lastOrNull { it.action == CodeAgent.LOOK || it.action == CodeAgent.BOT_TESTS }
            when { s.status != TaskStatus.DONE -> { end(PartStatus.FAILED, s.problem.ifEmpty { s.status.label }, task, s.costUsd); false }
                h.isNotEmpty() || k.isNotEmpty() -> { end(PartStatus.FAILED, "Le falta un permiso: ${(h + k).joinToString { it.name }}. Pulsa Repetir para decidir", task, s.costUsd, h, k); false }
                s.changed.isEmpty() -> { end(PartStatus.FAILED, "Terminó sin cambiar ningún archivo. ${s.summary}", task, s.costUsd); false }
                seen?.ok == false -> { end(PartStatus.FAILED, "Quedó escrita, pero ${seen.evidence}", task, s.costUsd); false }
                else -> { end(PartStatus.DONE, s.summary.lineSequence().firstOrNull().orEmpty(), task, s.costUsd); true } }
        } catch (e: CancellationException) { withContext(NonCancellable) { end(PartStatus.FAILED, "La cancelaste", task) }; throw e } catch (e: Exception) { end(PartStatus.FAILED, e.message ?: "No se pudo construir", task); false }
    }

    // --- Bots ---

    suspend fun createBot(s: BotSpec): CodeProject = projects.create(s.name, BOT, withContext(Dispatchers.Default) { Bots.create(s) }).also { p -> if (s.custom.isNotBlank()) projects.plan(p.id) { it.copy(idea = s.custom.trim()) }; log.add(EventLog.CODE, "Bot creado: ${s.name}, ${s.channel.label}") }
    suspend fun botSpec(p: CodeProject): BotSpec? = withContext(Dispatchers.IO) { projects.of(p.id).workspace.textOrNull(Bots.MANIFEST)?.let(Bots::read) }
    /** Qué cambiaría al reconfigurarlo. No escribe. */
    suspend fun botUpdate(p: CodeProject, s: BotSpec): Bots.Update = withContext(Dispatchers.IO) { val w = projects.of(p.id).workspace; Bots.update(s) { if (w.exists(it)) w.text(it) else null } }
    /** Su carpeta en Termux. Lleva el número del proyecto: dos bots con el mismo nombre no comparten claves ni sesión. */
    fun botFolder(p: CodeProject) = "${Templates.slug(p.name)}-${p.id}"
    suspend fun installBot(p: CodeProject): String { termux.ready()?.let { throw CodeException(it) }; if (withContext(Dispatchers.IO) { projects.of(p.id).workspace.exists(Permits.FILE) }) writePermits(p, projects.plan(p.id)); termux.send(p.id, projects.of(p.id).workspace, projects.exclusions(p)); return termux.install(p.id, botFolder(p)).also { log.add(EventLog.CODE, "Bot copiado a Termux: ${p.name}") } }

    // --- Herramientas ---

    private suspend fun tool(p: CodeProject, c: Call): Outcome = withContext(Dispatchers.IO) {
        val o = projects.of(p.id); val w = o.workspace; val i = o.index; val skip = projects.exclusions(p)
        fun lines(path: String) = if (Exclusions.secret(path)) throw CodeException("«$path» guarda claves: no se lee") else w.text(path).split('\n')
        when (c.tool) {
            Tool.list_files -> Outcome(true, w.list(c.path).joinToString("\n") { it.name + if (it.folder) "/" else " (${it.size} bytes)" }.ifEmpty { "Carpeta vacía" }.clip(6_000))
            Tool.read_file -> { val l = lines(c.path); if (l.sumOf { it.length + 1 } > 24_000) Outcome(true, "El archivo tiene ${l.size} líneas. Contenido:\n" + i.symbols(c.path).take(80).joinToString("\n") { "${it.line}-${it.end} ${it.kind.label} ${it.name}" } + "\nPide el trozo con read_file_range.", "${l.size} líneas, resumido") else Outcome(true, l.joinToString("\n"), "${l.size} líneas") }
            Tool.read_file_range -> { val l = lines(c.path); val a = c.number.getValue("from").coerceIn(1, maxOf(1, l.size)); val b = c.number.getValue("to").coerceIn(a, minOf(l.size, a + 400)); Outcome(true, "Líneas $a-$b de ${l.size}:\n" + l.subList(a - 1, b).joinToString("\n"), "líneas $a-$b") }
            Tool.search_files -> { val q = c.text.getValue("name").lowercase(); Outcome(true, i.files().map { it.path }.filter { q in it.lowercase() }.take(40).joinToString("\n").ifEmpty { "Ningún archivo se llama así" }) }
            Tool.search_text -> search(p, c.text.getValue("text"), c.path).let { r -> Outcome(true, r.joinToString("\n") { "${it.path}:${it.line}: ${it.text.trim().clip(160)}" }.ifEmpty { "No aparece" }, "${r.size} resultados") }
            Tool.find_symbol -> { val n = c.text.getValue("name"); Outcome(true, i.find(n, true).ifEmpty { i.find(n, false, 20) }.joinToString("\n") { (f, s) -> "$f:${s.line}-${s.end} ${s.signature}" }.ifEmpty { "No hay nada con ese nombre" }) }
            Tool.find_references -> references(p, c.text.getValue("name")).let { r -> Outcome(true, r.joinToString("\n") { "${it.path}:${it.line}: ${it.text.trim().clip(160)}" }.ifEmpty { "Nadie lo usa" }, "${r.size} usos") }
            Tool.inspect_project -> Outcome(true, projects.facts(p) + "\n" + ProjectMap.text(i, 900))
            Tool.get_dependencies -> Outcome(true, i.files().filter { Paths.name(it.path).lowercase() in Dependencies.FILES }.flatMap { Dependencies.of(it.path, w.text(it.path)) }.joinToString("\n") { "${it.name} ${it.version} (${it.from})" }.ifEmpty { "No declara dependencias" }.clip(5_000))
            Tool.get_diff -> Outcome(true, projects.changes(p).filter { !Exclusions.secret(it.path) }.joinToString("\n") { Diff.unified(it.path, it.before, it.after) }.ifEmpty { "Sin cambios" }.clip(8_000))
            Tool.validate_syntax -> { val e = Checker.check(c.path, w.text(c.path)); val bad = e.filter { it.error }; Outcome(bad.isEmpty(), if (e.isEmpty()) "Sin errores a simple vista (${Lang.of(c.path).check.label.lowercase()}). No equivale a compilar" else e.joinToString("\n"), if (bad.isEmpty()) "sin errores de escritura" else "${bad.size} errores") }
            Tool.git_status -> { val s = projects.status(p); Outcome(true, "Rama: ${p.branch.ifEmpty { "proyecto local, sin repositorio" }}\n" + (s.added.map { "nuevo $it" } + s.modified.map { "modificado $it" } + s.deleted.map { "borrado $it" }).joinToString("\n").ifEmpty { "Sin cambios" }.clip(5_000)) }
            Tool.git_log -> { repo(p); Outcome(true, github.commits(p.repo, p.branch, 12).joinToString("\n") { "${it.sha.take(7)} ${it.date.take(10)} ${it.message.lineSequence().first().clip(100)}" }) }
            Tool.get_workflow_status -> { repo(p); Outcome(true, github.runs(p.repo, p.branch, 6).joinToString("\n") { "${it.name}: ${it.label} (${it.sha.take(7)}, ${it.seconds} s)" }.ifEmpty { "No hay compilaciones en esta rama" }) }
            Tool.read_build_logs -> { val r = dao.runsNow(p.id).firstOrNull { it.kind != COMMAND } ?: return@withContext Outcome(false, "Todavía no se ha compilado ni probado"); Outcome(true, "${r.title}: ${if (r.ok == null) "en marcha" else if (r.ok) "bien" else "falló"}\n${r.detail}".clip(6_000)) }
            Tool.fetch_documentation -> Outcome(true, docs(c.text.getValue("query")))
            Tool.run_command -> { val r = CodeCommands.review(c.text.getValue("command")); if (r is Review.Rejected) Outcome(false, r.reason) else command(p, r as Review.Accepted).let { Outcome(it.ok == true, it.detail, "código de salida ${it.passed ?: "desconocido"}") } }
            Tool.run_tests -> tests(p).let { r -> Outcome(r.ok == true, r.detail, listOfNotNull(r.passed?.let { "$it pasan" }, r.failed?.let { "$it fallan" }).joinToString(", ").ifEmpty { if (r.ok == true) "terminó bien" else "falló" }) }
            Tool.run_build -> { val r = build(p); Outcome(r.ok == true, r.detail, "GitHub Actions: ${if (r.ok == true) "bien" else "falló"} en ${r.seconds} s · ${r.url}") }
            Tool.create_branch -> { repo(p); val b = Publishing.branch(c.text.getValue("name")); github.createBranch(p.repo, b, p.baseCommit); projects.update(p.copy(branch = b)); Outcome(true, "Rama $b creada", "rama $b en ${p.repo}") }
            Tool.create_commit -> { val b = if (p.branch == p.baseBranch) Publishing.suggest(_live.value.goal, prefix(p)) else p.branch; val sha = publish(p, b, c.text.getValue("message"), projects.status(p).all.toSet()); Outcome(true, "Publicado en la rama $b, commit ${sha.take(7)}", "commit ${sha.take(7)} en $b") }
            Tool.create_pull_request -> { val (n, url) = pull(p, c.text.getValue("title"), c.text["body"].orEmpty()); Outcome(true, "Pull request #$n: $url", "#$n $url") }
            else -> Outcome(false, "Esa acción no se ejecuta por aquí")
        }
    }

    data class Hit(val path: String, val line: Int, val text: String)
    /** Busca un texto literal en todos los archivos, sin cargar el proyecto entero en memoria. */
    suspend fun search(p: CodeProject, text: String, folder: String = "", max: Int = 80, whole: Boolean = false): List<Hit> = withContext(Dispatchers.IO) {
        val o = projects.of(p.id); val out = ArrayList<Hit>(); if (text.isBlank()) return@withContext out; val word = if (whole) Regex("(?<![\\w$])${Regex.escape(text)}(?![\\w$])") else null
        // Una palabra completa se descarta antes con el índice; un trozo de texto, no.
        val likely = if (whole && text.length > 2 && text.all { it.isLetterOrDigit() || it == '_' }) o.index.containing(text.lowercase(), 5_000).toSet().ifEmpty { null } else null
        for (f in o.index.files()) { if (folder.isNotEmpty() && f.path != folder && !f.path.startsWith("$folder/") || likely != null && f.path !in likely) continue; kotlinx.coroutines.yield()
            val x = o.workspace.file(f.path); if (!x.isFile) continue
            x.useLines { l -> l.forEachIndexed { n, s -> if (out.size < max && (if (word != null) word.containsMatchIn(s) else s.contains(text, ignoreCase = true))) out += Hit(f.path, n + 1, CodeRedactor.redact(s.take(400))) } }; if (out.size >= max) break }
        out
    }
    suspend fun references(p: CodeProject, name: String): List<Hit> { val defined = projects.of(p.id).index.find(name, true).map { it.first to it.second.line }.toSet(); return search(p, name, whole = true).filter { (it.path to it.line) !in defined } }

    // --- Ejecutar y probar ---

    /** Copia el proyecto a Termux y ejecuta. [CodeRun.passed] lleva aquí el código de salida. */
    suspend fun command(p: CodeProject, c: Review.Accepted, kind: String = COMMAND): CodeRun {
        termux.ready()?.let { throw CodeException(it) }; val t = System.currentTimeMillis(); val o = projects.of(p.id); val left = termux.send(p.id, o.workspace, projects.exclusions(p)).second
        val title = (listOf(c.program) + c.args).joinToString(" ")
        val r = try { termux.run(p.id, c) } catch (e: CancellationException) { withContext(NonCancellable) { termux.cancel(p.id) }; throw e }
        val read = BuildLog.read(r.output, o.index.files().map { it.path }); val ok = r.exitCode == 0
        val text = (if (r.exitCode == null) r.output else "Código de salida: ${r.exitCode}\n${r.output.takeLast(12_000)}") + (if (!ok && read.explanation.isNotEmpty()) "\n\nQué significa: ${read.explanation}" else "") + if (left.isEmpty()) "" else "\n\nNo se copiaron a Termux por llevar claves: ${left.take(5).joinToString()}"
        return record(CodeRun(projectId = p.id, at = t, kind = kind, title = title, ok = ok, detail = CodeRedactor.redact(text), seconds = ((System.currentTimeMillis() - t) / 1000).toInt(), passed = if (kind == TESTS) read.passed else r.exitCode, failed = if (kind == TESTS) read.failed else null))
    }
    private suspend fun record(r: CodeRun) = r.copy(id = dao.insert(r)).also { log.add(EventLog.CODE, "${r.title.clip(120)}: ${if (r.ok == true) "bien" else "falló"}") }

    /** Termux puede estar instalado sin Node: entonces las pruebas de JavaScript corren en el teléfono. */
    private suspend fun node(): String? = runCatching { termux.tools()["node"] }.getOrNull()

    /** Con qué se probaría este proyecto y dónde, para enseñarlo antes. */
    suspend fun testPlan(p: CodeProject): String = withContext(Dispatchers.IO) { val o = projects.of(p.id); val files = o.index.files().map { it.path }; val c = CodeCommands.tests(files, o.workspace.textOrNull("package.json")); val js = files.filter { Regex("\\.test\\.m?js$").containsMatchIn(it) }
        when { js.isNotEmpty() && (c == null || termux.ready() != null || node() == null) -> "En el teléfono, sin internet: ${js.size} archivos de pruebas"; c == null -> "Este proyecto no trae pruebas que se puedan lanzar desde el teléfono"; termux.ready() != null -> "Con «$c» en Termux. ${termux.ready()}"; else -> "Con «$c» en Termux" } }

    suspend fun tests(p: CodeProject): CodeRun {
        val o = projects.of(p.id); val files = withContext(Dispatchers.IO) { o.index.files().map { it.path } }; val c = CodeCommands.tests(files, withContext(Dispatchers.IO) { o.workspace.textOrNull("package.json") }); val js = files.filter { Regex("\\.test\\.m?js$").containsMatchIn(it) }
        suspend fun here(): CodeRun { val t = System.currentTimeMillis(); val all = js.take(30).map { it to sandbox.run(it, o.workspace, test = true) }
            return record(CodeRun(projectId = p.id, at = t, kind = TESTS, title = "Pruebas de JavaScript en el teléfono", ok = all.all { it.second.ok }, detail = all.joinToString("\n") { (f, r) -> "$f\n${r.output}" }.clip(10_000), seconds = ((System.currentTimeMillis() - t) / 1000).toInt(), passed = all.sumOf { it.second.passed ?: 0 }, failed = all.sumOf { it.second.failed ?: 0 })) }
        if (js.isNotEmpty() && (c == null || termux.ready() != null || node() == null)) return here()
        val r = CodeCommands.review(c ?: throw CodeException("Este proyecto no trae pruebas que se puedan lanzar desde el teléfono. Pide al agente que las escriba o compila en GitHub")) as? Review.Accepted ?: throw CodeException("«$c» no está permitido"); return command(p, r, TESTS)
    }

    // --- GitHub ---

    private fun repo(p: CodeProject) { if (p.repo.isEmpty()) throw CodeException("Este proyecto no está unido a un repositorio de GitHub") }
    private fun prefix(p: CodeProject) = if (p.self) "nexus-mejora" else "nexus"

    suspend fun import(name: String, branch: String? = null, self: Boolean = false): Pair<CodeProject, ZipReport> {
        val info = github.repo(name); val b = branch ?: info.branch; val head = github.head(info.name, b); if (info.sizeKb > settings.value.maxZipMb * 1024L * 3) throw CodeException("El repositorio pesa ${info.sizeKb / 1024} MB: más de lo que tienes permitido en Configuración")
        return projects.importRepo(github, info, b, head, mine = info.push, self = self, only = if (self) "nexus-os/" else "")
    }

    /** Lo que se publicaría y por qué no se podría. No publica. */
    suspend fun preview(p: CodeProject, branch: String, message: String, paths: Set<String>): Pair<Publication, List<String>> { repo(p)
        val changes = projects.changes(p, paths); val pub = Publication(p.repo, Publishing.branch(branch), p.baseBranch, Publishing.message(message), changes, branch != p.branch); return pub to Publishing.blocked(pub, github.repo(p.repo).branch, false) + if (p.self) Publishing.self(pub) else emptyList() }

    /** Se llama después de tu visto bueno. Crea la rama si hace falta y sube un commit; nunca fuerza ni toca la rama principal. */
    suspend fun publish(p: CodeProject, branch: String, message: String, paths: Set<String>): String {
        if (!github.connected) throw CodeException("Conecta GitHub en la pestaña GitHub para poder publicar")
        val (pub, no) = preview(p, branch, message, paths); if (no.isNotEmpty()) throw CodeException(no.joinToString(". "))
        val w = projects.of(p.id).workspace; val files = withContext(Dispatchers.IO) { pub.changes.map { it.path to if (w.exists(it.path)) w.bytes(it.path) else null } }
        val there = github.branches(p.repo).toMap(); if (pub.branch !in there) github.createBranch(p.repo, pub.branch, p.baseCommit) else if (there[pub.branch] != p.baseCommit) throw CodeException("La rama «${pub.branch}» de GitHub tiene cambios que no están aquí. Sincroniza antes de publicar")
        val sha = github.commit(p.repo, pub.branch, p.baseCommit, pub.message, files); projects.published(p, sha, pub.branch, files.map { it.first }); log.add(EventLog.CODE, "Publicado ${sha.take(7)} en ${p.repo}, rama ${pub.branch}: ${files.size} archivos"); return sha
    }
    suspend fun pull(p: CodeProject, title: String, body: String): Pair<Int, String> { repo(p); if (p.branch == p.baseBranch) throw CodeException("Primero publica los cambios en una rama de trabajo"); return github.createPull(p.repo, title, body.ifEmpty { "Preparado con NEXUS CODE." }, p.branch, p.baseBranch).also { log.add(EventLog.CODE, "Pull request #${it.first} en ${p.repo}") } }
    /** Sube un proyecto local a un repositorio nuevo y privado. */
    suspend fun createRepo(p: CodeProject, name: String, private: Boolean): CodeProject { val r = github.createRepo(name, private, p.name); var head = ""; for (n in 1..8) { head = runCatching { github.head(r.name, r.branch) }.getOrDefault(""); if (head.isNotEmpty()) break; delay(1_500) }; if (head.isEmpty()) throw CodeException("GitHub creó el repositorio, pero todavía no responde. Prueba en un minuto"); return p.copy(repo = r.name, branch = r.branch, baseBranch = r.branch, baseCommit = head).also { projects.detach(it) } }
    suspend fun sync(p: CodeProject, mineWins: Map<String, Boolean> = emptyMap()): Triple<CodeProject, Int, List<String>> { repo(p); val head = github.head(p.repo, p.branch); return if (head == p.baseCommit) Triple(p, 0, emptyList()) else projects.pull(p, github.tree(p.repo, head), head, mineWins) { github.blob(p.repo, it) } }

    // --- Compilar en la nube ---

    private val builds = java.util.concurrent.ConcurrentHashMap<Long, Job>()

    /** Lanza el flujo de compilación de la rama publicada y espera su resultado. */
    suspend fun build(p: CodeProject, progress: (String) -> Unit = {}): CodeRun {
        repo(p); if (!projects.status(p).clean) throw CodeException("Hay cambios sin publicar. GitHub compila lo publicado: publícalos primero")
        val known = github.runs(p.repo, p.branch, 5); var run = known.firstOrNull { it.sha == p.baseCommit }
        if (run == null || run.finished) {
            val flows = github.workflows(p.repo).filter { it.active }; if (flows.isEmpty() && run == null) throw CodeException("El repositorio no tiene un flujo de compilación. Añade uno en Compilaciones → Preparar y publícalo")
            val flow = flows.firstOrNull { f -> run?.name == f.name } ?: flows.firstOrNull { f -> Cloud.entries.any { it.path == f.path } } ?: flows.firstOrNull(); val since = known.maxOfOrNull { it.id } ?: 0
            try { github.dispatch(p.repo, flow!!.id, p.branch); progress("Compilación pedida: ${flow.name}"); for (n in 1..15) { delay(3_000); run = github.runs(p.repo, p.branch, 5).firstOrNull { it.id > since }; if (run != null) break } }
            catch (e: GitHubException) { if (run == null) throw CodeException("GitHub no deja lanzar ese flujo a mano (${e.message}). Se lanza solo al publicar un cambio") }
        }
        return follow(p, run ?: throw CodeException("GitHub todavía no muestra la compilación. Mira en unos minutos"), progress)
    }

    /** Sigue una compilación hasta que termina. Si falla, trae solo la parte útil del registro. */
    suspend fun follow(p: CodeProject, first: RunInfo, progress: (String) -> Unit = {}): CodeRun {
        var r = first; var row = CodeRun(projectId = p.id, at = System.currentTimeMillis(), kind = BUILD, title = "${r.name} · ${r.branch}", ok = null, detail = r.label, remoteId = r.id, url = r.url); row = dao.runsNow(p.id).firstOrNull { it.remoteId == r.id } ?: row.copy(id = dao.insert(row)); val end = System.currentTimeMillis() + 45 * 60_000; var wait = 5_000L
        while (!r.finished) { if (System.currentTimeMillis() > end) { dao.update(row.copy(detail = "Sigue en marcha después de 45 minutos")); throw CodeException("La compilación tarda demasiado. Mírala más tarde en Compilaciones") }
            val steps = runCatching { github.jobs(p.repo, r.id) }.getOrDefault(emptyList()); val text = r.label + steps.joinToString("") { j -> " · ${j.name}: ${j.done} de ${j.steps.size} pasos" }; progress(text); row = row.copy(detail = text, seconds = ((System.currentTimeMillis() - row.at) / 1000).toInt()); dao.update(row); delay(wait); wait = minOf(20_000, wait + 2_000); r = github.run(p.repo, r.id) }
        return finish(p, r, row)
    }
    private suspend fun finish(p: CodeProject, r: RunInfo, row: CodeRun): CodeRun {
        val files = projects.of(p.id).index.files().map { it.path }; val jobs = github.jobs(p.repo, r.id); val bad = jobs.filter { it.conclusion == "failure" }; val b = StringBuilder(r.label); var passed: Int? = null; var failed: Int? = null
        for (j in (if (bad.isEmpty()) jobs.take(1) else bad.take(2))) { val x = runCatching { BuildLog.read(github.log(p.repo, j.id), files) }.getOrNull() ?: continue; passed = x.passed ?: passed; failed = x.failed ?: failed
            if (bad.isNotEmpty()) { b.append("\n\nFalló «${j.name}» en: ${j.steps.firstOrNull { it.second == "failure" }?.first.orEmpty()}"); if (x.explanation.isNotEmpty()) b.append("\nQué significa: ${x.explanation}"); if (x.errors.isNotEmpty()) b.append("\n" + x.errors.take(6).joinToString("\n")); b.append("\n\n" + x.excerpt) } }
        if (bad.isEmpty()) github.artifacts(p.repo, r.id).filter { !it.expired }.let { a -> if (a.isNotEmpty()) b.append("\nArchivos: ${a.joinToString { "${it.name} (${it.size / 1024} KB)" }}") }
        return row.copy(ok = r.ok, detail = CodeRedactor.redact(b.toString()).clip(9_000), seconds = r.seconds.toInt(), passed = passed, failed = failed, url = r.url).also { dao.update(it); log.add(EventLog.CODE, "Compilación ${r.label.lowercase()}: ${r.name}") }
    }
    /** En segundo plano, desde la pantalla. */
    fun buildInBackground(p: CodeProject, note: (String) -> Unit) { if (builds[p.id]?.isActive == true) return; builds[p.id] = scope.launch { try { val r = build(p, note); note(if (r.ok == true) "Compiló bien" else "La compilación falló") } catch (e: CancellationException) { note("Dejé de seguirla. En GitHub continúa"); throw e } catch (e: Exception) { note(e.message ?: "No se pudo compilar") } } }

    /** La petición para corregir el último fallo, con los archivos que señala el registro. Null si no hay ninguno. */
    suspend fun fixRequest(p: CodeProject): Pair<String, List<String>>? { val r = dao.runsNow(p.id).firstOrNull { it.kind != COMMAND } ?: return null; if (r.ok != false) return null; val read = BuildLog.read(r.detail, projects.of(p.id).index.files().map { it.path }); val files = (read.errors.map { it.file } + projects.of(p.id).index.files().map { it.path }.filter { it in r.detail }).filter { it.isNotEmpty() }.distinct().take(4)
        return "Corrige el error de «${r.title}». Registro:\n${r.detail.clip(2_500)}" to files }

    suspend fun lastTask() = dao.lastTask()

    companion object { const val COMMAND = "ORDEN"; const val TESTS = "PRUEBAS"; const val BUILD = "COMPILACION"; const val BOT = "BOTJS"
        fun kindLabel(p: CodeProject) = if (p.kind == BOT) "Bot" else ProjectKind.entries.firstOrNull { it.name == p.kind }?.label ?: "Importado" }
}
