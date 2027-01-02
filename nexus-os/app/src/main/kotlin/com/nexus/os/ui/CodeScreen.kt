package com.nexus.os.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Difference
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab as MaterialTab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.code.CodeEngine
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.Exclusions
import com.nexus.os.core.code.Lang
import com.nexus.os.core.code.Node
import com.nexus.os.core.code.Paths
import com.nexus.os.core.code.ProjectKind
import com.nexus.os.core.code.ProjectMap
import com.nexus.os.core.code.Sync
import com.nexus.os.core.code.TaskStatus
import com.nexus.os.core.radar.Ago
import com.nexus.os.core.util.clip
import com.nexus.os.data.CodeProject
import com.nexus.os.data.UsageTotal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lo que comparten las secciones de CODE. */
@Stable
class CodeUi(val graph: AppGraph, val scope: CoroutineScope) {
    private var now by mutableStateOf(CodeSection.HOME); private val trail = ArrayDeque<CodeSection>()
    /** Al cambiar se recuerda de dónde se venía. Volver al Resumen empieza de nuevo. */
    var section: CodeSection
        get() = now
        set(v) { if (v == now) return; if (v == CodeSection.HOME) trail.clear() else { trail.remove(v); trail.addLast(now); while (trail.size > 12) trail.removeFirst() }; now = v }
    fun back() { now = trail.removeLastOrNull() ?: CodeSection.HOME }
    var goal by mutableStateOf(""); var mode by mutableStateOf(CodeMode.AGENT); val selected = mutableStateListOf<String>()
    /** Archivos abiertos en el editor y cuál se ve. */
    val tabs = mutableStateListOf<String>(); var file by mutableStateOf(""); var line by mutableStateOf(0)
    var folder by mutableStateOf(""); var query by mutableStateOf(""); var repo by mutableStateOf(""); var preview by mutableStateOf("")
    /** Una idea de bot dicha en el chat, la conversación del simulador y cuánto se adelantó su reloj. */
    var idea by mutableStateOf(""); val talk = mutableStateListOf<com.nexus.os.code.JsSandbox.BotSay>(); var ahead = 0L
    /** Proyecto al que pertenece lo que está abierto. */
    var owner = -1L
    var busy by mutableStateOf(""); var message by mutableStateOf<String?>(null); var bad by mutableStateOf(false)
    val engine get() = graph.code; val projects get() = graph.projects

    /** Una cosa a la vez, con su aviso y sin perder el motivo si falla. */
    fun work(what: String, f: suspend () -> Unit) { if (busy.isNotEmpty()) return; busy = what; message = null; bad = false
        scope.launch { try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message ?: "No se pudo completar"; bad = true } finally { busy = "" } } }
    fun say(t: String) { message = t; bad = false }
    fun open(path: String, at: Int = 0) { if (path !in tabs) tabs += path; file = path; line = at; section = CodeSection.EDITOR }
    fun reset() { tabs.clear(); file = ""; folder = ""; selected.clear(); preview = ""; query = ""; talk.clear(); ahead = 0 }
}

internal fun traza(t: String) { if (com.nexus.os.BuildConfig.DEBUG) android.util.Log.i("NEXUS-TEST", "TRAZA proyectos: $t") }

@Composable
fun CodeScreen(ui: CodeUi) {
    val graph = ui.graph
    androidx.compose.runtime.DisposableEffect(ui) { traza("Code entra"); onDispose { traza("Code sale") } }
    val s by graph.codeSettings.flow.collectAsStateWithLifecycle(); val all by remember { graph.codeDao.projects() }.collectAsStateWithLifecycle(null)
    val p = all?.firstOrNull { it.id == s.active }
    LaunchedEffect(s.active) { if (ui.owner != s.active) { ui.reset(); ui.owner = s.active } }
    val go by graph.codeGo.collectAsStateWithLifecycle()
    LaunchedEffect(go, all != null) { val g = go ?: return@LaunchedEffect; if (all == null) return@LaunchedEffect; graph.codeGo.value = null; ui.scope.launch { kotlinx.coroutines.delay(60) // Fuera de este efecto: al vaciar la orden se reinicia y se perdería.
        if (g.section == CodeSection.BOTS) ui.idea = g.goal else if (g.goal.isNotEmpty()) ui.goal = g.goal; g.mode?.let { ui.mode = it }; if (g.selected.isNotEmpty()) { ui.selected.clear(); ui.selected += g.selected }; if (g.repo.isNotEmpty()) ui.repo = g.repo; if (g.query.isNotEmpty()) ui.query = g.query; if (g.section in setOf(CodeSection.PREVIEW, CodeSection.DESIGN) && g.file.isNotEmpty()) { ui.preview = g.file; ui.section = g.section } else if (g.file.isNotEmpty()) ui.open(g.file, g.line) else ui.section = g.section } }
    BackHandler(enabled = ui.section != CodeSection.HOME) { ui.back() }
    val holder = rememberSaveableStateHolder(); val pending by graph.code.pending.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        val tool = ui.section.tool
        ScreenHeader(if (tool) ui.section.label else "Code", if (tool) ui::back else null)
        if (!tool) { val sections = CodeSection.entries.filter { !it.tool }; Tabs(sections.map { it.label }, sections.indexOf(ui.section)) { ui.section = sections[it]; ui.message = null } }
        if (ui.busy.isNotEmpty()) { LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp)); Text(ui.busy, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = Accent, style = MaterialTheme.typography.bodySmall) }
        ui.message?.let { m -> Notice(m, ui.bad, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), close = { ui.message = null }) }
        if (pending != null && ui.section != CodeSection.AGENT) Row(Modifier.fillMaxWidth().clickable { ui.section = CodeSection.AGENT }.padding(horizontal = 16.dp, vertical = 8.dp)) { Text("El agente espera tu autorización. Toca para revisarla", color = Warn) }
        Box(Modifier.weight(1f)) {
            holder.SaveableStateProvider("${s.active}-${ui.section}") {
                when (ui.section) {
                    CodeSection.HOME -> CodeHome(ui, p, s, all != null)
                    CodeSection.TOOLS -> ToolsPane(ui)
                    CodeSection.PROJECTS -> ProjectsPane(ui, all.orEmpty(), s)
                    CodeSection.GITHUB -> GitHubPane(ui, p, s)
                    CodeSection.BOTS -> BotsPane(ui, p, s)
                    CodeSection.SELF -> SelfPane(ui, all.orEmpty(), p)
                    CodeSection.DIAGNOSTICS -> CodeDiagnostics(ui, p, s)
                    CodeSection.SETTINGS -> CodeSettingsPane(ui, p, s)
                    else -> if (p == null) NoProject(ui) else when (ui.section) {
                        CodeSection.FILES -> ExplorerPane(ui, p)
                        CodeSection.EDITOR -> EditorPane(ui, p, s)
                        CodeSection.AGENT -> AgentPane(ui, p, s)
                        CodeSection.CHANGES -> ChangesPane(ui, p)
                        CodeSection.PREVIEW -> PreviewPane(ui, p, s)
                        CodeSection.DESIGN -> DesignPane(ui, p, s)
                        CodeSection.IDEA -> PlanPane(ui, p, s)
                        CodeSection.TERMINAL -> CodeTerminalPane(ui, p)
                        CodeSection.TESTS -> TestsPane(ui, p)
                        CodeSection.BUILDS -> BuildsPane(ui, p)
                        else -> HistoryPane(ui, p)
                    }
                }
            }
        }
    }
}

@Composable
private fun NoProject(ui: CodeUi) = Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { NexusCard { Text("Primero abre o crea un proyecto"); Button(onClick = { ui.section = CodeSection.PROJECTS }) { Text("Ir a Proyectos") } } }

@Composable
internal fun statusColor(s: TaskStatus) = when (s) { TaskStatus.DONE -> Good; TaskStatus.ERROR -> Alert; TaskStatus.WAITING -> Warn; TaskStatus.CANCELLED -> Mist; else -> Rose }

@Composable
internal fun rememberStatus(ui: CodeUi, p: CodeProject): Sync.Status? { val v by ui.projects.version.collectAsStateWithLifecycle(); return produceState<Sync.Status?>(null, p.id, p.baseCommit, v) { value = runCatching { ui.projects.status(p) }.getOrNull() }.value }

@Composable
private fun Row2(a: String, b: String, color: Color = Color.Unspecified) = if (tight()) Column(Modifier.fillMaxWidth()) { Hint(a); Text(b, color = color, style = MaterialTheme.typography.bodyMedium) } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text(a, Modifier.weight(0.42f), color = Mist, style = MaterialTheme.typography.bodyMedium); Text(b, Modifier.weight(0.58f), color = color, style = MaterialTheme.typography.bodyMedium) }

@Composable
private fun ToolsPane(ui: CodeUi) = LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding) {
    item { Group { CodeSection.entries.filter { it.tool }.forEachIndexed { i, x -> if (i > 0) Divider(); NavRow(icon(x), x.label, x.detail) { ui.section = x; ui.message = null } } } }
}
private fun icon(s: CodeSection) = when (s) {
    CodeSection.AGENT -> Icons.Rounded.SmartToy; CodeSection.FILES -> Icons.Rounded.Folder; CodeSection.CHANGES -> Icons.Rounded.Difference; CodeSection.PREVIEW -> Icons.Rounded.Visibility; CodeSection.DESIGN -> Icons.Rounded.Palette; CodeSection.IDEA -> Icons.Rounded.AutoFixHigh; CodeSection.BOTS -> Icons.Rounded.Forum; CodeSection.TERMINAL -> Icons.Rounded.Terminal; CodeSection.GITHUB -> Icons.Rounded.Cloud
    CodeSection.TESTS -> Icons.Rounded.FactCheck; CodeSection.BUILDS -> Icons.Rounded.Build; CodeSection.HISTORY -> Icons.Rounded.History; CodeSection.SELF -> Icons.Rounded.Build; CodeSection.DIAGNOSTICS -> Icons.Rounded.HealthAndSafety; else -> Icons.Rounded.Settings
}

@Composable
private fun CodeHome(ui: CodeUi, p: CodeProject?, s: CodeSettings, ready: Boolean) {
    val graph = ui.graph; val live by graph.code.live.collectAsStateWithLifecycle(); val month by remember { graph.dao.usageOf(CodeSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(UsageTotal(0.0, 0, 0, 0))
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (p == null) { if (ready) item { HeroCard { Text("NEXUS CODE", style = MaterialTheme.typography.titleLarge); Hint("Crea, edita y prueba proyectos desde el teléfono. Editar, buscar, comparar y la vista previa funcionan sin internet y sin gastar."); Button(onClick = { ui.section = CodeSection.PROJECTS }) { Text("Crear o importar un proyecto") } } }; return@LazyColumn }
        item {
            val st = rememberStatus(ui, p); val v by ui.projects.version.collectAsStateWithLifecycle()
            val size by produceState<Pair<Int, Int>?>(null, p.id, v) { value = withContext(Dispatchers.IO) { runCatching { ProjectMap.boxes(ui.projects.of(p.id).index).let { b -> b.sumOf { it.files } to b.sumOf { it.lines } } }.getOrNull() } }
            HeroCard {
                Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(p.name, style = MaterialTheme.typography.titleLarge); Hint(if (p.repo.isEmpty()) "Proyecto local, sin repositorio" else p.repo) }; ProjectMenu(ui, p) }
                Row2("Rama", p.branch.ifEmpty { "sin repositorio" }); Row2("Código", size?.let { (f, l) -> "${many(f, "archivo", "archivos")}, $l líneas" } ?: "…")
                Row2("Cambios", if (st == null) "comprobando…" else if (st.clean) "ninguno" else many(st.all.size, "archivo modificado", "archivos modificados"), if (st?.clean == false) Warn else Color.Unspecified)
                Row2("Tarea activa", if (live.running) "${live.goal.clip(60)} (${live.status.label.lowercase()})" else "ninguna", if (live.running) statusColor(live.status) else Color.Unspecified)
                Controls(ui, p); rememberPage(ui, p.id)?.let { x -> if (tight()) { OutlinedButton(onClick = { ui.show(x) }, Modifier.fillMaxWidth()) { Text("Ver página") }; OutlinedButton(onClick = { ui.preview = x; ui.section = CodeSection.DESIGN }, Modifier.fillMaxWidth()) { Text("Diseñar") } } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick = { ui.show(x) }, Modifier.weight(1f)) { Text("Ver página", maxLines = 1) }; OutlinedButton(onClick = { ui.preview = x; ui.section = CodeSection.DESIGN }, Modifier.weight(1f)) { Text("Diseñar", maxLines = 1) } } }; if (p.kind == CodeEngine.BOT) OutlinedButton(onClick = { ui.section = CodeSection.BOTS }, Modifier.fillMaxWidth()) { Text("Simular y configurar") }
            }
        }
        item { NexusCard {
            val runs by remember(p.id) { graph.codeDao.runs(p.id) }.collectAsStateWithLifecycle(emptyList()); val model by produceState("…", s) { value = runCatching { ui.engine.model().id }.getOrElse { "" } }; val left = maxOf(0.0, s.monthlyUsd - month.costUsd)
            fun last(k: String) = runs.firstOrNull { it.kind == k }?.let { (if (it.ok == null) "en marcha" else if (it.ok) "bien" else "falló") + ", hace " + Ago.text(System.currentTimeMillis() - it.at) }
            Expander("Modelo", if (model.isEmpty()) "ninguno disponible" else com.nexus.os.core.ai.ModelNames.short(model)) { Hint(if (model.isEmpty()) "Falta el catálogo o tu clave. Se arregla en Ajustes." else "Identificador: $model"); TextButton(onClick = { ui.section = CodeSection.SETTINGS }) { Text("Cambiar en Configuración") } }
            Expander("Tokens este mes", "${month.promptTokens + month.completionTokens}") { Hint("${month.promptTokens} leídos, ${month.completionTokens} escritos, en ${month.requests} consultas") }
            Expander("Queda para Code", AiEngine.usd(left)) { Hint("Gastado ${AiEngine.exact(month.costUsd)} de ${AiEngine.usd(s.monthlyUsd)} este mes") }
            Expander("Última compilación", last(CodeEngine.BUILD) ?: "ninguna") { Hint(if (p.repo.isEmpty()) "Las APK se compilan en GitHub: este proyecto todavía no tiene repositorio." else "Las APK se compilan en GitHub."); TextButton(onClick = { ui.section = CodeSection.BUILDS }) { Text("Ver compilaciones") } }
            Expander("Última prueba", last(CodeEngine.TESTS) ?: "ninguna") { TextButton(onClick = { ui.section = CodeSection.TESTS }) { Text("Ver pruebas") } }
        } }
        item { SectionTitle("Ir a") }
        item { Group { listOf(CodeSection.IDEA, CodeSection.AGENT, CodeSection.FILES, CodeSection.PREVIEW, CodeSection.TERMINAL).forEachIndexed { i, x -> if (i > 0) Divider(); NavRow(icon(x), x.label, x.detail) { ui.section = x } } } }
        item { ProjectMapCard(ui, p) }
    }
}

/** Deshacer y restaurar no se usan a diario: van en un menú. */
@Composable
private fun ProjectMenu(ui: CodeUi, p: CodeProject) {
    val live by ui.engine.live.collectAsStateWithLifecycle(); val points by remember(p.id) { ui.graph.codeDao.points(p.id) }.collectAsStateWithLifecycle(emptyList()); var undo by remember { mutableStateOf(false) }
    MoreMenu("Más opciones del proyecto", listOf(MenuItem("Deshacer lo último", Icons.Rounded.Undo, enabled = points.isNotEmpty() && !live.running) { undo = true }, MenuItem("Restaurar un punto anterior", Icons.Rounded.History, enabled = points.isNotEmpty()) { ui.section = CodeSection.HISTORY }, MenuItem("Cambiar de proyecto", Icons.Rounded.Folder) { ui.section = CodeSection.PROJECTS }, MenuItem("Configuración", Icons.Rounded.Settings) { ui.section = CodeSection.SETTINGS }))
    if (undo) points.firstOrNull()?.let { x -> ConfirmDialog("Deshacer", "Vuelve a como estaba antes de «${x.label}» (${many(x.files.lines().size, "archivo", "archivos")}). También se puede deshacer.", "Deshacer", { undo = false }) { ui.work("Deshaciendo…") { val n = ui.projects.restore(p, x.id); ui.say("Restaurado: " + many(n, "archivo", "archivos")) } } }
}

/** Las acciones principales, enteras: lado a lado si caben y una sobre otra si no. */
@Composable
internal fun Controls(ui: CodeUi, p: CodeProject) {
    val live by ui.engine.live.collectAsStateWithLifecycle(); val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / androidx.compose.ui.platform.LocalDensity.current.fontScale < 345
    @Composable fun main(m: Modifier) { if (!live.running) Button(onClick = { ui.section = CodeSection.AGENT }, m) { Text("Ejecutar", maxLines = 1) } else StopButton(m, "Cancelar") { ui.engine.cancel() } }
    @Composable fun second(m: Modifier) = OutlinedButton(onClick = { ui.section = CodeSection.CHANGES }, m) { Text("Revisar cambios", maxLines = 1) }
    if (narrow) { main(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth()) } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { main(Modifier.weight(0.8f)); second(Modifier.weight(1.2f)) }
    if (live.running) { if (live.paused) OutlinedButton(onClick = { ui.engine.unpause() }) { Text("Continuar") } else OutlinedButton(onClick = { ui.engine.pause() }) { Text("Pausar") }
        Hint("${if (live.paused) "En pausa" else live.status.label} · ${live.steps} acciones · ${AiEngine.usd(live.costUsd)}", statusColor(live.status)) }
}

@Composable
private fun ProjectMapCard(ui: CodeUi, p: CodeProject) {
    val v by ui.projects.version.collectAsStateWithLifecycle(); val boxes by produceState<List<ProjectMap.Box>?>(null, p.id, v) { value = withContext(Dispatchers.IO) { runCatching { ProjectMap.boxes(ui.projects.of(p.id).index) }.getOrDefault(emptyList()) } }
    NexusCard { Text("Mapa del proyecto", fontWeight = FontWeight.Bold); val l = boxes; if (l == null) Hint("Calculando…") else if (l.isEmpty()) Hint("Todavía no hay código que dibujar.")
        l.orEmpty().forEach { b -> val max = l.orEmpty().maxOf { it.lines }.coerceAtLeast(1)
            Column(Modifier.fillMaxWidth().clickable { ui.folder = ""; ui.query = b.main.firstOrNull().orEmpty(); ui.section = CodeSection.FILES }.padding(vertical = 4.dp)) { Text(b.folder.ifEmpty { "(raíz)" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator({ b.lines.toFloat() / max }, Modifier.fillMaxWidth().height(5.dp), color = Rose, trackColor = PanelHigh)
                Text("${b.files} archivos · ${b.lines} líneas" + if (b.uses.isEmpty()) "" else " · usa ${b.uses.joinToString { it.substringAfterLast('/').ifEmpty { "(raíz)" } }}", color = Mist, style = MaterialTheme.typography.bodySmall) } } }
}

// --- Proyectos ---

@Composable
private fun ProjectsPane(ui: CodeUi, all: List<CodeProject>, s: CodeSettings) {
    var creating by remember { mutableStateOf(false) }; var deleting by remember { mutableStateOf<CodeProject?>(null) }; var renaming by remember { mutableStateOf<CodeProject?>(null) }; var exporting by remember { mutableStateOf<CodeProject?>(null) }; val context = androidx.compose.ui.platform.LocalContext.current
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) ui.work("Importando el ZIP…") { val name = context.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Proyecto importado"; val (p, r) = ui.projects.importZip(u, name); ui.say("«${p.name}»: ${r.files} archivos" + (if (r.skipped.isEmpty()) "" else ", ${r.skipped.size} omitidos") + ". Como viene de fuera, todo lo que se ejecute se preguntará"); ui.section = CodeSection.HOME } }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u: Uri? -> if (u != null) ui.work("Copiando la carpeta…") { val p = ui.projects.importFolder(u); ui.say("«${p.name}» copiado. La carpeta original no cambia"); ui.section = CodeSection.HOME } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u: Uri? -> val p = exporting; exporting = null; if (u != null && p != null) ui.work("Exportando…") { val r = ui.projects.exportZip(p, u); ui.say("${r.files} archivos exportados" + if (r.skipped.isEmpty()) "" else ". Fuera, por llevar claves: ${r.skipped.take(4).joinToString()}") } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard { Wrap { Button(onClick = { creating = true; traza("pulsado") }) { Text("Crear proyecto") }; OutlinedButton(onClick = { ui.section = CodeSection.GITHUB }) { Text("De GitHub") }; OutlinedButton(onClick = { zip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) { Text("De un ZIP") }; OutlinedButton(onClick = { tree.launch(null) }) { Text("De una carpeta") } }; Hint("Cada proyecto vive aislado en la memoria privada de NEXUS.") } }
        if (all.isEmpty()) item { Hint("Todavía no hay proyectos.") }
        items(all, key = { it.id }) { p -> var menu by remember { mutableStateOf(false) }
            NexusCard(Modifier.clickable { ui.scope.launch { ui.projects.activate(p.id); ui.section = CodeSection.HOME } }, highlight = p.id == s.active) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Rounded.Code, null, tint = if (p.id == s.active) Accent else Mist)
                Column(Modifier.weight(1f)) { Text(p.name, fontWeight = FontWeight.Bold); Hint((if (p.repo.isEmpty()) CodeEngine.kindLabel(p) else "${p.repo} · ${p.branch}") + " · hace ${Ago.text(System.currentTimeMillis() - p.openedAt)}") }
                Box { IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Más opciones", tint = Mist) }; DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text("Cambiar nombre") }, { menu = false; renaming = p }); DropdownMenuItem({ Text("Duplicar") }, { menu = false; ui.work("Duplicando…") { ui.projects.duplicate(p) } }); DropdownMenuItem({ Text("Exportar ZIP") }, { menu = false; exporting = p; save.launch(p.name.replace(Regex("[^\\p{L}\\d _-]"), "") + ".zip") }); DropdownMenuItem({ Text("Eliminar", color = Alert) }, { menu = false; deleting = p }) } } } } }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { traza("entra"); onDispose { traza("sale") } }
    if (creating) NewProject(ui) { traza("cerrado"); creating = false }
    renaming?.let { p -> AskText("Cambiar nombre", p.name, { renaming = null }) { n -> ui.work("Guardando…") { ui.projects.rename(p, n) } } }
    deleting?.let { p -> ConfirmDialog("Eliminar ${p.name}", "Se borran sus archivos, historial y memoria de este teléfono. No se puede deshacer." + if (p.repo.isEmpty()) " Este proyecto no está en GitHub." else " Lo que ya publicaste en GitHub sigue allí.", "Eliminar", { deleting = null }) { ui.work("Eliminando…") { ui.projects.delete(p) } } }
}

private val KINDS = listOf("Desde tu idea" to listOf(ProjectKind.IDEA), "Página web" to listOf(ProjectKind.CATALOG, ProjectKind.WEB, ProjectKind.PORTFOLIO, ProjectKind.BLANK), "Aplicación" to listOf(ProjectKind.ANDROID, ProjectKind.WEBAPP, ProjectKind.GAME), "Programa" to listOf(ProjectKind.PYTHON, ProjectKind.NODE, ProjectKind.API, ProjectKind.AUTOMATION, ProjectKind.BOT), "Vacío" to listOf(ProjectKind.CUSTOM))

@Composable
private fun NewProject(ui: CodeUi, close: () -> Unit) {
    var kind by rememberSaveable { mutableStateOf(ProjectKind.IDEA) }; var name by rememberSaveable { mutableStateOf("") }; var idea by rememberSaveable { mutableStateOf("") }; var palette by rememberSaveable { mutableStateOf(com.nexus.os.core.code.Palette.NIGHT) }; var phone by rememberSaveable { mutableStateOf("") }; val web = kind == ProjectKind.IDEA || kind in com.nexus.os.core.code.Templates.pages; val digits = phone.filter(Char::isDigit); val badPhone = digits.isNotEmpty() && digits.length !in 8..15
    AlertDialog(onDismissRequest = close, title = { Text("CREAR PROYECTO") }, text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Nombre") }, singleLine = true) }
            item { OutlinedTextField(idea, { idea = it.take(4_000) }, Modifier.fillMaxWidth(), label = { Text("¿Qué imaginas?") }, placeholder = { Text("Un juego, una herramienta, un sitio, un panel… con tus palabras") }, minLines = 3, maxLines = 8) }
            item { NavRow(Icons.Rounded.Forum, "Bot de Telegram o WhatsApp", "También lo que tú imagines") { close(); ui.section = CodeSection.BOTS } }
            KINDS.forEach { (title, all) -> item(key = title) { SectionTitle(title) }; items(all, key = { it.name }) { k -> Row(Modifier.fillMaxWidth().clickable { kind = k }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) { androidx.compose.material3.RadioButton(kind == k, onClick = null); Column(Modifier.padding(start = 10.dp)) { Text(k.label); Text(k.detail, color = Mist, style = MaterialTheme.typography.bodySmall) } } } }
            if (web) { item { SectionTitle("Colores"); Chips { com.nexus.os.core.code.Palette.entries.forEach { x -> FilterChip(palette == x, { palette = x }, { Text(x.label) }) } } }; if (kind != ProjectKind.IDEA) item { OutlinedTextField(phone, { phone = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("WhatsApp para pedidos (opcional)") }, placeholder = { Text("51987654321") }, singleLine = true, isError = badPhone, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone)) } }
            item { Text("Crear no gasta. " + if (kind == ProjectKind.IDEA) "Después, tu idea se divide en partes: ves qué hará cada una y cuánto puede costar antes de construirla." else "La plantilla ya funciona" + (if (web) " y cambias textos, fotos y precios con el dedo en Diseñar" else "") + ". Si escribes una idea, se construye por partes encima de ella, cuando tú digas.", color = Mist, style = MaterialTheme.typography.bodySmall) }
        }
    }, confirmButton = { Button(enabled = name.isNotBlank() && !(web && badPhone), onClick = { close(); ui.work("Creando…") { ui.projects.create(kind, name, com.nexus.os.core.code.Site(name, palette, whatsapp = digits, money = ui.graph.codeSettings.value.money)); kotlinx.coroutines.delay(80); if (idea.isNotBlank() || kind == ProjectKind.IDEA) { ui.projects.plan(ui.graph.codeSettings.value.active) { it.copy(idea = idea.trim()) }; ui.section = CodeSection.IDEA } else if (web) ui.section = CodeSection.DESIGN else ui.section = CodeSection.HOME } }) { Text("Crear") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}

@Composable
internal fun AskText(title: String, initial: String, close: () -> Unit, hint: String = "", done: (String) -> Unit) { var t by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), singleLine = true); if (hint.isNotEmpty()) Hint(hint) } }, confirmButton = { TextButton(enabled = t.isNotBlank(), onClick = { close(); done(t.trim()) }) { Text("Aceptar") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

// --- Explorador ---

private class Ask(val title: String, val initial: String, val hint: String = "", val done: suspend (String) -> Unit)

@Composable
private fun ExplorerPane(ui: CodeUi, p: CodeProject) {
    val v by ui.projects.version.collectAsStateWithLifecycle(); var ask by remember { mutableStateOf<Ask?>(null) }; var deleting by remember { mutableStateOf<Node?>(null) }; var inText by rememberSaveable { mutableStateOf(false) }; val st = rememberStatus(ui, p)
    val list by produceState<List<Node>?>(null, p.id, ui.folder, v) { value = withContext(Dispatchers.IO) { runCatching { ui.projects.of(p.id).workspace.list(ui.folder) }.getOrElse { ui.folder = ""; emptyList() } } }
    val hits by produceState<List<CodeEngine.Hit>?>(null, p.id, ui.query, inText, v) { value = null; val q = ui.query.trim(); if (q.length < 2) return@produceState; kotlinx.coroutines.delay(250)
        value = if (inText) ui.engine.search(p, q, max = 200) else withContext(Dispatchers.IO) { ui.projects.of(p.id).index.files().filter { q.lowercase() in it.path.lowercase() }.take(200).map { CodeEngine.Hit(it.path, 0, "") } } }
    BackHandler(enabled = ui.query.isNotEmpty() || ui.folder.isNotEmpty()) { if (ui.query.isNotEmpty()) ui.query = "" else ui.folder = Paths.folder(ui.folder) }
    val here = if (ui.folder.isEmpty()) "" else ui.folder + "/"; val locked by produceState(emptySet<String>(), p.id, v) { value = withContext(Dispatchers.IO) { ui.projects.locked(p.id) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { OutlinedTextField(ui.query, { ui.query = it }, Modifier.fillMaxWidth(), placeholder = { Text(if (inText) "Buscar texto en los archivos" else "Buscar un archivo") }, singleLine = true); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(!inText, { inText = false }, { Text("Nombre") }); FilterChip(inText, { inText = true }, { Text("Contenido") }) } }
        if (ui.query.trim().length >= 2) { val h = hits; if (h == null) item { Hint("Buscando…") } else { item { Hint("${h.size} resultados") }; items(h) { x -> Column(Modifier.fillMaxWidth().clickable { ui.open(x.path, x.line) }.padding(vertical = 6.dp)) { Text(x.path + if (x.line > 0) ":${x.line}" else "", color = Accent, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace); if (x.text.isNotEmpty()) Text(x.text.trim(), maxLines = 2, overflow = TextOverflow.Ellipsis, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }; return@LazyColumn }
        item { Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = { ui.folder = "" }) { Text(p.name.clip(24)) }; var at = ""; ui.folder.split('/').filter { it.isNotEmpty() }.forEach { x -> at = if (at.isEmpty()) x else "$at/$x"; val to = at; Text("/", color = Mist); TextButton(onClick = { ui.folder = to }) { Text(x) } } } }
        item { Wrap { OutlinedButton(onClick = { ask = Ask("Nuevo archivo", "", "Puedes escribir carpetas: src/util.py") { n -> ui.projects.newFile(p, here + n); ui.open(here + n) } }) { Text("Nuevo archivo") }; OutlinedButton(onClick = { ask = Ask("Nueva carpeta", "") { n -> ui.projects.newFolder(p, here + n) } }) { Text("Nueva carpeta") } } }
        if (list?.isEmpty() == true) item { Hint("Carpeta vacía.") }
        items(list.orEmpty(), key = { it.path }) { n -> var menu by remember { mutableStateOf(false) }; val secret = !n.folder && Exclusions.secret(n.path); val mark = st?.let { if (n.path in it.added) "nuevo" else if (n.path in it.modified) "modificado" else if (n.folder && it.all.any { x -> x.startsWith(n.path + "/") }) "•" else null }
            Row(Modifier.fillMaxWidth().clickable { if (n.folder) ui.folder = n.path else if (Paths.ext(n.path) in Exclusions.IMAGES) { ui.preview = n.path; ui.section = CodeSection.PREVIEW } else ui.open(n.path) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (n.folder) Icons.Rounded.Folder else Icons.Rounded.Description, null, Modifier.size(22.dp), tint = if (n.folder) Accent else if (secret) Alert else Mist)
                Column(Modifier.weight(1f)) { Text(n.name, maxLines = 1, overflow = TextOverflow.Ellipsis); if (!n.folder) Text((if (secret) "Claves: ni la IA ni GitHub lo ven" else Lang.of(n.path).label) + " · " + (if (n.size < 1024) "${n.size} B" else "${n.size / 1024} KB"), color = if (secret) Alert else Mist, style = MaterialTheme.typography.bodySmall) }
                if (com.nexus.os.core.code.ToolPolicy.locked(n.path, locked)) Icon(Icons.Rounded.Lock, if (n.path in locked) "Protegido de la IA" else "Contiene algo protegido de la IA", Modifier.size(18.dp), tint = Rose)
                mark?.let { Text(it, color = Warn, style = MaterialTheme.typography.labelSmall) }
                Box { IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Opciones de ${n.name}", tint = Mist) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Cambiar nombre o mover") }, { menu = false; ask = Ask("Cambiar nombre o mover", n.path, "Ruta completa dentro del proyecto") { to -> if (to != n.path) { ui.projects.move(p, n.path, Paths.clean(to)); ui.tabs.removeAll { it == n.path || it.startsWith(n.path + "/") } } } })
                        DropdownMenuItem({ Text("Copiar") }, { menu = false; ask = Ask("Copiar a", copyName(n), "Ruta completa dentro del proyecto") { to -> ui.projects.copy(p, n.path, Paths.clean(to)) } })
                        if (!n.folder && !secret) DropdownMenuItem({ Text(if (n.path in ui.selected) "Quitar de la petición" else "Elegir para el agente") }, { menu = false; if (n.path in ui.selected) ui.selected -= n.path else { ui.selected += n.path; ui.say("${n.name} elegido para el agente") } })
                        if (!secret) { val on = n.path in locked; DropdownMenuItem({ Text(if (on) "Quitar protección" else "Proteger de la IA") }, { menu = false; ui.work("Guardando…") { ui.projects.lock(p.id, n.path, !on); ui.say(if (on) "${n.name}: la IA vuelve a poder cambiarlo" else "${n.name}: a partir de ahora solo lo cambias tú. La IA aún puede leerlo") } }) }
                        DropdownMenuItem({ Text("Eliminar", color = Alert) }, { menu = false; deleting = n }) } } } }
    }
    ask?.let { a -> AskText(a.title, a.initial, { ask = null }, a.hint) { t -> ui.work("Un momento…") { a.done(t) } } }
    deleting?.let { n -> ConfirmDialog("Eliminar ${n.name}", (if (n.folder) "Se elimina la carpeta con todo lo que contiene." else "Se elimina el archivo.") + " Puedes recuperarlo en Historial → Restaurar.", "Eliminar", { deleting = null }) { ui.work("Eliminando…") { ui.projects.remove(p, n.path); ui.tabs.removeAll { it == n.path || it.startsWith(n.path + "/") }; if (ui.file !in ui.tabs) ui.file = ui.tabs.firstOrNull().orEmpty() } } }
}
private fun copyName(n: Node): String { val e = n.name.substringAfterLast('.', ""); val f = Paths.folder(n.path); return (if (f.isEmpty()) "" else "$f/") + if (n.folder || e.isEmpty()) n.name + "-copia" else n.name.removeSuffix(".$e") + "-copia.$e" }
