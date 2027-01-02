package com.nexus.os.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.hermes.CoreAgent
import com.nexus.os.core.hermes.CoreAgents
import com.nexus.os.core.hermes.Gate
import com.nexus.os.core.hermes.OwnTool
import com.nexus.os.core.hermes.Permit
import com.nexus.os.core.hermes.ToolGroup
import com.nexus.os.hermes.BoxProcess
import com.nexus.os.hermes.CoreException
import com.nexus.os.hermes.ShellLine

// --- Agentes ---

@Composable
internal fun AgentsPane(ui: CoreUi, done: () -> Unit) { val set = ui.graph.coreSettings; val chosen by set.agent.collectAsStateWithLifecycle(); val mine by set.agents.collectAsStateWithLifecycle(); var edit by remember { mutableStateOf<CoreAgent?>(null) }; var see by remember { mutableStateOf<CoreAgent?>(null) }; var kill by remember { mutableStateOf<CoreAgent?>(null) }
    fun pick(id: String) { set.choose(id); done() }
    fun copyOf(a: CoreAgent) = a.copy(id = "a" + System.currentTimeMillis(), name = if (a.own) a.name + " 2" else "Mi " + a.name.removePrefix("NEXUS ").lowercase(), own = true, words = null)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Hint("El mismo motor con otras instrucciones, menos herramientas y su propio límite. Trabaja uno cada vez. Ninguno puede saltarse tus permisos.") }
        item { NexusCard(Modifier.clickable { pick(CoreAgents.AUTO) }, highlight = chosen == CoreAgents.AUTO) { Text((if (chosen == CoreAgents.AUTO) "✓ " else "") + "Que elija NEXUS", fontWeight = FontWeight.Bold); Hint("Según lo que pidas, en el teléfono y sin gastar tokens.") } }
        if (mine.isNotEmpty()) item { SectionTitle("Tuyos") }
        items(mine, key = { it.id }) { a -> AgentCard(a, chosen == a.id, { pick(a.id) }, listOf(MenuItem("Cambiar") { edit = a }, MenuItem("Duplicar") { edit = copyOf(a) }, MenuItem("Borrar", danger = true) { kill = a })) }
        item { SectionTitle("Especialistas") }
        items(CoreAgents.BUILT_IN, key = { it.id }) { a -> AgentCard(a, chosen == a.id, { pick(a.id) }, if (a.guide.isEmpty()) emptyList() else listOf(MenuItem("Ver sus instrucciones") { see = a }, MenuItem("Copiar y cambiar") { edit = copyOf(a) })) }
        item { OutlinedButton({ edit = CoreAgent("a" + System.currentTimeMillis(), "", "", "", own = true) }) { Text("Crear un agente") } }
    }
    see?.let { a -> ReadDialog(a.name, a.guide) { see = null } }
    edit?.let { a -> AgentEditor(ui.graph, a) { edit = null } }
    kill?.let { a -> ConfirmDialog("Borrar ${a.name}", "Se borran sus instrucciones y límites. Las conversaciones se quedan.", "Borrar", { kill = null }) { set.removeAgent(a.id) } }
}

@Composable
private fun AgentCard(a: CoreAgent, on: Boolean, pick: () -> Unit, menu: List<MenuItem>) = NexusCard(Modifier.clickable(onClick = pick), highlight = on) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text((if (on) "✓ " else "") + a.name, fontWeight = FontWeight.Bold); if (a.about.isNotBlank()) Hint(a.about)
    val extra = listOfNotNull(a.limits.filterValues { it == Permit.DENY }.keys.takeIf { it.isNotEmpty() }?.let { l -> "Sin " + l.joinToString { it.label.lowercase() } }, a.taskTokens.takeIf { it > 0 }?.let { "$it tokens por tarea" }, a.dailyUsd.takeIf { it > 0 }?.let { "${AiEngine.usd(it)} al día" }); if (extra.isNotEmpty()) Hint(extra.joinToString(" · ")) }; if (menu.isNotEmpty()) MoreMenu("Opciones de ${a.name}", menu) } }

@Composable
private fun AgentEditor(graph: AppGraph, start: CoreAgent, close: () -> Unit) { val set = graph.coreSettings; val providers by set.providers.collectAsStateWithLifecycle(); var name by remember { mutableStateOf(start.name) }; var about by remember { mutableStateOf(start.about) }; var guide by remember { mutableStateOf(start.guide) }; var limits by remember { mutableStateOf(start.limits) }; var strong by remember { mutableStateOf(start.strong) }; var provider by remember { mutableStateOf(start.provider) }
    var tokens by remember { mutableStateOf(start.taskTokens.takeIf { it > 0 }?.toString().orEmpty()) }; var usd by remember { mutableStateOf(start.dailyUsd.takeIf { it > 0 }?.toString().orEmpty()) }; var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(close, title = { Text("Agente") }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Nombre") }, singleLine = true); OutlinedTextField(about, { about = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Para qué sirve (opcional)") }, singleLine = true)
        OutlinedTextField(guide, { guide = it.take(2_000) }, Modifier.fillMaxWidth(), label = { Text("Cómo debe trabajar") }, minLines = 4, maxLines = 10); Hint("${guide.length} letras, unos ${guide.length / 4} tokens en cada consulta")
        Text("Lo que no puede usar", fontWeight = FontWeight.Bold); Wrap { ToolGroup.entries.forEach { g -> val off = limits[g] == Permit.DENY; FilterChip(off, { limits = if (off) limits - g else limits + (g to Permit.DENY) }, { Text(g.label) }) } }
        Text("Modelo", fontWeight = FontWeight.Bold); Wrap { FilterChip(provider == null, { provider = null }, { Text("El del motor") }); FilterChip(provider == "", { provider = "" }, { Text("OpenUncensored") }); providers.forEach { p -> FilterChip(provider == p.id, { provider = p.id }, { Text(p.label) }) } }
        Wrap { listOf(null to "Según ajustes", false to "El más barato", true to "Uno mejor").forEach { (v, l) -> FilterChip(strong == v, { strong = v }, { Text(l) }) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(tokens, { tokens = it }, Modifier.weight(1f), label = { Text("Tokens por tarea") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)); OutlinedTextField(usd, { usd = it }, Modifier.weight(1f), label = { Text("US$ al día") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) }
        Hint("Vacío: los del motor. Nunca pueden pasar del límite general."); error?.let { Notice(it, true) } } },
        confirmButton = { Button({ val t = if (tokens.isBlank()) 0 else tokens.trim().toIntOrNull(); val u = if (usd.isBlank()) 0.0 else usd.replace(',', '.').toDoubleOrNull(); val a = start.copy(name = name.trim(), about = about.trim(), guide = guide.trim(), limits = limits, strong = strong, provider = provider, taskTokens = t ?: 0, dailyUsd = u ?: 0.0, own = true); error = if (t == null || u == null) "Revisa los números" else a.problem(); if (error == null) { set.saveAgent(a); close() } }) { Text("Guardar") } }, dismissButton = { OutlinedButton(close) { Text("Cancelar") } })
}

// --- Terminal ---

@Composable
internal fun ShellPane(ui: CoreUi, toTask: () -> Unit) { val core = ui.graph.core; val s by core.shell.live.collectAsStateWithLifecycle(); val work by core.live.collectAsStateWithLifecycle(); var text by rememberSaveable { mutableStateOf("") }; var sure by remember { mutableStateOf<Pair<String, String>?>(null) }; var past by remember { mutableStateOf(false) }; var all by remember { mutableStateOf<List<BoxProcess>?>(null) }; var end by remember { mutableStateOf<BoxProcess?>(null) }; val list = rememberLazyListState()
    fun go(t: String) { val why = Gate.danger(t); if (why != null) sure = t to why else { core.shell.run(t); text = "" } }
    fun ask(l: ShellLine, what: String) { core.send("$what\n\nOrden: ${l.text}\nCarpeta: ${l.folder}" + (if (l.exit != null) "\nCódigo de salida: ${l.exit}" else "") + "\nSalida:\n" + l.output.takeLast(3_000)); toTask() }
    LaunchedEffect(s.lines.size, s.lines.lastOrNull()?.output?.length) { if (s.lines.isNotEmpty()) list.scrollToItem(s.lines.size - 1, 100_000) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.lines.isEmpty()) item { Hint("Una terminal de Linux (Debian) en la carpeta donde trabaja el agente. Funciona aunque el motor esté apagado. Para instalar programas: apt-get install -y nombre.") }
            items(s.lines, key = { it.id }) { l -> NexusCard(highlight = l.running) { Text("${short(l.folder)} $ ${l.text}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                if (l.output.isNotBlank()) SelectionContainer { Text(l.output.trimEnd().takeLast(12_000), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                if (l.running) Hint("En marcha…") else if (l.cut) Hint("Detenida") else if (l.exit != 0) Hint("Terminó con error ${l.exit ?: "desconocido"}", Alert) else if (l.output.isBlank()) Hint("Terminó bien, sin salida")
                if (l.hint.isNotEmpty()) Notice(l.hint, false)
                if (!l.running && !l.cut && l.exit != 0) Wrap { OutlinedButton({ ask(l, "Esta orden falló en mi terminal. Averigua por qué y corrígelo. Dime qué cambiaste.") }, enabled = !work.busy) { Text("Que lo arregle el agente") } } else if (!l.running) Wrap { OutlinedButton({ ask(l, "Explícame en pocas líneas qué hace esta orden y qué significa su salida. No ejecutes nada.") }, enabled = !work.busy) { Text("Explicar") } } } }
        }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Hint(short(s.folder)) }; MoreMenu("Más de la terminal", listOf(MenuItem("Historial") { past = true }, MenuItem("Procesos") { ui.work("Mirando…") { all = core.box.processes() } }, MenuItem("Limpiar", enabled = !s.running) { core.shell.clear() })) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it.take(8_000) }, Modifier.weight(1f), placeholder = { Text("Orden") }, maxLines = 5, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank() && !s.running) go(text) }))
            if (s.running) StopButton(label = "CORTAR") { core.shell.cut() } else Button({ go(text) }, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Rounded.Send, "Ejecutar") } }
    }
    sure?.let { (t, why) -> ConfirmDialog("¿Ejecutar esta orden?", "$t\n\nAtención: $why.", "Ejecutar", { sure = null }) { core.shell.run(t); text = "" } }
    if (past) ListDialog("Historial", { past = false }) { val h = ui.graph.coreSettings.history.asReversed(); if (h.isEmpty()) item { Hint("Vacío") }; items(h) { t -> Choice(t) { text = t; past = false } } }
    all?.let { l -> ListDialog("Procesos en Termux", { all = null }) { if (l.isEmpty()) item { Hint("No hay ninguno") }; items(l, key = { it.pid }) { p -> Choice(p.what.take(90), "${p.mb} MB · ${p.time}" + if (p.engine) " · parte del motor" else "") { if (!p.engine) { end = p; all = null } } } } }
    end?.let { p -> ConfirmDialog("Detener proceso", "${p.what.take(200)}\n\nSi guardaba algo, puede perderse.", "Detener", { end = null }) { ui.work("Deteniendo…") { core.box.end(p); ui.say("Detenido") } } }
}
private fun short(f: String) = f.replace("/root/trabajo", "trabajo").ifEmpty { "/" }

// --- Herramientas ---

@Composable
internal fun OwnToolsPane(ui: CoreUi, toTask: () -> Unit) { val core = ui.graph.core; val set = ui.graph.coreSettings; val work by core.live.collectAsStateWithLifecycle(); val tools by set.tools.collectAsStateWithLifecycle(); var idea by rememberSaveable { mutableStateOf("") }; var drafts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }; var edit by remember { mutableStateOf<Pair<String, String>?>(null) }; var named by remember { mutableStateOf(false) }; var tryIt by remember { mutableStateOf<OwnTool?>(null) }; var kill by remember { mutableStateOf<OwnTool?>(null) }
    /** Lo que el agente dejó escrito y todavía no está aquí, o cambió. */
    suspend fun look() { drafts = core.box.list("trabajo/${OwnTool.FOLDER}", 1).filter { it.path.endsWith(".py") && it.size < 30_000 }.take(30).associate { it.path.removeSuffix(".py") to core.box.text("trabajo/${OwnTool.FOLDER}/${it.path}") } }
    fun keep(name: String, code: String) { val t = OwnTool.parse(name, code); val old = set.tools.value.firstOrNull { it.name == name }; if (old?.code == code) return; set.saveTool(t); ui.say("«$name» guardada, apagada. Pruébala y enciéndela") }
    LaunchedEffect(work.busy) { if (!work.busy) ui.work("Mirando…") { look() } }
    val fresh = drafts.filter { (n, c) -> tools.none { it.name == n && it.code == c } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Hint("Funciones nuevas para el agente, en Python. Describe una y él la escribe y la prueba; tú la revisas, la pruebas con tus datos y la enciendes. Nada se activa solo.") }
        item { NexusCard { OutlinedTextField(idea, { idea = it.take(1_000) }, Modifier.fillMaxWidth(), label = { Text("¿Qué herramienta necesitas?") }, minLines = 2); Wrap { Button({ core.send(OwnTool.order(idea.trim())); idea = ""; toTask() }, enabled = idea.isNotBlank() && !work.busy) { Text("Que la haga el agente") }; OutlinedButton({ named = true }) { Text("Escribirla yo") } } } }
        if (fresh.isNotEmpty()) item { SectionTitle("Por revisar") }
        items(fresh.toList(), key = { "n" + it.first }) { (n, c) -> NexusCard(highlight = true) { val p = remember(c) { runCatching { OwnTool.parse(n, c) } }; Text(n, fontWeight = FontWeight.Bold); p.onSuccess { Hint(it.about); Alerts(it) }.onFailure { Notice(it.message.orEmpty(), true) }; if (tools.any { it.name == n }) Hint("Sustituye a la que ya tienes")
            Wrap { OutlinedButton({ edit = n to c }) { Text("Ver el código") }; if (p.isSuccess) Button({ ui.work("Guardando…") { keep(n, c) } }) { Text("Añadir") } else OutlinedButton({ core.send("La herramienta ${OwnTool.FOLDER}/$n.py no pasa la revisión de NEXUS: ${p.exceptionOrNull()?.message}. Corrígela sin cambiar lo que hace.\n\n" + OwnTool.order("la misma")); toTask() }, enabled = !work.busy) { Text("Que la corrija") } } } }
        if (tools.isNotEmpty()) item { SectionTitle("Tus herramientas"); Hint("${tools.count { it.on }} encendidas de ${OwnTool.MAX}. Cada una ocupa unos 80 tokens en todas las consultas. Los cambios valen desde la siguiente conversación nueva.") }
        items(tools, key = { it.name }) { t -> NexusCard { SwitchRow(t.name, t.about, t.on) { v -> if (v && !t.tested) { ui.message = "Pruébala primero con tus datos"; ui.bad = true } else ui.work("…") { set.saveTool(t.copy(on = v)) } }; Alerts(t); if (t.needs.isNotEmpty()) Hint("Necesita: ${t.needs.joinToString()}"); if (!t.tested) Hint("Sin probar", Warn)
            Wrap { OutlinedButton({ tryIt = t }) { Text("Probar") }; OutlinedButton({ edit = t.name to t.code }) { Text("Código") }; OutlinedButton({ kill = t }) { Text("Borrar") } } } }
        item { Hint("Límite honesto: una herramienta es un programa de verdad. Corre en el Debian del motor y puede leer y escribir en la carpeta de trabajo, no en el resto de tu teléfono.") }
    }
    if (named) AskText("Nombre de la herramienta", "", { named = false }, "en minúsculas, por ejemplo soles_a_dolares") { n -> edit = n.trim() to OwnTool.EMPTY }
    edit?.let { (n, c) -> OwnToolEditor(n, c, { edit = null }) { x -> ui.work("Revisando…") { keep(n, x); core.box.write("trabajo/${OwnTool.FOLDER}/$n.py", x); look() } } }
    tryIt?.let { t -> TryDialog(ui, t) { tryIt = null } }
    kill?.let { t -> ConfirmDialog("Borrar «${t.name}»", "El agente deja de tenerla. También se borra su archivo.", "Borrar", { kill = null }) { ui.work("Borrando…") { set.removeTool(t.name); core.box.delete("trabajo/${OwnTool.FOLDER}/${t.name}.py"); look() } } }
}
@Composable private fun Alerts(t: OwnTool) { if (t.alerts.isNotEmpty()) Hint("Atención: ${t.alerts.joinToString()}. Pedirá permiso en cada uso.", Warn) }

/** El editor deja guardar también sin cambios: la plantilla o un borrador valen tal cual. */
@Composable
private fun OwnToolEditor(name: String, start: String, close: () -> Unit, save: (String) -> Unit) { var t by remember { mutableStateOf(start) }; val bad = remember(t) { runCatching { OwnTool.parse(name, t) }.exceptionOrNull()?.message }
    AlertDialog(close, title = { Text("$name.py") }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(t, { t = it.take(30_000) }, Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 400.dp), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false)); bad?.let { Notice(it, true) } } },
        confirmButton = { Button({ close(); save(t) }, enabled = bad == null) { Text("Guardar") } }, dismissButton = { OutlinedButton(close) { Text("Cerrar") } }) }

@Composable
private fun TryDialog(ui: CoreUi, t: OwnTool, close: () -> Unit) { val core = ui.graph.core; val set = ui.graph.coreSettings; val v = remember { mutableStateMapOf<String, String>() }; var out by remember { mutableStateOf<String?>(null) }; var ok by remember { mutableStateOf(false) }
    AlertDialog({ if (ui.busy.isEmpty()) close() }, title = { Text("Probar ${t.name}") }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { Alerts(t); t.fields.forEach { (k, d) -> OutlinedTextField(v[k].orEmpty(), { v[k] = it.take(2_000) }, Modifier.fillMaxWidth(), label = { Text("$k: $d", maxLines = 1) }) }
        if (t.needs.isNotEmpty()) Hint("Antes se instala en el Debian del motor: ${t.needs.joinToString()}"); if (ui.busy.isNotEmpty()) Hint(ui.busy); out?.let { Notice(it, !ok) } } },
        confirmButton = { if (ok) Button({ ui.work("Encendiendo…") { set.saveTool(t.copy(tested = true, on = true)); ui.say("«${t.name}» encendida. El agente la tendrá al empezar una conversación nueva") }; close() }) { Text("Encender") } else Button({ ui.work("Probando…") { val r = runCatching { core.box.place(); core.box.packages(t.needs); core.box.tool(t, v.toMap()).getOrThrow() }; r.exceptionOrNull()?.let { if (it !is CoreException) throw it }; ok = r.isSuccess; out = r.getOrElse { it.message.orEmpty() }.take(2_000); if (ok) set.saveTool(t.copy(tested = true)) } }, enabled = ui.busy.isEmpty() && t.fields.keys.all { !v[it].isNullOrBlank() }) { Text("Probar") } }, dismissButton = { OutlinedButton(close, enabled = ui.busy.isEmpty()) { Text("Cerrar") } })
}
