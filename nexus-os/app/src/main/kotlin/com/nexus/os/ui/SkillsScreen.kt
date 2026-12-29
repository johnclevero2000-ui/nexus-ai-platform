package com.nexus.os.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.skill.AppRef
import com.nexus.os.core.skill.OnFail
import com.nexus.os.core.skill.Pick
import com.nexus.os.core.skill.Skill
import com.nexus.os.core.skill.SkillCodec
import com.nexus.os.core.skill.SkillStep
import com.nexus.os.core.skill.StepKind
import com.nexus.os.core.skill.Target
import com.nexus.os.core.skill.Template
import com.nexus.os.core.skill.Variable
import com.nexus.os.core.skill.VariableKind
import com.nexus.os.core.util.fold
import com.nexus.os.data.SkillRun
import com.nexus.os.data.SkillVersion
import com.nexus.os.device.InstalledApp
import com.nexus.os.skills.Draft
import com.nexus.os.skills.Learned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SkillsScreen(graph: AppGraph) {
    val m = graph.skills
    val scope = rememberCoroutineScope()
    val all by m.skills.collectAsStateWithLifecycle()
    val draft by m.draft.collectAsStateWithLifecycle()
    val runs by remember { graph.dao.skillRuns() }.collectAsStateWithLifecycle(emptyList())
    val settings by graph.settings.flow.collectAsStateWithLifecycle()
    val apps by produceState(emptyList<InstalledApp>()) { value = withContext(Dispatchers.IO) { graph.device.apps() } }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var category by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<Learned?>(null) }
    var picking by remember { mutableStateOf(false) }

    draft?.let { d -> SkillReview(graph, d, apps); return }
    val start: (Learned) -> Unit = { l -> if (l.skill.variables.isEmpty()) scope.launch { message = m.run(l, emptyMap()) } else running = l }
    running?.let { l -> RunDialog(m.values(l, emptyMap()), l, { running = null }) { v -> running = null; scope.launch { message = m.run(l, v) } } }

    open?.let { id ->
        BackHandler { open = null }
        all.firstOrNull { it.id == id }?.let { l -> SkillDetail(graph, l, runs.filter { it.skillId == id }, message, start) { open = null }; return }
    }

    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { scope.launch { message = try { m.import(it) } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "No se pudo leer el archivo" } } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            NexusCard(highlight = true) {
                Text("Enséñame una tarea")
                Hint("Hazla una vez mientras observo. Después la repito igual, o cambiando lo que escribes, sin gastar tokens.")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { picking = true }) { Text("Enseñar tarea") }
                    OutlinedButton(onClick = { m.edit(Draft(Skill(""))) }) { Text("Crear a mano") }
                    OutlinedButton(onClick = { load.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) { Text("Importar") }
                }
                message?.let { Hint(it, Alert) }
            }
        }
        val groups = all.map { it.skill.category }.filter { it.isNotBlank() }.distinct().sorted()
        if (groups.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(category.isEmpty(), { category = "" }, { Text("Todas") })
                groups.forEach { g -> FilterChip(g == category, { category = if (g == category) "" else g }, { Text(g) }) }
            }
        }
        if (all.isEmpty()) item { Hint("Todavía no me enseñaste ninguna.") }
        items(all.filter { category.isEmpty() || it.skill.category == category }, key = { it.id }) { l ->
            NexusCard(Modifier.clickable { message = null; open = l.id }, highlight = l.record.proposal != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(l.skill.name, fontWeight = FontWeight.SemiBold)
                        Hint(when {
                            !l.record.approved -> "Sin aprobar: revísala antes de usarla"
                            l.record.proposal != null -> "Tiene un cambio por aprobar"
                            else -> summary(runs.filter { it.skillId == l.id })
                        }, if (!l.record.approved || l.record.proposal != null) Turquoise else Mist)
                    }
                    if (l.record.approved) IconButton(onClick = { start(l) }) { Icon(Icons.Rounded.PlayArrow, "Ejecutar ${l.skill.name}", tint = Turquoise) }
                }
            }
        }
        item { SectionTitle("Aplicaciones autorizadas") }
        if (settings.learnApps.isEmpty()) item { Hint("Ninguna. Se autorizan una por una al enseñar.") }
        items(settings.learnApps.sorted(), key = { "app$it" }) { p ->
            Row(verticalAlignment = Alignment.CenterVertically) { Text(apps.firstOrNull { it.packageName == p }?.label ?: p, Modifier.weight(1f)); TextButton(onClick = { m.revoke(p) }) { Text("Quitar permiso") } }
        }
        item { Hint("Para ejecutarlas por voz di su nombre, por ejemplo: «ejecuta la habilidad buscar producto con producto zapatillas».") }
    }
    if (picking) AppPicker(graph, apps, { picking = false }) { a -> picking = false; m.authorize(a.packageName); graph.scope.launch { message = m.teach(a.packageName, a.label) } }
}

private fun summary(runs: List<SkillRun>): String {
    if (runs.isEmpty()) return "Sin ejecutar todavía"
    val good = runs.count { it.failedStep == 0 }
    return "$good de ${runs.size} terminaron · ${runs.sumOf { it.tokens }.let { if (it == 0) "0 tokens" else "$it tokens, ${AiEngine.usd(runs.sumOf(SkillRun::costUsd))}" }}"
}

@Composable
private fun AppPicker(graph: AppGraph, apps: List<InstalledApp>, onDismiss: () -> Unit, onPick: (InstalledApp) -> Unit) {
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<InstalledApp?>(null) }
    val policy = remember { graph.skills.policy() }
    chosen?.let { a ->
        AlertDialog(
            onDismissRequest = onDismiss, title = { Text("¿Aprender en ${a.label}?") },
            text = { Text("Se abrirá desde el principio. Registraré qué controles usas, el texto final de los campos y los desplazamientos, solo hasta que pulses FINALIZAR.\n\nNo registro contraseñas, códigos, datos bancarios ni conversaciones. Si llegas a una pantalla así, dejo de registrar.") },
            confirmButton = { TextButton(onClick = { onPick(a) }) { Text("Autorizar y empezar") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("¿En qué aplicación?") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Buscar aplicación") }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(apps.filter { it.label.fold().contains(query.fold()) && it.packageName != "com.nexus.os" }, key = { it.packageName }) { a ->
                        val blocked = remember(a) { policy.blocked(a.packageName, a.label) }
                        Column(Modifier.fillMaxWidth().clickable(enabled = blocked == null) { chosen = a }.padding(vertical = 10.dp)) { Text(a.label, color = if (blocked == null) MaterialTheme.colorScheme.onSurface else Mist); blocked?.let { Hint("No disponible: $it") } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun RunDialog(initial: Map<String, String>, l: Learned, onDismiss: () -> Unit, onRun: (Map<String, String>) -> Unit) {
    var values by remember { mutableStateOf(initial) }
    val problem = l.skill.variables.firstNotNullOfOrNull { v -> Template.problem(v, values[v.name].orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(l.skill.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                l.skill.variables.forEach { v ->
                    OutlinedTextField(values[v.name].orEmpty(), { values = values + (v.name to it) }, Modifier.fillMaxWidth(), label = { Text(v.name.replace('_', ' ').replaceFirstChar(Char::uppercase)) },
                        placeholder = { if (v.kind == VariableKind.DATE) Text("hoy, mañana o 31/12/2026") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = if (v.kind == VariableKind.NUMBER) KeyboardType.Decimal else KeyboardType.Text))
                }
                problem?.let { Hint(it) }
            }
        },
        confirmButton = { TextButton(enabled = problem == null, onClick = { onRun(values) }) { Text("Ejecutar") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun SkillDetail(graph: AppGraph, l: Learned, runs: List<SkillRun>, message: String?, onRun: (Learned) -> Unit, onClose: () -> Unit) {
    val m = graph.skills
    val s = l.skill
    val scope = rememberCoroutineScope()
    val versions by remember(l.id) { graph.dao.skillVersions(l.id) }.collectAsStateWithLifecycle(emptyList())
    var note by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf<SkillVersion?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let { scope.launch { note = runCatching { m.export(l, it); "Exportada sin tus datos: quien la reciba tendrá que revisarla y aprobarla." }.getOrElse { it.message } } } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            NexusCard(highlight = l.record.proposal == null) {
                Text(s.name, style = MaterialTheme.typography.titleLarge)
                if (s.description.isNotBlank()) Hint(s.description)
                Hint("Versión ${l.record.version}" + (if (s.category.isNotBlank()) " · ${s.category}" else "") + " · ${s.apps.joinToString(", ") { it.label }}")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (l.record.approved) Button(onClick = { onRun(l) }) { Text("Ejecutar") }
                    OutlinedButton(onClick = { m.edit(Draft(s, recordId = l.id)) }) { Text(if (l.record.approved) "Editar" else "Revisar") }
                    OutlinedButton(onClick = { m.duplicate(l) }) { Text("Duplicar") }
                    OutlinedButton(onClick = { save.launch("${Template.slug(s.name)}.json") }) { Text("Exportar") }
                    OutlinedButton(onClick = { deleting = true }) { Text("Eliminar") }
                }
                (note ?: message)?.let { Hint(it, Turquoise) }
            }
        }
        l.record.proposal?.let { p ->
            item {
                val fixed = remember(p) { runCatching { SkillCodec.decode(p) }.getOrNull() }
                NexusCard(highlight = true) {
                    Text("Cambio por aprobar", color = Turquoise)
                    Hint(l.record.proposalNote.orEmpty())
                    fixed?.steps?.forEachIndexed { i, st -> if (st !in s.steps) { Text("Paso ${i + 1}: ${st.describe()}"); s.steps.getOrNull(i)?.takeIf { it !in fixed.steps }?.let { Hint("Antes: ${it.describe()}") } } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = fixed != null, onClick = { scope.launch { note = m.approve(Draft(fixed!!, recordId = l.id, reason = l.record.proposalNote.orEmpty())).firstOrNull() ?: "Cambio guardado. La versión anterior sigue disponible." } }) { Text("Aprobar cambio") }
                        TextButton(onClick = { scope.launch { m.rejectProposal(l) } }) { Text("Descartar") }
                    }
                }
            }
        }
        item { SectionTitle("Pasos") }
        itemsIndexed(s.steps) { i, st -> StepRow(i, st, s) }
        if (s.expect.isNotBlank()) item { Hint("Termina bien si se ve «${s.expect}»") }
        item { SectionTitle("Uso") }
        item {
            NexusCard {
                Text(summary(runs))
                if (runs.isNotEmpty()) {
                    Hint("Duración media: ${runs.sumOf { it.seconds } / runs.size} s")
                    val adapted = runs.count { it.adapted.isNotEmpty() }
                    if (adapted > 0) Hint("Se adaptó a cambios en $adapted ${if (adapted == 1) "ejecución" else "ejecuciones"}")
                    runs.filter { it.failedStep > 0 }.groupBy { it.failedStep to it.reason }.entries.sortedByDescending { it.value.size }.take(3)
                        .forEach { (k, v) -> Hint("Error frecuente en el paso ${k.first} (${v.size}): ${k.second}", Alert) }
                }
            }
        }
        items(runs.take(20), key = { "e${it.id}" }) { r -> Hint("${dateTime(r.at)} · ${r.status} · ${r.seconds} s · ${r.tokens} tokens" + if (r.reason.isNotEmpty()) "\nPaso ${r.failedStep}: ${r.reason}" else "") }
        item { SectionTitle("Versiones") }
        items(versions, key = { "v${it.id}" }) { v ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Versión ${v.version}" + if (v.version == l.record.version) " · en uso" else ""); Hint("${dateTime(v.at)} · ${v.note}") }
                if (v.version != l.record.version) TextButton(onClick = { restoring = v }) { Text("Restaurar") }
            }
        }
    }
    if (deleting) ConfirmDialog("Eliminar habilidad", "«${s.name}» se borrará con sus versiones y su historial. No se puede deshacer.", "Eliminar", { deleting = false }) { scope.launch { m.delete(l); onClose() } }
    restoring?.let { v -> ConfirmDialog("Restaurar versión ${v.version}", "Pasará a ser la versión en uso. La actual queda guardada en la lista.", "Restaurar", { restoring = null }) { scope.launch { note = m.restore(l, v).firstOrNull() ?: "Versión ${v.version} restaurada" } } }
}

@Composable
private fun StepRow(i: Int, st: SkillStep, s: Skill, onClick: (() -> Unit)? = null) = Column((if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).fillMaxWidth().padding(vertical = 4.dp)) {
    Text("${i + 1}. " + if (st.kind == StepKind.OPEN_APP) "Abrir ${s.label(st.app)}" else st.describe())
    val extra = listOfNotNull(
        st.expect.takeIf { it.isNotEmpty() && st.kind != StepKind.WAIT }?.let { "Debe verse «$it»" }, st.onlyIf.takeIf { it.isNotEmpty() }?.let { "Solo si se ve «$it»" },
        st.unless.takeIf { it.isNotEmpty() }?.let { "Se salta si se ve «$it»" }, st.onFail.takeIf { it != OnFail.ASK }?.let { "Si falla: ${it.label.lowercase()}" },
    )
    if (extra.isNotEmpty()) Hint(extra.joinToString(" · "))
}

@Composable
private fun SkillReview(graph: AppGraph, d: Draft, apps: List<InstalledApp>) {
    val m = graph.skills
    val scope = rememberCoroutineScope()
    val settings by graph.settings.flow.collectAsStateWithLifecycle()
    var s by remember(d) { mutableStateOf(d.skill) }
    var problems by remember(d) { mutableStateOf(emptyList<String>()) }
    var editing by remember(d) { mutableStateOf<Int?>(null) }
    var adding by remember(d) { mutableStateOf(false) }
    var leaving by remember(d) { mutableStateOf(false) }
    BackHandler { leaving = true }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SectionTitle(if (d.recordId == 0L) "Revisa antes de guardar" else "Editar habilidad") }
        d.notes.forEach { n -> item { Hint("⚠ $n", Turquoise) } }
        item { OutlinedTextField(s.name, { s = s.copy(name = it.take(60)) }, Modifier.fillMaxWidth(), label = { Text("Nombre") }, placeholder = { Text("Buscar producto") }, singleLine = true) }
        item { OutlinedTextField(s.description, { s = s.copy(description = it.take(600)) }, Modifier.fillMaxWidth(), label = { Text("Descripción") }) }
        item { OutlinedTextField(s.category, { s = s.copy(category = it.take(30)) }, Modifier.fillMaxWidth(), label = { Text("Categoría") }, singleLine = true) }
        item { SectionTitle("Aplicaciones permitidas") }
        if (s.apps.isEmpty()) item { Hint("Se añaden solas con los pasos.") }
        items(s.apps, key = { "p${it.packageName}" }) { a -> SwitchRow(a.label, if (a.packageName in settings.learnApps) "Autorizada" else "Sin autorizar: no se podrá ejecutar", a.packageName in settings.learnApps) { on -> if (on) m.authorize(a.packageName) else m.revoke(a.packageName) } }

        item { SectionTitle("Variables") }
        item { Hint("Lo que cambia cada vez. En los textos se escribe entre llaves, como {producto}.") }
        itemsIndexed(s.variables) { i, v -> VariableRow(v, onRename = { new -> s = rename(s, i, new) }, onChange = { new -> s = s.copy(variables = s.variables.toMutableList().also { it[i] = new }) }) {
            // Quitar una variable deja su valor como texto fijo.
            s = replaceVar(s, v.name, v.value).copy(variables = s.variables - v)
        } }
        item { TextButton(onClick = { s = s.copy(variables = s.variables + Variable(generateSequence(1) { it + 1 }.map { "dato$it" }.first { n -> s.variables.none { it.name == n } })) }) { Text("Añadir variable") } }

        item { SectionTitle("Pasos") }
        item { Hint("Toca un paso para cambiarlo.") }
        itemsIndexed(s.steps) { i, st ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { StepRow(i, st, s) { editing = i } }
                IconButton(enabled = i > 0, onClick = { s = s.copy(steps = s.steps.toMutableList().also { java.util.Collections.swap(it, i, i - 1) }) }) { Icon(Icons.Rounded.ArrowUpward, "Subir paso ${i + 1}", tint = Mist) }
                IconButton(enabled = i < s.steps.size - 1, onClick = { s = s.copy(steps = s.steps.toMutableList().also { java.util.Collections.swap(it, i, i + 1) }) }) { Icon(Icons.Rounded.ArrowDownward, "Bajar paso ${i + 1}", tint = Mist) }
                IconButton(onClick = { s = s.copy(steps = s.steps.filterIndexed { k, _ -> k != i }) }) { Icon(Icons.Rounded.Delete, "Quitar paso ${i + 1}", tint = Mist) }
            }
        }
        item { TextButton(onClick = { adding = true }) { Text("Añadir paso") } }

        item { SectionTitle("Resultado y límites") }
        item { OutlinedTextField(s.expect, { s = s.copy(expect = it) }, Modifier.fillMaxWidth(), label = { Text("Al terminar debe verse") }) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Number("Segundos máximos", s.maxSeconds, Modifier.weight(1f)) { s = s.copy(maxSeconds = it) }
                Number("Veces al día (0 = sin límite)", s.maxRunsPerDay, Modifier.weight(1f)) { s = s.copy(maxRunsPerDay = it) }
            }
        }
        problems.forEach { p -> item { Hint("• $p", Alert) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { problems = m.approve(d.copy(skill = s.copy(apps = usedApps(s, apps)))) } }) { Text("Aprobar y guardar") }
                TextButton(onClick = { leaving = true }) { Text("Descartar") }
            }
        }
    }
    editing?.let { i -> s.steps.getOrNull(i)?.let { st -> StepEditor(st, s.label(st.app), { editing = null }) { new -> editing = null; s = s.copy(steps = s.steps.toMutableList().also { it[i] = new }) } } }
    if (adding) NewStep(graph, s, apps, { adding = false }) { st, app -> adding = false; s = s.copy(steps = s.steps + st, apps = if (app != null && s.apps.none { it.packageName == app.packageName }) s.apps + AppRef(app.packageName, app.label) else s.apps) }
    if (leaving) ConfirmDialog(if (d.recordId == 0L) "Descartar habilidad" else "Descartar cambios", "No se guardará nada de esta revisión.", "Descartar", { leaving = false }) { m.edit(null) }
}

private fun usedApps(s: Skill, installed: List<InstalledApp>): List<AppRef> = s.steps.map { it.app }.filter { it.isNotEmpty() }.distinct().map { p -> s.apps.firstOrNull { it.packageName == p } ?: AppRef(p, installed.firstOrNull { it.packageName == p }?.label ?: p) }

private fun replaceVar(s: Skill, name: String, by: String): Skill {
    fun f(t: String) = t.replace("{$name}", by)
    return s.copy(expect = f(s.expect), steps = s.steps.map { st -> st.copy(text = f(st.text), expect = f(st.expect), onlyIf = f(st.onlyIf), unless = f(st.unless), target = st.target?.let { it.copy(label = f(it.label)) }) })
}

private fun rename(s: Skill, i: Int, raw: String): Skill {
    val name = Template.slug(raw)
    val old = s.variables[i]
    if (name.isEmpty() || s.variables.any { it.name == name }) return s
    return replaceVar(s, old.name, "{$name}").copy(variables = s.variables.toMutableList().also { it[i] = old.copy(name = name) })
}

@Composable
private fun Number(label: String, value: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(text, { t -> text = t.filter(Char::isDigit).take(4); text.toIntOrNull()?.let(onChange) }, modifier, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable
private fun VariableRow(v: Variable, onRename: (String) -> Unit, onChange: (Variable) -> Unit, onRemove: () -> Unit) = NexusCard {
    var name by remember(v.name) { mutableStateOf(v.name) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it.take(30) }, Modifier.weight(1f), label = { Text("Variable") }, singleLine = true, trailingIcon = { if (Template.slug(name) != v.name && Template.slug(name).isNotEmpty()) TextButton(onClick = { onRename(name) }) { Text("OK") } })
        IconButton(onClick = onRemove) { Icon(Icons.Rounded.Delete, "Quitar variable ${v.name}", tint = Mist) }
    }
    OutlinedTextField(v.value, { onChange(v.copy(value = it)) }, Modifier.fillMaxWidth(), label = { Text("Valor habitual") }, singleLine = true, enabled = v.remember)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { VariableKind.entries.forEach { k -> FilterChip(k == v.kind, { onChange(v.copy(kind = k)) }, { Text(k.label) }) } }
    SwitchRow("Recordar el último valor", "Apágalo si es un dato privado: se pedirá cada vez", v.remember) { on -> onChange(v.copy(remember = on, value = if (on) v.value else "")) }
}

@Composable
private fun StepEditor(st: SkillStep, app: String, onDismiss: () -> Unit, onSave: (SkillStep) -> Unit) {
    var e by remember { mutableStateOf(st) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(st.kind.label) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st.app.isNotEmpty()) Hint("En $app")
                e.target?.let { t ->
                    if (st.kind == StepKind.TAP) {
                        OutlinedTextField(t.label, { e = e.copy(target = t.copy(label = it)) }, Modifier.fillMaxWidth(), label = { Text("Texto del elemento") })
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(t.pick == Pick.ELEMENT, { e = e.copy(target = t.copy(pick = Pick.ELEMENT)) }, { Text("Ese elemento") })
                            FilterChip(t.pick == Pick.LIST_POSITION, { e = e.copy(target = t.copy(pick = Pick.LIST_POSITION, order = maxOf(1, t.order))) }, { Text("Por su lugar en la lista") })
                        }
                        if (t.pick == Pick.LIST_POSITION) Number("Lugar en la lista", t.order, Modifier.fillMaxWidth()) { e = e.copy(target = t.copy(order = it.coerceIn(1, 200))) }
                    }
                    Hint("Lo reconozco por: " + listOfNotNull(t.viewId.takeIf { it.isNotEmpty() }?.let { "identificador «$it»" }, t.hint.takeIf { it.isNotEmpty() }?.let { "pista «$it»" }, "tipo ${t.role}", "posición aproximada").joinToString(", "))
                }
                if (st.kind == StepKind.TYPE || st.kind == StepKind.NEXUS) OutlinedTextField(e.text, { e = e.copy(text = it) }, Modifier.fillMaxWidth(), label = { Text(if (st.kind == StepKind.TYPE) "Texto a escribir" else "Orden") })
                if (st.kind == StepKind.TYPE) SwitchRow("Pulsar Intro después", "Android no siempre dice si lo hiciste: compruébalo", e.submit) { e = e.copy(submit = it) }
                if (st.kind == StepKind.SCROLL) { SwitchRow("Hacia abajo", "Apagado: hacia arriba", e.down) { e = e.copy(down = it) }; Number("Veces como máximo", e.times, Modifier.fillMaxWidth()) { e = e.copy(times = it.coerceIn(1, 20)) } }
                OutlinedTextField(e.expect, { e = e.copy(expect = it) }, Modifier.fillMaxWidth(), label = { Text(if (st.kind == StepKind.WAIT) "Texto que esperar" else "Después debe verse") })
                OutlinedTextField(e.onlyIf, { e = e.copy(onlyIf = it) }, Modifier.fillMaxWidth(), label = { Text("Hacerlo solo si se ve") })
                OutlinedTextField(e.unless, { e = e.copy(unless = it) }, Modifier.fillMaxWidth(), label = { Text("Saltarlo si se ve") })
                Text("Si falla")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { OnFail.entries.forEach { f -> FilterChip(f == e.onFail, { e = e.copy(onFail = f) }, { Text(f.label) }) } }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(e) }) { Text("Aceptar") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Paso escrito a mano. La aplicación es la del último paso que tenía una, o la que se elija al abrirla. */
@Composable
private fun NewStep(graph: AppGraph, s: Skill, apps: List<InstalledApp>, onDismiss: () -> Unit, onAdd: (SkillStep, InstalledApp?) -> Unit) {
    var kind by remember { mutableStateOf<StepKind?>(null) }
    var text by remember { mutableStateOf("") }
    var where by remember { mutableStateOf("") }
    val app = s.steps.lastOrNull { it.app.isNotEmpty() }?.app.orEmpty()
    if (kind == StepKind.OPEN_APP) { PickOnly(graph, apps, onDismiss) { a -> onAdd(SkillStep(StepKind.OPEN_APP, a.packageName), a) }; return }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(kind?.label ?: "Añadir paso") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val k = kind
                if (k == null) StepKind.entries.filter { app.isNotEmpty() || it == StepKind.OPEN_APP || it == StepKind.NEXUS || it == StepKind.HOME }.forEach { o -> Text(o.label, Modifier.fillMaxWidth().clickable { if (o in SIMPLE) onAdd(SkillStep(o, if (o == StepKind.HOME) "" else app), null) else kind = o }.padding(vertical = 10.dp)) }
                else {
                    if (k == StepKind.TYPE) OutlinedTextField(where, { where = it }, Modifier.fillMaxWidth(), label = { Text("Pista o nombre del campo") }, singleLine = true)
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(when (k) { StepKind.TAP -> "Texto del botón"; StepKind.TYPE -> "Texto a escribir"; StepKind.NEXUS -> "Orden"; else -> "Texto que esperar" }) })
                    if (k == StepKind.NEXUS) Hint("Por ejemplo: «crea una nota llamada compras que diga {lista}», «busca el documento {nombre_archivo}», «volumen al 30».")
                }
            }
        },
        confirmButton = { if (kind != null) TextButton(enabled = text.isNotBlank(), onClick = {
            onAdd(when (kind) {
                StepKind.TAP -> SkillStep(StepKind.TAP, app, Target(role = "boton", label = text.trim(), x = 500, y = 500))
                StepKind.TYPE -> SkillStep(StepKind.TYPE, app, Target(role = "campo", hint = where.trim().ifEmpty { "texto" }, x = 500, y = 500), text = text.trim())
                StepKind.NEXUS -> SkillStep(StepKind.NEXUS, text = text.trim())
                else -> SkillStep(StepKind.WAIT, app, expect = text.trim())
            }, null)
        }) { Text("Añadir") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

private val SIMPLE = setOf(StepKind.SCROLL, StepKind.BACK, StepKind.HOME)

@Composable
private fun PickOnly(graph: AppGraph, apps: List<InstalledApp>, onDismiss: () -> Unit, onPick: (InstalledApp) -> Unit) {
    val policy = remember { graph.skills.policy() }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("¿Qué aplicación?") },
        text = { LazyColumn(Modifier.heightIn(max = 400.dp)) { items(apps.filter { it.packageName != "com.nexus.os" && policy.blocked(it.packageName, it.label) == null }, key = { it.packageName }) { a -> Text(a.label, Modifier.fillMaxWidth().clickable { onPick(a) }.padding(vertical = 10.dp)) } } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
