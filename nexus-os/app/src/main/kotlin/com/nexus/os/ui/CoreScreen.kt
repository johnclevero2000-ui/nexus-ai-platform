package com.nexus.os.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Pending
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.hermes.AiProvider
import com.nexus.os.core.hermes.Autonomy
import com.nexus.os.core.hermes.CoreAgents
import com.nexus.os.core.hermes.CoreChoices
import com.nexus.os.core.hermes.HermesJob
import com.nexus.os.core.hermes.HermesSession
import com.nexus.os.core.hermes.HermesSetup
import com.nexus.os.core.hermes.Permit
import com.nexus.os.core.hermes.SkillFile
import com.nexus.os.core.hermes.ToolGroup
import com.nexus.os.hermes.BoxFile
import com.nexus.os.hermes.CoreSettings
import com.nexus.os.hermes.Phase
import com.nexus.os.hermes.Question
import com.nexus.os.hermes.Turn
import com.nexus.os.terminal.Termux
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class CoreTab(val label: String) { TASK("Tarea"), AGENTS("Agentes"), SHELL("Terminal"), FILES("Archivos"), MEMORY("Memoria"), SKILLS("Habilidades"), TOOLS("Herramientas"), JOBS("Horario"), SETTINGS("Ajustes") }

/** Una operación a la vez, con su aviso. */
internal class CoreUi(val graph: AppGraph, val scope: CoroutineScope) { var busy by mutableStateOf(""); var message by mutableStateOf<String?>(null); var bad by mutableStateOf(false)
    private var next = 0
    /** Si está con otra cosa, espera su turno. De varios toques seguidos solo cuenta el último. */
    fun work(what: String, f: suspend () -> Unit) { val me = ++next; scope.launch { while (busy.isNotEmpty()) { kotlinx.coroutines.delay(60); if (me != next) return@launch }; busy = what; message = null; bad = false; try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message ?: "No se pudo"; bad = true } finally { busy = "" } } }
    fun say(t: String) { message = t; bad = false } }

@Composable
fun CoreScreen(graph: AppGraph, onBack: () -> Unit, onCode: () -> Unit) {
    val live by graph.core.live.collectAsStateWithLifecycle(); val c by graph.coreSettings.flow.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope(); val ui = remember { CoreUi(graph, scope) }; var tab by rememberSaveable { mutableStateOf(CoreTab.TASK) }
    LaunchedEffect(Unit) { if (!live.phase.moving && !live.busy) graph.core.look() }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Agent Core", onBack) { if (!live.busy) Text(live.headline(), Modifier.padding(end = 4.dp), color = if (live.phase == Phase.ON) Good else if (live.phase == Phase.BROKEN) Alert else Mist, style = MaterialTheme.typography.bodySmall); if (live.busy) StopButton(label = "PARAR") { graph.core.halt() } }
        if (live.phase in setOf(Phase.OFF, Phase.STARTING, Phase.ON, Phase.STOPPING) || live.version == HermesSetup.COMMIT) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) { CoreTab.entries.forEach { t -> TabItem(t == tab, { tab = t; ui.message = null }) { Text(t.label, style = MaterialTheme.typography.labelLarge, fontWeight = if (t == tab) FontWeight.Bold else FontWeight.Normal, color = if (t == tab) Ink else Mist, maxLines = 1, softWrap = false) } } }
        if (ui.busy.isNotEmpty() || live.phase.moving) { LinearProgressIndicator(Modifier.fillMaxWidth().heightIn(max = 3.dp)); Hint("  " + ui.busy.ifEmpty { live.detail.ifEmpty { live.phase.label } }) }
        ui.message?.let { Notice(it, ui.bad, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), close = { ui.message = null }) }
        Box(Modifier.weight(1f)) {
            if (live.version != HermesSetup.COMMIT || live.phase in setOf(Phase.NO_TERMUX, Phase.NO_PERMIT, Phase.ABSENT, Phase.INSTALLING)) Setup(graph, live.phase, live.detail) else when (tab) {
                CoreTab.TASK -> TaskPane(graph, c) { tab = CoreTab.AGENTS }; CoreTab.AGENTS -> AgentsPane(ui) { tab = CoreTab.TASK }; CoreTab.SHELL -> ShellPane(ui) { tab = CoreTab.TASK }; CoreTab.TOOLS -> OwnToolsPane(ui) { tab = CoreTab.TASK }; CoreTab.FILES -> FilesPane(ui, onCode); CoreTab.MEMORY -> MemoryPane(ui, c); CoreTab.SKILLS -> SkillsPane(ui, c); CoreTab.JOBS -> JobsPane(ui); CoreTab.SETTINGS -> SettingsPane(ui, c) }
        }
    }
    live.question?.let { q -> Permission(q, { graph.core.answer(true) }, { graph.core.answer(true, session = true) }, { graph.core.answer(false) }) { graph.core.halt() } }
}

@Composable
private fun Setup(graph: AppGraph, phase: Phase, detail: String) { val context = LocalContext.current; val scope = rememberCoroutineScope(); var error by remember { mutableStateOf<String?>(null) }
    val permit = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { graph.core.look() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { HeroCard { Text("Un agente que programa, recuerda y aprende", style = MaterialTheme.typography.titleLarge); Hint("Usa el motor original Hermes Agent ${HermesSetup.VERSION}, de Nous Research (licencia MIT), dentro de Termux. Sin root, sin Docker y sin computadora.") } }
        when (phase) {
            Phase.NO_TERMUX -> item { NexusCard { Text("1. Instala Termux", fontWeight = FontWeight.Bold); Hint("Descárgalo de F-Droid, ábrelo una vez y vuelve aquí. El de Google Play no sirve: no deja que NEXUS le dé órdenes."); Button({ context.web("https://f-droid.org/packages/com.termux/") }) { Text("Abrir F-Droid") }; OutlinedButton({ graph.core.look() }) { Text("Ya lo instalé") } } }
            Phase.NO_PERMIT -> item { NexusCard { Text("2. Permite usar Termux", fontWeight = FontWeight.Bold); Hint("Android te preguntará si NEXUS puede ejecutar órdenes en Termux."); Button({ permit.launch(Termux.PERMISSION) }) { Text("Dar permiso") }; OutlinedButton({ graph.core.look() }) { Text("Comprobar") } } }
            Phase.INSTALLING -> item { NexusCard(highlight = true) { Text("Instalando", fontWeight = FontWeight.Bold); Text(detail.ifEmpty { "Empezando" }); Hint("Suele tardar entre 3 y 15 minutos. Usa WiFi y deja el teléfono cargando. Puedes salir de esta pantalla: sigue en Termux. Si Android pregunta si Termux puede trabajar en segundo plano, permítelo: así no corta el motor.") } }
            Phase.UNKNOWN -> item { Hint("Comprobando Termux…") }
            else -> item { NexusCard { Text("Instalar el motor", fontWeight = FontWeight.Bold); if (detail.isNotEmpty()) Notice(detail, phase == Phase.BROKEN); Hint("Descarga unos 350 MB y ocupa alrededor de 1 GB. Instala en Termux un Debian pequeño y, dentro, Hermes con cada archivo verificado. Solo tú lo inicias y puedes quitarlo cuando quieras.")
                Button({ graph.core.install() }) { Text(if (phase == Phase.BROKEN) "Reintentar" else "Instalar") }; if (Termux.FIX.substring(0, 12) in detail || "allow-external" in detail) OutlinedButton({ copy(context, Termux.FIX); context.packageManager.getLaunchIntentForPackage(Termux.PACKAGE)?.let(context::startActivity) }) { Text("Copiar y abrir Termux") }; OutlinedButton({ graph.core.look() }) { Text("Comprobar otra vez") } } }
        }
        item { Hint("Tu clave de IA no sale de NEXUS: el motor pide cada respuesta a la aplicación, que comprueba tu límite de gasto antes de enviarla.") }
        error?.let { item { Notice(it, true) } }
    }
}

private val IDEAS = listOf("Crea un script de Python que ordene una lista de gastos y pruébalo", "Busca las novedades de Android 17 y hazme un resumen en un archivo", "Hazme un juego de adivinar el número y comprueba que funciona")

@Composable
private fun TaskPane(graph: AppGraph, c: CoreChoices, agents: () -> Unit) { val chosen by graph.coreSettings.agent.collectAsStateWithLifecycle(); val mine by graph.coreSettings.agents.collectAsStateWithLifecycle(); val live by graph.core.live.collectAsStateWithLifecycle(); var text by rememberSaveable { mutableStateOf("") }; val list = rememberLazyListState(); val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }; var past by remember { mutableStateOf<List<HermesSession>?>(null) }; val scope = rememberCoroutineScope()
    LaunchedEffect(live.turns.size, live.turns.lastOrNull()?.steps?.size, live.turns.lastOrNull()?.answer?.length?.div(200)) { if (live.turns.isNotEmpty()) list.scrollToItem(live.turns.size) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (live.phase == Phase.BROKEN) item { Notice(live.detail.ifEmpty { "El motor tuvo un problema" }, true, action = { TextButton({ graph.core.turnOn() }) { Text("Reintentar") } }) }
            if (live.turns.isEmpty()) item { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { HeroCard { Text("¿Qué quieres que haga?", style = MaterialTheme.typography.titleLarge); Hint("Planifica, escribe código, lo ejecuta y comprueba el resultado. Modo ${c.mode.label.lowercase()}: ${c.mode.detail.replaceFirstChar { it.lowercase() }}.") }; Ideas(IDEAS) { text = it } } }
            itemsIndexed(live.turns) { _, t -> TurnCard(t) }
            if (live.turns.isNotEmpty() && !live.busy) item { Wrap { OutlinedButton({ graph.core.newConversation() }) { Text("Nueva conversación") } } }
            if (live.turns.isEmpty() && live.phase == Phase.ON) item { Wrap { OutlinedButton({ scope.launch { past = runCatching { graph.core.client.sessions() }.getOrDefault(emptyList()) } }) { Text("Conversaciones anteriores") } } }
        }
        if (!live.busy) TextButton(agents, Modifier.padding(horizontal = 12.dp)) { Text("Agente: " + if (chosen == CoreAgents.AUTO) "elige NEXUS" + (if (text.length > 8) " (${CoreAgents.pick(text).name})" else "") else (CoreAgents.BUILT_IN + mine).firstOrNull { it.id == chosen }?.name ?: "NEXUS") }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it.take(12_000) }, Modifier.weight(1f), placeholder = { Text(if (live.busy) "Añade una indicación" else "Escribe la tarea") }, maxLines = 6, enabled = !live.phase.moving || live.phase == Phase.STARTING)
            Button({ if (live.busy) { graph.core.steer(text); text = ""; return@Button }; if (android.os.Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS); graph.core.send(text); text = "" }, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Rounded.Send, "Enviar") }
        }
    }
    past?.let { all -> ListDialog("Conversaciones", { past = null }) { if (all.isEmpty()) item { Hint("Todavía no hay ninguna.") }; items(all, key = { it.id }) { s -> Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Choice(s.title.take(80), "${s.messages} mensajes · ${dateTime(s.at)}") { past = null; graph.core.openConversation(s.id) } }; IconButton({ scope.launch { runCatching { graph.core.client.deleteSession(s.id) }; past = past?.filter { it.id != s.id } } }) { Icon(Icons.Rounded.Delete, "Borrar conversación", tint = Mist) } } } } }
}

@Composable
private fun TurnCard(t: Turn) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    NexusCard(highlight = true) { Text(t.text); if (t.agent.isNotEmpty() && t.agent != CoreAgents.GENERAL.name) Hint("Con ${t.agent}") }
    var all by remember(t.at) { mutableStateOf(false) }; val shown = if (all) t.steps else t.steps.takeLast(4)
    if (t.steps.size > shown.size) TextButton({ all = true }) { Text("Ver los ${t.steps.size} pasos") }
    shown.forEach { s -> var open by remember(s.id, s.title) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { Icon(when (s.ok) { true -> Icons.Rounded.CheckCircle; false -> Icons.Rounded.Error; null -> Icons.Rounded.Pending }, when (s.ok) { true -> "Hecho"; false -> "Falló"; null -> "En marcha" }, tint = when (s.ok) { true -> Good; false -> Alert; null -> Warn })
            Column(Modifier.weight(1f)) { Text(s.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium); if (s.detail.isNotBlank()) Text(s.detail, maxLines = if (open) 30 else 1, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = Mist); if (open && s.result.isNotBlank()) Text(s.result, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }
    if (t.answer.isNotBlank()) NexusCard { SelectionContainer { Text(t.answer) } }
    if (t.running && t.answer.isBlank() && t.steps.isEmpty()) Hint("Pensando…")
    if (t.note.isNotBlank()) Notice(t.note, t.state == "failed")
    if (t.tokens > 0) Hint("${t.tokens} tokens · ${AiEngine.usd(t.usd)}" + if (t.state == "cancelled") " · detenida" else "")
}

@Composable
private fun Permission(q: Question, once: () -> Unit, session: () -> Unit, no: () -> Unit, stop: () -> Unit) = AlertDialog(onDismissRequest = { }, title = { Text("¿Lo autorizas?") }, text = {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(q.title, fontWeight = FontWeight.Bold); q.group?.let { Hint(it.detail) }; if (q.detail.isNotBlank()) Text(q.detail, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        if (q.rule.isNotEmpty()) TextButton(session) { Text("Sí, y no preguntes más en esta conversación") }; TextButton(stop) { Text("Detener la tarea", color = Alert) } } },
    confirmButton = { Button(once) { Text("Permitir esta vez") } }, dismissButton = { OutlinedButton(no) { Text("No") } })

// --- Archivos ---

@Composable
private fun FilesPane(ui: CoreUi, onCode: () -> Unit) { val box = ui.graph.core.box; var files by remember { mutableStateOf<List<BoxFile>?>(null) }; var open by remember { mutableStateOf<Pair<String, String>?>(null) }; var kill by remember { mutableStateOf<BoxFile?>(null) }; var saving by remember { mutableStateOf("") }; val context = LocalContext.current
    fun load() = ui.work("Mirando la carpeta…") { files = box.list("trabajo") }
    LaunchedEffect(Unit) { load() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u: Uri? -> val f = saving; if (u != null) ui.work("Guardando…") { val b = box.bytes("trabajo/$f", 20_000_000); withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(u, "wt")!!.use { it.write(b) } }; ui.say("Guardado") } }
    val folders = files.orEmpty().map { it.path.substringBefore('/', "") }.distinct().filter { it.isNotEmpty() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Hint("Lo que el agente crea en su carpeta de trabajo. Puedes verlo, cambiarlo, guardarlo en tu teléfono o pasarlo a Code.") }
        item { Wrap { OutlinedButton({ load() }) { Text("Actualizar") } } }
        if (files?.isEmpty() == true) item { Hint("Todavía no hay archivos.") }
        items(folders, key = { "d:$it" }) { d -> NexusCard { Text("Carpeta $d", fontWeight = FontWeight.Bold); val inside = files.orEmpty().filter { it.path.startsWith("$d/") }; Hint("${inside.size} archivos, ${inside.sumOf { it.size } / 1024} KB")
            OutlinedButton({ ui.work("Copiando $d a Code…") { val n = toCode(ui.graph, d, inside); ui.say("«$d» ya está en Code, con $n archivos"); onCode() } }) { Text("Pasar a Code") } } }
        items(files.orEmpty(), key = { it.path }) { f -> Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Choice(f.path, "${maxOf(1, f.size / 1024)} KB") { ui.work("Abriendo…") { open = f.path to box.text("trabajo/${f.path}") } } }
            MoreMenu("Opciones de ${f.path}", listOf(MenuItem("Guardar en el teléfono") { saving = f.path; save.launch(f.path.substringAfterLast('/')) }, MenuItem("Borrar") { kill = f })) } }
    }
    open?.let { (p, t) -> CoreEditor(p, t, { open = null }) { n -> ui.work("Guardando…") { box.write("trabajo/$p", n); ui.say("Guardado"); files = box.list("trabajo") } } }
    kill?.let { f -> ConfirmDialog("Borrar ${f.path.substringAfterLast('/')}", "No se puede deshacer.", "Borrar", { kill = null }) { ui.work("Borrando…") { box.delete("trabajo/${f.path}"); files = box.list("trabajo") } } }
}

/** Lleva una carpeta a un proyecto nuevo de NEXUS CODE, donde hay editor, vista previa, pruebas y GitHub. */
private suspend fun toCode(graph: AppGraph, folder: String, files: List<BoxFile>): Int { val good = files.filter { it.size <= 300_000 && !com.nexus.os.core.code.Exclusions.secret(it.path) }; if (good.isEmpty()) throw com.nexus.os.hermes.CoreException("No hay archivos que se puedan pasar"); if (good.size > 80) throw com.nexus.os.hermes.CoreException("Son demasiados archivos (${good.size}). Pide al agente que la divida o que la suba a GitHub")
    val data = good.associate { it.path.removePrefix("$folder/") to graph.core.box.bytes("trabajo/${it.path}") }; val texts = data.filterValues { b -> b.none { it == 0.toByte() } }; val kind = if ("index.html" in texts) com.nexus.os.core.code.ProjectKind.WEB else if (texts.keys.any { it.endsWith(".py") }) com.nexus.os.core.code.ProjectKind.PYTHON else com.nexus.os.core.code.ProjectKind.NODE
    val p = graph.projects.create(folder.take(60), kind.name, texts.mapValues { it.value.decodeToString() }); (data - texts.keys).forEach { (path, b) -> graph.projects.newFile(p, path, b) }; graph.projects.activate(p.id); return data.size }

@Composable
internal fun CoreEditor(title: String, initial: String, close: () -> Unit, save: (String) -> Unit) { var t by remember { mutableStateOf(initial) }
    AlertDialog(close, title = { Text(title.substringAfterLast('/')) }, text = { OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 460.dp), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) },
        confirmButton = { Button({ close(); save(t) }, enabled = t != initial && t.length <= 60_000) { Text("Guardar") } }, dismissButton = { OutlinedButton(close) { Text("Cerrar") } }) }

// --- Memoria ---

private const val CUT = "\n§\n"
private fun entries(t: String) = t.split(CUT).map { it.trim() }.filter { it.isNotEmpty() }

@Composable
private fun MemoryPane(ui: CoreUi, c: CoreChoices) { val box = ui.graph.core.box; var user by remember { mutableStateOf<List<String>>(emptyList()) }; var notes by remember { mutableStateOf<List<String>>(emptyList()) }; var edit by remember { mutableStateOf<Triple<Boolean, Int, String>?>(null) }; var wipe by remember { mutableStateOf(false) }; val context = LocalContext.current
    suspend fun read() { user = entries(box.textOrEmpty(USER)); notes = entries(box.textOrEmpty(NOTES)) }
    suspend fun write(mine: Boolean, l: List<String>) { l.firstOrNull(com.nexus.os.core.safety.Redactor::hasSecret)?.let { throw com.nexus.os.hermes.CoreException("Un recuerdo parece llevar una clave. Quítala antes de guardar") }; box.write(if (mine) USER else NOTES, l.joinToString(CUT)); read(); ui.say("Guardado. El agente lo usará en la próxima conversación") }
    LaunchedEffect(Unit) { ui.work("Leyendo la memoria…") { read() } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { u: Uri? -> if (u != null) ui.work("Exportando…") { val t = "# Sobre ti\n\n" + user.joinToString("\n\n") { "- $it" } + "\n\n# Notas del agente\n\n" + notes.joinToString("\n\n") { "- $it" } + "\n"; withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(u, "wt")!!.use { it.write(t.toByteArray()) } }; ui.say("Memoria exportada") } }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) ui.work("Importando…") { val t = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(u)!!.use { it.readBytes() }.also { if (it.size > 60_000) throw com.nexus.os.hermes.CoreException("Ese archivo es demasiado grande") }.decodeToString() }
        val (a, b) = t.substringBefore("# Notas del agente") to t.substringAfter("# Notas del agente", ""); fun pick(s: String): List<String> { return s.lines().filter { it.startsWith("- ") }.map { it.drop(2).trim() }.filter { it.isNotEmpty() && !com.nexus.os.core.safety.InjectionGuard.clean(it).suspicious } }; val x = (user + pick(a)).distinct(); val y = (notes + pick(b)).distinct(); if (x.size == user.size && y.size == notes.size) throw com.nexus.os.hermes.CoreException("No encontré recuerdos nuevos. Cada uno va en una línea que empieza por «- »"); write(true, x); write(false, y) } }
    fun LazyListScope.group(title: String, hint: String, mine: Boolean, l: List<String>) { item { SectionTitle(title); Hint(hint) }; if (l.isEmpty()) item { Hint("Nada todavía.") }; itemsIndexed(l) { i, m -> NexusCard { Row(verticalAlignment = Alignment.CenterVertically) { Text(m, Modifier.weight(1f).clickable { edit = Triple(mine, i, m) }); IconButton({ ui.work("Olvidando…") { write(mine, l.filterIndexed { j, _ -> j != i }) } }) { Icon(Icons.Rounded.Delete, "Olvidar", tint = Mist) } } } }; item { TextButton({ edit = Triple(mine, -1, "") }) { Text("Añadir") } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { SwitchRow("Usar la memoria", "Lo guardado acompaña a cada consulta y ocupa hasta unos 1300 tokens", c.memory) { v -> ui.graph.coreSettings.update { it.copy(memory = v) } } }
        group("Sobre ti", "Gustos y datos que el agente tiene en cuenta.", true, user); group("Notas del agente", "Lo que aprendió de tus proyectos, errores y herramientas.", false, notes)
        item { Wrap { OutlinedButton({ export.launch("memoria-nexus.md") }, enabled = user.isNotEmpty() || notes.isNotEmpty()) { Text("Exportar") }; OutlinedButton({ import.launch(arrayOf("text/*")) }) { Text("Importar") }; OutlinedButton({ wipe = true }, enabled = user.isNotEmpty() || notes.isNotEmpty()) { Text("Borrar todo") } } }
        item { Hint("Las conversaciones y las habilidades tienen su propio sitio. Esta memoria es la de Hermes y vive en Termux, aparte de la de NEXUS.") }
    }
    edit?.let { (mine, i, t) -> AskText(if (i < 0) "Nuevo recuerdo" else "Cambiar recuerdo", t, { edit = null }) { n -> val l = if (mine) user else notes; ui.work("Guardando…") { write(mine, if (n.isBlank()) l else if (i < 0) l + n.trim() else l.mapIndexed { j, x -> if (j == i) n.trim() else x }) } } }
    if (wipe) ConfirmDialog("Borrar toda la memoria", "Se borra lo que el agente recuerda de ti y sus notas. No se puede deshacer.", "Borrar", { wipe = false }) { ui.work("Borrando…") { write(true, emptyList()); write(false, emptyList()) } }
}
private const val USER = "hermes/memories/USER.md"; private const val NOTES = "hermes/memories/MEMORY.md"

// --- Habilidades ---

@Composable
private fun SkillsPane(ui: CoreUi, c: CoreChoices) { val box = ui.graph.core.box; var all by remember { mutableStateOf<List<SkillFile>?>(null) }; var open by remember { mutableStateOf<SkillFile?>(null) }; var fresh by remember { mutableStateOf(false) }; var kill by remember { mutableStateOf<SkillFile?>(null) }; var out by remember { mutableStateOf<SkillFile?>(null) }; val context = LocalContext.current
    suspend fun read() { all = box.list("hermes/skills", 4).filter { it.path.endsWith("/SKILL.md") && it.size < 60_000 && "/${HermesSetup.HELP_SKILL}/" !in "/${it.path}" }.take(60).mapNotNull { f -> runCatching { SkillFile.read(f.path.removeSuffix("/SKILL.md"), box.text("hermes/skills/${f.path}")) }.getOrNull() } }
    suspend fun put(text: String, old: SkillFile?) { val s = SkillFile.check(text); if (old == null && all.orEmpty().any { it.name == s.name }) throw com.nexus.os.hermes.CoreException("Ya hay una habilidad llamada «${s.name}»"); if (old != null && old.name != s.name) throw com.nexus.os.hermes.CoreException("El nombre no se puede cambiar: crea otra"); box.write("hermes/skills/${old?.folder ?: ("nexus/" + s.name)}/SKILL.md", text); read(); ui.say("«${s.name}» guardada") }
    LaunchedEffect(Unit) { ui.work("Leyendo las habilidades…") { read() } }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) ui.work("Revisando…") { val t = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(u)!!.use { it.readBytes() } }; if (t.size > 60_000) throw com.nexus.os.hermes.CoreException("Ese archivo es demasiado grande"); val s = SkillFile.check(t.decodeToString()); put(t.decodeToString(), null); ui.graph.coreSettings.update { it.copy(asleep = it.asleep + s.name) }; ui.say("«${s.name}» importada y apagada. Léela y enciéndela si te convence") } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { u: Uri? -> val s = out; if (u != null && s != null) ui.work("Exportando…") { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(u, "wt")!!.use { it.write(s.text.toByteArray()) } }; ui.say("Exportada") } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Hint("Procedimientos que funcionaron, guardados para reutilizarlos. El agente los crea y los mejora solo; tú puedes leerlos, cambiarlos o apagarlos. El modelo no se reentrena: lee estas notas.") }
        item { SwitchRow("Aprender de su experiencia", "Tras una tarea larga repasa qué guardar. Gasta un poco más", c.learn) { v -> ui.graph.coreSettings.update { it.copy(learn = v) } } }
        item { Wrap { OutlinedButton({ fresh = true }) { Text("Crear") }; OutlinedButton({ import.launch(arrayOf("text/*", "application/octet-stream")) }) { Text("Importar") } } }
        if (all?.isEmpty() == true) item { Hint("Todavía no hay habilidades. Pídele: «guarda este procedimiento como habilidad».") }
        items(all.orEmpty(), key = { it.folder }) { s -> val on = s.name !in c.asleep; NexusCard { SwitchRow(s.name, s.description.ifBlank { "Sin descripción" }, on) { v -> ui.graph.coreSettings.update { it.copy(asleep = if (v) it.asleep - s.name else it.asleep + s.name) } }; Wrap { OutlinedButton({ open = s }) { Text("Ver y editar") }; OutlinedButton({ out = s; export.launch(s.name + ".md") }) { Text("Exportar") }; OutlinedButton({ kill = s }) { Text("Borrar") } } } }
    }
    if (fresh) CoreEditor("Nueva habilidad", SkillFile.EMPTY, { fresh = false }) { t -> ui.work("Guardando…") { put(t, null) } }
    open?.let { s -> CoreEditor(s.name, s.text, { open = null }) { t -> ui.work("Guardando…") { put(t, s) } } }
    kill?.let { s -> ConfirmDialog("Borrar «${s.name}»", "Se borra con todos sus archivos. No se puede deshacer.", "Borrar", { kill = null }) { ui.work("Borrando…") { box.delete("hermes/skills/${s.folder}"); read() } } }
}

// --- Horario ---

private val TIMES = listOf("Cada hora" to "every 1h", "Cada 6 horas" to "every 6h", "Cada día a las 8:00" to "0 8 * * *", "Cada lunes a las 8:00" to "0 8 * * 1")

@Composable
private fun JobsPane(ui: CoreUi) { val core = ui.graph.core; val live by core.live.collectAsStateWithLifecycle(); var jobs by remember { mutableStateOf<List<HermesJob>?>(null) }; var what by rememberSaveable { mutableStateOf("") }; var time by rememberSaveable { mutableStateOf(TIMES[2].second) }; var kill by remember { mutableStateOf<HermesJob?>(null) }; var result by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(live.phase) { if (live.phase == Phase.ON) ui.work("Leyendo…") { jobs = core.client.jobs() } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Hint("Tareas que el agente repite solo. Si el motor está apagado, NEXUS lo enciende a la hora y lo vuelve a apagar; con el ahorro de batería activo, Android puede retrasarlo. Cada vez gasta tokens. Sin ti delante, lo que necesite permiso no se hace.") }
        if (live.phase != Phase.ON) item { Button({ core.turnOn() }, enabled = !live.phase.moving) { Text("Encender el motor") } } else {
            item { NexusCard { OutlinedTextField(what, { what = it.take(1_000) }, Modifier.fillMaxWidth(), label = { Text("Qué hacer") }, minLines = 2); FlowTimes(time) { time = it }; OutlinedTextField(time, { time = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Cuándo (every 2h, o formato cron)") }, singleLine = true)
                Button({ ui.work("Programando…") { core.client.addJob(what.lines().first().take(50), what, time.trim()); what = ""; jobs = core.client.jobs(); core.plan(); ui.say("Programada") } }, enabled = what.isNotBlank() && time.isNotBlank()) { Text("Programar") } } }
            if (jobs?.isEmpty() == true) item { Hint("No hay tareas programadas.") }
            items(jobs.orEmpty(), key = { it.id }) { j -> NexusCard { Text(j.name.ifBlank { j.prompt.take(50) }, fontWeight = FontWeight.Bold); Hint(everyEs(j.schedule) + (if (j.enabled) j.next?.let { " · próxima: ${it.take(16).replace('T', ' ')}" }.orEmpty() else " · en pausa") + (j.last?.let { " · última: $it" } ?: ""))
                Wrap { OutlinedButton({ ui.work("…") { core.client.jobAction(j.id, if (j.enabled) "pause" else "resume"); jobs = core.client.jobs(); core.plan() } }) { Text(if (j.enabled) "Pausar" else "Reanudar") }; OutlinedButton({ ui.work("Lanzando…") { core.client.jobAction(j.id, "run"); ui.say("Se hará en el próximo minuto") } }) { Text("Hacer ahora") }; OutlinedButton({ ui.work("Leyendo…") { val f = core.box.list("hermes/cron/output/${j.id}", 2).maxByOrNull { it.path } ?: throw com.nexus.os.hermes.CoreException("Todavía no hay resultados"); result = j.name to com.nexus.os.core.safety.Redactor.redact(core.box.text("hermes/cron/output/${j.id}/${f.path}")) } }) { Text("Último resultado") }; OutlinedButton({ kill = j }) { Text("Borrar") } } } }
        }
    }
    result?.let { (n, t) -> ReadDialog(n, t) { result = null } }
    kill?.let { j -> ConfirmDialog("Borrar tarea", "«${j.name}» dejará de repetirse.", "Borrar", { kill = null }) { ui.work("Borrando…") { core.client.deleteJob(j.id); jobs = core.client.jobs(); core.plan() } } }
}
private fun everyEs(s: String) = Regex("every (\\d+)m").matchEntire(s)?.let { val m = it.groupValues[1].toInt(); if (m % 1_440 == 0) (m / 1_440).let { d -> if (d == 1) "cada día" else "cada $d días" } else if (m % 60 == 0) (m / 60).let { h -> if (h == 1) "cada hora" else "cada $h horas" } else "cada $m minutos" } ?: s
@Composable private fun FlowTimes(now: String, pick: (String) -> Unit) = Wrap { TIMES.forEach { (l, v) -> FilterChip(now == v, { pick(v) }, { Text(l) }) } }

// --- Ajustes ---

private val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)

@Composable
private fun SettingsPane(ui: CoreUi, c: CoreChoices) { val graph = ui.graph; val core = graph.core; val live by core.live.collectAsStateWithLifecycle(); val set = graph.coreSettings; val providers by set.providers.collectAsStateWithLifecycle(); var edit by remember { mutableStateOf<AiProvider?>(null) }; var gone by remember { mutableStateOf(false) }; var logs by remember { mutableStateOf<String?>(null) }; val context = LocalContext.current
    var daily by rememberSaveable { mutableStateOf(c.dailyUsd.toString()) }; var monthly by rememberSaveable { mutableStateOf(c.monthlyUsd.toString()) }; var tokens by rememberSaveable { mutableStateOf(c.taskTokens.toString()) }; var turns by rememberSaveable { mutableStateOf(c.turns.toString()) }; val left by androidx.compose.runtime.produceState<Double?>(null, c.dailyUsd, c.monthlyUsd, live.busy) { value = runCatching { minOf(graph.ai.left(CoreSettings.purse(c)), c.dailyUsd - graph.dao.costOf(CoreSettings.ROLE, AiEngine.startOfDay())) }.getOrNull() }
    val model by androidx.compose.runtime.produceState("", c.provider, c.strong, providers) { value = runCatching { core.model(false, 20_000).let { "${it.id} · entrada ${AiEngine.exact(it.inputPerMTok ?: 0.0)} y salida ${AiEngine.exact(it.outputPerMTok ?: 0.0)} por millón de tokens" } }.getOrElse { it.message.orEmpty() } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Hint("Los cambios se aplican al empezar la siguiente tarea: el motor se reinicia solo.") }
        item { SectionTitle("Autonomía") }
        items(Autonomy.entries) { m -> NexusCard(Modifier.clickable { set.update { it.copy(mode = m) } }, highlight = c.mode == m) { Text((if (c.mode == m) "✓ " else "") + m.label, fontWeight = FontWeight.Bold); Hint(m.detail) } }
        item { Hint("En todos los modos, borrar, instalar, publicar o enviar datos pide permiso cada vez, y el agente nunca puede tocar sus propias reglas ni tus claves.") }
        item { Expander("Herramientas", "${ToolGroup.entries.count { c.permits[it] != Permit.DENY }} activas") { ToolGroup.entries.forEach { g -> Column(Modifier.padding(vertical = 6.dp)) { Text(g.label, fontWeight = FontWeight.Bold); Hint(g.detail); val now = c.permits[g]
            Wrap { FilterChip(now == null, { set.update { it.copy(permits = it.permits - g) } }, { Text("Según el modo") }); (if (c.mode == Autonomy.EXPERT) Permit.entries else listOf(Permit.DENY)).forEach { p -> FilterChip(now == p, { set.update { it.copy(permits = it.permits + (g to p)) } }, { Text(p.label) }) }; if (g == ToolGroup.HELPERS && c.mode != Autonomy.EXPERT) FilterChip(now == Permit.ASK, { set.update { it.copy(permits = it.permits + (g to Permit.ASK)) } }, { Text("Activar, preguntando") }) } } } } }
        item { SectionTitle("Gasto"); left?.let { Hint("Te queda ${AiEngine.usd(maxOf(0.0, it))} para el motor, dentro de tu límite general.") } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlinedTextField(daily, { daily = it }, Modifier.weight(1f), label = { Text("US$ al día") }, singleLine = true, keyboardOptions = number); OutlinedTextField(monthly, { monthly = it }, Modifier.weight(1f), label = { Text("US$ al mes") }, singleLine = true, keyboardOptions = number) } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlinedTextField(tokens, { tokens = it }, Modifier.weight(1f), label = { Text("Tokens por tarea") }, singleLine = true, keyboardOptions = number); OutlinedTextField(turns, { turns = it }, Modifier.weight(1f), label = { Text("Pasos por tarea") }, singleLine = true, keyboardOptions = number) } }
        item { Button({ val d = daily.replace(',', '.').toDoubleOrNull(); val m = monthly.replace(',', '.').toDoubleOrNull(); val t = tokens.toIntOrNull(); val n = turns.toIntOrNull(); if (d == null || m == null || t == null || n == null) { ui.message = "Revisa los números"; ui.bad = true } else { set.update { it.copy(dailyUsd = d, monthlyUsd = m, taskTokens = t, turns = n) }; ui.say("Límites guardados") } }) { Text("Guardar límites") } }
        item { SwitchRow("Ahorrar tokens", "Resume las instrucciones de Hermes y quita las herramientas que el agente no usa", c.lean) { v -> set.update { it.copy(lean = v) } } }
        item { Hint("Cada paso es una consulta y manda unos ${if (c.lean) 4_500 else 7_500} tokens como mínimo: instrucciones, herramientas y lo anterior. Las preguntas sencillas salen más baratas en el chat de Inicio.") }
        item { SectionTitle("Modelo de IA"); Hint(model) }
        item { NexusCard(Modifier.clickable { set.update { it.copy(provider = "") } }, highlight = c.provider.isEmpty()) { Text((if (c.provider.isEmpty()) "✓ " else "") + "OpenUncensored", fontWeight = FontWeight.Bold); Hint("Elige solo el modelo, con la clave que ya guardaste en Ajustes."); if (c.provider.isEmpty()) SwitchRow("Usar un modelo mejor", "Más capaz con las herramientas y más caro", c.strong) { v -> set.update { it.copy(strong = v) } } } }
        items(providers, key = { it.id }) { p -> NexusCard(Modifier.clickable { set.update { it.copy(provider = p.id) } }, highlight = c.provider == p.id) { Text((if (c.provider == p.id) "✓ " else "") + p.label, fontWeight = FontWeight.Bold); Hint(p.model + if (graph.secrets.hasExtra("ia_${p.id}") || p.local) "" else " · falta la clave"); Wrap { OutlinedButton({ edit = p }) { Text("Cambiar") }; OutlinedButton({ graph.secrets.setExtra("ia_${p.id}", null); set.remove(p.id) }) { Text("Quitar") } } } }
        item { Wrap { OutlinedButton({ edit = AiProvider("p" + System.currentTimeMillis(), "", "", "", null, null) }) { Text("Añadir proveedor") } } }
        item { SectionTitle("Motor"); Hint("Hermes Agent ${HermesSetup.VERSION} · ${live.phase.label}" + if (live.detail.isNotBlank()) " · ${live.detail}" else "") }
        item { Wrap { if (live.phase == Phase.ON) OutlinedButton({ core.turnOff() }, enabled = !live.busy) { Text("Apagar") } else OutlinedButton({ core.turnOn() }, enabled = !live.phase.moving) { Text("Encender") }; OutlinedButton({ ui.work("Leyendo el registro…") { logs = com.nexus.os.core.safety.Redactor.redact(core.box.engineLog()).ifBlank { "Vacío" } } }) { Text("Registro del motor") }; OutlinedButton({ context.web(HermesSetup.SOURCE) }) { Text("Código y licencia") }; OutlinedButton({ gone = true }, enabled = !live.busy && !live.phase.moving) { Text("Quitar el motor") } } }
        item { SwitchRow("Apagar cuando no se usa", "A los 15 minutos, para no gastar batería ni memoria", c.idleMinutes > 0) { v -> set.update { it.copy(idleMinutes = if (v) 15 else 0) } } }
        item { Hint("Límite honesto: el motor trabaja en un espacio aparte dentro de Termux, pero no es una caja fuerte. Por eso no tiene tu clave de IA, no ve tus archivos y pregunta antes de lo delicado. No le des contraseñas.") }
    }
    edit?.let { p -> ProviderDialog(graph, p) { edit = null } }
    if (gone) ConfirmDialog("Quitar el motor", "Se borran Hermes y su Debian, y se libera cerca de 1 GB. Tu memoria, tus habilidades y los archivos que creó se quedan en Termux.", "Quitar", { gone = false }) { core.uninstall() }
    logs?.let { t -> ReadDialog("Registro del motor", t) { logs = null } }
}
@Composable internal fun ReadDialog(title: String, t: String, close: () -> Unit) { val context = LocalContext.current; AlertDialog(close, title = { Text(title) }, text = { SelectionContainer { Text(t, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } }, confirmButton = { Button({ copy(context, t) }) { Text("Copiar") } }, dismissButton = { OutlinedButton(close) { Text("Cerrar") } }) }

@Composable
private fun ProviderDialog(graph: AppGraph, start: AiProvider, close: () -> Unit) { var label by remember { mutableStateOf(start.label) }; var url by remember { mutableStateOf(start.baseUrl) }; var model by remember { mutableStateOf(start.model) }; var aux by remember { mutableStateOf(start.auxModel) }; var i by remember { mutableStateOf(start.inputPerMTok?.toString().orEmpty()) }; var o by remember { mutableStateOf(start.outputPerMTok?.toString().orEmpty()) }; var key by remember { mutableStateOf("") }; var error by remember { mutableStateOf<String?>(null) }
    fun n(t: String) = t.replace(',', '.').toDoubleOrNull()
    AlertDialog(close, title = { Text("Proveedor de IA") }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Hint("Cualquiera compatible con la API de OpenAI y con uso de herramientas. Copia el nombre del modelo y los precios de la página del proveedor: cambian a menudo y NEXUS no los adivina.")
        Wrap { AiProvider.KNOWN.filter { it.first != "OpenUncensored" }.forEach { (l, u) -> FilterChip(url == u, { label = l; url = u }, { Text(l) }) } }
        OutlinedTextField(label, { label = it.take(40) }, label = { Text("Nombre") }, singleLine = true); OutlinedTextField(url, { url = it.take(200).trim() }, label = { Text("Dirección base (https://…/v1)") }, singleLine = true); OutlinedTextField(model, { model = it.take(120).trim() }, label = { Text("Modelo principal") }, singleLine = true); OutlinedTextField(aux, { aux = it.take(120).trim() }, label = { Text("Modelo auxiliar (opcional)") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(i, { i = it }, Modifier.weight(1f), label = { Text("Entrada US$/M") }, singleLine = true, keyboardOptions = number); OutlinedTextField(o, { o = it }, Modifier.weight(1f), label = { Text("Salida US$/M") }, singleLine = true, keyboardOptions = number) }
        OutlinedTextField(key, { key = it.take(400).trim() }, label = { Text(if (graph.secrets.hasExtra("ia_${start.id}")) "Clave (ya guardada)" else "Clave") }, singleLine = true, visualTransformation = PasswordVisualTransformation()); Hint("Se guarda cifrada en este teléfono. El motor nunca la ve."); error?.let { Notice(it, true) } } },
        confirmButton = { Button({ val p = AiProvider(start.id, label.trim(), url.trimEnd('/'), model, n(i), n(o), aux); error = if (label.isBlank()) "Ponle un nombre" else p.problem() ?: if (!p.local && key.isEmpty() && !graph.secrets.hasExtra("ia_${p.id}")) "Falta la clave" else null; if (error == null) { if (key.isNotEmpty()) graph.secrets.setExtra("ia_${p.id}", key); graph.coreSettings.save(p); graph.coreSettings.update { it.copy(provider = p.id) }; close() } }) { Text("Guardar y usar") } }, dismissButton = { OutlinedButton(close) { Text("Cancelar") } })
}
