package com.nexus.os.agents

import android.net.Uri
import com.nexus.os.ai.AiEngine
import com.nexus.os.assistant.AgentController
import com.nexus.os.code.CodeEngine
import com.nexus.os.code.CodeGo
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeTermux
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.agents.AgentCatalog
import com.nexus.os.core.agents.AgentException
import com.nexus.os.core.agents.AgentFilter
import com.nexus.os.core.agents.AgentModes
import com.nexus.os.core.agents.AgentOrder
import com.nexus.os.core.agents.AgentProposals
import com.nexus.os.core.agents.AgentResource
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.ContextEngine
import com.nexus.os.core.code.Exclusions
import com.nexus.os.core.terminal.CommandReviewer
import com.nexus.os.core.terminal.Review
import com.nexus.os.core.terminal.Risk
import com.nexus.os.core.util.clip
import com.nexus.os.data.AgentTask
import com.nexus.os.data.CodeDao
import com.nexus.os.data.NexusDao
import com.nexus.os.data.RadarDao
import com.nexus.os.data.RadarRepository
import com.nexus.os.files.DocumentReader
import com.nexus.os.files.FileItem
import com.nexus.os.terminal.Termux
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pe.nexus.agents.Agents
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/** Una acción concreta ya revisada. Sirve una sola vez, durante dos minutos y para la respuesta de la que salió. */
class AgentTicket internal constructor(val resource: AgentResource, val taskId: Long, val title: String, val effect: String, internal val command: Review.Accepted? = null, internal val text: String = "") {
    private val used = AtomicBoolean(false); private val born = System.currentTimeMillis()
    internal fun take() { if (System.currentTimeMillis() - born > 120_000) throw AgentException("La confirmación caducó. Vuelve a revisarla"); if (!used.compareAndSet(false, true)) throw AgentException("Esa confirmación ya se usó") }
}
class AgentCommand(val line: String, val ticket: AgentTicket?, val why: String)

/** Los únicos caminos entre los especialistas y el resto de NEXUS. Leer lo pide el usuario; actuar pasa por un [AgentTicket]. */
class AgentTools(
    private val scope: CoroutineScope, private val engine: AgentEngine, private val code: CodeEngine, private val codeDao: CodeDao, private val radar: RadarDao, private val usage: NexusDao, private val documents: DocumentReader, private val termux: Termux, private val codeTermux: CodeTermux,
    private val phone: AgentController, private val simulate: (String) -> String, private val sources: suspend (String) -> String, private val openCode: (CodeGo) -> Unit, private val open: () -> Unit,
) {
    // --- Material para la consulta ---

    private fun piece(r: AgentResource, title: String, text: String, max: Int = 3_600): AgentPiece { val d = AgentFilter.data(text, max); if (d.text.isBlank()) throw AgentException("No encontré texto que enviar"); return AgentPiece(r, title.clip(80), d.text, d.suspicious, d.cut) }
    private suspend fun need(r: AgentResource) { if (r !in engine.grants(engine.project())) throw AgentException("«${r.label}» no está permitido en este proyecto. Actívalo en Permisos") }
    fun add(p: AgentPiece) = engine.form.update { f -> f.copy(pieces = (f.pieces.filterNot { it.resource == p.resource && it.title == p.title } + p).takeLast(6)) }

    /** El proyecto abierto en CODE y sus archivos que se pueden leer. */
    suspend fun codeFiles(): Pair<String, List<String>> = withContext(Dispatchers.IO) { val p = codeDao.project(code.settings.value.active) ?: throw AgentException("Abre antes un proyecto en CODE"); p.name to code.projects.of(p.id).index.files().map { it.path }.filter { !Exclusions.secret(it) }.sorted() }
    suspend fun code(question: String, files: List<String>) { need(AgentResource.CODE); if (files.isEmpty()) throw AgentException("Marca al menos un archivo"); val p = codeDao.project(code.settings.value.active) ?: throw AgentException("Abre antes un proyecto en CODE")
        val pack = withContext(Dispatchers.IO) { val o = code.projects.of(p.id); ContextEngine(o.index) { f -> if (f !in files || Exclusions.secret(f)) null else runCatching { o.workspace.textOrNull(f) }.getOrNull() }.build(question.ifBlank { files.joinToString(" ") }, 1_100, files) }
        val text = pack.fragments.filter { it.path in files }.joinToString("\n") { "${it.path}, líneas ${it.from}-${it.to}\n${it.text}" }; add(piece(AgentResource.CODE, "Código de ${p.name}: ${files.joinToString { it.substringAfterLast('/') }}", text)) }

    suspend fun document(uri: Uri, name: String) { need(AgentResource.DOCUMENT); val t = documents.text(FileItem(uri, name, false, 0, 0)); add(piece(AgentResource.DOCUMENT, "Documento $name", t)) }

    suspend fun projects(ids: List<Long>) { need(AgentResource.RADAR); val l = ids.take(5).mapNotNull { radar.repo(it) }; if (l.isEmpty()) throw AgentException("Marca al menos un proyecto"); add(piece(AgentResource.RADAR, if (l.size == 1) "Radar: ${l[0].fullName}" else "Radar: ${l.size} proyectos", l.joinToString("\n\n", transform = ::facts))) }
    /** Cuatro fechas distintas que se suelen confundir, y el crecimiento solo si se midió. */
    fun facts(r: RadarRepository): String { fun day(t: Long?) = t?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString() }
        return listOfNotNull(r.fullName, r.url, "Descripción: ${r.spanish.ifEmpty { r.description }.clip(260).ifEmpty { "no tiene" }}", "Lenguaje: ${r.language.ifEmpty { "sin dato" }} · Licencia: ${r.license.ifEmpty { "no declara" }}", "Creado: ${day(r.createdAt) ?: "sin dato"}", "Visto por NEXUS por primera vez: ${day(r.firstSeen)}",
            "APK: " + when { r.apkAt != null -> "publicada el ${day(r.apkAt)}"; r.hasApk == false -> "no publica"; r.hasApk == true -> "publica, sin fecha"; else -> "sin comprobar" }, "Estrellas ahora: ${r.stars ?: "sin dato"}", if (r.gained != null) "Crecimiento medido por NEXUS: ${r.gained} estrellas entre mediciones" else "Crecimiento: sin mediciones suficientes. No se puede afirmar una subida").joinToString("\n") }

    suspend fun web(query: String) { need(AgentResource.WEB); val q = AgentFilter.clean(query.trim()).take(200); if (q.length < 3) throw AgentException("Escribe qué buscar"); add(piece(AgentResource.WEB, "Fuentes sobre «${q.clip(40)}», leídas el ${java.time.LocalDate.now()}", sources(q))) }
    suspend fun usage() { need(AgentResource.USAGE); val m = AiEngine.startOfMonth(); val l = usage.usageNow(m); add(piece(AgentResource.USAGE, "Consumo de NEXUS este mes", l.joinToString("\n") { "${it.role} · ${it.model}: ${it.requests} consultas, ${it.promptTokens} tokens leídos, ${it.completionTokens} escritos, ${AiEngine.usd(it.costUsd)}" }.ifEmpty { "Sin consultas este mes" })) }
    suspend fun tools() { need(AgentResource.TERMUX); codeTermux.ready()?.let { throw AgentException(it) }; add(piece(AgentResource.TERMUX, "Herramientas de Termux", codeTermux.tools().entries.joinToString("\n") { "${it.key}: ${it.value ?: "no instalado"}" })) }

    // --- Acciones a partir de una respuesta ---

    private suspend fun allowed(t: AgentTask, r: AgentResource): Boolean { val p = engine.dao.project(t.projectId) ?: return false; return t.team.split(',').any { it.isNotEmpty() && AgentResource.allowed(it, r, engine.grants(p)) } }

    /** Órdenes que propone la respuesta, cada una revisada por la misma lista que usa el terminal de NEXUS. */
    suspend fun commands(t: AgentTask): List<AgentCommand> { val terminal = allowed(t, AgentResource.TERMUX); val any = allowed(t, AgentResource.COMMAND)
        return AgentProposals.commands(t.answer).map { line -> when (val r = CommandReviewer.review(line)) {
            is Review.Rejected -> AgentCommand(line, null, "No se puede ejecutar: ${r.reason}")
            is Review.Accepted -> if (!terminal) AgentCommand(line, null, "Ninguno de estos especialistas usa Termux") else if (r.risk != Risk.LOW && !any) AgentCommand(line, null, "${r.explanation}. En este proyecto solo se permiten órdenes de lectura")
                else AgentCommand(line, AgentTicket(AgentResource.COMMAND, t.id, line, "${r.explanation}. Riesgo ${r.risk.label.lowercase()}. Se ejecuta en Termux, en tu carpeta de inicio", command = r), r.explanation) } } }

    /** La tarea es la que escribiste tú, no la que redactó el modelo. */
    suspend fun phone(t: AgentTask): AgentTicket? = if (!allowed(t, AgentResource.PHONE)) null else AgentTicket(AgentResource.PHONE, t.id, t.question, simulate(t.question).ifBlank { "El agente visual mirará la pantalla y pedirá permiso en cada paso delicado" } + "\nSe detiene en bancos, Yape, contraseñas, códigos y permisos. Puedes pararlo bajando el volumen", text = t.question)
    suspend fun patch(t: AgentTask): AgentTicket? = if (!allowed(t, AgentResource.PATCH) || codeDao.project(code.settings.value.active) == null) null else AgentTicket(AgentResource.PATCH, t.id, "Llevar a NEXUS CODE", "Abre el agente de CODE con tu petición y esta propuesta. No cambia ningún archivo: allí ves el coste y apruebas cada cambio",
        text = "${t.question.clip(1_500)}\n\nBorrador de un especialista, sin comprobar. Úsalo solo si es correcto:\n${AgentFilter.data(t.answer, 2_200).text}")

    /** Ejecuta lo confirmado y anota lo que pasó de verdad. */
    suspend fun run(x: AgentTicket): String {
        val t = engine.dao.task(x.taskId) ?: throw AgentException("Esa consulta ya no existe"); x.take()
        // El permiso se vuelve a mirar ahora: pudo cambiar mientras estaba abierta la confirmación.
        if (!allowed(t, if (x.command?.risk == Risk.LOW) AgentResource.TERMUX else x.resource)) throw AgentException("El permiso ya no está activo en este proyecto")
        return when (x.resource) {
            AgentResource.COMMAND -> { codeTermux.ready()?.let { throw AgentException(it) }; val r = termux.run(x.command!!, CommandReviewer.HOME); val out = AgentFilter.clean(r.output.take(6_000)); engine.dao.action(t.id, "Ejecutado en Termux: ${x.title} → ${if (r.exitCode == 0) "terminó bien" else "código ${r.exitCode ?: "desconocido"}"}"); "Código de salida: ${r.exitCode ?: "desconocido"}\n$out" }
            AgentResource.PHONE -> { phone.start(x.text) { r -> engine.dao.action(t.id, "Agente visual: ${status(r)}. ${AgentFilter.clean(AgentController.text(r)).clip(300)}") }?.let { throw AgentException(it) }; engine.dao.action(t.id, "Entregado al agente visual"); "Empieza el agente visual. Verás cada paso en su panel" }
            AgentResource.PATCH -> { openCode(CodeGo(CodeSection.AGENT, x.text, CodeMode.AGENT)); engine.dao.action(t.id, "Llevado a NEXUS CODE, sin cambiar archivos"); "Abro CODE" }
            else -> throw AgentException("Ese recurso no ejecuta nada")
        }
    }
    private fun status(r: AgentResult) = AgentController.status(r)

    // --- Voz y texto ---

    class Answer(val text: String, val ok: Boolean = true)
    fun running() = engine.live.value.running
    fun stop() = engine.stop()
    val enabled get() = engine.settings.value.enabled

    suspend fun run(o: AgentOrder): Answer = try { when (o) {
        AgentOrder.Open -> { open(); Answer("Abro NEXUS AGENTS: 42 especialistas, uno de ellos director.") }
        is AgentOrder.Who -> { val l = Agents.rank(o.question).take(3).map { AgentCatalog.find(it)!! }; Answer(if (l[0].id == "director") "No reconozco un tema concreto. Empezaría por ${l[0].name}, que ordena el trabajo." else "Te sirve ${l[0].name}: ${l[0].output.replaceFirstChar(Char::lowercase)}." + if (l.size > 1) " También: ${l.drop(1).joinToString { it.name }}." else "") }
        is AgentOrder.Ask -> { engine.settings.update { it.copy(mode = o.mode) }; engine.form.value = AgentForm(o.question, o.agent); open(); val team = Agents.plan(AgentFilter.clean(o.question), o.agent, o.mode).joinToString(", luego ") { AgentCatalog.name(it) }
            Answer((if (o.unknown.isEmpty()) "" else "No tengo un especialista de «${o.unknown}». ") + "Lo preparé en modo ${AgentModes.label(o.mode)} con $team. Mira qué se envía y su coste, y pulsa Continuar.") }
    } } catch (e: CancellationException) { throw e } catch (e: Exception) { Answer(e.message ?: "No pude hacerlo", false) }
}
