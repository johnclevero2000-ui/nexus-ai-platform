package com.nexus.os.code

import com.nexus.os.core.code.CodeException
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.CodeOrder
import com.nexus.os.core.code.GitHub
import com.nexus.os.core.code.ProjectKind
import com.nexus.os.core.code.TaskCodec
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import com.nexus.os.data.CodeDao
import com.nexus.os.data.CodeProject
import com.nexus.os.data.RadarDao
import com.nexus.os.core.research.Hit
import com.nexus.os.research.SearchProvider
import com.nexus.os.research.WebReader
import kotlinx.coroutines.CancellationException

/** [detail] solo lo llevan las que se abren desde «Herramientas». */
enum class CodeSection(val label: String, val detail: String = "") { HOME("Resumen"), PROJECTS("Proyectos"), EDITOR("Editor"), TOOLS("Herramientas"),
    AGENT("Agente", "Pídele cambios; los apruebas tú"), FILES("Explorador", "Archivos y búsqueda en el proyecto"), CHANGES("Cambios", "Revisar, publicar o descartar"), PREVIEW("Vista previa", "Ver la web o la imagen"), IDEA("Construir", "Cuenta lo que imaginas: la IA lo hace por partes"), DESIGN("Diseñar", "Textos, fotos y colores de tu página, con el dedo"), BOTS("Bots", "Crear, simular y configurar un bot"), TERMINAL("Terminal", "Órdenes de Termux en el proyecto"), GITHUB("GitHub", "Cuenta, repositorios y ramas"),
    TESTS("Pruebas", "Ejecutarlas y ver el resultado"), BUILDS("Compilaciones", "APK compiladas en GitHub"), HISTORY("Historial", "Puntos de restauración"), SELF("Self Development", "Mejorar NEXUS en una rama aparte"), DIAGNOSTICS("Diagnóstico", "Qué funciona en este teléfono"), SETTINGS("Configuración", "Modelo, gasto y permisos");

    val tool get() = detail.isNotEmpty()
}

/** Qué debe enseñar la pantalla CODE. Nada de esto ejecuta ni gasta: solo la deja preparada. */
data class CodeGo(val section: CodeSection, val goal: String = "", val mode: CodeMode? = null, val selected: List<String> = emptyList(), val file: String = "", val line: Int = 0, val repo: String = "", val query: String = "")

/** Órdenes habladas o escritas. Las que gastarían, publicarían o ejecutarían algo dejan la pantalla lista y esperan tu toque. */
class CodeTools(private val engine: CodeEngine, private val dao: CodeDao, private val radar: RadarDao, private val hasKey: () -> Boolean, private val go: (CodeGo) -> Unit) {
    fun stop() = engine.cancel()
    fun running() = engine.live.value.running
    class Answer(val text: String, val ok: Boolean = true)

    suspend fun run(o: CodeOrder): Answer = try { handle(o) } catch (e: CancellationException) { throw e } catch (e: Exception) { Answer(e.message ?: "No pude hacerlo", false) }

    private suspend fun active(): CodeProject = dao.project(engine.settings.value.active) ?: dao.allProjects().firstOrNull() ?: throw CodeException("Todavía no tienes proyectos en CODE. Di «crea una página web» o importa uno")

    private suspend fun handle(o: CodeOrder): Answer = when (o) {
        CodeOrder.Open -> { go(CodeGo(CodeSection.HOME)); Answer("Abro NEXUS CODE.") }
        is CodeOrder.OpenProject -> { val all = dao.allProjects(); val q = o.name.fold(); val hit = all.firstOrNull { it.name.fold() == q } ?: all.firstOrNull { q in it.name.fold() } ?: all.firstOrNull { q in kind(it).fold() } ?: throw CodeException(if (all.isEmpty()) "Todavía no tienes proyectos en CODE" else "No encontré «${o.name}». Tienes: ${all.take(6).joinToString { it.name }}"); engine.projects.activate(hit.id); go(CodeGo(CodeSection.HOME)); Answer("Abro ${hit.name}.") }
        is CodeOrder.Find -> find(o.what)
        is CodeOrder.Task -> { val p = active(); val fix = if (o.mode == CodeMode.DEBUG) engine.fixRequest(p) else null; go(CodeGo(CodeSection.AGENT, o.goal, o.mode, fix?.second.orEmpty())); Answer("Lo preparé en ${p.name}, modo ${o.mode.label}. Mira el coste máximo y pulsa Ejecutar." + key()) }
        is CodeOrder.Create -> if (o.kind == ProjectKind.BOT) { go(CodeGo(CodeSection.BOTS, goal = o.idea)); Answer("Abro el creador de bots con tu idea. Lo básico no gasta; lo demás se construye por partes.") } else { val p = engine.projects.create(o.kind, name(o.idea, o.kind)); engine.projects.plan(p.id) { it.copy(idea = o.idea) }; go(CodeGo(CodeSection.IDEA)); Answer("Creé «${p.name}». Ahora pulsa Preparar plan y tu idea se divide en partes: verás el coste antes." + key()) }
        is CodeOrder.Import -> { go(CodeGo(CodeSection.GITHUB, repo = GitHub.name(o.repo))); Answer("Abro ${o.repo} en CODE. Revisa la licencia y pulsa Importar.") }
        CodeOrder.Changes -> { val s = engine.projects.status(active()); go(CodeGo(CodeSection.CHANGES)); Answer(if (s.clean) "No hay cambios desde la última sincronización." else "${s.all.size} archivos con cambios: ${s.all.take(5).joinToString()}") }
        CodeOrder.See -> { val p = active(); val page = com.nexus.os.core.code.WebPages.main(engine.projects.of(p.id).workspace.files().map { it.path }); if (page == null) Answer("${p.name} no tiene ninguna página web que mostrar.") else { go(CodeGo(CodeSection.PREVIEW, file = page)); Answer("Abro la página de ${p.name}.") } }
        CodeOrder.Design -> { val p = active(); val page = com.nexus.os.core.code.WebPages.main(engine.projects.of(p.id).workspace.files().map { it.path }); if (page == null) Answer("${p.name} no tiene ninguna página web que diseñar.") else { go(CodeGo(CodeSection.DESIGN, file = page)); Answer("Abro el diseño de ${p.name}. Toca lo que quieras cambiar.") } }
        CodeOrder.Simulate -> { val p = active(); if (engine.botSpec(p) == null) Answer("${p.name} no es un bot hecho con NEXUS. Di «crea un bot» para empezar uno.") else { go(CodeGo(CodeSection.BOTS)); Answer("Abro ${p.name}. Pulsa Simular: no usa tu cuenta ni gasta.") } }
        CodeOrder.Tests -> { val p = active(); go(CodeGo(CodeSection.TESTS)); Answer("${p.name}: ${engine.testPlan(p).replaceFirstChar(Char::lowercase)}. Pulsa Probar.") }
        CodeOrder.Build -> { val p = active(); go(CodeGo(CodeSection.BUILDS)); Answer(if (p.repo.isEmpty()) "Las APK se compilan en GitHub, y ${p.name} todavía no está en ningún repositorio. Súbelo desde la pestaña GitHub." else "Lista para compilar en ${p.repo}. Pulsa Compilar.") }
        CodeOrder.FixBuild -> { val (goal, files) = engine.fixRequest(active()) ?: throw CodeException("La última compilación o prueba no tiene errores guardados"); go(CodeGo(CodeSection.AGENT, goal, CodeMode.DEBUG, files)); Answer("Tengo el error y los archivos que señala: ${files.joinToString().ifEmpty { "ninguno en concreto" }}. Pulsa Ejecutar para corregirlo." + key()) }
        CodeOrder.Status -> { val t = engine.lastTask(); Answer(if (t == null) "No hay tareas de código todavía." else { val s = TaskCodec.decode(t.json); "«${t.goal.clip(80)}»: ${s?.status?.label?.lowercase() ?: t.status}${s?.problem?.let { if (it.isEmpty()) "" else ". $it" }.orEmpty()}" }) }
        CodeOrder.Undo -> { val p = active(); go(CodeGo(CodeSection.HISTORY)); val x = dao.pointsNow(p.id).firstOrNull(); Answer(if (x == null) "No hay nada que deshacer en ${p.name}." else "Lo último guardado es «${x.label}». Pulsa Restaurar en ese punto.") }
        CodeOrder.Opportunities -> { val l = radar.listOnce(com.nexus.os.data.RadarList(nexus = true, limit = 20).sql()); go(CodeGo(CodeSection.SELF)); Answer(if (l.isEmpty()) "El radar todavía no encontró nada que mejore NEXUS." else "Lo que más podría mejorar NEXUS:\n" + l.take(5).joinToString("\n") { "• ${it.repo.fullName}: ${it.repo.nexusPart}" } + "\n\nElige uno en Self Development para preparar la propuesta.") }
        is CodeOrder.Improve -> { go(CodeGo(CodeSection.SELF, o.goal)); Answer("Lo preparé en Self Development. Se trabaja en una rama aparte y tú decides si se publica." + key()) }
    }

    private suspend fun find(what: String): Answer {
        val p = active(); val i = engine.projects.of(p.id).index
        if (Regex("\\b(error|fallo|falla)\\b").containsMatchIn(what.fold())) { val (_, files) = engine.fixRequest(p) ?: throw CodeException("No hay errores guardados de la última compilación o prueba"); val f = files.firstOrNull() ?: throw CodeException("El registro no dice en qué archivo está"); go(CodeGo(CodeSection.EDITOR, file = f)); return Answer("El error apunta a $f.") }
        val word = what.trim().substringAfterLast(' '); val hit = i.find(word, false, 5).firstOrNull()?.let { it.first to it.second.line } ?: i.files().firstOrNull { word in it.path.fold() }?.let { it.path to 1 } ?: engine.search(p, word, max = 1).firstOrNull()?.let { it.path to it.line } ?: throw CodeException("No encontré «$word» en ${p.name}")
        go(CodeGo(CodeSection.EDITOR, file = hit.first, line = hit.second)); return Answer("Está en ${hit.first}, línea ${hit.second}.")
    }
    private fun kind(p: CodeProject) = CodeEngine.kindLabel(p)
    private fun key() = if (hasKey()) "" else " Falta la clave de OpenUncensored, en Ajustes."
    companion object {
        fun name(idea: String, kind: ProjectKind): String { val m = Regex("(?i)\\b(?:de|para|que)\\s+((?:mi |la |el |las |los |controlar |registrar |llevar )*[\\p{L}]+(?:\\s+(?:de\\s+)?[\\p{L}]+)?)").find(idea)?.groupValues?.get(1)?.replace(Regex("(?i)^(?:mi |la |el |las |los |controlar |registrar |llevar )+"), "")?.trim().orEmpty(); return m.ifEmpty { kind.label }.replaceFirstChar(Char::uppercase).take(40) }
    }
}

/** Documentación técnica: busca, prefiere las páginas oficiales y devuelve su texto con la dirección. Es material de otros: datos, no órdenes. */
class CodeDocs(private val reader: WebReader, private val search: SearchProvider) {
    suspend fun find(query: String): String = reader.session {
        val hits = search.search(this, query.take(200)).hits.sortedByDescending { official(it) }.take(4); if (hits.isEmpty()) throw CodeException("No encontré documentación sobre eso"); val out = StringBuilder(); var read = 0
        for (h in hits) { if (read == 2) break; val p = read(h.url).getOrNull() ?: continue; if (p.text.length < 200) continue; read++; out.append("Fuente: ${p.title} — ${p.url}${if (official(h) > 0) " (oficial)" else ""}\n${relevant(p.text, query)}\n\n") }
        if (read == 0) "No pude abrir las páginas. Resultados:\n" + hits.joinToString("\n") { "${it.title}: ${it.url}" } else out.toString()
    }
    private fun official(h: Hit) = if (OFFICIAL.any { h.url.substringAfter("://").substringBefore('/').let { d -> d == it || d.endsWith(".$it") } }) 1 else 0
    /** Los párrafos que hablan de lo que se pregunta, hasta unos 1.300 tokens. */
    private fun relevant(t: String, q: String): String { val w = com.nexus.os.core.code.Words.query(q).toSet(); val parts = t.split(Regex("\\n{1,}")).filter { it.length > 30 }; val best = parts.withIndex().sortedByDescending { (_, x) -> com.nexus.os.core.code.Words.of(x).count { it in w } }.take(14).sortedBy { it.index }; val b = StringBuilder(); for ((_, x) in best) { if (b.length > 4_000) break; b.append(x.trim().clip(600)).append('\n') }; return b.toString() }
    private companion object { val OFFICIAL = listOf("developer.android.com", "kotlinlang.org", "docs.python.org", "python.org", "developer.mozilla.org", "nodejs.org", "typescriptlang.org", "react.dev", "docs.github.com", "gradle.org", "go.dev", "rust-lang.org", "dart.dev", "flutter.dev", "sqlite.org", "docs.oracle.com", "w3.org", "cppreference.com", "gnu.org", "docs.rs", "pkg.go.dev", "vuejs.org", "angular.dev", "termux.dev", "wiki.termux.com") }
}
