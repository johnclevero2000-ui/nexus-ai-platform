package com.nexus.os.ui

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.code.ConsoleLine
import com.nexus.os.code.NexusLanguage
import com.nexus.os.code.Preview
import com.nexus.os.core.code.Assist
import com.nexus.os.core.code.CodeCommands
import com.nexus.os.core.code.CodeException
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.Exclusions
import com.nexus.os.core.code.Lang
import com.nexus.os.core.code.Paths
import com.nexus.os.core.code.Problem
import com.nexus.os.core.code.RunWhere
import com.nexus.os.core.code.Symbol
import com.nexus.os.core.code.WebPages
import com.nexus.os.core.terminal.Review
import com.nexus.os.data.CodeProject
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EditorPane(ui: CodeUi, p: CodeProject, s: CodeSettings) {
    val path = ui.file
    if (path.isEmpty()) { Column(Modifier.padding(16.dp)) { NexusCard { Text("Ningún archivo abierto"); Button(onClick = { ui.section = CodeSection.FILES }) { Text("Ir al Explorador") } } }; return }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { ui.tabs.toList().forEach { t -> FilterChip(t == path, { ui.file = t; ui.line = 0 }, { Text(Paths.name(t)) }, trailingIcon = { Icon(Icons.Rounded.Close, "Cerrar ${Paths.name(t)}", Modifier.size(16.dp).clickable { ui.tabs -= t; if (ui.file == t) ui.file = ui.tabs.lastOrNull().orEmpty() }) }) } }
        Box(Modifier.weight(1f)) { androidx.compose.runtime.key(p.id, path) { OpenFile(ui, p, s, path) } }
    }
}

@Composable
private fun OpenFile(ui: CodeUi, p: CodeProject, s: CodeSettings, path: String) {
    val context = LocalContext.current; val lang = remember(path) { Lang.of(path) }; var editor by remember { mutableStateOf<CodeEditor?>(null) }; var loaded by remember { mutableStateOf<String?>(null) }; var problem by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) }; var edits by remember { mutableIntStateOf(0) }; var errors by remember { mutableStateOf(emptyList<Problem>()) }; var at by remember { mutableStateOf(1 to 1) }; var menu by remember { mutableStateOf(false) }; var searching by remember { mutableStateOf(false) }; var recovered by remember { mutableStateOf<String?>(null) }
    var outline by remember { mutableStateOf<List<Symbol>?>(null) }; var uses by remember { mutableStateOf<Pair<String, List<com.nexus.os.code.CodeEngine.Hit>>?>(null) }; var output by remember { mutableStateOf<String?>(null) }; var confirm by remember { mutableStateOf<Review.Accepted?>(null) }; var assist by remember { mutableStateOf<Triple<String, Int, Int>?>(null) }; val marks = remember { mutableStateListOf<Int>() }; val version by ui.projects.version.collectAsStateWithLifecycle()
    val names by produceState(emptyList<String>(), p.id, version) { value = withContext(Dispatchers.IO) { runCatching { ui.projects.of(p.id).index.find("", false, 1_500).map { it.second.name }.distinct() }.getOrDefault(emptyList()) } }

    fun text() = editor?.text?.toString().orEmpty()
    suspend fun save() { val t = text(); ui.projects.save(p, path, t); loaded = t; dirty = false }
    /** Otro proceso (el agente, restaurar) pudo cambiar el archivo: se vuelve a leer si aquí no hay nada sin guardar. */
    LaunchedEffect(version, editor) { val e = editor ?: return@LaunchedEffect; try { val t = withContext(Dispatchers.IO) { ui.projects.of(p.id).workspace.text(path) }; if (t != loaded && !dirty) { val l = e.cursor.leftLine; e.setText(t); loaded = t; if (ui.line == 0 && l in 1 until e.text.lineCount) e.setSelection(l, 0) } else if (t != loaded) { problem = "El archivo cambió fuera del editor. Si guardas, se queda tu versión" }
            if (recovered == null && !dirty) recovered = ui.projects.recovered(p.id, path) } catch (x: Exception) { if (x is kotlinx.coroutines.CancellationException) throw x; problem = x.message; loaded = null } }
    LaunchedEffect(ui.line, loaded) { val e = editor ?: return@LaunchedEffect; if (ui.line > 0 && loaded != null) { delay(150); val l = (ui.line - 1).coerceIn(0, e.text.lineCount - 1); e.setSelection(l, 0); e.ensurePositionVisible(l, 0); ui.line = 0 } }
    // Mientras escribes: comprobación gratuita y un borrador recuperable. El archivo solo cambia al guardar.
    LaunchedEffect(edits) { if (editor == null || edits == 0) return@LaunchedEffect; delay(700); val t = text(); errors = withContext(Dispatchers.Default) { NexusLanguage.check(path, t) }; editor?.diagnostics = NexusLanguage.diagnostics(t, errors); if (dirty) ui.projects.keepDraft(p.id, path, t) }
    LaunchedEffect(loaded) { val t = loaded ?: return@LaunchedEffect; errors = withContext(Dispatchers.Default) { NexusLanguage.check(path, t) }; editor?.diagnostics = NexusLanguage.diagnostics(t, errors) }
    DisposableEffect(Unit) { onDispose { val t = text(); val keep = dirty; if (keep) ui.scope.launch { ui.projects.keepDraft(p.id, path, t) }; editor?.release() } }
    BackHandler(enabled = searching) { searching = false; editor?.searcher?.stopSearch() }

    fun runIt() { when {
        Preview.visible(path) -> { ui.work("Guardando…") { if (dirty) save(); ui.preview = path; ui.section = CodeSection.PREVIEW } }
        lang == Lang.JAVASCRIPT -> ui.work("Ejecutando en el teléfono, sin internet…") { if (dirty) save(); val r = ui.engine.sandbox.run(path, ui.projects.of(p.id).workspace); output = (if (r.ok) "Terminó bien\n\n" else "Terminó con errores\n\n") + r.output }
        else -> { val r = CodeCommands.run(path)?.let(CodeCommands::review); if (r is Review.Accepted) { val no = ui.engine.termux.ready(); if (no != null) { ui.message = no; ui.bad = true } else confirm = r } else { ui.message = "${lang.label}: ${lang.run.joinToString { it.label.replaceFirstChar(Char::lowercase) }}"; ui.bad = false } } } }

    Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        IconButton(enabled = dirty, onClick = { ui.work("Guardando…") { save() } }) { Icon(Icons.Rounded.Save, "Guardar") }
        IconButton(onClick = { editor?.undo() }) { Icon(Icons.AutoMirrored.Rounded.Undo, "Deshacer") }; IconButton(onClick = { editor?.redo() }) { Icon(Icons.AutoMirrored.Rounded.Redo, "Rehacer") }
        IconButton(onClick = { searching = !searching; if (!searching) editor?.searcher?.stopSearch() }) { Icon(Icons.Rounded.Search, "Buscar y reemplazar") }
        if (lang.run != setOf(RunWhere.NONE)) IconButton(onClick = ::runIt) { Icon(Icons.Rounded.PlayArrow, "Ejecutar archivo", tint = Accent) }
        if (!Exclusions.secret(path)) IconButton(enabled = loaded != null, onClick = { val e = editor; if (e != null) { val t = text(); val c = e.cursor; val r = Assist.range(path, t, c.left, c.right); if (t.substring(r.first, r.last + 1).isBlank()) { ui.message = "Pon el cursor en una línea con código, o selecciona un trozo"; ui.bad = false } else assist = Triple(t, r.first, r.last + 1) } }) { Icon(Icons.Rounded.AutoAwesome, "Pedir a la IA", tint = Rose) }
        Box { IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Más del editor") }
            DropdownMenu(menu, { menu = false }) {
                fun item(t: String, f: () -> Unit): Pair<String, () -> Unit> = t to f
                fun word(): String { val e = editor ?: return ""; val c = e.cursor; if (c.isSelected) return e.text.subContent(c.leftLine, c.leftColumn, c.rightLine, c.rightColumn).toString(); val l = e.text.getLineString(c.leftLine); return Regex("[\\w$]+").findAll(l).firstOrNull { c.leftColumn in it.range.first..it.range.last + 1 }?.value.orEmpty() }
                listOf(
                    item("Formatear") { editor?.formatCodeAsync() }, item("Esquema del archivo") { ui.work("Leyendo…") { outline = withContext(Dispatchers.Default) { com.nexus.os.core.code.Outliner.of(path, text()).symbols } } },
                    item("Ir a la definición") { val w = word(); ui.work("Buscando…") { if (w.isEmpty()) throw CodeException("Pon el cursor sobre un nombre"); val d = withContext(Dispatchers.IO) { ui.projects.of(p.id).index.find(w, true, 10) }; if (d.isEmpty()) throw CodeException("No encontré dónde se define «$w» en este proyecto"); if (d.size == 1) ui.open(d[0].first, d[0].second.line) else uses = "Definiciones de $w" to d.map { com.nexus.os.code.CodeEngine.Hit(it.first, it.second.line, it.second.signature) } } },
                    item("Buscar referencias") { val w = word(); ui.work("Buscando…") { if (w.isEmpty()) throw CodeException("Pon el cursor sobre un nombre"); uses = "Dónde se usa $w" to ui.engine.references(p, w) } },
                    item(if (at.first in marks) "Quitar marcador" else "Poner marcador") { val l = at.first; if (l in marks) marks -= l else marks += l }, item("Marcadores (${marks.size})") { uses = "Marcadores" to marks.sorted().map { com.nexus.os.code.CodeEngine.Hit(path, it, editor?.text?.getLineString(it - 1).orEmpty()) } },
                    item("Comparar con lo original") { ui.work("Guardando…") { if (dirty) save(); ui.section = CodeSection.CHANGES } }, item("Preguntar al agente") { ui.selected.clear(); ui.selected += path; ui.mode = CodeMode.LEARN; val w = word(); ui.goal = if (w.isEmpty()) "Explícame ${Paths.name(path)}" else "Explícame «${w.take(200)}» en ${Paths.name(path)}"; ui.section = CodeSection.AGENT },
                    item("Completar con IA") { if (!s.aiComplete) { ui.message = "Actívalo antes en Configuración: gasta tokens"; ui.bad = false } else ui.work("Pidiendo una sugerencia…") { val e = editor ?: return@work; val i = e.cursor.left; val t = text(); val x = ui.engine.complete(p, path, t.take(i), t.drop(i)); e.text.insert(e.cursor.leftLine, e.cursor.leftColumn, x) } },
                    item(if (s.wordWrap) "No ajustar líneas" else "Ajustar líneas") { ui.graph.codeSettings.update { it.copy(wordWrap = !it.wordWrap) } }, item(if (s.minimap) "Quitar minimapa" else "Ver minimapa") { ui.graph.codeSettings.update { it.copy(minimap = !it.minimap) } }, item("Letra más grande") { ui.graph.codeSettings.update { it.copy(textSize = it.textSize + 1) } }, item("Letra más pequeña") { ui.graph.codeSettings.update { it.copy(textSize = it.textSize - 1) } },
                ).forEach { (t, f) -> DropdownMenuItem({ Text(t) }, { menu = false; f() }) }
            } }
        Text(if (dirty) "Sin guardar" else "Guardado", color = if (dirty) Warn else Mist, style = MaterialTheme.typography.bodySmall)
    }
    problem?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = Alert, style = MaterialTheme.typography.bodySmall) }
    recovered?.takeIf { it.isNotEmpty() }?.let { d -> Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { Text("Hay un borrador sin guardar de la última vez", Modifier.weight(1f), color = Warn, style = MaterialTheme.typography.bodySmall); TextButton(onClick = { editor?.setText(d); dirty = true; edits++; recovered = "" }) { Text("Recuperar") }; TextButton(onClick = { recovered = ""; ui.scope.launch { ui.projects.keepDraft(p.id, path, null) } }) { Text("Descartar") } } }
    if (searching) SearchBar(editor)
    Row(Modifier.fillMaxWidth().weight(1f)) {
        AndroidView(modifier = Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = "Editor de ${Paths.name(path)}" }, factory = { c -> NexusLanguage.editor(c).also { e -> e.setEditorLanguage(NexusLanguage(lang, path) { names }); e.tabWidth = lang.indent
            e.subscribeAlways(ContentChangeEvent::class.java) { ev -> if (ev.action != ContentChangeEvent.ACTION_SET_NEW_TEXT) { edits++; dirty = true } }; e.subscribeAlways(SelectionChangeEvent::class.java) { ev -> at = ev.left.line + 1 to ev.left.column + 1 }; editor = e } }, update = { e -> e.setTextSize(s.textSize.toFloat()); if (e.isWordwrap != s.wordWrap) e.isWordwrap = s.wordWrap; e.isEditable = loaded != null })
        if (s.minimap) loaded?.let { Minimap(if (edits >= 0) text() else it, at.first) { l -> editor?.let { e -> val x = l.coerceIn(0, e.text.lineCount - 1); e.setSelection(x, 0); e.ensurePositionVisible(x, 0) } } }
    }
    val bad = errors.firstOrNull { it.error } ?: errors.firstOrNull()
    Text((bad?.let { "⚠ $it" } ?: "Sin errores a simple vista") + " · ${lang.label} · ${at.first}:${at.second}", Modifier.fillMaxWidth().clickable { bad?.let { ui.line = it.line } }.padding(horizontal = 12.dp, vertical = 4.dp), color = if (bad?.error == true) Alert else Mist, style = MaterialTheme.typography.bodySmall, maxLines = 2)
    }

    assist?.let { (t, from, to) -> AssistDialog(ui, p, path, t, from, to, "${Paths.name(path)}, líneas ${t.take(from).count { it == '\n' } + 1} a ${t.take(to).trimEnd('\n').count { it == '\n' } + 1}", { assist = null }) { code -> val e = editor; val part = t.substring(from, to); val now = text()
        // Se cambia dentro del editor: se puede deshacer, y el archivo no cambia hasta que guardes.
        if (e == null || Assist.place(now, part, from, code) == null) false else { val at = if (now.startsWith(part, from)) from else now.indexOf(part); val a = e.text.indexer.getCharPosition(at); val b = e.text.indexer.getCharPosition(at + part.length); e.text.replace(a.line, a.column, b.line, b.column, code); ui.say("Aplicado en el editor. Guarda para conservarlo, o pulsa Deshacer"); true } } }
    outline?.let { l -> HitList("Esquema de ${Paths.name(path)}", l.map { "${"  ".repeat(if (it.parent.isEmpty()) 0 else 1)}${it.kind.label} ${it.name}" to it.line }, { outline = null }) { n -> outline = null; ui.line = n } }
    uses?.let { (t, l) -> HitOpen(t, l, { uses = null }) { h -> uses = null; ui.open(h.path, h.line) } }
    output?.let { o -> AlertDialog(onDismissRequest = { output = null }, title = { Text("Resultado") }, text = { SelectionContainer { LazyColumn(Modifier.heightIn(max = 420.dp)) { item { Text(o, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } } }, confirmButton = { TextButton(onClick = { output = null }) { Text("Cerrar") } }) }
    confirm?.let { r -> ConfirmDialog("Ejecutar en Termux", "${(listOf(r.program) + r.args).joinToString(" ")}\n\n${r.explanation}. Se copia el proyecto a Termux, sin claves." + if (p.external) "\n\nEste código es de otra persona." else "", "Ejecutar", { confirm = null }) { ui.work("Ejecutando en Termux…") { if (dirty) save(); output = ui.engine.command(p, r).detail } } }
}

@Composable
private fun HitList(title: String, rows: List<Pair<String, Int>>, close: () -> Unit, pick: (Int) -> Unit) = AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { if (rows.isEmpty()) Hint("No reconocí funciones ni clases.") else LazyColumn(Modifier.heightIn(max = 460.dp)) { items(rows) { (t, l) -> Text(t, Modifier.fillMaxWidth().clickable { pick(l) }.padding(vertical = 8.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }, confirmButton = { TextButton(onClick = close) { Text("Cerrar") } })
@Composable
private fun HitOpen(title: String, rows: List<com.nexus.os.code.CodeEngine.Hit>, close: () -> Unit, pick: (com.nexus.os.code.CodeEngine.Hit) -> Unit) = AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { if (rows.isEmpty()) Hint("Nada por aquí.") else LazyColumn(Modifier.heightIn(max = 460.dp)) { items(rows) { h -> Column(Modifier.fillMaxWidth().clickable { pick(h) }.padding(vertical = 6.dp)) { Text("${h.path}:${h.line}", color = Accent, style = MaterialTheme.typography.bodySmall); Text(h.text.trim().take(160), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } } }, confirmButton = { TextButton(onClick = close) { Text("Cerrar") } })

@Composable
private fun SearchBar(editor: CodeEditor?) {
    var q by remember { mutableStateOf("") }; var r by remember { mutableStateOf("") }; var exact by remember { mutableStateOf(false) }; var regex by remember { mutableStateOf(false) }; var note by remember { mutableStateOf("") }; val s = editor?.searcher ?: return
    LaunchedEffect(q, exact, regex) { note = ""; if (q.isEmpty()) s.stopSearch() else runCatching { s.search(q, EditorSearcher.SearchOptions(!exact, regex)) }.onFailure { note = "La expresión no es válida" } }
    fun safe(f: () -> Unit) { runCatching(f).onFailure { note = "Todavía busca, o no hay coincidencias" } }
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(q, { q = it }, Modifier.weight(1f), placeholder = { Text("Buscar") }, singleLine = true); OutlinedTextField(r, { r = it }, Modifier.weight(1f), placeholder = { Text("Reemplazar") }, singleLine = true) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { OutlinedButton(onClick = { safe { s.gotoPrevious() } }) { Text("Anterior") }; OutlinedButton(onClick = { safe { s.gotoNext() } }) { Text("Siguiente") }; OutlinedButton(onClick = { safe { s.replaceCurrentMatch(r) } }) { Text("Reemplazar") }; OutlinedButton(onClick = { safe { s.replaceAll(r) } }) { Text("Todo") }; FilterChip(exact, { exact = !exact }, { Text("Aa") }); FilterChip(regex, { regex = !regex }, { Text(".*") }) }
        if (note.isNotEmpty()) Hint(note, Alert)
    }
}

/** Vista reducida: cada raya es una línea. Se toca o se arrastra para ir a esa parte. */
@Composable
private fun Minimap(text: String, line: Int, go: (Int) -> Unit) {
    val shape = remember(text) { text.split('\n').take(6_000).map { l -> l.takeWhile { it == ' ' || it == '\t' }.length.coerceAtMost(60) to l.trim().length.coerceAtMost(80) } }; val n = shape.size.coerceAtLeast(1)
    Canvas(Modifier.width(46.dp).fillMaxHeight().padding(start = 2.dp).semantics { contentDescription = "Minimapa" }.pointerInput(n) { detectTapGestures { go((it.y / size.height * n).toInt()) } }.pointerInput(n) { detectVerticalDragGestures { c, _ -> go((c.position.y / size.height * n).toInt()) } }) {
        val h = minOf(size.height / n, 4f); val used = if (h * n < size.height) h else size.height / n
        shape.forEachIndexed { i, (a, b) -> if (b > 0) drawRect(if (i + 1 == line) Accent else Rose.copy(alpha = 0.45f), Offset(a / 100f * size.width, i * used), Size(b / 100f * size.width, maxOf(1f, used * 0.7f))) }
    }
}

// --- Vista previa ---

/** Lo que va contando la página que se está viendo. */
private class PageState { val lines = mutableStateListOf<ConsoleLine>(); var blocked by mutableStateOf<String?>(null); var tick by mutableStateOf(0); var life by mutableStateOf(0); var gone = false; /** Una dirección de fuera que la página quiso abrir al tocarla. */ var leaving by mutableStateOf<String?>(null)
    fun reload() { if (gone) { gone = false; life++ } else tick++ } }

/** La página, en vivo. Se vuelve a cargar cuando cambia un archivo del proyecto. */
@Composable
private fun PageView(ui: CodeUi, p: CodeProject, path: String, st: PageState, net: Boolean, desktop: Boolean, modifier: Modifier) {
    val version by ui.projects.version.collectAsStateWithLifecycle(); val internet = rememberUpdatedState(net)
    key(desktop, st.life) {
        var web by remember { mutableStateOf<WebView?>(null) }
        LaunchedEffect(version, path, web, st.tick, net) { val w = web ?: return@LaunchedEffect; if (path.isEmpty()) return@LaunchedEffect; delay(200); st.lines.clear(); st.blocked = null; w.loadUrl(Preview.url(path, ui.projects.host(p))) }
        AndroidView(modifier = modifier, onRelease = { it.stopLoading(); it.destroy() }, factory = { c -> Preview.create(c, Preview.files(ui.projects.of(p.id).workspace), { internet.value }, { l -> ui.scope.launch(Dispatchers.Main) { if (st.lines.size < 300) st.lines += l } }, { h -> ui.scope.launch(Dispatchers.Main) { if (h.isNotEmpty()) st.blocked = h } }, desktop, { st.gone = true }, host = ui.projects.host(p), leaving = { u -> ui.scope.launch(Dispatchers.Main) { st.leaving = u } }, missing = { f -> ui.scope.launch(Dispatchers.Main) { if (st.lines.size < 300) st.lines += ConsoleLine("ERROR", "No se encontró $f", 0, "") } }, hosts = { ui.projects.plan(p.id).hosts }).also { web = it } })
    }
}

@Composable
internal fun PreviewPane(ui: CodeUi, p: CodeProject, s: CodeSettings) {
    val version by ui.projects.version.collectAsStateWithLifecycle(); val pages by produceState<List<String>?>(null, p.id, version) { value = withContext(Dispatchers.IO) { val all = ui.projects.of(p.id).workspace.files().map { it.path }.filter(Preview::visible); val main = WebPages.main(all); all.sortedWith(compareBy({ it != main }, { Paths.ext(it) !in setOf("html", "htm") }, { it })) } }
    val path = ui.preview.ifEmpty { pages?.firstOrNull().orEmpty() }; val st = remember(p.id) { PageState() }; var picking by remember { mutableStateOf(false) }
    val context = LocalContext.current; var showConsole by rememberSaveable { mutableStateOf(false) }; var desktop by rememberSaveable { mutableStateOf(false) }; var full by rememberSaveable { mutableStateOf(false) }; val page = Paths.ext(path) in setOf("html", "htm"); val errors = st.lines.count { it.level == "ERROR" }
    if (pages != null && path.isEmpty()) { Column(Modifier.padding(16.dp)) { NexusCard { Text("Nada que mostrar todavía"); Hint("La vista previa enseña HTML, SVG, Markdown, JSON e imágenes del proyecto. Una aplicación Android nativa se compila en GitHub y se prueba con su APK.") } }; return }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { full = true }) { Text("Pantalla completa") }; OutlinedButton(onClick = st::reload) { Text("Recargar") }; if (page) OutlinedButton(onClick = { ui.preview = path; ui.section = CodeSection.DESIGN }) { Text("Diseñar") }; if (page) FilterChip(desktop, { desktop = !desktop }, { Text("Computadora") })
            OutlinedButton(onClick = { picking = true }) { Text(Paths.name(path).ifEmpty { "Elegir" }) }; FilterChip(showConsole, { showConsole = !showConsole }, { Text("Consola (${st.lines.size})") }); FilterChip(s.previewNet, { ui.graph.codeSettings.update { it.copy(previewNet = !it.previewNet) } }, { Text("Internet") }) }
        st.blocked?.let { h -> Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { Text("La página quiere usar $h y está bloqueado.", Modifier.weight(1f), color = Warn, style = MaterialTheme.typography.bodySmall); if (com.nexus.os.core.code.Permits.host(h) != null) TextButton(onClick = { ui.work("Guardando…") { ui.engine.permit(p, hosts = setOf(h)); st.reload() } }) { Text("Permitir este sitio") } } }
        if (errors > 0 && !showConsole) Text("La página dio ${many(errors, "error", "errores")}. Toca para verlos.", Modifier.fillMaxWidth().clickable { showConsole = true }.padding(horizontal = 12.dp, vertical = 8.dp), color = Alert, style = MaterialTheme.typography.bodySmall)
        if (!full) PageView(ui, p, path, st, s.previewNet, desktop && page, Modifier.weight(1f).fillMaxWidth())
        if (showConsole) { if (errors > 0) TextButton(onClick = { ui.goal = "Corrige estos errores que da la página $path:\n" + st.lines.filter { it.level == "ERROR" }.distinct().take(5).joinToString("\n") { l -> l.text.take(300) + if (l.line > 0) " (${l.source}:${l.line})" else "" }; ui.mode = CodeMode.DEBUG; ui.section = CodeSection.AGENT }) { Text("Pedir al agente que los corrija") }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp), contentPadding = PaddingValues(12.dp)) { if (st.lines.isEmpty()) item { Hint("La consola está vacía.") }; items(st.lines) { l -> Text((if (l.level == "LOG") "" else "${l.level}: ") + l.text + if (l.line > 0) "  (${l.source.substringAfterLast('/')}:${l.line})" else "", Modifier.clickable { val f = l.source.substringBefore('?'); if (Paths.ok(f) && ui.projects.of(p.id).workspace.exists(f)) ui.open(f, l.line) }, color = if (l.level == "ERROR") Alert else Mist, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }
    }
    if (full) Dialog(onDismissRequest = { full = false }, DialogProperties(usePlatformDefaultWidth = false)) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = { full = false }) { Icon(Icons.Rounded.Close, "Salir de pantalla completa") }; Text(Paths.name(path), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); if (page) FilterChip(desktop, { desktop = !desktop }, { Text("Computadora") }) }
        PageView(ui, p, path, st, s.previewNet, desktop && page, Modifier.weight(1f).fillMaxWidth())
    } } }
    st.leaving?.let { u -> val host = android.net.Uri.parse(u).host.orEmpty(); ConfirmDialog(if (host == "wa.me") "Abrir WhatsApp" else "Abrir ${host.ifEmpty { u.substringBefore(':') }}", "Tu página quiere salir a:\n${java.net.URLDecoder.decode(u.replace(Regex("%(?![0-9a-fA-F]{2})"), "%25").replace("+", "%2B"), "UTF-8").take(700)}\n\n" + (if (host == "wa.me") "Así lo vería quien compra. WhatsApp se abre con el mensaje escrito y nada se envía hasta que tú lo hagas." else "Se abre fuera de NEXUS."), "Abrir", { st.leaving = null }) { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { ui.message = "No hay una aplicación que abra eso"; ui.bad = true } } }
    if (picking) AlertDialog(onDismissRequest = { picking = false }, title = { Text("Qué mostrar") }, text = { LazyColumn(Modifier.heightIn(max = 420.dp)) { items(pages.orEmpty()) { x -> Text(x, Modifier.fillMaxWidth().clickable { ui.preview = x; picking = false }.padding(vertical = 10.dp)) } } }, confirmButton = { TextButton(onClick = { picking = false }) { Text("Cerrar") } })
}

/** La página que corresponde a [changed], o la principal del proyecto si no se indica. */
@Composable
internal fun rememberPage(ui: CodeUi, project: Long, changed: Collection<String>? = null): String? {
    val version by ui.projects.version.collectAsStateWithLifecycle()
    return produceState<String?>(null, project, version, changed) { value = withContext(Dispatchers.IO) { runCatching { ui.projects.of(project).workspace.files().map { it.path }.let { if (changed == null) WebPages.main(it) else WebPages.of(it, changed) } }.getOrNull() } }.value
}
internal fun CodeUi.show(page: String) { preview = page; section = CodeSection.PREVIEW }
