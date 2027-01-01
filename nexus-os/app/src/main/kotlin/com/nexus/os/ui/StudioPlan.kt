package com.nexus.os.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.ai.AiEngine
import com.nexus.os.code.CodeEngine
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.code.permissionMap
import com.nexus.os.core.code.Blueprint
import com.nexus.os.core.code.Building
import com.nexus.os.core.code.Need
import com.nexus.os.core.code.Part
import com.nexus.os.core.code.PartStatus
import com.nexus.os.core.code.Permits
import com.nexus.os.core.code.Permission
import com.nexus.os.core.code.ToolKind
import com.nexus.os.core.code.WebStudio
import com.nexus.os.data.CodeProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Ideas de muestra: variadas a propósito, para que se vea que no es solo vender. */
internal val BOT_IDEAS = listOf("Un juego de ahorcado con categorías y puntos", "Que me tome la lección de inglés cada tarde", "Que avise cada mañana si va a llover en mi ciudad", "Un diario que cada noche me pregunte cómo estuve y lo guarde", "Organizar los partidos de mi grupo: quién va y quién paga")
internal val WEB_IDEAS = listOf("Un juego de naves con niveles y récord", "Un panel para controlar mis gastos con gráficos", "Un mapa de lugares de Moquegua con fotos", "Una invitación de boda con cuenta atrás y confirmación", "Un simulador del sistema solar en 3D")

/** Filas que crecen con el texto: una ficha de una línea lo cortaría con letra grande. */
@Composable
internal fun Ideas(all: List<String>, pick: (String) -> Unit) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) { Hint("O empieza por una de estas:"); all.forEach { x -> Text(x, Modifier.fillMaxWidth().background(PanelHigh, RoundedCornerShape(12.dp)).clickable(role = Role.Button) { pick(x) }.padding(horizontal = 14.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium) } }

private fun color(s: PartStatus) = when (s) { PartStatus.DONE -> Good; PartStatus.FAILED -> Alert; PartStatus.RUNNING -> Accent; PartStatus.PENDING -> Mist }

/** Construir: la idea, sus partes y lo que les permites. Preparar el plan es una consulta; cada parte, una tarea con tu límite. */
@Composable
internal fun PlanPane(ui: CodeUi, p: CodeProject, s: CodeSettings) {
    val version by ui.projects.version.collectAsStateWithLifecycle(); val plan = remember(p.id, version) { ui.projects.plan(p.id) }; val kind by produceState<Building?>(null, p.id, version) { value = ui.engine.building(p) }; val live by ui.engine.live.collectAsStateWithLifecycle(); val now by ui.engine.buildingNow.collectAsStateWithLifecycle()
    val server by produceState(false, p.id, version) { value = withContext(Dispatchers.IO) { WebStudio.hasServer(ui.projects.of(p.id).workspace.files().map { it.path }) } }
    var idea by rememberSaveable(p.id) { mutableStateOf(plan.idea) }; var cost by remember { mutableStateOf<CodeEngine.AssistCost?>(null) }; var why by remember { mutableStateOf("") }; var asking by remember { mutableStateOf<List<Int>?>(null) }; var adding by remember { mutableStateOf(false) }; var editing by remember { mutableStateOf<Part?>(null) }; var permit by remember { mutableStateOf(false) }; var start by remember { mutableStateOf(false) }
    LaunchedEffect(idea, p.id, s.models, s.profile) { cost = null; why = ""; if (idea.trim().length < 4) return@LaunchedEffect; delay(600); try { cost = ui.engine.planCost(p, idea) } catch (e: CancellationException) { throw e } catch (e: Exception) { why = e.message.orEmpty() } }
    // Lo escrito no se pierde al salir de aquí.
    LaunchedEffect(idea) { if (idea != plan.idea) { delay(800); ui.projects.plan(p.id) { it.copy(idea = idea) } } }
    val k = kind ?: return; val busy = live.running || now != 0L || ui.busy.isNotEmpty(); val context = LocalContext.current
    fun build(ids: List<Int>) { if (ids.flatMap { i -> plan.parts.firstOrNull { it.id == i }?.let(plan::missing).orEmpty() }.isNotEmpty()) asking = ids else ui.work("Empezando…") { ui.engine.construct(p, ids) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "idea") { NexusCard(highlight = plan.parts.isEmpty()) {
            Text(if (k == Building.BOT) "¿Qué quieres que haga tu bot?" else if (k == Building.WEB) "¿Qué quieres crear?" else "¿Qué quieres que haga ${p.name}?", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(idea, { idea = it.take(4_000) }, Modifier.fillMaxWidth(), placeholder = { Text("Cuéntalo con tus palabras: lo que imagines") }, minLines = 3, maxLines = 12)
            if (idea.isBlank() && k != Building.OTHER) Ideas(if (k == Building.BOT) BOT_IDEAS else WEB_IDEAS) { idea = it }
            if (plan.questions.isNotEmpty()) Hint("Para afinarlo, añádelo arriba y rehaz el plan:\n" + plan.questions.joinToString("\n") { "• $it" }, Warn)
            val label = if (plan.parts.isEmpty()) "Preparar plan" else "Rehacer plan"; fun make() = ui.work("Pensando cómo hacerlo…") { val b = ui.engine.makePlan(p, idea); ui.say("Dividido en ${many(b.parts.count { it.status != PartStatus.DONE }, "parte", "partes")}. Revísalas y pulsa Construir") }
            if (plan.parts.isEmpty()) Button(enabled = idea.trim().length >= 4 && !busy, onClick = ::make) { Text(label) } else OutlinedButton(enabled = idea.trim().length >= 4 && !busy, onClick = ::make) { Text(label) }
            cost?.let { Hint("Una consulta con ${com.nexus.os.core.ai.ModelNames.short(it.model)}: hasta ${AiEngine.usd(it.usd)}. El plan no cambia ningún archivo.") }; if (why.isNotEmpty()) Hint(why, Alert)
        } }
        if (live.running && live.projectId == p.id) item(key = "marcha") { NexusCard { Controls(ui, p); TextButton(onClick = { ui.section = CodeSection.AGENT }) { Text("Ver qué está haciendo") } } }
        if (plan.parts.isNotEmpty()) item(key = "resumen") { NexusCard {
            if (plan.summary.isNotEmpty()) Text(plan.summary); Text("${plan.done} de ${many(plan.parts.size, "parte lista", "partes listas")}", color = if (plan.done == plan.parts.size) Good else Mist, fontWeight = FontWeight.Bold)
            if (plan.limits.isNotEmpty()) Hint("Lo que no se podrá:\n" + plan.limits.joinToString("\n") { "• $it" }, Warn)
            val rest = plan.parts.filter { it.status != PartStatus.DONE }; if (rest.size > 1) { Button(enabled = !busy, onClick = { build(rest.map { it.id }) }) { Text("Construir todo") }; Hint("Una parte tras otra. Cada una gasta como mucho ${AiEngine.usd(s.taskUsd)}, tu límite por tarea; las ${rest.size}, hasta ${AiEngine.usd(s.taskUsd * rest.size)}. Se detiene si alguna no queda bien." + if (p.permissionMap()[ToolKind.WRITE] == Permission.ASK) " Antes de guardar cambios te pide permiso; lo cambias en Configuración." else "") }
            val page = rememberPage(ui, p.id); if (plan.done > 0) Wrap { if (k == Building.BOT) Button(onClick = { ui.section = CodeSection.BOTS }) { Text("Probar el bot") } else if (page != null) { Button(onClick = { ui.show(page) }) { Text("Ver página") }; OutlinedButton(onClick = { ui.preview = page; ui.section = CodeSection.DESIGN }) { Text("Diseñar") } } }
        } }
        itemsIndexed(plan.parts, key = { _, x -> "parte${x.id}" }) { i, x -> PartCard(ui, i + 1, x, plan, busy, { build(listOf(x.id)) }, { editing = x }) { ui.work("Quitando…") { ui.projects.plan(p.id) { b -> b.copy(parts = b.parts.filter { it.id != x.id }) } } } }
        item(key = "mas") { NexusCard { Text(k.add, fontWeight = FontWeight.Bold); Hint("Escríbelo tú y se construye igual. Añadirlo no gasta."); OutlinedButton(onClick = { adding = true }) { Text("Añadir") } } }
        item(key = "permisos") { NexusCard { Text("Permisos", fontWeight = FontWeight.Bold)
            Hint(if (plan.hosts.isEmpty() && plan.keys.isEmpty()) "Nada todavía. Lo que se construya aquí no usa internet ni claves hasta que tú lo permitas." else "Solo tú puedes cambiarlos." + if (k == Building.BOT || server) " Si ya lo copiaste a Termux, cópialo otra vez." else "")
            plan.hosts.sorted().forEach { h -> Permit(h, "Internet") { ui.work("Guardando…") { ui.engine.permit(p, remove = setOf(h)) } } }
            plan.keys.sorted().forEach { h -> Permit(h, "Clave: la escribes tú en el archivo .env de Termux, no aquí") { ui.work("Guardando…") { ui.engine.permit(p, remove = setOf(h)) } } }
            OutlinedButton(enabled = !busy, onClick = { permit = true }) { Text("Añadir permiso") } } }
        if (k == Building.WEB && server) item(key = "servidor") { NexusCard { Text("Tu propio servidor", fontWeight = FontWeight.Bold); Hint("Guarda las claves y los datos compartidos. En la vista previa, sus respuestas son ejemplos; las de verdad salen al arrancarlo en Termux."); OutlinedButton(onClick = { start = true }) { Text("Ponerlo en marcha en Termux") } } }
    }
    asking?.let { ids -> NeedsDialog(ids.flatMap { i -> plan.parts.firstOrNull { it.id == i }?.let(plan::missing).orEmpty() }.distinctBy { it.name }, { asking = null }) { yes, no -> asking = null; ui.work("Guardando…") { ui.engine.permit(p, yes.filter { '.' in it }.toSet(), yes.filter { '.' !in it }.toSet(), no); ui.engine.construct(p, ids) } } }
    if (adding) PartDialog(k, null, { adding = false }) { t, w -> adding = false; ui.work("Guardando…") { ui.projects.plan(p.id) { it.add(t, w) } } }
    editing?.let { x -> PartDialog(k, x, { editing = null }) { t, w -> editing = null; ui.work("Guardando…") { ui.projects.plan(p.id) { b -> b.parts.firstOrNull { it.id == x.id }?.let { b.set(it.copy(title = t, what = w, status = if (it.status == PartStatus.DONE) PartStatus.PENDING else it.status)) } ?: b } } } }
    if (permit) PermitDialog(k, { permit = false }) { t, key -> permit = false; ui.work("Guardando…") { ui.engine.permit(p, if (key) emptySet() else setOf(t), if (key) setOf(t) else emptySet()) } }
    if (start) ServerDialog(ui, p) { start = false }
}

@Composable
private fun PartCard(ui: CodeUi, n: Int, x: Part, plan: Blueprint, busy: Boolean, build: () -> Unit, edit: () -> Unit, remove: () -> Unit) = NexusCard {
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("$n. ${x.title}", fontWeight = FontWeight.Bold); Text(x.status.label + if (x.costUsd > 0) " · ${AiEngine.usd(x.costUsd)}" else "", color = color(x.status), style = MaterialTheme.typography.bodySmall) }
        MoreMenu("Más de ${x.title}", listOfNotNull(MenuItem("Cambiar lo que pide", Icons.Rounded.Edit, enabled = x.status != PartStatus.RUNNING) { edit() }, if (x.task == 0L) null else MenuItem("Ver tareas del agente", Icons.Rounded.History) { ui.section = CodeSection.AGENT }, MenuItem("Quitar del plan", Icons.Rounded.Delete, enabled = x.status != PartStatus.RUNNING) { remove() })) }
    Text(x.what, style = MaterialTheme.typography.bodyMedium); if (x.note.isNotEmpty()) Hint(x.note, if (x.status == PartStatus.FAILED) Alert else Mist)
    (x.hosts + x.keys).forEach { h -> val ok = h.name in plan.hosts || h.name in plan.keys; Hint((if (ok) "✓ " else if (h.name in plan.refused) "✗ " else "• ") + (if ('.' in h.name) "Internet: " else "Clave: ") + h.name + price(h), if (ok) Good else Warn) }
    if (x.server) Hint("Usa un servidor propio, gratis en Termux")
    if (x.status != PartStatus.RUNNING) Wrap { if (x.status == PartStatus.DONE) OutlinedButton(enabled = !busy, onClick = build) { Text("Repetir") } else Button(enabled = !busy, onClick = build) { Text(if (x.status == PartStatus.FAILED) "Repetir" else "Construir") } }
}
private fun price(n: Need) = if (n.price.isBlank()) "" else ", ${n.price.lowercase()} según la IA"

@Composable
private fun Permit(name: String, what: String, remove: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium); Hint(what) }; IconButton(onClick = remove) { Icon(Icons.Rounded.Close, "Quitar $name") } }

/** Nada viene marcado: permitir es un gesto tuyo, no lo que queda por defecto. */
@Composable
private fun NeedsDialog(all: List<Need>, close: () -> Unit, done: (Set<String>, Set<String>) -> Unit) { val yes = remember { mutableStateMapOf<String, Boolean>() }
    AlertDialog(onDismissRequest = close, title = { Text("Necesita tu permiso") }, text = { LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Hint("Marca lo que permites. Lo que dejes sin marcar se construye sin eso, si se puede.") }
        items(all, key = { it.name }) { n -> val key = '.' !in n.name; Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Checkbox) { yes[n.name] = yes[n.name] != true }, verticalAlignment = Alignment.CenterVertically) { Checkbox(yes[n.name] == true, null); Column(Modifier.padding(start = 12.dp)) { Text(n.name, fontWeight = FontWeight.Bold); Hint((if (key) "Clave de un servicio" else "Internet") + if (n.why.isBlank()) "" else ": ${n.why}"); if (n.price.isNotBlank()) Hint("Precio según la IA: ${n.price}. Compruébalo en su página", Warn) } } }
        if (all.any { '.' !in it.name }) item { Hint("La clave la consigues tú en ese servicio y la escribes en Termux, en el archivo .env. Mientras tanto se prueba con datos de ejemplo.") }
    } }, confirmButton = { TextButton(onClick = { val ok = all.map { it.name }.filter { yes[it] == true }.toSet(); done(ok, all.map { it.name }.toSet() - ok) }) { Text("Construir") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

@Composable
private fun PartDialog(k: Building, x: Part?, close: () -> Unit, done: (String, String) -> Unit) { var t by rememberSaveable { mutableStateOf(x?.title.orEmpty()) }; var w by rememberSaveable { mutableStateOf(x?.what.orEmpty()) }
    AlertDialog(onDismissRequest = close, title = { Text(if (x == null) k.add else "Cambiar lo que pide") }, text = { LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { item { OutlinedTextField(w, { w = it.take(2_000) }, Modifier.fillMaxWidth(), label = { Text("Qué tiene que hacer") }, placeholder = { Text(k.hint) }, minLines = 3, maxLines = 10) }; item { OutlinedTextField(t, { t = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Nombre corto (opcional)") }, singleLine = true) } } },
        confirmButton = { TextButton(enabled = w.isNotBlank(), onClick = { done(t.ifBlank { w.trim().lineSequence().first().take(60) }, w) }) { Text(if (x == null) "Añadir" else "Guardar") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

@Composable
private fun PermitDialog(k: Building, close: () -> Unit, done: (String, Boolean) -> Unit) { var key by rememberSaveable { mutableStateOf(false) }; var t by rememberSaveable { mutableStateOf("") }; val ok = if (key) Permits.key(t) else Permits.host(t)
    AlertDialog(onDismissRequest = close, title = { Text("Añadir permiso") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Chips { FilterChip(!key, { key = false }, { Text("Sitio de internet") }); FilterChip(key, { key = true }, { Text("Clave de un servicio") }) }
        OutlinedTextField(t, { t = it.take(120) }, Modifier.fillMaxWidth(), label = { Text(if (key) "Nombre de la clave" else "Sitio") }, placeholder = { Text(if (key) "CLIMA_CLAVE" else "api.ejemplo.com") }, singleLine = true)
        Hint(if (key) "Solo el nombre, nunca la clave. La clave se escribe en Termux, en el archivo .env." + (if (k == Building.WEB) " Una página sola no puede guardar claves: hace falta el servidor propio." else "") else "El código de este proyecto podrá enviar y recibir datos de ese sitio, y de ningún otro.") } },
        confirmButton = { TextButton(enabled = ok != null, onClick = { done(ok!!, key) }) { Text("Permitir") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

@Composable
private fun ServerDialog(ui: CodeUi, p: CodeProject, close: () -> Unit) { var folder by rememberSaveable { mutableStateOf("") }; val path = folder.ifEmpty { "~/webs/${ui.engine.botFolder(p)}" }
    AlertDialog(onDismissRequest = close, title = { Text("Poner en marcha el servidor") }, text = { LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { if (folder.isEmpty()) { Hint("1. NEXUS copia la página a $path. Tu .env y los datos que ya tuviera se conservan."); OutlinedButton(enabled = ui.busy.isEmpty(), onClick = { ui.work("Copiando a Termux…") { folder = ui.engine.installServer(p); ui.say("Copiado en $folder") } }) { Text("Copiar a Termux") }; ui.message?.takeIf { ui.bad }?.let { Hint(it, Alert) } } else Text("✓ Copiado en $folder", color = Good) }
        item { Hint("2. Pega esto en Termux y escribe tus claves, si usa alguna. En nano, guarda con Ctrl + O y Enter, y sal con Ctrl + X:"); Orders(ui, listOf("pkg upgrade -y", "pkg install -y nodejs-lts", "cd $path", "cp -n .env.example .env", "nano .env")) }
        item { Hint("3. Cuando hayas salido de nano, arráncalo y abre http://127.0.0.1:3000 en tu navegador:"); Orders(ui, listOf("cd $path", "termux-wake-lock", "node servidor/index.js")) }
        item { Hint("Así solo lo ves tú, en este teléfono. Para que lo use más gente hay que subirlo a un alojamiento con Node.js; algunos tienen plan gratuito.") } } }, confirmButton = { TextButton(onClick = close) { Text("Cerrar") } }) }
