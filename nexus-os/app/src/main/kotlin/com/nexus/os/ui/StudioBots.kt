package com.nexus.os.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.code.CodeEngine
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.code.JsSandbox
import com.nexus.os.core.code.BotAnswer
import com.nexus.os.core.code.BotChannel
import com.nexus.os.core.code.BotFeature
import com.nexus.os.core.code.BotProduct
import com.nexus.os.core.code.BotSpec
import com.nexus.os.core.code.Bots
import com.nexus.os.core.code.CodeException
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.Templates
import com.nexus.os.data.CodeProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** El borrador del asistente: sobrevive a girar la pantalla y a cerrar la aplicación. */
internal object BotDraft {
    private fun prefs(c: Context) = c.getSharedPreferences("bots", Context.MODE_PRIVATE)
    fun load(c: Context) = prefs(c).getString("borrador", null)?.let(Bots::draft)
    fun save(c: Context, s: BotSpec?) = prefs(c).edit { if (s == null) remove("borrador") else putString("borrador", Bots.draft(s)) }
}

private enum class BotView { PANEL, BUILD, EDIT, TALK }

@Composable
internal fun BotsPane(ui: CodeUi, p: CodeProject?, s: CodeSettings) {
    val version by ui.projects.version.collectAsStateWithLifecycle(); val context = LocalContext.current
    val spec by produceState<Pair<Long, BotSpec?>?>(null, p?.id, version) { value = (p?.id ?: 0L) to p?.let { ui.engine.botSpec(it) } }; val mine = spec?.takeIf { it.first == (p?.id ?: 0L) }
    var view by rememberSaveable(p?.id) { mutableStateOf(BotView.PANEL) }; var draft by remember { mutableStateOf<BotSpec?>(null) }
    // «Crea un bot que…», dicho en el chat, llega como idea.
    LaunchedEffect(ui.idea) { val i = ui.idea; if (i.isNotEmpty()) { ui.idea = ""; draft = Bots.named(i).copy(money = s.money, custom = i); view = BotView.BUILD } }
    BackHandler(enabled = view != BotView.PANEL) { view = BotView.PANEL }
    val now = mine?.second
    when {
        view == BotView.BUILD -> BotWizard(ui, draft ?: remember { BotDraft.load(context) } ?: BotSpec(money = s.money), null, { x -> draft = x; BotDraft.save(context, x) }) { view = BotView.PANEL }
        view == BotView.EDIT && p != null && now != null -> { var x by remember(p.id) { mutableStateOf(now) }; BotWizard(ui, x, p, { x = it }) { view = BotView.PANEL } }
        view == BotView.TALK && p != null && now != null -> BotTalk(ui, p, now) { view = BotView.PANEL }
        mine == null -> Unit
        else -> BotPanel(ui, p, now, { draft = null; view = BotView.BUILD }, { view = BotView.EDIT }) { view = BotView.TALK }
    }
}

@Composable
private fun BotPanel(ui: CodeUi, p: CodeProject?, spec: BotSpec?, build: () -> Unit, edit: () -> Unit, talk: () -> Unit) {
    val context = LocalContext.current; var termux by remember { mutableStateOf(false) }; var folder by rememberSaveable(p?.id) { mutableStateOf("") }; val has = remember { BotDraft.load(context) != null }; val version by ui.projects.version.collectAsStateWithLifecycle(); val needsNpm by produceState(false, p?.id, version) { value = p != null && withContext(Dispatchers.IO) { "\"dependencies\"" in ui.projects.of(p.id).workspace.textOrNull("package.json").orEmpty() } }; val newer by produceState(false, p?.id, version) { value = p != null && spec != null && withContext(Dispatchers.IO) { !ui.projects.of(p.id).workspace.exists("src/web.js") } }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u -> if (u != null && p != null) ui.work("Exportando…") { val r = ui.projects.exportZip(p, u); ui.say("${r.files} archivos exportados, sin claves ni sesiones") } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (p != null && spec != null && newer) item { NexusCard(highlight = true) { Text("Tu bot puede hacer más", fontWeight = FontWeight.Bold); Hint("Se creó con una versión anterior. Actualízalo para usar internet, fotos, botones, encuestas y tareas programadas. Lo que cambiaste tú se conserva."); Button(enabled = ui.busy.isEmpty(), onClick = { ui.work("Actualizando…") { val u = ui.engine.botUpdate(p, spec); ui.projects.apply(p, u.changes, "Actualizar el bot"); ui.say("Actualizado." + if (u.kept.isEmpty()) " Vuelve a probarlo" else " Se quedan como estaban, por ser tuyos: ${u.kept.take(4).joinToString()}") } }) { Text("Actualizar bot") } } }
        if (p != null && spec != null) {
            item { val runs by remember(p.id) { ui.graph.codeDao.runs(p.id) }.collectAsStateWithLifecycle(emptyList()); val v by ui.projects.version.collectAsStateWithLifecycle(); val changed by produceState(0L, p.id, v) { value = withContext(Dispatchers.IO) { val w = ui.projects.of(p.id).workspace; w.files().maxOfOrNull { w.file(it.path).lastModified() } ?: 0 } }
                val t = runs.firstOrNull { it.kind == CodeEngine.TESTS }
                HeroCard { Text(spec.name.ifBlank { p.name }, style = MaterialTheme.typography.titleLarge); Hint(spec.channel.label + if (spec.channel.risk.isEmpty()) "" else ", ${if (spec.channel == BotChannel.WHATSAPP_BAILEYS) "no oficial" else "API de Meta"}")
                    // Solo se afirma lo que se comprobó, y deja de valer si el código cambia.
                    if (t == null) Text("Pruebas pendientes", color = Warn) else if (t.ok != true) Text("Falló una prueba", color = Alert) else if (t.at + t.seconds * 1000L + 2_000 < changed) Text("Cambió desde la última prueba: vuelve a probarlo", color = Warn) else Text("Verificado en simulador: ${many(t.passed ?: 0, "prueba bien", "pruebas bien")}", color = Good)
                    Hint("Con tu cuenta real: sin comprobar. NEXUS no se conecta a ella.")
                    Wrap { Button(onClick = talk) { Text("Simular") }; OutlinedButton(enabled = ui.busy.isEmpty(), onClick = { ui.work("Probando en el teléfono, sin conexión…") { val r = ui.engine.tests(p); ui.say(if (r.ok == true) "${r.passed} pruebas bien" else "Hay pruebas que fallan. Mira el detalle en Pruebas"); ui.bad = r.ok != true } }) { Text("Probar") }; OutlinedButton(onClick = edit) { Text("Configurar") } } } }
            item { Group { NavRow(null, "Construir con IA", "Comandos nuevos, o lo que imagines, por partes") { ui.section = CodeSection.IDEA }; Divider(); NavRow(null, "Abrir el código", "Todos sus archivos, para editarlos a mano") { ui.section = CodeSection.FILES }; Divider(); NavRow(null, "Ponerlo en marcha en Termux", "Copiarlo y ver los pasos. Lo arrancas tú") { termux = true }; Divider(); NavRow(null, "Exportar ZIP", "Sin claves, sesión ni conversaciones") { zip.launch(Templates.slug(p.name) + ".zip") } } }
        }
        item { NexusCard { Text(if (spec == null) "Crea un bot para Telegram o WhatsApp" else "Otro bot", fontWeight = FontWeight.Bold); Hint("Eliges qué sabe hacer y NEXUS prepara todos los archivos. No gasta, y puedes simularlo sin cuenta."); Button(onClick = build) { Text(if (has) "Seguir con el borrador" else "Crear bot") }; if (has) TextButton(onClick = { BotDraft.save(context, null); build() }) { Text("Empezar de nuevo") } } }
        if (spec == null) item { Hint("¿Ya tienes un bot? Impórtalo en Proyectos desde un ZIP o una carpeta: se trabaja sobre una copia y el tuyo no cambia. El simulador solo entiende los creados aquí.") }
    }
    if (termux && p != null && spec != null) { val path = folder.ifEmpty { "~/bots/${ui.engine.botFolder(p)}" }; // En dos partes: lo que se pega detrás de «nano» acabaría escrito dentro del archivo.
        val first = listOf("pkg upgrade -y", "pkg install -y nodejs-lts", "cd $path", "cp -n .env.example .env", "nano .env"); val then = listOfNotNull("cd $path", if (needsNpm) "npm install" else null, "termux-wake-lock", "node index.js")
        AlertDialog(onDismissRequest = { termux = false }, title = { Text("Ponerlo en marcha") }, text = { LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Antes necesitas:"); spec.channel.needs.forEach { Hint("• $it") }; if (spec.channel.risk.isNotEmpty()) Hint(spec.channel.risk, Warn) }
            item { if (folder.isEmpty()) { Hint("1. NEXUS copia el bot a $path. Si ya existe, respeta tu .env, su sesión y su memoria."); OutlinedButton(enabled = ui.busy.isEmpty(), onClick = { ui.work("Copiando a Termux…") { folder = ui.engine.installBot(p); ui.say("Copiado en $folder") } }) { Text("Copiar a Termux") }; ui.message?.takeIf { ui.bad }?.let { Hint(it, Alert) } } else Text("✓ Copiado en $folder", color = Good) }
            item { Hint("2. Pega esto en Termux y escribe tus datos. En nano, guarda con Ctrl + O y Enter, y sal con Ctrl + X:"); Orders(ui, first) }
            item { Hint("3. Cuando hayas salido de nano, arráncalo:"); Orders(ui, then) }
            item { Hint("Tus claves se escriben solo en el .env de Termux. No las pegues en NEXUS ni en el chat. Para detener el bot: Ctrl + C.") } } }, confirmButton = { TextButton(onClick = { termux = false }) { Text("Cerrar") } }) }
}

@Composable
internal fun Orders(ui: CodeUi, l: List<String>) { val context = LocalContext.current; val t = l.joinToString("\n"); SelectionContainer { Text(t, Modifier.fillMaxWidth().background(Night, RoundedCornerShape(10.dp)).padding(10.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }; TextButton(onClick = { copy(context, t); ui.say("Órdenes copiadas") }) { Text("Copiar") } }

// --- Asistente ---

@Composable
private fun BotWizard(ui: CodeUi, s: BotSpec, editing: CodeProject?, set: (BotSpec) -> Unit, close: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }; val names = listOf("Tu idea", "Extras ya hechos", "Textos", "Resumen"); val context = LocalContext.current; var update by remember { mutableStateOf<Bots.Update?>(null) }; val list = rememberLazyListState()
    LaunchedEffect(step) { list.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Paso ${step + 1} de ${names.size}: ${names[step]}", color = Accent, fontWeight = FontWeight.Bold) }
        when (step) { 0 -> channel(s, editing != null, set); 1 -> features(s, set); 2 -> texts(s, set); else -> summary(s) }
        val problems = Bots.problems(s); val here = if (step == 0) listOfNotNull(if (s.name.isBlank()) "Ponle un nombre al bot" else null) else if (step == 3) problems else emptyList()
        if (here.isNotEmpty()) item { Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { here.forEach { Hint(it, if (step == 3) Alert else Mist) } } }
        item { Wrap { if (step < 3) Button(enabled = here.isEmpty(), onClick = { step++ }) { Text("Siguiente") }
            else if (editing == null) Button(enabled = problems.isEmpty() && ui.busy.isEmpty(), onClick = { ui.work("Creando el bot…") { ui.engine.createBot(s); BotDraft.save(context, null); close(); if (s.custom.isBlank()) ui.say("Bot creado. Pulsa Simular para hablar con él") else { ui.say("Bot creado. Ahora prepara el plan para construir tu idea"); ui.section = CodeSection.IDEA } } }) { Text("Crear bot") }
            else Button(enabled = problems.isEmpty() && ui.busy.isEmpty(), onClick = { ui.work("Comparando…") { update = ui.engine.botUpdate(editing, s).also { if (it.changes.isEmpty()) throw CodeException("No hay nada que cambiar") } } }) { Text("Ver cambios") }
            OutlinedButton(onClick = { if (step == 0) close() else step-- }) { Text(if (step == 0) "Cancelar" else "Atrás") } } }
    }
    update?.let { u -> AlertDialog(onDismissRequest = { update = null }, title = { Text("Cambios en el bot") }, text = { LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (u.kept.isNotEmpty()) item { Hint("Personalizados por ti, se quedan como están: ${u.kept.joinToString()}. Si el cambio necesita tocarlos, hazlo a mano o pídeselo al agente.", Warn) }; itemsIndexed(u.changes.filter { it.path != Bots.MANIFEST }) { _, c -> DiffCard(c) } } },
        confirmButton = { TextButton(onClick = { update = null; ui.work("Aplicando…") { ui.projects.apply(editing!!, u.changes, "Configurar el bot"); ui.say("Bot actualizado. Vuelve a probarlo"); close() } }) { Text("Aplicar") } }, dismissButton = { TextButton(onClick = { update = null }) { Text("Cancelar") } }) }
}

@Composable
private fun Entry(label: String, value: String, lines: Int = 1, hint: String = "", type: KeyboardType = KeyboardType.Text, set: (String) -> Unit) = OutlinedTextField(value, { set(it.take(600)) }, Modifier.fillMaxWidth(), label = { Text(label) }, placeholder = if (hint.isEmpty()) null else ({ Text(hint) }), singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else 8, keyboardOptions = KeyboardOptions(keyboardType = type))

private fun LazyListScope.channel(s: BotSpec, editing: Boolean, set: (BotSpec) -> Unit) {
    item { Entry("Nombre del bot", s.name) { set(s.copy(name = it.take(60))) } }
    if (!editing) { item { OutlinedTextField(s.custom, { v -> set(s.copy(custom = v.take(2_000))) }, Modifier.fillMaxWidth(), label = { Text("¿Qué quieres que haga?") }, placeholder = { Text("Lo que imagines, con tus palabras") }, minLines = 3, maxLines = 10) }
        if (s.custom.isBlank()) item { Wrap { BOT_IDEAS.forEach { x -> FilterChip(false, { set(s.copy(custom = x)) }, { Text(x) }) } } } else item { Hint("Lo construye la IA por partes después de crearlo: verás qué hará cada una y cuánto puede costar.") } }
    item { SectionTitle("Dónde funciona") }
    itemsIndexed(BotChannel.entries.toList()) { _, c -> NexusCard(Modifier.clickable(role = Role.RadioButton) { set(s.copy(channel = c, prefix = if (c == BotChannel.TELEGRAM) "/" else s.prefix, features = s.features.filter { it.blocked(c) == null }.toSet())) }, highlight = s.channel == c) { Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(s.channel == c, null); Column(Modifier.padding(start = 10.dp)) { Text(c.label, fontWeight = FontWeight.Bold); Hint(c.detail) } }
        if (s.channel == c) { if (c.risk.isNotEmpty()) Hint(c.risk, Warn); Hint("Vas a necesitar:\n" + c.needs.joinToString("\n") { "• $it" }) } } }
    if (editing) item { Hint("Si cambias de canal se añade el nuevo; revisa después el archivo .env en Termux.") }
}

private fun LazyListScope.features(s: BotSpec, set: (BotSpec) -> Unit) {
    item { Hint("Opcionales y gratis: ya están programados y probados. Lo demás lo construyes después. Siempre incluye ${s.prefix}inicio, ${s.prefix}ayuda y ${s.prefix}estado, este último solo para ti.") }
    com.nexus.os.core.code.BotUse.entries.forEach { use -> item(key = use.name) { SectionTitle(use.label) }; item(key = "${use.name}-l") { Group { BotFeature.entries.filter { it.use == use }.forEachIndexed { i, f -> if (i > 0) Divider(); val no = f.blocked(s.channel); val on = f in s.features
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = no == null, role = Role.Checkbox) { set(s.copy(features = if (on) s.features - f else s.features + f)) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(on, null, enabled = no == null); Column(Modifier.padding(start = 12.dp)) { Text(f.label, color = if (no == null) Ink else Neutral); Hint(no ?: f.detail, if (no == null) Mist else Warn); if (on) f.note(s.channel)?.let { Hint(it, Rose) } } } } } } }
    item { Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Checkbox) { set(s.copy(private = !s.private)) }, verticalAlignment = Alignment.CenterVertically) { Checkbox(s.private, null); Column(Modifier.padding(start = 12.dp)) { Text("Solo para quien yo autorice"); Hint("Si no, responde a cualquiera que le escriba") } } }
}

private fun LazyListScope.texts(s: BotSpec, set: (BotSpec) -> Unit) { val f = s.active
    item { Hint("Puedes usar {nombre}, {bot} y {prefijo}: se cambian solos.") }; item { Entry("Saludo la primera vez", s.welcome, 2) { set(s.copy(welcome = it)) } }; item { Entry("Cuando no entiende", s.unknown, 2) { set(s.copy(unknown = it)) } }
    if (s.channel != BotChannel.TELEGRAM) item { Entry("Signo de los comandos", s.prefix) { set(s.copy(prefix = it.trim().take(3))) } }
    if (BotFeature.ANSWERS in f) { item { SectionTitle("Respuestas fijas") }
        itemsIndexed(s.answers) { i, a -> fun put(x: BotAnswer) = set(s.copy(answers = s.answers.toMutableList().also { it[i] = x }))
            NexusCard { Removable("Respuesta ${i + 1}") { set(s.copy(answers = s.answers.filterIndexed { k, _ -> k != i })) }; var words by remember(s.answers.size) { mutableStateOf(a.words.joinToString(", ")) }; Entry("Si el mensaje lleva", words, hint = "precio, cuánto cuesta") { words = it; put(a.copy(words = it.split(',').map(String::trim).filter(String::isNotEmpty))) }; Entry("Responde", a.reply, 2) { put(a.copy(reply = it)) } } }
        item { OutlinedButton(enabled = s.answers.size < 60, onClick = { set(s.copy(answers = s.answers + BotAnswer(emptyList(), ""))) }) { Text("Añadir respuesta") } } }
    if (BotFeature.CATALOG in f) { item { SectionTitle("Catálogo") }; item { Entry("Moneda", s.money) { set(s.copy(money = it.take(5))) } }
        itemsIndexed(s.products) { i, a -> fun put(x: BotProduct) = set(s.copy(products = s.products.toMutableList().also { it[i] = x }))
            NexusCard { Removable("Producto ${i + 1}") { set(s.copy(products = s.products.filterIndexed { k, _ -> k != i })) }; var price by remember(s.products.size) { mutableStateOf(if (a.price == 0.0) "" else "%.2f".format(java.util.Locale.US, a.price)) }; Entry("Nombre", a.name) { put(a.copy(name = it.take(80))) }; Entry("Precio", price, type = KeyboardType.Decimal) { v -> price = v.filter { c -> c.isDigit() || c == '.' || c == ',' }; put(a.copy(price = price.replace(',', '.').toDoubleOrNull() ?: 0.0)) }; Entry("Descripción", a.about) { put(a.copy(about = it)) } } }
        item { OutlinedButton(enabled = s.products.size < 200, onClick = { set(s.copy(products = s.products + BotProduct("", 0.0))) }) { Text("Añadir producto") } } }
    if (BotFeature.HOURS in f) { item { SectionTitle("Horario") }; item { Wrap { listOf(1 to "Lun", 2 to "Mar", 3 to "Mié", 4 to "Jue", 5 to "Vie", 6 to "Sáb", 0 to "Dom").forEach { (d, l) -> FilterChip(d in s.days, { set(s.copy(days = if (d in s.days) s.days - d else s.days + d)) }, { Text(l) }) } } }
        item { Entry("Abre", s.from, hint = "09:00") { set(s.copy(from = it.trim().take(5))) } }; item { Entry("Cierra", s.to, hint = "18:00") { set(s.copy(to = it.trim().take(5))) } }; item { Entry("Mensaje fuera de hora", s.closed, 2) { set(s.copy(closed = it)) } } }
    if (BotFeature.WELCOME in f) { item { SectionTitle("Grupos") }; item { Entry("Saludo a quien entra", s.group, 2) { set(s.copy(group = it)) } } }
    if (BotFeature.MODERATION in f) { item { SectionTitle("Moderación") }; item { var w by remember { mutableStateOf(s.banned.joinToString(", ")) }; Entry("Palabras no permitidas", w, 2, "separadas por comas") { w = it; set(s.copy(banned = it.split(',').map(String::trim).filter(String::isNotEmpty))) } }; item { Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Checkbox) { set(s.copy(links = !s.links)) }, verticalAlignment = Alignment.CenterVertically) { Checkbox(s.links, null); Text("Borrar también los enlaces", Modifier.padding(start = 12.dp)) } } }
    if (BotFeature.AI in f) { item { SectionTitle("Respuestas con IA") }; item { Entry("Cómo debe responder", s.ai, 4) { set(s.copy(ai = it)) } }; item { Hint("Como mucho, ${s.aiDaily} respuestas al día"); Chips { listOf(20, 50, 100, 300).forEach { n -> FilterChip(s.aiDaily == n, { set(s.copy(aiDaily = n)) }, { Text("$n") }) } } } }
    if (BotFeature.DAILY in f) { item { SectionTitle("Mensaje de cada día") }; item { Entry("A qué hora", s.dailyAt, hint = "08:00") { set(s.copy(dailyAt = it.trim().take(5))) } }; item { var w by remember { mutableStateOf(s.daily.joinToString("\n")) }; OutlinedTextField(w, { w = it.take(6_000); set(s.copy(daily = w.lines().map(String::trim).filter(String::isNotEmpty))) }, Modifier.fillMaxWidth(), label = { Text("Mensajes, uno por línea") }, minLines = 3, maxLines = 10) }; item { Hint("Sale uno distinto cada día, solo a quien escriba ${s.prefix}avisos y lo active.") } }
}

@Composable
private fun Removable(title: String, remove: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), color = Mist); IconButton(onClick = remove) { Icon(Icons.Rounded.Close, "Quitar $title") } }

private fun LazyListScope.summary(s: BotSpec) {
    item { NexusCard(highlight = true) { Text(s.name.ifBlank { "Sin nombre" }, style = MaterialTheme.typography.titleLarge); Hint(s.channel.label); Text(if (s.active.isEmpty()) "Comandos básicos" else s.active.joinToString { it.label }); Hint(if (s.private) "Solo atiende a quien autorices" else "Responde a cualquiera que le escriba"); if (s.channel.risk.isNotEmpty()) Hint(s.channel.risk, Warn) } }
    item { NexusCard { Text("Archivos que se crean", fontWeight = FontWeight.Bold); val files = remember(s) { runCatching { Bots.create(s).keys.sorted() }.getOrDefault(emptyList()) }; Expander("${files.size} archivos", "ver") { Text(tree(files), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }; Hint("Salen de plantillas probadas: no gasta saldo, no se conecta a nada y no pide tus claves.") } }
}
private fun tree(files: List<String>): String { val seen = HashSet<String>(); val b = StringBuilder(); for (f in files.sortedWith(compareBy({ '/' !in it }, { it }))) { val parts = f.split('/'); for (i in 0 until parts.size - 1) { val d = parts.take(i + 1).joinToString("/"); if (seen.add(d)) b.append("  ".repeat(i)).append(parts[i]).append("/\n") }; b.append("  ".repeat(parts.size - 1)).append(parts.last()).append('\n') }; return b.toString().trimEnd() }

// --- Simulador ---

@Composable
private fun BotTalk(ui: CodeUi, p: CodeProject, s: BotSpec, close: () -> Unit) {
    val version by ui.projects.version.collectAsStateWithLifecycle(); var text by rememberSaveable { mutableStateOf("") }; var group by rememberSaveable { mutableStateOf(false) }; var boss by rememberSaveable { mutableStateOf(false) }; var replies by remember { mutableStateOf<List<List<JsSandbox.BotReply>>>(emptyList()) }; var problem by remember { mutableStateOf("") }; var thinking by remember { mutableStateOf(false) }; val list = rememberLazyListState(); val talk = ui.talk; val groups = s.channel != BotChannel.WHATSAPP_CLOUD
    // Se repite entera con el código de ahora: así, si lo cambias, ves el efecto en la misma conversación.
    LaunchedEffect(talk.size, version) { if (talk.isEmpty()) { replies = emptyList(); problem = ""; return@LaunchedEffect }; thinking = true; try { ui.engine.sandbox.simulate(ui.projects.of(p.id).workspace, talk.toList()).onSuccess { replies = it; problem = "" }.onFailure { problem = it.message.orEmpty() } } finally { thinking = false }; delay(60); list.animateScrollToItem(maxOf(0, list.layoutInfo.totalItemsCount - 1)) }
    fun at() = maxOf(System.currentTimeMillis() + ui.ahead, (talk.lastOrNull()?.at ?: 0) + 1)
    fun send(t: String, kind: String = "") { val x = t.trim(); if (x.isEmpty() && kind.isEmpty() || thinking) return; if (talk.size >= 60) { problem = "La conversación llegó a 60 mensajes. Empieza otra"; return }; talk += JsSandbox.BotSay(x.take(1_000), at(), group && groups, boss, kind = kind); if (kind.isEmpty()) text = "" }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(s.name.ifBlank { p.name }, fontWeight = FontWeight.Bold); Hint("Simulador: sin cuenta, sin internet y sin gastar") }; TextButton(onClick = close) { Text("Cerrar") } }
        Chips { Box(Modifier.padding(start = 8.dp)); if (groups) FilterChip(group, { group = !group }, { Text("En un grupo") }); FilterChip(boss, { boss = !boss }, { Text("Como administrador") }); FilterChip(false, { ui.ahead += 3_600_000; if (!thinking) talk += JsSandbox.BotSay("", at(), clock = true) }, { Text("Adelantar 1 hora") }); listOf("foto" to "Enviar foto", "voz" to "Enviar audio", "ubicacion" to "Enviar ubicación", "archivo" to "Enviar archivo").forEach { (k, l) -> FilterChip(false, { send("", k) }, { Text(l) }) }; FilterChip(false, { talk.clear(); ui.ahead = 0 }, { Text("Empezar otra") }) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (talk.isEmpty()) item { Hint("Escribe algo, o prueba con:"); Wrap { (listOf("inicio", "ayuda") + listOf(BotFeature.CATALOG to "catalogo", BotFeature.REMINDERS to "recordar 30 m probar", BotFeature.GAME to "juego", BotFeature.TRIVIA to "trivia", BotFeature.LIST to "lista pan, leche", BotFeature.WEATHER to "clima Arequipa", BotFeature.POLL to "encuesta ¿Cuándo? | Sábado | Domingo", BotFeature.RAFFLE to "sorteo", BotFeature.DAILY to "avisos").filter { it.first in s.active }.map { it.second }).forEach { c -> FilterChip(false, { send(s.prefix + c) }, { Text(s.prefix + c) }) } } }
            itemsIndexed(talk.toList()) { i, m -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) { if (m.clock) Hint("⏩ Pasó una hora") else Bubble(when (m.kind) { "foto" -> "🖼️ Una foto"; "voz" -> "🎤 Un audio"; "ubicacion" -> "📍 Una ubicación"; "archivo" -> "📎 Un archivo"; else -> m.text }, true, if (m.group) "Tú, en el grupo" + (if (m.admin) " como administrador" else "") else if (m.admin) "Tú, como administrador" else "Tú"); val r = replies.getOrNull(i); if (r != null) { if (r.isEmpty() && !m.clock) Hint("El bot no responde a esto") else r.forEach { x -> Bubble(x.text, false, "Bot"); if (x.buttons.isNotEmpty()) Wrap { x.buttons.forEach { (t, v) -> OutlinedButton(enabled = !thinking, onClick = { send(v) }) { Text(t) } } } } } } }
            if (problem.isNotEmpty()) item { NexusCard { Text("El código del bot falló", color = Alert, fontWeight = FontWeight.Bold); SelectionContainer { Text(problem, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }; val (file, line) = where(problem); Wrap { if (file != null && ui.projects.of(p.id).workspace.exists(file)) OutlinedButton(onClick = { ui.open(file, line) }) { Text("Abrir código") }; OutlinedButton(onClick = { ui.goal = "El bot falla en el simulador con este error, corrígelo:\n$problem"; ui.mode = CodeMode.DEBUG; if (file != null) { ui.selected.clear(); ui.selected += file }; ui.section = CodeSection.AGENT }) { Text("Corregir con IA") } } } }
            if (thinking) item { Hint("…") } }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Escríbele al bot") }, maxLines = 4, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send(text) })); IconButton(enabled = text.isNotBlank() && !thinking, onClick = { send(text) }) { Icon(Icons.AutoMirrored.Rounded.Send, "Enviar al bot") } }
    }
}
/** El archivo y la línea que nombra un error de JavaScript, si los nombra. */
private fun where(t: String): Pair<String?, Int> = Regex("(?:at |\\()([\\w./-]+\\.js):(\\d+)").find(t)?.let { it.groupValues[1] to (it.groupValues[2].toIntOrNull() ?: 0) } ?: (null to 0)

@Composable
private fun Bubble(text: String, mine: Boolean, who: String) = Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) { Text(who, color = Mist, style = MaterialTheme.typography.labelSmall); SelectionContainer { Text(text, Modifier.widthIn(max = 320.dp).background(if (mine) Chosen else Panel, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) } }
