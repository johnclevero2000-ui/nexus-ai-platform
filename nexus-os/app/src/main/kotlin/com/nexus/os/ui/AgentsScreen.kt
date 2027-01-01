package com.nexus.os.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab as MaterialTab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.agents.AgentAsk
import com.nexus.os.agents.AgentCommand
import com.nexus.os.agents.AgentEngine
import com.nexus.os.agents.AgentForm
import com.nexus.os.agents.AgentPlan
import com.nexus.os.agents.AgentSettings
import com.nexus.os.agents.AgentTicket
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.agents.AgentCatalog
import com.nexus.os.core.agents.AgentModes
import com.nexus.os.core.agents.AgentPower
import com.nexus.os.core.agents.AgentResource
import com.nexus.os.core.agents.AgentStatus
import com.nexus.os.core.agents.ChargeStatus
import com.nexus.os.core.agents.Micros
import com.nexus.os.core.ai.ModelSelector
import com.nexus.os.core.util.clip
import com.nexus.os.data.AgentMemory
import com.nexus.os.data.AgentProject
import com.nexus.os.data.AgentTask
import com.nexus.os.data.RadarList
import com.nexus.os.data.RadarRow
import com.nexus.os.data.UsageTotal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pe.nexus.agents.Agents

private val Wait = Warn
private enum class AgentTab(val label: String) { ASK("Consultar"), ALL("Especialistas"), MEMORY("Memoria"), PAST("Historial"), SETTINGS("Ajustes") }
private fun money(micros: Long) = AiEngine.usd(Micros.usd(micros))
private fun name(id: String) = AgentCatalog.name(id)

@Stable
class AgentsUi(val graph: AppGraph, val scope: CoroutineScope) {
    var busy by mutableStateOf(""); var message by mutableStateOf<String?>(null); var bad by mutableStateOf(false)
    val engine get() = graph.agents; val tools get() = graph.agentTools
    fun work(what: String, f: suspend () -> Unit) { if (busy.isNotEmpty()) return; busy = what; message = null; bad = false
        scope.launch { try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message ?: "No se pudo completar"; bad = true } finally { busy = "" } } }
    fun say(t: String) { message = t; bad = false }
}

@Composable
fun AgentsScreen(graph: AppGraph, onBack: () -> Unit) {
    val scope = rememberCoroutineScope(); val ui = remember { AgentsUi(graph, scope) }; val s by graph.agentSettings.flow.collectAsStateWithLifecycle()
    if (!s.enabled) { ScreenHeader("Agentes", onBack); Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { NexusCard { SwitchRow("NEXUS AGENTS", "Está apagado. El resto de NEXUS funciona igual y tus datos siguen guardados", false) { graph.agentSettings.update { it.copy(enabled = true) } } } }; return }
    var tab by rememberSaveable { mutableStateOf(AgentTab.ASK) }; val project by produceState<AgentProject?>(null, s.active) { value = graph.agents.project(); graph.agents.dao.projects().collect { l -> value = l.firstOrNull { it.id == value?.id } ?: l.firstOrNull() ?: graph.agents.project() } }
    val settings = tab == AgentTab.SETTINGS; val leave = { ui.message = null; tab = AgentTab.ASK }
    BackHandler(enabled = tab != AgentTab.ASK, onBack = leave)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (settings) "Ajustes de Agentes" else "Agentes", if (settings) leave else onBack) { if (!settings) IconButton(onClick = { ui.message = null; tab = AgentTab.SETTINGS }) { Icon(Icons.Rounded.Settings, "Ajustes de Agentes", tint = Ink) } }
        if (!settings) Tabs(AgentTab.entries.dropLast(1).map { it.label }, tab.ordinal) { tab = AgentTab.entries[it]; ui.message = null }
        if (ui.busy.isNotEmpty()) { LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp)); Text(ui.busy, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = Accent, style = MaterialTheme.typography.bodySmall) }
        ui.message?.let { m -> Notice(m.clip(1_500), ui.bad, Modifier.padding(horizontal = 20.dp, vertical = 6.dp).heightIn(max = 260.dp), close = { ui.message = null }) }
        val p = project ?: return@Column
        when (tab) {
            AgentTab.ASK -> AskPane(ui, p, s)
            AgentTab.ALL -> CatalogPane(ui) { id, example -> ui.engine.form.update { it.copy(manual = id, question = example ?: it.question) }; tab = AgentTab.ASK }
            AgentTab.MEMORY -> MemoryPane(ui, p)
            AgentTab.PAST -> PastPane(ui, p)
            AgentTab.SETTINGS -> SettingsPane(ui, p, s)
        }
    }
}

// --- Consultar ---

@Composable
private fun AskPane(ui: AgentsUi, p: AgentProject, s: AgentSettings) {
    val live by ui.engine.live.collectAsStateWithLifecycle(); val ask by ui.engine.ask.collectAsStateWithLifecycle(); val f by ui.engine.form.collectAsStateWithLifecycle()
    var plan by remember { mutableStateOf<AgentPlan?>(null) }; var why by remember { mutableStateOf("") }; var picking by remember { mutableStateOf(false) }; var code by remember { mutableStateOf(false) }; var radar by remember { mutableStateOf(false) }; var web by remember { mutableStateOf(false) }
    LaunchedEffect(f, s, p, live.running) { if (f.question.isBlank()) { plan = null; why = ""; return@LaunchedEffect }; delay(350); try { plan = ui.engine.prepare(f, s.mode); why = "" } catch (e: CancellationException) { throw e } catch (e: Exception) { plan = null; why = e.message.orEmpty() } }
    val context = LocalContext.current
    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) ui.work("Leyendo el documento en el teléfono…") { ui.tools.document(u, displayName(context, u)) } }

    // Una pregunta nueva o el final de la tarea quedan arriba: si estabas más abajo, no los verías.
    val list = rememberLazyListState(); LaunchedEffect(ask, live.running) { if (live.taskId != 0L) list.animateScrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (live.taskId != 0L) item(key = "estado") { LiveCard(ui, live) }
        ask?.let { a -> item(key = "permiso") { when (a) { is AgentAsk.Start -> StartCard(ui, a); is AgentAsk.Transfer -> TransferCard(ui, a) } } }
        if (live.taskId != 0L && !live.running) item(key = "respuesta") { val t by produceState<AgentTask?>(null, live) { value = ui.engine.dao.task(live.taskId) }; t?.let { ResultCard(ui, it, live.draft.takeIf { d -> d.isNotEmpty() && live.status !in setOf(AgentStatus.DONE, AgentStatus.LOCAL) }, live.draftFrom, { ui.engine.clear(); ui.engine.form.update { x -> x.copy(question = it.question, better = true) } }) { q -> ui.engine.clear(); ui.engine.form.value = AgentForm(q) } } }
        if (!live.running) {
            item(key = "consulta") { NexusCard(highlight = live.taskId == 0L) {
                ProjectPicker(ui, p)
                OutlinedTextField(f.question, { t -> ui.engine.form.update { it.copy(question = t, better = false) } }, Modifier.fillMaxWidth(), placeholder = { Text("Qué necesitas resolver") }, minLines = 3, maxLines = 12)
                if (f.question.isBlank()) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Prepara el IPERC de instalaciones eléctricas", "Depura un algoritmo en Python para una app Android", "Calcula el margen de ganancia de mi tienda").forEach { x -> Suggestion(x) { ui.engine.form.update { it.copy(question = x) } } } }
                FlowButtons { Agents.Mode.entries.forEach { m -> FilterChip(s.mode == m, { ui.graph.agentSettings.update { it.copy(mode = m) } }, { Text(AgentModes.label(m)) }) } }; Hint(AgentModes.detail(s.mode))
                Who(f, plan, s.mode, { id -> ui.engine.form.update { it.copy(manual = id) } }) { picking = true }
            } }
            plan?.takeIf { it.mode != Agents.Mode.LOCAL }?.let { x ->
                item(key = "material") { NexusCard { Text("Material para la consulta", fontWeight = FontWeight.Bold)
                    val can = AgentResource.forTeam(x.team, ui.engine.grants(p)).filter { !it.action }
                    if (f.pieces.isEmpty() && can.isEmpty()) Hint("Estos especialistas trabajan solo con lo que escribas.")
                    f.pieces.forEach { m -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(m.title); Hint("${m.text.length} caracteres" + (if (m.cut) ", recortado" else "") + if (m.suspicious) ". Traía frases que intentan dar órdenes a la IA: se quitaron" else "", if (m.suspicious) Alert else Mist) }; TextButton(onClick = { ui.engine.form.update { it.copy(pieces = it.pieces - m) } }) { Text("Quitar") } } }
                    if (can.isNotEmpty()) FlowButtons { can.forEach { r -> OutlinedButton(enabled = ui.busy.isEmpty(), onClick = { when (r) { AgentResource.CODE -> code = true; AgentResource.RADAR -> radar = true; AgentResource.WEB -> web = true; AgentResource.DOCUMENT -> document.launch(arrayOf("text/*", "application/pdf", "image/*", "application/json")); AgentResource.USAGE -> ui.work("Sumando…") { ui.tools.usage() }; AgentResource.TERMUX -> ui.work("Consultando Termux…") { ui.tools.tools() }; else -> Unit } }) { Text(r.label) } } }
                    val seen = x.out.flatMap { it.memories }.distinctBy { it.id }
                    if (seen.isNotEmpty() || f.without.isNotEmpty()) { Hint("Recuerdos que se enviarán. Toca uno para dejarlo fuera esta vez."); FlowButtons { seen.forEach { m -> FilterChip(true, { ui.engine.form.update { it.copy(without = it.without + m.id) } }, { Text(m.text.clip(40)) }) }; if (f.without.isNotEmpty()) TextButton(onClick = { ui.engine.form.update { it.copy(without = emptySet()) } }) { Text("Volver a incluir ${f.without.size}") } } }
                } }
            }
            item(key = "coste") { NexusCard {
                plan?.let { x -> if (x.mode != Agents.Mode.LOCAL) { Fact("Proveedor", AgentEngine.PROVIDER); Models(x); Fact("Costaría como máximo", if (x.maxMicros < 0) null else money(x.maxMicros), "Precio desconocido: no se envía"); Fact("Tope de la tarea", money(x.capMicros)) }; if (x.filtered) Hint("Oculté datos privados o claves de tu consulta. Verás el texto exacto antes de enviarlo.", Wait); x.notes.forEach { Hint(it, Wait) } }
                if (s.mode != Agents.Mode.LOCAL && s.model == null) { Text("Qué modelo usar", style = MaterialTheme.typography.labelMedium); FlowButtons { AgentPower.entries.forEach { w -> FilterChip(s.power == w, { ui.engine.form.update { it.copy(better = false) }; ui.graph.agentSettings.update { it.copy(power = w) } }, { Text(w.label) }) } }; Hint(if (f.better) "Esta vez, el mayor. La siguiente vuelve a lo que tengas marcado." else s.power.detail) }
                if (why.isNotEmpty()) Hint(why, Alert)
                Button(enabled = plan != null && ui.busy.isEmpty(), onClick = { ui.work("Preparando…") { ui.engine.start(); if (s.mode == Agents.Mode.LOCAL) ui.engine.form.update { it.copy(manual = null) } } }) { Text(if (s.mode == Agents.Mode.LOCAL) "Elegir sin IA" else "Continuar") }
                if (s.mode != Agents.Mode.LOCAL) Hint("Todavía no se envía nada: primero verás qué sale del teléfono.")
            } }
        }
    }
    if (picking) AlertDialog(onDismissRequest = { picking = false }, title = { Text("Elegir especialista") }, text = { var q by remember { mutableStateOf("") }; Column { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar") }, singleLine = true); LazyColumn(Modifier.heightIn(max = 380.dp)) { items(AgentCatalog.search(q), key = { it.id }) { a -> Column(Modifier.fillMaxWidth().clickable { ui.engine.form.update { it.copy(manual = a.id) }; picking = false }.padding(vertical = 8.dp)) { Text(a.name); Hint(a.area) } } } } }, confirmButton = { TextButton(onClick = { picking = false }) { Text("Cerrar") } })
    if (code) CodeDialog(ui, f.question) { code = false }
    if (radar) RadarDialog(ui) { radar = false }
    if (web) AskText("Buscar fuentes en internet", f.question.clip(120), { web = false }, "Estas palabras sí salen hacia un buscador. No usa IA.") { t -> ui.work("Buscando y leyendo páginas…") { ui.tools.web(t) } }
}

private fun displayName(c: android.content.Context, u: Uri): String = runCatching { c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: "documento.txt"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowButtons(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Who(f: AgentForm, plan: AgentPlan?, mode: Agents.Mode, choose: (String?) -> Unit, more: () -> Unit) {
    if (plan == null) { if (f.manual != null) Row(verticalAlignment = Alignment.CenterVertically) { Text("Elegido por ti: ${name(f.manual)}", Modifier.weight(1f), color = Accent); TextButton(onClick = { choose(null) }) { Text("Automático") } }; return }
    if (mode == Agents.Mode.LOCAL) { Text("Encaja: ${plan.candidates.take(3).joinToString { name(it) }}", color = Accent) } else { Text(if (f.manual == null) "El director eligió" else "Elegido por ti", color = Mist, style = MaterialTheme.typography.labelMedium); plan.team.forEachIndexed { i, x -> Text("${i + 1}. ${name(x)}" + if (i > 0) " — revisa lo anterior" else "", color = Accent) } }
    // Los que ya salen arriba no se repiten.
    val others = (if (mode == Agents.Mode.LOCAL) plan.candidates.drop(3) else plan.candidates - plan.team.toSet()).take(3)
    if (f.manual == null && others.isNotEmpty()) Hint("También podría empezar otro:")
    FlowButtons { if (f.manual != null) FilterChip(false, { choose(null) }, { Text("Automático") }); others.forEach { x -> FilterChip(false, { choose(x) }, { Text(name(x)) }) }; FilterChip(false, more, { Text("Elegir otro…") }) }
}

@Composable
private fun ProjectPicker(ui: AgentsUi, p: AgentProject) { val all by remember { ui.engine.dao.projects() }.collectAsStateWithLifecycle(emptyList()); var open by remember { mutableStateOf(false) }; var new by remember { mutableStateOf(false) }
    Box { TextButton(onClick = { open = true }) { Text("Proyecto: ${p.name}  ▾") }
        DropdownMenu(open, { open = false }) { all.forEach { x -> DropdownMenuItem({ Text(x.name) }, { open = false; ui.work("Cambiando…") { ui.engine.select(x.id) } }) }; DropdownMenuItem({ Text("Nuevo proyecto…") }, { open = false; new = true }) } }
    if (new) AskText("Nuevo proyecto", "", { new = false }, "Cada proyecto tiene sus recuerdos y permisos. No se mezclan.") { t -> ui.work("Creando…") { ui.engine.createProject(t) } }
}

@Composable
private fun LiveCard(ui: AgentsUi, l: com.nexus.os.agents.AgentLive) = NexusCard(highlight = l.running) {
    Text(l.status.label.uppercase(), color = when (l.status) { AgentStatus.DONE, AgentStatus.LOCAL -> Good; AgentStatus.RUNNING -> Accent; AgentStatus.WAITING -> Wait; else -> Alert }, fontWeight = FontWeight.Bold); Text(l.question.clip(240))
    if (l.mode != Agents.Mode.LOCAL) { Text(l.team.joinToString("  →  ") { (if (it == l.current && l.running) "● " else "") + name(it) }, color = Mist, style = MaterialTheme.typography.bodyMedium)
        Hint("${AgentModes.label(l.mode)} · ${AgentEngine.PROVIDER} · ${l.model}\nGastado ${money(l.spentMicros)} de ${money(l.capMicros)}" + if (l.heldMicros > 0) " · reservado ${money(l.heldMicros)}" else "") }
    if (l.problem.isNotEmpty()) Hint(l.problem, Alert); if (l.streaming.isNotEmpty()) Text(l.streaming.takeLast(600), style = MaterialTheme.typography.bodyMedium)
    if (l.running) StopButton { ui.engine.stop() }
}

@Composable
private fun StartCard(ui: AgentsUi, a: AgentAsk.Start) = NexusCard(highlight = true) { val x = a.plan; var open by remember(a) { mutableStateOf("") }
    Text("¿ENVIAR ESTA CONSULTA?", color = Wait, fontWeight = FontWeight.Bold); Models(x); Hint("Sale del teléfono hacia ${AgentEngine.PROVIDER}. Como máximo ${money(x.maxMicros)}; la tarea se detiene en ${money(x.capMicros)}.")
    Text("Tu consulta, tal como saldrá:", style = MaterialTheme.typography.labelMedium); SelectionContainer { Text(x.question) }
    x.out.forEachIndexed { i, o -> Column(Modifier.fillMaxWidth().clickable { open = if (open == o.agent) "" else o.agent }.padding(vertical = 4.dp)) { Text("${i + 1}. ${name(o.agent)}", color = Accent); Hint((AgentCatalog.find(o.agent)?.output.orEmpty()) + "\n" + if (o.context.isEmpty()) "No recibe nada más de ti." else "Recibe ${o.context.length} caracteres más. Toca para leerlos."); if (open == o.agent && o.context.isNotEmpty()) SelectionContainer { Text(o.context, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) } } }
    if (x.team.size > 1) Hint("Antes de pasar el borrador de uno a otro te lo enseñaré."); Hint("Esto solo permite consultar. No autoriza ninguna acción en tu teléfono.")
    FlowButtons { Button(onClick = { ui.engine.reply(a, true) }) { Text("Autorizar y consultar") }; OutlinedButton(onClick = { ui.engine.reply(a, false) }) { Text("No enviar") } }
}

@Composable
private fun TransferCard(ui: AgentsUi, a: AgentAsk.Transfer) = NexusCard(highlight = true) {
    Text("¿PASAR ESTE BORRADOR?", color = Wait, fontWeight = FontWeight.Bold); Text("De ${name(a.from)} a ${name(a.to)}"); SelectionContainer { Text(a.text, style = MaterialTheme.typography.bodyMedium) }
    FlowButtons { Button(onClick = { ui.engine.reply(a, true) }) { Text("Pasar el borrador") }; OutlinedButton(onClick = { ui.engine.reply(a, false) }) { Text("Detener aquí") } }
}

/** Qué modelo atiende a cada uno y por qué. */
@Composable
private fun Models(x: AgentPlan) {
    if (x.picks.map { it.model.id }.distinct().size == 1) { Fact("Modelo", x.picks[0].model.id); x.picks.firstOrNull { it.why.isNotEmpty() }?.let { Hint("Modelo mayor: ${it.why}.") } }
    else x.picks.forEach { p -> Fact(name(p.agent), p.model.id + if (p.why.isEmpty()) " (económico)" else " (mayor: ${p.why})") }
}

// --- Respuesta ---

@Composable
private fun ResultCard(ui: AgentsUi, t: AgentTask, draft: String?, from: String, better: (() -> Unit)?, again: (String) -> Unit) {
    val bigger by produceState<String?>(null, t) { value = ui.engine.bigger(t) }
    val context = LocalContext.current; val text = t.answer.ifEmpty { draft.orEmpty() }; val lead = from.ifEmpty { t.team.split(',').last() }; var task by remember(t) { mutableStateOf(t) }
    var commands by remember(t) { mutableStateOf<List<AgentCommand>>(emptyList()) }; var phone by remember(t) { mutableStateOf<AgentTicket?>(null) }; var patch by remember(t) { mutableStateOf<AgentTicket?>(null) }; var confirm by remember { mutableStateOf<AgentTicket?>(null) }; var save by remember { mutableStateOf(false) }; var output by remember(t) { mutableStateOf("") }
    suspend fun load() { ui.engine.dao.task(t.id)?.let { task = it }; commands = ui.tools.commands(task); phone = ui.tools.phone(task); patch = if (task.answer.isNotEmpty() && task.mode != Agents.Mode.LOCAL.name) ui.tools.patch(task) else null }
    LaunchedEffect(t) { load() }
    NexusCard {
        if (text.isNotEmpty()) { Text(if (t.mode == Agents.Mode.LOCAL.name) "SELECCIÓN LOCAL" else if (t.answer.isEmpty()) "BORRADOR DE ${name(lead).uppercase()} · INCOMPLETO" else "PROPUESTA DE LA IA · SIN VERIFICAR", color = Wait, style = MaterialTheme.typography.labelMedium); SelectionContainer { Text(text) }; if (t.answer.isEmpty()) Hint("Este borrador no se guarda. Cópialo si lo necesitas.") }
        FlowButtons { if (text.isNotEmpty()) OutlinedButton(onClick = { copy(context, text); ui.say("Copiado") }) { Text("Copiar") }; if (text.isNotEmpty() && t.mode != Agents.Mode.LOCAL.name) OutlinedButton(onClick = { save = true }) { Text("Guardar en memoria") }; patch?.let { x -> OutlinedButton(onClick = { confirm = x }) { Text("Llevar a CODE") } }; phone?.let { x -> OutlinedButton(onClick = { confirm = x }) { Text("Hacerlo en pantalla") } }; if (bigger != null && better != null) OutlinedButton(onClick = better) { Text("Repetir con un modelo mayor") }; TextButton(onClick = { again(t.question) }) { Text("Nueva consulta") } }
        if (commands.isNotEmpty()) { Text("Órdenes que propone", fontWeight = FontWeight.Bold); commands.forEach { c -> Text(c.line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium); Hint(c.why, if (c.ticket == null) Alert else Mist); c.ticket?.let { x -> TextButton(onClick = { confirm = x }) { Text("Revisar y ejecutar") } } } }
        if (output.isNotEmpty()) SelectionContainer { Text(output.takeLast(3_000), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        if (task.actions.isNotEmpty()) { Text("LO QUE SE HIZO", color = Accent, style = MaterialTheme.typography.labelMedium); Hint(task.actions) }
    }
    confirm?.let { x -> ConfirmDialog(when (x.resource) { AgentResource.COMMAND -> "Ejecutar en Termux"; AgentResource.PHONE -> "Controlar la pantalla"; else -> x.title }, (if (x.resource == AgentResource.PATCH) "" else "${x.title}\n\n") + x.effect, "Confirmar", { confirm = null; ui.scope.launch { load() } }) { ui.work("Un momento…") { val r = ui.tools.run(x); if (x.resource == AgentResource.COMMAND) output = r else ui.say(r); load() } } }
    if (save) RememberDialog(ui, lead, text.clip(AgentEngine.MAX_MEMORY)) { save = false }
}

@Composable
private fun RememberDialog(ui: AgentsUi, agent: String, initial: String, close: () -> Unit) { var t by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = close, title = { Text("Recordar para ${name(agent)}") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(t, { t = it.take(AgentEngine.MAX_MEMORY) }, Modifier.fillMaxWidth().heightIn(max = 320.dp)); Hint("${t.length} de ${AgentEngine.MAX_MEMORY}. Deja solo lo importante. Es privado de este especialista y de este proyecto.") } },
        confirmButton = { TextButton(enabled = t.isNotBlank(), onClick = { close(); ui.work("Guardando…") { ui.engine.remember(ui.engine.project(), agent, t); ui.say("Guardado en la memoria de ${name(agent)}") } }) { Text("Guardar") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

// --- Elegir material ---

@Composable
private fun CodeDialog(ui: AgentsUi, question: String, close: () -> Unit) { val all by produceState<Result<Pair<String, List<String>>>?>(null) { value = runCatching { ui.tools.codeFiles() } }; var q by remember { mutableStateOf("") }; val on = remember { mutableStateListOf<String>() }
    AlertDialog(onDismissRequest = close, title = { Text(all?.getOrNull()?.first?.let { "Archivos de $it" } ?: "Archivos de CODE") }, text = { Column { all?.exceptionOrNull()?.let { Hint(it.message.orEmpty(), Alert) }; all?.getOrNull()?.second?.let { l -> OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar") }, singleLine = true); Hint("Hasta cuatro. Las claves y los archivos secretos no aparecen."); LazyColumn(Modifier.heightIn(max = 340.dp)) { items(l.filter { q.isBlank() || q.lowercase() in it.lowercase() }.take(200)) { f -> Row(Modifier.fillMaxWidth().clickable { if (f in on) on -= f else if (on.size < 4) on += f }, verticalAlignment = Alignment.CenterVertically) { Checkbox(f in on, null, Modifier.padding(8.dp)); Text(f, style = MaterialTheme.typography.bodyMedium) } } } } } },
        confirmButton = { TextButton(enabled = on.isNotEmpty(), onClick = { val l = on.toList(); close(); ui.work("Preparando el código…") { ui.tools.code(question, l) } }) { Text("Añadir ${on.size}") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

@Composable
private fun RadarDialog(ui: AgentsUi, close: () -> Unit) { var q by remember { mutableStateOf("") }; val rows by produceState(emptyList<RadarRow>(), q) { delay(200); value = runCatching { ui.graph.radarDao.listOnce(RadarList(q = q.trim().split(' ').filter { it.isNotBlank() }, limit = 30).sql()) }.getOrDefault(emptyList()) }; val on = remember { mutableStateListOf<Long>() }
    AlertDialog(onDismissRequest = close, title = { Text("Proyectos del Radar") }, text = { Column { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar en lo guardado") }, singleLine = true); if (rows.isEmpty()) Hint("Nada guardado con eso."); LazyColumn(Modifier.heightIn(max = 340.dp)) { items(rows, key = { it.repo.id }) { r -> val id = r.repo.id; Row(Modifier.fillMaxWidth().clickable { if (id in on) on -= id else if (on.size < 5) on += id }, verticalAlignment = Alignment.CenterVertically) { Checkbox(id in on, null, Modifier.padding(8.dp)); Column { Text(r.repo.fullName); Hint(r.repo.spanish.ifEmpty { r.repo.description }.clip(80)) } } } } } },
        confirmButton = { TextButton(enabled = on.isNotEmpty(), onClick = { val l = on.toList(); close(); ui.work("Preparando…") { ui.tools.projects(l) } }) { Text("Añadir ${on.size}") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

// --- Especialistas ---

@Composable
private fun CatalogPane(ui: AgentsUi, use: (String, String?) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }; var area by rememberSaveable { mutableStateOf("") }; var open by rememberSaveable { mutableStateOf("") }; val list = remember(q, area) { AgentCatalog.search(q, area) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar por nombre, tema o ejemplo") }, singleLine = true); Chips { FilterChip(area.isEmpty(), { area = "" }, { Text("Todos") }); AgentCatalog.areas.forEach { a -> FilterChip(area == a, { area = if (area == a) "" else a }, { Text(a.replaceFirstChar(Char::uppercase)) }) } }; Hint("${list.size} de ${AgentCatalog.all.size}") }
        items(list, key = { it.id }) { a -> NexusCard(Modifier.clickable { open = if (open == a.id) "" else a.id }, highlight = open == a.id) {
            Text(a.name, fontWeight = FontWeight.Bold); Hint(a.area.replaceFirstChar(Char::uppercase), Accent); Text(a.output, style = MaterialTheme.typography.bodyMedium)
            if (open == a.id) { Part("Ejemplo", a.example); Part("Cómo trabaja", a.method); Part("Qué comprueba", a.check); Part("Qué necesita saber", a.inputs.joinToString()); Part("Caso difícil", a.challenge); Part("Puede recibir", AgentResource.entries.filter { AgentResource.allowed(a.id, it, AgentResource.entries.toSet()) }.joinToString { it.label }.ifEmpty { "Solo lo que escribas" })
                if (a.professionalReview) Hint("Es orientación. Lo importante debe validarlo un profesional habilitado: no certifica ni diagnostica.", Wait); var full by remember { mutableStateOf(false) }
                FlowButtons { Button(onClick = { use(a.id, null) }) { Text("Usar") }; OutlinedButton(onClick = { use(a.id, a.example) }) { Text("Probar el ejemplo") }; TextButton(onClick = { full = !full }) { Text("Instrucción completa") } }; if (full) SelectionContainer { Text(Agents.prompt(a.id), style = MaterialTheme.typography.bodySmall) } }
        } }
        if (list.isEmpty()) item { Hint("Ninguno coincide. Escribe tu consulta y el director elegirá.") }
    }
}
@Composable private fun Part(title: String, text: String) = Column { Text(title, color = Mist, style = MaterialTheme.typography.labelMedium); Text(text, style = MaterialTheme.typography.bodyMedium) }

// --- Memoria ---

@Composable
private fun MemoryPane(ui: AgentsUi, p: AgentProject) {
    val all by remember(p.id) { ui.engine.dao.memories(p.id) }.collectAsStateWithLifecycle(emptyList()); val shares by remember(p.id) { ui.engine.dao.shares(p.id) }.collectAsStateWithLifecycle(emptyList()); var editing by remember { mutableStateOf<AgentMemory?>(null) }; var sharing by remember { mutableStateOf<AgentMemory?>(null) }; var deleting by remember { mutableStateOf<AgentMemory?>(null) }; var who by rememberSaveable { mutableStateOf("director") }; var picking by remember { mutableStateOf(false) }; var text by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard { ProjectPicker(ui, p); Hint("Solo se guarda lo que tú escribas o guardes de una respuesta. Cada recuerdo es de un especialista y de este proyecto, hasta que lo compartas."); TextButton(onClick = { picking = true }) { Text("Para: ${name(who)}  ▾") }; OutlinedTextField(text, { text = it.take(AgentEngine.MAX_MEMORY) }, Modifier.fillMaxWidth(), placeholder = { Text("Qué debe recordar") }, minLines = 2); Button(enabled = text.isNotBlank() && ui.busy.isEmpty(), onClick = { ui.work("Guardando…") { ui.engine.remember(p, who, text); text = "" } }) { Text("Guardar") } } }
        if (all.isEmpty()) item { Hint("Todavía no hay recuerdos en «${p.name}».") }
        items(all, key = { it.id }) { m -> val with = shares.filter { it.memoryId == m.id }.map { it.agent }; NexusCard { Text((if (m.pinned) "📌 " else "") + name(m.agent), color = Accent, style = MaterialTheme.typography.labelMedium); Text(m.text); Hint(if (with.isEmpty()) "Privado" else "Compartido con ${with.joinToString { name(it) }}")
            FlowButtons { TextButton(onClick = { editing = m }) { Text("Corregir") }; TextButton(onClick = { ui.work("…") { ui.engine.pin(m, !m.pinned) } }) { Text(if (m.pinned) "Soltar" else "Fijar") }; TextButton(onClick = { sharing = m }) { Text("Compartir") }; TextButton(onClick = { deleting = m }) { Text("Borrar", color = Alert) } } } }
    }
    editing?.let { m -> AskText("Corregir recuerdo", m.text, { editing = null }) { t -> ui.work("Guardando…") { ui.engine.edit(m, t) } } }
    deleting?.let { m -> ConfirmDialog("Borrar recuerdo", m.text.clip(200), "Borrar", { deleting = null }) { ui.work("Borrando…") { ui.engine.dao.deleteMemory(m.id) } } }
    if (picking) Pick(setOf(who), "Para quién", false, { picking = false }) { who = it.firstOrNull() ?: who }
    sharing?.let { m -> Pick(shares.filter { it.memoryId == m.id }.map { it.agent }.toSet(), "Compartir en «${p.name}»", true, { sharing = null }, m.agent) { l -> ui.work("Guardando…") { ui.engine.share(m, l); ui.say(if (l.isEmpty()) "Vuelve a ser privado" else "Compartido con ${l.joinToString { name(it) }}") } } }
}

@Composable
private fun Pick(now: Set<String>, title: String, many: Boolean, close: () -> Unit, except: String = "", done: (Set<String>) -> Unit) { var on by remember { mutableStateOf(now) }; var q by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Column { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar") }, singleLine = true); LazyColumn(Modifier.heightIn(max = 340.dp)) { items(AgentCatalog.search(q).filter { it.id != except }, key = { it.id }) { a -> Row(Modifier.fillMaxWidth().clickable { if (many) on = if (a.id in on) on - a.id else on + a.id else { close(); done(setOf(a.id)) } }, verticalAlignment = Alignment.CenterVertically) { if (many) Checkbox(a.id in on, null, Modifier.padding(8.dp)); Text(a.name, Modifier.padding(vertical = 10.dp)) } } } } },
        confirmButton = { if (many) TextButton(onClick = { close(); done(on) }) { Text("Guardar") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

// --- Historial ---

@Composable
private fun PastPane(ui: AgentsUi, p: AgentProject) { val all by remember(p.id) { ui.engine.dao.tasks(p.id) }.collectAsStateWithLifecycle(emptyList()); val live by ui.engine.live.collectAsStateWithLifecycle(); var open by rememberSaveable { mutableStateOf(0L) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ProjectPicker(ui, p) }; if (all.isEmpty()) item { Hint("Sin consultas en «${p.name}».") }
        items(all, key = { it.id }) { t -> val st = AgentStatus.entries.firstOrNull { it.name == t.status } ?: AgentStatus.ERROR; Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NexusCard(Modifier.clickable { open = if (open == t.id) 0 else t.id }) { Text(t.question.clip(160)); Hint("${dateTime(t.at)} · ${st.label}" + if (t.mode == Agents.Mode.LOCAL.name) "" else " · ${money(t.spentMicros)}"); Hint(t.team.split(',').filter { it.isNotEmpty() }.joinToString(" → ") { name(it) }, Accent); if (t.problem.isNotEmpty()) Hint(t.problem, Alert); if (open == t.id && !(live.running && live.taskId == t.id)) TextButton(onClick = { ui.scope.launch { ui.engine.dao.deleteTask(t.id) } }) { Text("Borrar del historial", color = Alert) } }
            if (open == t.id) ResultCard(ui, t, null, "", { ui.engine.form.value = AgentForm(t.question, better = true); ui.say("Preparada en Consultar con el modelo mayor") }) { q -> ui.engine.form.value = AgentForm(q); ui.say("Consulta copiada a Consultar") } } }
    } }

// --- Ajustes ---

@Composable
private fun SettingsPane(ui: AgentsUi, p: AgentProject, s: AgentSettings) {
    val zero = UsageTotal(0.0, 0, 0, 0); val month by remember { ui.graph.dao.usageOf(AgentSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero); val review by remember { ui.engine.dao.toReview() }.collectAsStateWithLifecycle(emptyList()); val models by ui.graph.catalog.models.collectAsStateWithLifecycle(); val app by ui.graph.settings.flow.collectAsStateWithLifecycle(); var picking by remember { mutableStateOf(false) }; var deleting by remember { mutableStateOf(false) }; val store = ui.graph.agentSettings; val grants = ui.engine.grants(p)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard { SwitchRow("NEXUS AGENTS", "Al apagarlo desaparece de NEXUS. Nada más cambia", s.enabled) { on -> if (ui.engine.live.value.running) ui.engine.stop(); store.update { it.copy(enabled = on) } } } }
        item { NexusCard(highlight = true) { Text("Consumo", fontWeight = FontWeight.Bold); Fact("Este mes", "${AiEngine.usd(month.costUsd)} de ${AiEngine.usd(s.monthlyUsd)}"); Fact("Consultas", "${month.requests}"); Fact("Tokens", "${month.promptTokens} leídos, ${month.completionTokens} escritos"); Fact("Límite de todo NEXUS", "${AiEngine.usd(app.dailyUsd)} al día, ${AiEngine.usd(app.monthlyUsd)} al mes"); Hint("Se aplica siempre el límite más bajo. Elegir especialista no gasta.") } }
        if (review.isNotEmpty()) { item { SectionTitle("Por revisar") }; item { Hint("Estas consultas salieron, pero no llegó su coste. Cuentan por su máximo hasta que las cierres. Mira tu saldo en Consumo y decide.") }
            items(review, key = { it.id }) { c -> NexusCard { Text("${name(c.agent)} · ${dateTime(c.at)}"); Hint("${c.model} · hasta ${money(c.maxMicros)}"); FlowButtons { OutlinedButton(onClick = { ui.work("Guardando…") { ui.engine.resolve(c, true) } }) { Text("Se cobró") }; OutlinedButton(onClick = { ui.work("Guardando…") { ui.engine.resolve(c, false) } }) { Text("No se cobró") } } } } }
        item { NexusCard { Text("Límites de Agents", fontWeight = FontWeight.Bold); Limit("Por consulta completa", listOf(0.005, 0.01, 0.02, 0.05, 0.10), s.taskUsd) { v -> store.update { it.copy(taskUsd = v) } }; Limit("Al mes", listOf(0.20, 0.50, 1.0, 2.0), s.monthlyUsd) { v -> store.update { it.copy(monthlyUsd = v) } } } }
        item { NexusCard(Modifier.clickable { picking = true }) { Text("Modelo", fontWeight = FontWeight.Bold); Text(s.model ?: s.power.label); Hint((if (s.model != null) "Todos los especialistas usan este." else s.power.detail) + (if (models.any { it.quality != null }) " La calidad se compara con las puntuaciones que publica OpenUncensored." else " Todavía no hay puntuaciones de calidad: se elige por precio. Actualiza el catálogo en los Ajustes de NEXUS.") + " Solo OpenUncensored, sin OpenRouter.") } }
        item { NexusCard { ProjectPicker(ui, p); Text("Permisos en «${p.name}»", fontWeight = FontWeight.Bold); AgentResource.entries.forEach { r -> SwitchRow(r.label, r.detail, r in grants) { on -> ui.work("Guardando…") { ui.engine.grant(p, r, on) } } }; Hint("Permitir un recurso no lo usa: cada vez lo pides tú, y cada acción se confirma."); TextButton(onClick = { deleting = true }) { Text("Borrar este proyecto", color = Alert) } } }
    }
    if (deleting) ConfirmDialog("Borrar «${p.name}»", "Se borran sus recuerdos, permisos y consultas guardadas. El consumo anotado se conserva.", "Borrar", { deleting = false }) { ui.work("Borrando…") { ui.engine.deleteProject(p) } }
    if (picking) AlertDialog(onDismissRequest = { picking = false }, title = { Text("Modelo de Agents") }, text = { LazyColumn(Modifier.heightIn(max = 440.dp)) { items(AgentPower.entries, key = { it.name }) { w -> Column(Modifier.fillMaxWidth().clickable { store.update { it.copy(model = null, power = w) }; picking = false }.padding(vertical = 8.dp)) { Text(w.label, color = Accent); Hint(w.detail) } }; item { Hint("O fija uno para todo:") }; items(models.filter { it.available && it.priced }.sortedBy { ModelSelector.blended(it) }, key = { it.id }) { m -> Column(Modifier.fillMaxWidth().clickable { store.update { it.copy(model = m.id) }; picking = false }.padding(vertical = 8.dp)) { Text(m.id); Hint("US$${m.inputPerMTok} / US$${m.outputPerMTok} por millón de tokens" + (m.quality?.let { " · calidad ${it.toInt()} de 100" } ?: " · sin puntuar")) } } } }, confirmButton = { TextButton(onClick = { picking = false }) { Text("Cerrar") } })
}

@Composable
private fun Limit(title: String, all: List<Double>, now: Double, set: (Double) -> Unit) { Text(title, color = Mist, style = MaterialTheme.typography.bodyMedium); Chips { (if (now in all) all else listOf(now) + all).forEach { v -> FilterChip(v == now, { set(v) }, { Text(AiEngine.usd(v)) }) } } }
