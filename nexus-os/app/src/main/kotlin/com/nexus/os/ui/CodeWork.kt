package com.nexus.os.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.ai.AiEngine
import com.nexus.os.code.CodeEngine
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.code.Estimate
import com.nexus.os.core.code.Approval
import com.nexus.os.core.code.CodeCommands
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.Decision
import com.nexus.os.core.code.Diff
import com.nexus.os.core.code.FileChange
import com.nexus.os.core.code.LineKind
import com.nexus.os.core.code.NoteKind
import com.nexus.os.core.code.TaskCodec
import com.nexus.os.core.code.TaskReport
import com.nexus.os.core.code.TaskState
import com.nexus.os.core.code.TaskStatus
import com.nexus.os.core.code.WebBrief
import com.nexus.os.core.radar.Ago
import com.nexus.os.core.terminal.Review
import com.nexus.os.core.terminal.Risk
import com.nexus.os.core.util.clip
import com.nexus.os.data.CodeProject
import com.nexus.os.data.CodeTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Added = Good; private val Amber2 = Warn

internal fun many(n: Int, one: String, more: String) = "$n " + if (n == 1) one else more

// --- Agente ---

@Composable
internal fun AgentPane(ui: CodeUi, p: CodeProject, s: CodeSettings) {
    val live by ui.engine.live.collectAsStateWithLifecycle(); val pending by ui.engine.pending.collectAsStateWithLifecycle(); val tasks by remember(p.id) { ui.graph.codeDao.tasks(p.id) }.collectAsStateWithLifecycle(emptyList()); var shown by rememberSaveable { mutableStateOf(0L) }
    val current = tasks.firstOrNull { it.id == if (live.running && live.projectId == p.id) live.taskId else shown } ?: tasks.firstOrNull()
    val state = remember(current?.json) { current?.let { TaskCodec.decode(it.json) } }
    var cost by remember { mutableStateOf<Estimate?>(null) }; var why by remember { mutableStateOf("") }; var resuming by remember { mutableStateOf<Pair<CodeTask, List<String>>?>(null) }
    LaunchedEffect(ui.goal, ui.mode, ui.selected.toList(), s) { cost = null; why = ""; if (ui.goal.trim().length < 4) return@LaunchedEffect; delay(600); try { cost = ui.engine.estimate(p, ui.goal, ui.mode, ui.selected.toList()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { why = e.message.orEmpty() } }

    var brief by remember { mutableStateOf(false) }; fun begin(g: String) = ui.work("Preparando…") { shown = ui.engine.start(p, g, ui.mode, ui.selected.toList()); ui.goal = "" }
    if (brief) BriefDialog(ui.goal, { brief = false }, { brief = false; begin(ui.goal) }) { g -> brief = false; ui.goal = g; begin(g) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        pending?.let { x -> item(key = "permiso") { ApprovalCard(ui, x.approval) } }
        if (live.running) item { Controls(ui, p) }
        else item { NexusCard(highlight = true) {
            Chips { CodeMode.entries.forEach { m -> FilterChip(ui.mode == m, { ui.mode = m }, { Text(m.label) }) } }; Hint(ui.mode.detail)
            OutlinedTextField(ui.goal, { ui.goal = it }, Modifier.fillMaxWidth(), placeholder = { Text("Qué quieres que haga en ${p.name}") }, minLines = 3, maxLines = 10)
            if (ui.selected.isNotEmpty()) Chips { ui.selected.toList().forEach { f -> FilterChip(true, { ui.selected -= f }, { Text(f.substringAfterLast('/') + "  ×") }) } } else if (ui.mode == CodeMode.EDIT) Hint("Elige los archivos en el Explorador: menú ⋮ → Elegir para el agente.", Amber2)
            cost?.let { c -> Hint("Modelo: ${c.model}\nPrimera consulta: hasta ${AiEngine.usd(c.firstUsd)} con ${c.tokens} tokens del proyecto" + (if (c.files.isEmpty()) "" else " (${c.files.take(4).joinToString { it.substringAfterLast('/') }}${if (c.files.size > 4) " y ${c.files.size - 4} más" else ""})") + "\nLa tarea se detiene antes de pasar de ${AiEngine.usd(c.taskUsd)}" + if (s.team && !c.simple) ". Con arquitecto y revisor" else "") }
            if (why.isNotEmpty()) Hint(why, Alert)
            if (ui.graph.agentSettings.value.enabled) TextButton(enabled = ui.goal.isNotBlank() && ui.busy.isEmpty(), onClick = { ui.work("Preparando…") { val g = ui.goal; ui.graph.agents.form.value = com.nexus.os.agents.AgentForm(g, if (p.kind == "ANDROID") "android" else "software"); if (ui.selected.isNotEmpty()) ui.graph.agentTools.code(g, ui.selected.toList()); ui.graph.openAgents() } }) { Text("Preguntar antes a un especialista") }
            Button(enabled = ui.goal.isNotBlank() && ui.busy.isEmpty(), onClick = { if (ui.mode == CodeMode.AGENT && WebBrief.thin(ui.goal)) brief = true else begin(ui.goal) }) { Text("Ejecutar") }
        } }
        current?.let { t -> if (state != null) taskItems(ui, t, state, live.running && live.taskId == t.id) { ui.work("Comprobando qué cambió…") { val c = ui.engine.changesSince(t); if (c.isEmpty()) ui.engine.resume(t) else resuming = t to c } } }
        if (tasks.size > 1) { item { SectionTitle("Tareas anteriores") }; items(tasks.filter { it.id != current?.id }.take(20), key = { "t${it.id}" }) { t -> NexusCard(Modifier.clickable { shown = t.id }) { Text(t.goal.clip(120), maxLines = 2); val x = TaskStatus.entries.firstOrNull { it.name == t.status } ?: TaskStatus.PENDING; Text("${x.label} · ${CodeMode.entries.firstOrNull { it.name == t.mode }?.label} · ${AiEngine.usd(t.costUsd)} · hace ${Ago.text(System.currentTimeMillis() - t.updatedAt)}", color = statusColor(x), style = MaterialTheme.typography.bodySmall) } } }
    }
    resuming?.let { (t, c) -> ConfirmDialog("El proyecto cambió", "Desde que se detuvo:\n" + c.take(10).joinToString("\n") { "• $it" } + "\n\nSi continúas, el agente volverá a leer esos archivos.", "Continuar", { resuming = null }) { ui.work("Continuando…") { ui.engine.resume(t) } } }
}

private fun androidx.compose.foundation.lazy.LazyListScope.taskItems(ui: CodeUi, t: CodeTask, s: TaskState, running: Boolean, resume: () -> Unit) {
    item(key = "tarea") { NexusCard {
        Text(s.goal.clip(400)); Text(s.status.label.uppercase(), color = statusColor(s.status), fontWeight = FontWeight.Bold)
        if (s.problem.isNotEmpty()) Hint(s.problem, if (s.status == TaskStatus.ERROR) Alert else Mist)
        if (s.summary.isNotEmpty()) SelectionContainer { Text(s.summary) }
        if (s.changed.isNotEmpty()) Hint("Archivos cambiados: ${s.changed.joinToString()}", Accent)
        if (s.pending.isNotEmpty()) Hint("Pendiente:\n" + s.pending.joinToString("\n") { "• $it" }, Amber2)
        Hint("${s.tokensIn} tokens leídos y ${s.tokensOut} escritos en ${s.calls} consultas · " + (if (s.unpriced) "coste desconocido" else AiEngine.usd(s.costUsd)) + (s.saved?.let { "\nContexto: ${(it * 100).toInt()} % menos que enviar el proyecto entero en cada consulta" } ?: ""))
        if (s.tainted) Hint("Este proyecto trae texto que intenta dar órdenes a la IA. Se ignoró, y cada acción te pide permiso.", Alert)
        val page = if (running || s.changed.isEmpty()) null else rememberPage(ui, t.projectId, s.changed)
        if (page != null) PagePicture(ui, t.id, page)
        if (!running) { val context = LocalContext.current; Wrap { if (s.status == TaskStatus.CANCELLED || s.status == TaskStatus.ERROR) Button(onClick = resume) { Text("Continuar tarea") }; if (page != null) { Button(onClick = { ui.show(page) }) { Text("Ver página") }; OutlinedButton(onClick = { ui.preview = page; ui.section = CodeSection.DESIGN }) { Text("Diseñar") } }; if (s.changed.isNotEmpty()) OutlinedButton(onClick = { ui.section = CodeSection.CHANGES }) { Text("Revisar cambios") }; OutlinedButton(onClick = { copy(context, TaskReport.text(s)); ui.say("Informe copiado") }) { Text("Copiar informe") }; OutlinedButton(onClick = { ui.goal = s.goal; ui.mode = s.mode }) { Text("Usar de nuevo") } } }
    } }
    if (s.plan.isNotEmpty()) item(key = "plan") { NexusCard { Text("Plan", fontWeight = FontWeight.Bold); s.plan.forEachIndexed { i, x -> Text("${i + 1}. $x") } } }
    if (s.steps.isNotEmpty()) { item(key = "pasos") { SectionTitle("Qué ha hecho") }; items(s.steps.reversed().take(60)) { x -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(if (x.ok) "✓" else "✗", color = if (x.ok) Good else Alert); Column { Text(x.action, style = MaterialTheme.typography.bodyMedium); if (x.evidence.isNotEmpty()) Text(x.evidence, color = Mist, style = MaterialTheme.typography.bodySmall) } } } }
}

/** La petición es muy corta: se pregunta lo que falta antes de gastar. Todo es opcional. */
@Composable
private fun BriefDialog(goal: String, close: () -> Unit, plain: () -> Unit, full: (String) -> Unit) {
    var about by rememberSaveable { mutableStateOf("") }; var items by rememberSaveable { mutableStateOf("") }; var look by rememberSaveable { mutableStateOf("") }; var phone by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text("Cuéntame un poco más") }, text = { LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { item { Hint("Con «${goal.clip(80)}» el modelo tendría que inventarse casi todo. Rellena lo que sepas: preguntarte no gasta.") }
        item { OutlinedTextField(about, { about = it }, Modifier.fillMaxWidth(), label = { Text("De qué trata") }, placeholder = { Text("Vendo ropa deportiva en Moquegua") }) }; item { OutlinedTextField(items, { items = it }, Modifier.fillMaxWidth(), label = { Text("Productos o secciones, con precios") }, placeholder = { Text("Polo 39.90, gorra 29.90, zapatillas 189") }, minLines = 3) }
        item { OutlinedTextField(look, { look = it }, Modifier.fillMaxWidth(), label = { Text("Colores o estilo") }, placeholder = { Text("Fondo negro con rojo, moderno") }) }; item { OutlinedTextField(phone, { phone = it }, Modifier.fillMaxWidth(), label = { Text("WhatsApp para pedidos") }, singleLine = true) } } },
        confirmButton = { TextButton(enabled = (about + items + look + phone).isNotBlank(), onClick = { full(WebBrief.join(goal, about, items, look, phone)) }) { Text("Ejecutar con esto") } }, dismissButton = { TextButton(onClick = plain) { Text("Ejecutar así") } })
}

/** Cómo se veía la página al terminar la tarea. Es una imagen: enseñarla no ejecuta nada. */
@Composable
private fun PagePicture(ui: CodeUi, task: Long, page: String) {
    val picture by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, task) { value = withContext(Dispatchers.IO) { runCatching { android.graphics.BitmapFactory.decodeFile(ui.engine.sandbox.picture(task).path)?.asImageBitmap() }.getOrNull() } }
    picture?.let { Hint("Así quedó al terminar"); Image(it, "Abrir la página $page", Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(14.dp)).clickable { ui.show(page) }, alignment = Alignment.TopCenter, contentScale = ContentScale.Crop) }
}

/** Autorizar, a la vista de lo que va a pasar. Se puede aprobar por partes, corregir a mano o pedir otra cosa. */
@Composable
private fun ApprovalCard(ui: CodeUi, a: Approval) {
    var reply by remember(a) { mutableStateOf("") }; val chosen = remember(a) { mutableStateMapOf<String, Set<Int>>().apply { (a as? Approval.Changes)?.changes?.forEach { c -> put(c.path, c.hunks.indices.toSet()) } } }; val edited = remember(a) { mutableStateMapOf<String, String>() }; var editing by remember(a) { mutableStateOf<FileChange?>(null) }
    NexusCard(highlight = true) {
        Text("ESPERANDO AUTORIZACIÓN", color = Amber2, fontWeight = FontWeight.Bold); Hint("Se pregunta porque ${a.reason}.")
        when (a) {
            is Approval.Action -> SelectionContainer { Text(a.detail, fontFamily = FontFamily.Monospace) }
            is Approval.Changes -> { if (a.note.isNotEmpty()) Text(a.note)
                a.changes.forEach { c -> DiffCard(edited[c.path]?.let { c.copy(after = it) } ?: c, chosen[c.path].takeIf { c.path !in edited && c.before != null && c.after != null }, { i, on -> chosen[c.path] = chosen[c.path].orEmpty().let { if (on) it + i else it - i } }) { if (c.after != null) TextButton(onClick = { editing = c }) { Text("Corregir a mano") } } } }
        }
        OutlinedTextField(reply, { reply = it }, Modifier.fillMaxWidth(), placeholder = { Text("Indicación para el agente (opcional)") })
        val all = (a as? Approval.Changes)?.changes.orEmpty(); val partial = edited.isNotEmpty() || all.any { it.before != null && it.after != null && chosen[it.path]?.size != it.hunks.size }
        Wrap {
            Button(onClick = { ui.engine.answer(Decision(true, if (all.isEmpty()) null else all.map { c -> val e = edited[c.path]; if (e != null) c.copy(after = e) else if (c.before == null || c.after == null) c else c.copy(after = Diff.apply(c.before!!, c.hunks, chosen[c.path].orEmpty())) }, reply.trim())) }) { Text(if (a is Approval.Action) "Autorizar" else if (partial) "Aplicar lo elegido" else "Aprobar todo") }
            OutlinedButton(onClick = { ui.engine.answer(Decision(false, message = reply.trim())) }) { Text(if (reply.isBlank()) "Rechazar" else "Rechazar y pedir eso") }
        }
    }
    editing?.let { c -> var t by remember(c) { mutableStateOf(edited[c.path] ?: c.after.orEmpty()) }; AlertDialog(onDismissRequest = { editing = null }, title = { Text(c.path.substringAfterLast('/')) }, text = { OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth().heightIn(max = 440.dp), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false)) }, confirmButton = { TextButton(onClick = { edited[c.path] = t; editing = null }) { Text("Usar esto") } }, dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancelar") } }) }
}

// --- Diferencias ---

@Composable
internal fun DiffCard(c: FileChange, chosen: Set<Int>? = null, pick: (Int, Boolean) -> Unit = { _, _ -> }, extra: @Composable () -> Unit = {}) {
    var open by rememberSaveable(c.path) { mutableStateOf(c.added + c.removed <= 120) }
    Column(Modifier.fillMaxWidth().background(Night, MaterialTheme.shapes.small).padding(8.dp)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(c.path, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium); Text(c.label + (c.renamedFrom?.let { " desde $it" } ?: ""), color = if (c.after == null) Alert else Mist, style = MaterialTheme.typography.bodySmall) }; Text("+${c.added}", color = Added); Text("  −${c.removed}", color = Alert) }
        if (open) { var left = 400
            Column(Modifier.horizontalScroll(rememberScrollState())) { c.hunks.forEachIndexed { i, h -> if (left <= 0) return@forEachIndexed
                Row(verticalAlignment = Alignment.CenterVertically) { if (chosen != null) Checkbox(i in chosen, { pick(i, it) }); Text(h.title, color = Rose, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                val off = chosen != null && i !in chosen
                h.lines.take(left).forEach { l -> left--; val (fg, bg) = when (l.kind) { LineKind.ADDED -> Added to Color(0x336FD39A); LineKind.REMOVED -> Alert to Color(0x33FF9A8F); LineKind.SAME -> Mist to Color.Transparent }
                    Row(Modifier.background(if (off) Color.Transparent else bg)) { Text((l.old?.toString() ?: "").padStart(4) + (l.new?.toString() ?: "").padStart(5) + " ", color = Color(0xFF7C7C82), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall); Text("${l.kind.mark}${l.text.replace("\t", "    ").take(400)}", color = if (off) Mist.copy(alpha = 0.4f) else fg, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false) } } } }
            if (left <= 0) Hint("Hay más líneas. Ábrelo en el editor para verlo entero.") }
        extra()
    }
}

@Composable
internal fun ChangesPane(ui: CodeUi, p: CodeProject) {
    val v by ui.projects.version.collectAsStateWithLifecycle(); val list by produceState<List<FileChange>?>(null, p.id, p.baseCommit, v) { value = runCatching { ui.projects.changes(p) }.getOrElse { emptyList() } }; val chosen = remember(p.id) { mutableStateListOf<String>() }; var publish by remember { mutableStateOf(false) }; var discard by remember { mutableStateOf<String?>(null) }; var point by remember { mutableStateOf(false) }
    LaunchedEffect(list) { val all = list.orEmpty().map { it.path }; chosen.retainAll(all); if (chosen.isEmpty()) chosen += all }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { NexusCard { Text(when { list == null -> "Comparando…"; list!!.isEmpty() -> "Sin cambios"; else -> many(list!!.size, "archivo cambiado", "archivos cambiados") }, fontWeight = FontWeight.Bold); Hint(if (p.repo.isEmpty()) "Frente a como estaba al crearlo o importarlo." else "Frente a ${p.repo}, rama ${p.branch}, commit ${p.baseCommit.take(7)}.")
            if (list?.isNotEmpty() == true) Wrap { if (p.repo.isNotEmpty()) Button(enabled = chosen.isNotEmpty(), onClick = { publish = true }) { Text("Publicar ${chosen.size}") }; OutlinedButton(onClick = { point = true }) { Text("Guardar punto") }; OutlinedButton(onClick = { ui.mode = CodeMode.REVIEW; ui.selected.clear(); ui.selected += list!!.take(6).map { it.path }; ui.goal = "Revisa los cambios de estos archivos"; ui.section = CodeSection.AGENT }) { Text("Pedir revisión") } } } }
        items(list.orEmpty(), key = { it.path }) { c -> Row(verticalAlignment = Alignment.Top) { if (p.repo.isNotEmpty()) Checkbox(c.path in chosen, { if (it) chosen += c.path else chosen -= c.path }); DiffCard(c) { Row { if (c.after != null) TextButton(onClick = { ui.open(c.path, c.hunks.firstOrNull()?.newStart ?: 1) }) { Text("Editar") }; TextButton(onClick = { discard = c.path }) { Text("Descartar", color = Alert) } } } } }
    }
    if (publish) PublishDialog(ui, p, chosen.toSet()) { publish = false }
    if (point) AskText("Guardar punto de restauración", "Antes de seguir", { point = false }) { t -> ui.work("Guardando…") { ui.projects.checkpoint(p, t); ui.say("Punto guardado") } }
    discard?.let { d -> ConfirmDialog("Descartar cambios", "«$d» vuelve a como estaba. Puedes recuperarlo en Historial.", "Descartar", { discard = null }) { ui.work("Descartando…") { ui.projects.discard(p, d) } } }
}

// --- Terminal, pruebas ---

@Composable
internal fun CodeTerminalPane(ui: CodeUi, p: CodeProject) {
    var line by rememberSaveable { mutableStateOf("") }; val review = remember(line) { if (line.isBlank()) null else CodeCommands.review(line) }; val runs by remember(p.id) { ui.graph.codeDao.runs(p.id) }.collectAsStateWithLifecycle(emptyList()); var confirm by remember { mutableStateOf<Review.Accepted?>(null) }; var tools by remember { mutableStateOf<Map<String, String?>?>(null) }; var bring by remember { mutableStateOf<List<FileChange>?>(null) }; var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val missing = ui.engine.termux.ready()
    fun go(r: Review.Accepted) { if (ui.busy.isNotEmpty()) return; ui.busy = "Ejecutando en Termux…"; ui.message = null; job = ui.scope.launch { try { ui.engine.command(p, r) } catch (e: kotlinx.coroutines.CancellationException) { ui.say("Orden detenida"); throw e } catch (e: Exception) { ui.message = e.message; ui.bad = true } finally { ui.busy = ""; job = null } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        missing?.let { item { NexusCard(highlight = true) { Text("Termux"); Hint(it, Amber2) } } }
        item { NexusCard {
            OutlinedTextField(line, { line = it }, Modifier.fillMaxWidth(), label = { Text("Orden, dentro de ${p.name}") }, textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace), singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            when (review) { is Review.Rejected -> Hint("No se puede ejecutar: ${review.reason}", Alert); is Review.Accepted -> { Hint("Riesgo ${review.risk.label.lowercase()}: ${review.explanation}", if (review.risk == Risk.HIGH) Alert else Accent); Button(enabled = missing == null && ui.busy.isEmpty(), onClick = { if (review.risk == Risk.LOW && !p.external) go(review) else confirm = review }) { Text("Ejecutar") } }; null -> Hint("NEXUS copia el proyecto a Termux, sin claves, y ejecuta ahí. Una orden cada vez, sin tuberías ni «;».") }
            if (job != null) OutlinedButton(onClick = { job?.cancel() }) { Text("Detener", color = Alert) }
            Wrap { OutlinedButton(enabled = missing == null && ui.busy.isEmpty(), onClick = { ui.work("Consultando…") { tools = ui.engine.termux.tools() } }) { Text("Herramientas instaladas") }; OutlinedButton(enabled = missing == null && ui.busy.isEmpty(), onClick = { ui.work("Mirando qué cambió en Termux…") { val w = ui.projects.of(p.id).workspace; val l = ui.engine.termux.bring(p.id, w, ui.projects.exclusions(p)); if (l.isEmpty()) ui.say("Nada distinto en Termux") else bring = l.map { (f, t) -> FileChange(f, w.textOrNull(f), t) } } }) { Text("Traer cambios") } }
        } }
        tools?.let { t -> item { NexusCard { t.forEach { (n, x) -> Text("${if (x == null) "✗" else "✓"} $n  ${x ?: "no instalado: pkg install ${PACKAGE[n] ?: n}"}", color = if (x == null) Mist else Good, style = MaterialTheme.typography.bodySmall) } } } }
        items(runs.filter { it.kind == CodeEngine.COMMAND }, key = { it.id }) { r -> RunCard(ui, p, r) }
    }
    confirm?.let { r -> ConfirmDialog("Ejecutar en Termux", "${(listOf(r.program) + r.args).joinToString(" ")}\n\n${r.explanation}." + if (p.external) "\n\nEste código es de otra persona: revísalo antes." else "", "Ejecutar", { confirm = null }) { go(r) } }
    bring?.let { l -> AlertDialog(onDismissRequest = { bring = null }, title = { Text("Cambios de Termux") }, text = { LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { items(l) { DiffCard(it) } } }, confirmButton = { TextButton(onClick = { val x = l; bring = null; ui.work("Guardando…") { ui.projects.apply(p, x, "Cambios traídos de Termux"); ui.say("${x.size} archivos actualizados") } }) { Text("Traer") } }, dismissButton = { TextButton(onClick = { bring = null }) { Text("Cancelar") } }) }
}
private val PACKAGE = mapOf("node" to "nodejs", "java" to "openjdk-17", "go" to "golang", "rustc" to "rust")

@Composable
internal fun RunCard(ui: CodeUi, p: CodeProject, r: com.nexus.os.data.CodeRun, extra: @Composable () -> Unit = {}) {
    var open by rememberSaveable(r.id) { mutableStateOf(r.ok == false) }
    NexusCard(Modifier.clickable { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(when (r.ok) { null -> "…"; true -> "✓"; else -> "✗" }, color = when (r.ok) { null -> Rose; true -> Good; else -> Alert }); Text(r.title, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 2); Text("${r.seconds} s", color = Mist, style = MaterialTheme.typography.bodySmall) }
        if (r.kind != CodeEngine.COMMAND && r.passed != null) Hint("${r.passed} pasan, ${r.failed ?: 0} fallan", if ((r.failed ?: 0) > 0) Alert else Accent)
        if (open) { SelectionContainer { Text(r.detail, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }; extra(); if (r.ok == false && r.kind != CodeEngine.COMMAND) Button(onClick = { ui.work("Reuniendo el error…") { val (g, f) = ui.engine.fixRequest(p) ?: error("Ya no hay un error guardado"); ui.goal = g; ui.mode = CodeMode.DEBUG; ui.selected.clear(); ui.selected += f; ui.section = CodeSection.AGENT } }) { Text("Corregir con el agente") } }
        Hint("Hace ${Ago.text(System.currentTimeMillis() - r.at)}")
    }
}

@Composable
internal fun TestsPane(ui: CodeUi, p: CodeProject) {
    val v by ui.projects.version.collectAsStateWithLifecycle(); val plan by produceState("Mirando…", p.id, v) { value = runCatching { ui.engine.testPlan(p) }.getOrDefault("") }; val runs by remember(p.id) { ui.graph.codeDao.runs(p.id) }.collectAsStateWithLifecycle(emptyList()); var ask by remember { mutableStateOf(false) }
    fun go() = ui.work("Probando…") { val r = ui.engine.tests(p); ui.say(if (r.ok == true) "Las pruebas pasan" else "Hay pruebas que fallan"); ui.bad = r.ok != true }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard(highlight = true) { Text("Pruebas"); Hint(plan); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = ui.busy.isEmpty(), onClick = { if ("Termux" in plan || p.external) ask = true else go() }) { Text("Probar") }; OutlinedButton(onClick = { ui.goal = "Escribe pruebas para lo más importante de este proyecto"; ui.mode = CodeMode.AGENT; ui.section = CodeSection.AGENT }) { Text("Escribir pruebas") } } } }
        item { NexusCard { Text("Revisar la sintaxis de todo"); Hint("En el teléfono, sin gastar. No equivale a compilar."); OutlinedButton(enabled = ui.busy.isEmpty(), onClick = { ui.work("Revisando…") { val w = ui.projects.of(p.id); val bad = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { w.index.files().mapNotNull { f -> runCatching { com.nexus.os.core.code.Checker.check(f.path, w.workspace.text(f.path)) }.getOrDefault(emptyList()).firstOrNull { it.error }?.let { f.path to it } } }; if (bad.isEmpty()) ui.say("Sin errores a simple vista en ${w.index.files().size} archivos") else { ui.message = "${bad.size} archivos con errores: ${bad.take(4).joinToString("; ") { "${it.first}, ${it.second}" }}"; ui.bad = true } } }) { Text("Revisar") } } }
        items(runs.filter { it.kind == CodeEngine.TESTS }, key = { it.id }) { RunCard(ui, p, it) }
    }
    if (ask) ConfirmDialog("Ejecutar las pruebas", "$plan. Ejecuta código del proyecto en tu teléfono." + if (p.external) "\n\nEste código es de otra persona: revísalo antes." else "", "Probar", { ask = false }) { go() }
}

// --- Historial ---

@Composable
internal fun HistoryPane(ui: CodeUi, p: CodeProject) {
    val points by remember(p.id) { ui.graph.codeDao.points(p.id) }.collectAsStateWithLifecycle(emptyList()); val notes by remember(p.id) { ui.graph.codeDao.notes(p.id) }.collectAsStateWithLifecycle(emptyList()); var restore by remember { mutableStateOf<com.nexus.os.data.CodePoint?>(null) }; var kind by remember { mutableStateOf(NoteKind.GOAL) }; var note by remember { mutableStateOf("") }; var editing by remember { mutableStateOf<com.nexus.os.data.CodeNote?>(null) }; var docs by remember { mutableStateOf<List<FileChange>?>(null) }; var tab by rememberSaveable { mutableStateOf(0) }; val context = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Chips { FilterChip(tab == 0, { tab = 0 }, { Text("Puntos de restauración") }); FilterChip(tab == 1, { tab = 1 }, { Text("Memoria del proyecto") }) } }
        if (tab == 0) { if (points.isEmpty()) item { Hint("Se guarda uno antes de cada cambio del agente, y al mover o borrar.") }
            itemsIndexed(points, key = { _, x -> x.id }) { _, x -> NexusCard { Text(x.label); Hint("${dateTime(x.at)} · ${many(x.files.lines().size, "archivo", "archivos")}: ${x.files.lines().take(3).joinToString { it.removePrefix("+").substringAfterLast('/') }}"); OutlinedButton(onClick = { restore = x }) { Text("Restaurar") } } } }
        else {
            item { NexusCard { Chips { NoteKind.entries.filter { it != NoteKind.CHANGE }.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) } }; OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), placeholder = { Text("Algo que el agente deba saber siempre") }); Button(enabled = note.isNotBlank(), onClick = { ui.work("Guardando…") { ui.projects.note(p, kind, note); note = "" } }) { Text("Guardar") }; Hint("Se guarda en el teléfono. El agente recibe solo un resumen corto. Las claves se ocultan.")
                Wrap { OutlinedButton(onClick = { ui.work("Preparando…") { val d = ui.projects.docs(p); if (d.isEmpty()) ui.say("Los documentos ya están al día") else docs = d } }) { Text("Actualizar documentos") }; OutlinedButton(enabled = notes.isNotEmpty(), onClick = { copy(context, notes.joinToString("\n") { n -> "${NoteKind.entries.firstOrNull { it.name == n.kind }?.label}: ${n.text}" }); ui.say("Memoria copiada") }) { Text("Exportar") } } } }
            items(notes, key = { "n${it.id}" }) { n -> NexusCard(Modifier.clickable { editing = n }) { Text(NoteKind.entries.firstOrNull { it.name == n.kind }?.label.orEmpty(), color = Accent, style = MaterialTheme.typography.labelMedium); Text(n.text); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Hint(dateTime(n.at)); TextButton(onClick = { ui.scope.launch { ui.graph.codeDao.deleteNote(n.id) } }) { Text("Borrar", color = Alert) } } } }
        }
    }
    restore?.let { x -> ConfirmDialog("Restaurar", "${many(x.files.lines().size, "archivo", "archivos")} vuelven a como estaban antes de «${x.label}». Lo de ahora se guarda como otro punto.", "Restaurar", { restore = null }) { ui.work("Restaurando…") { ui.say("Restaurado: " + many(ui.projects.restore(p, x.id), "archivo", "archivos")) } } }
    editing?.let { n -> AskText("Editar", n.text, { editing = null }) { t -> ui.scope.launch { ui.graph.codeDao.editNote(n.id, com.nexus.os.core.code.CodeRedactor.redact(t)) } } }
    docs?.let { l -> AlertDialog(onDismissRequest = { docs = null }, title = { Text("Documentos de continuidad") }, text = { LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { item { Hint("Solo se escribe en una zona marcada. Lo que ya hubiera en esos archivos no cambia.") }; items(l) { DiffCard(it) } } }, confirmButton = { TextButton(onClick = { val x = l; docs = null; ui.work("Escribiendo…") { ui.projects.apply(p, x, "Documentos de continuidad"); ui.say("${x.size} documentos al día") } }) { Text("Escribir") } }, dismissButton = { TextButton(onClick = { docs = null }) { Text("Cancelar") } }) }
}
