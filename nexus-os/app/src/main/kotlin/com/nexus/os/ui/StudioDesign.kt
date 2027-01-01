package com.nexus.os.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.ai.AiEngine
import com.nexus.os.code.CodeEngine
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.code.Preview
import com.nexus.os.code.Projects
import com.nexus.os.core.code.Assist
import com.nexus.os.core.code.AssistKind
import com.nexus.os.core.code.CodeException
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.CssTheme
import com.nexus.os.core.code.Diff
import com.nexus.os.core.code.FileChange
import com.nexus.os.core.code.HtmlDoc
import com.nexus.os.core.code.HtmlEdit
import com.nexus.os.core.code.HtmlNode
import com.nexus.os.core.code.Palette
import com.nexus.os.core.code.Paths
import com.nexus.os.core.code.ProjectKind
import com.nexus.os.core.code.Proposal
import com.nexus.os.core.code.Site
import com.nexus.os.core.code.Templates
import com.nexus.os.core.code.ToolPolicy
import com.nexus.os.core.code.WebBlock
import com.nexus.os.core.code.WebBlocks
import com.nexus.os.core.code.WebFont
import com.nexus.os.core.code.WebPages
import com.nexus.os.core.code.WebStudio
import com.nexus.os.core.util.clip
import com.nexus.os.data.CodeProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** Lo que se está diseñando. Vive mientras la sección está abierta; los cambios se guardan en el archivo al momento. */
@Stable
private class DesignState {
    /** El texto del archivo que se ve ahora mismo. Los índices de los elementos valen solo para él. */
    var html by mutableStateOf<String?>(null); var picked by mutableStateOf<Int?>(null)
    val typed = mutableStateMapOf<String, String>()
    /** Puntos de restauración de lo hecho aquí, para el botón Deshacer. */
    val undo = mutableStateListOf<Long>()
    /** Se está guardando algo desde aquí: lo que cambie en el disco es nuestro. */
    var saving = false; /** Cuántas veces se guardó. */ var writes = 0
    var web: WebView? = null; var ready by mutableStateOf(false); var scroll = 0
    /** Sube cuando cambia algo que la página usa: estilos o fotos. */
    var tick by mutableStateOf(0)
}

/** Cambiar la página tocándola. Se enseña sin ejecutar su código, así que también sirve para páginas que no escribiste tú. */
@Composable
internal fun DesignPane(ui: CodeUi, p: CodeProject, s: CodeSettings) {
    val version by ui.projects.version.collectAsStateWithLifecycle(); val work = ui.projects.of(p.id).workspace
    val pages by produceState<List<String>?>(null, p.id, version) { value = withContext(Dispatchers.IO) { val all = work.files().map { it.path }.filter { Paths.ext(it) in setOf("html", "htm") }; val main = WebPages.main(all); all.sortedWith(compareBy({ it != main }, { it })) } }
    val page = ui.preview.takeIf { it in pages.orEmpty() } ?: pages?.firstOrNull()
    if (pages != null && page == null) { Column(Modifier.padding(16.dp)) { NexusCard { Text("Este proyecto no tiene páginas"); Hint("Crea uno de tipo tienda, portafolio o página web, o añade un archivo index.html."); Button(onClick = { ui.section = CodeSection.PROJECTS }) { Text("Ir a Proyectos") } } }; return }
    if (page == null) return
    val st = remember(p.id, page) { DesignState() }; val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }; var painting by remember { mutableStateOf(false) }; var business by remember { mutableStateOf(false) }; var template by remember { mutableStateOf(false) }; var choosing by remember { mutableStateOf(false) }; var asking by remember { mutableStateOf(false) }; var removing by remember { mutableStateOf(false) }
    LaunchedEffect(version, page) { var t: String?; do { while (st.saving) delay(30); val n = st.writes; t = withContext(Dispatchers.IO) { work.textOrNull(page) } } while (st.saving || n != st.writes) // Si entre medias se guardó algo, lo leído ya es viejo.
        if (t != st.html) {
        // La cambió otro, como el agente. Deshacer aquí borraría lo suyo, y lo que estabas escribiendo no se pierde en silencio.
        if (st.html != null) { st.undo.clear(); val lost = st.typed.values.filter { it.isNotBlank() }; if (lost.isNotEmpty()) { ui.message = "La página cambió fuera del diseño mientras escribías. No he puesto tus textos sin guardar, para no estropearla: ${lost.joinToString(" · ") { "«$it»" }.clip(600)}"; ui.bad = true } }
        st.picked = null; st.typed.clear(); st.html = t } }
    val html = st.html; val doc = remember(html) { html?.let(::HtmlDoc) }; val node = st.picked?.let { doc?.all?.getOrNull(it) }

    fun read(path: String) = work.textOrNull(path)
    /** Escribe todo o nada, con un punto para deshacer, y deja elegido lo que toque. */
    suspend fun write(label: String, files: Map<String, String>, pick: Int?) {
        // El cambio parte de lo que se ve: si el archivo ya no es ese, no se escribe nada.
        val base = st.html; val changes = withContext(Dispatchers.IO) { files.map { (f, t) -> FileChange(f, if (f == page) base else if (work.exists(f)) work.text(f) else null, t) }.filter { it.before != it.after } }; st.typed.clear(); if (changes.isEmpty()) return
        // El texto nuevo se adelanta para que los índices sigan valiendo mientras se guarda.
        val now = files[page]; st.saving = true; if (now != null) st.html = now; st.picked = pick
        try { st.undo += ui.projects.apply(p, changes, Projects.DESIGN + label); if (changes.any { it.path != page }) st.tick++ } catch (e: Exception) { st.html = base; st.picked = null; throw e } finally { st.saving = false; st.writes++ }
    }
    suspend fun commit() { val t = st.html ?: return; if (st.typed.isNotEmpty()) write("textos", mapOf(page to HtmlEdit.set(t, st.typed.toMap())), st.picked) }
    fun act(f: suspend (String) -> Unit) = ui.work("Guardando…") { commit(); f(st.html ?: throw CodeException("La página no se puede leer")) }
    fun pick(i: Int?) { if (st.typed.isEmpty()) st.picked = i else ui.work("Guardando…") { commit(); st.picked = i } }
    // Al salir, lo escrito no se pierde.
    DisposableEffect(st) { onDispose { val t = st.html; val v = st.typed.toMap(); if (t != null && v.isNotEmpty()) ui.scope.launch { runCatching { ui.projects.apply(p, listOf(FileChange(page, t, HtmlEdit.set(t, v))), Projects.DESIGN + "textos") }.onFailure { ui.message = it.message; ui.bad = true } } } }
    BackHandler(enabled = node != null) { pick(null) }

    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u: Uri? -> val i = st.picked; if (u != null && i != null) act { t ->
        val n = HtmlDoc(t).all[i]; val img = image(n) ?: throw CodeException("Aquí no hay una imagen que cambiar"); val (bytes, ext) = shrink(context, u); val name = n.attr("alt") ?: img.attr("alt") ?: "foto"; val (path, src) = WebStudio.imagePath(page, name, ext) { work.exists(it) }
        st.saving = true; try { ui.projects.newFile(p, path, bytes) } finally { st.saving = false; st.writes++ }; write("foto", mapOf(page to HtmlEdit.attribute(t, img.index, "src", src)), i) } }

    Column(Modifier.fillMaxSize()) {
        // En pantallas bajas, al elegir algo la barra deja su sitio a la página.
        if (node == null || LocalConfiguration.current.screenHeightDp > 740) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { adding = true }) { Text("Añadir sección") }; OutlinedButton(onClick = { painting = true }) { Text("Colores") }
            OutlinedButton(enabled = st.undo.isNotEmpty() && ui.busy.isEmpty(), onClick = { ui.work("Deshaciendo…") { st.typed.clear(); st.picked = null; val id = st.undo.removeAt(st.undo.lastIndex); st.saving = true; try { ui.projects.restore(p, id); st.html = withContext(Dispatchers.IO) { work.textOrNull(page) }; st.tick++ } finally { st.saving = false; st.writes++ }; ui.say("Deshecho") } }) { Text("Deshacer") } }
            MoreMenu("Más del diseño", listOfNotNull(MenuItem("Ver página") { act { ui.show(page) } }, MenuItem("WhatsApp y moneda") { business = true }, MenuItem("Abrir el código") { act { ui.open(page, doc?.let { d -> node?.let { n -> d.source.take(n.start).count { it == '\n' } + 1 } } ?: 0) } }, MenuItem("Usar plantilla") { template = true }, if (pages.orEmpty().size > 1) MenuItem("Cambiar de página") { choosing = true } else null)) }
        if (node == null) Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Hint("Toca un texto, una foto o una sección para cambiarla.") }
        if (html == null) Box(Modifier.padding(16.dp)) { Hint("Este archivo no se puede leer como texto.", Alert) } else DesignView(ui, p, page, html, st, s.previewNet, Modifier.weight(1f).fillMaxWidth()) { pick(it) }
        if (node != null && doc != null) ElementPanel(node, st, doc, ui.busy.isEmpty(), close = { pick(null) }, go = ::pick, save = { act { } },
            move = { by -> act { t -> val (x, i) = HtmlEdit.move(t, st.picked!!, by); write("orden", mapOf(page to x), i) } }, copy = { act { t -> val (x, i) = HtmlEdit.duplicate(t, st.picked!!); write("duplicar", mapOf(page to x), i) } }, delete = { removing = true },
            photo = { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, style = { k, v -> act { t -> write("estilo", mapOf(page to HtmlEdit.style(t, st.picked!!, k, v)), st.picked) } }, ask = { asking = true })
    }

    if (removing && node != null) ConfirmDialog("Quitar ${HtmlEdit.label(node).lowercase()}", "Se quita de la página con todo lo que lleva dentro. Puedes volver con Deshacer.", "Quitar", { removing = false }) { act { t -> write("quitar", mapOf(page to HtmlEdit.delete(t, st.picked!!)), null) } }
    if (adding) ListDialog("Añadir sección", { adding = false }) { items(WebBlock.entries.toList()) { b -> Choice(b.label, b.detail) { adding = false; act { t -> val money = HtmlDoc(t).body?.attr("data-moneda")?.ifEmpty { null } ?: s.money; val r = WebStudio.add(page, b, Site(p.name, money = money), st.picked, ::read); write(b.label.lowercase(), r.files, r.index) } } }; item { Hint(if (node == null) "Se añade al final. Para ponerla en otro sitio, toca antes la sección que irá delante." else "Se añade debajo de la sección que tienes elegida.") } }
    if (painting) PaintDialog(html?.let { h -> WebStudio.theme(page, h, ::read)?.let(::read) }?.let(CssTheme::read).orEmpty().associate { it.name to it.value }, { painting = false }) { label, v -> act { write(label, WebStudio.paint(page, v, ::read), st.picked) } }
    if (business && doc != null) BusinessDialog(doc.body?.attr("data-whatsapp").orEmpty(), doc.body?.attr("data-moneda").orEmpty().ifEmpty { s.money }, { business = false }) { n, m -> act { t -> write("WhatsApp y moneda", mapOf(page to WebStudio.business(t, n, m)), null) } }
    if (choosing) ListDialog("Qué página", { choosing = false }) { items(pages.orEmpty()) { x -> Choice(x) { choosing = false; ui.preview = x } } }
    if (template) TemplateDialog(p, page, doc, s, ::read, ui.projects.locked(p.id), { template = false }) { files -> act { write("plantilla", files, null) } }
    if (asking && node != null && html != null && st.typed.isEmpty()) AssistDialog(ui, p, page, html, node.start, node.end, "${HtmlEdit.label(node)} de ${Paths.name(page)}", { asking = false }) { code -> val t = st.html ?: return@AssistDialog false; val now = Assist.place(t, html.substring(node.start, node.end), node.start, code) ?: return@AssistDialog false; ui.work("Guardando…") { write("con IA", mapOf(page to now), null) }; true }
    else if (asking && st.typed.isNotEmpty()) LaunchedEffect(Unit) { act { } }
}

/** La imagen que se cambiaría al tocar un elemento: él mismo o la primera que lleva dentro, si es una tarjeta. */
private fun image(n: HtmlNode): HtmlNode? { if (n.tag == "img") return n; if (n.tag in setOf("section", "main", "header", "footer", "div") && "producto" !in n.classes) return null; var x: HtmlNode? = null; n.walk { if (x == null && it.tag == "img") x = it }; return x }

/** Reduce la foto a un tamaño de página web. De paso quita la ubicación y demás datos que guarda la cámara. */
internal suspend fun shrink(context: android.content.Context, u: Uri): Pair<ByteArray, String> = withContext(Dispatchers.IO) {
    val b = try { ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, u)) { d, info, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val big = maxOf(info.size.width, info.size.height); if (big > 1280) d.setTargetSize(maxOf(1, info.size.width * 1280 / big), maxOf(1, info.size.height * 1280 / big)) } } catch (e: Exception) { throw CodeException("No se pudo abrir esa imagen") }
    val out = ByteArrayOutputStream(); if (b.hasAlpha()) { b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, out); out.toByteArray() to "webp" } else { b.compress(Bitmap.CompressFormat.JPEG, 84, out); out.toByteArray() to "jpg" }
}

@Composable
private fun DesignView(ui: CodeUi, p: CodeProject, page: String, html: String, st: DesignState, net: Boolean, modifier: Modifier, pick: (Int?) -> Unit) {
    val token = remember(st) { java.util.UUID.randomUUID().toString().replace("-", "") }; val shown = remember(st) { java.util.concurrent.atomic.AtomicReference("") }; val tap = androidx.compose.runtime.rememberUpdatedState(pick); val online = androidx.compose.runtime.rememberUpdatedState(net)
    fun mark(web: WebView) { web.evaluateJavascript("window.nxSel&&nxSel(${st.picked ?: -1})", null) }
    val last = remember(st) { arrayOfNulls<Any>(3) }
    LaunchedEffect(html, st.tick, st.web) { val w = st.web ?: return@LaunchedEffect; val now = arrayOf<Any?>(html, st.tick, w)
        if (last.contentEquals(now)) return@LaunchedEffect // Al abrir, el visor aparece y este efecto se repite: cargar otra vez se tragaría el primer toque.
        if (shown.get().isNotEmpty()) delay(150) // El guardado termina antes, y la página se carga una vez.
        val t = withContext(Dispatchers.Default) { HtmlEdit.marked(html, token) }; st.ready = false; if (shown.getAndSet(t).isNotEmpty()) st.scroll = w.scrollY; now.copyInto(last); w.loadUrl(Preview.url(page, ui.projects.host(p))) }
    LaunchedEffect(st.ready, st.picked) { if (st.ready) st.web?.let(::mark) }
    AndroidView(modifier = modifier, onRelease = { st.web = null; it.stopLoading(); it.destroy() }, factory = { c ->
        val disk = Preview.files(ui.projects.of(p.id).workspace)
        Preview.create(c, { f -> if (f == page) (script(token) + shown.get()).toByteArray() else disk(f) }, { online.value }, { l -> if (l.text.startsWith(token)) runCatching { JSONObject(l.text.removePrefix(token)) }.getOrNull()?.let { o -> ui.scope.launch(Dispatchers.Main) {
            if (o.has("ready")) { st.web?.scrollTo(0, st.scroll); st.ready = true } else tap.value(o.getInt("i").takeIf { it >= 0 }) } } }, host = ui.projects.host(p), nonce = token, hosts = { ui.projects.plan(p.id).hosts }).also { st.web = it } })
}

/** Lo único que se ejecuta al diseñar: avisar de qué se tocó y dibujar el borde. Va antes que la página, y la política solo deja correr lo que lleva la marca. */
private fun script(token: String) = "<!DOCTYPE html><style>[data-nx-on]{outline:3px solid #FF5361!important;outline-offset:2px}[hidden][data-nx-$token]:not(.carrito){display:revert!important;opacity:.6}</style><script nonce=\"$token\">(function(){var T='$token',A='data-nx-'+T,on=null;function say(o){console.log(T+JSON.stringify(o))}" +
    "window.nxSel=function(i){if(on)on.removeAttribute('data-nx-on');on=i<0?null:document.querySelector('['+A+'=\"'+i+'\"]');if(on){on.setAttribute('data-nx-on','');see()}};" +
    "function see(){if(!on)return;var r=on.getBoundingClientRect();if(r.bottom<30||r.top>innerHeight-40||r.top<110&&r.height<innerHeight-130)on.scrollIntoView({block:'center'})}addEventListener('resize',see);" +
    "document.addEventListener('DOMContentLoaded',function(){document.querySelectorAll('details').forEach(function(d){d.open=true});say({ready:1})});" +
    "document.addEventListener('click',function(e){e.preventDefault();e.stopPropagation();var n=e.target&&e.target.closest?e.target.closest('['+A+']'):null;say({i:n?Number(n.getAttribute(A)):-1})},true);" +
    "['submit','mousedown','focusin','contextmenu'].forEach(function(k){document.addEventListener(k,function(e){e.preventDefault();if(k==='focusin'&&e.target.blur)e.target.blur()},true)})})()</script>"

@Composable
private fun ElementPanel(n: HtmlNode, st: DesignState, doc: HtmlDoc, free: Boolean, close: () -> Unit, go: (Int?) -> Unit, save: () -> Unit, move: (Int) -> Unit, copy: () -> Unit, delete: () -> Unit, photo: () -> Unit, style: (String, String?) -> Unit, ask: () -> Unit) {
    val fields = remember(n) { HtmlEdit.fields(n) }; val up = generateSequence(n.parent) { it.parent }.filter(HtmlEdit::editable).toList(); val height = LocalConfiguration.current.screenHeightDp
    Column(Modifier.fillMaxWidth().heightIn(max = (height * 0.44f).dp).background(Panel).border(1.dp, Line)) {
        val narrow = tight(); if (narrow) Text(HtmlEdit.label(n), Modifier.padding(start = 16.dp, top = 6.dp), fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(if (narrow) "" else HtmlEdit.label(n), Modifier.weight(1f), fontWeight = FontWeight.Bold)
            IconButton(enabled = free && HtmlEdit.canMove(n, -1), onClick = { move(-1) }) { Icon(Icons.Rounded.ArrowUpward, "Mover antes") }; IconButton(enabled = free && HtmlEdit.canMove(n, 1), onClick = { move(1) }) { Icon(Icons.Rounded.ArrowDownward, "Mover después") }
            IconButton(enabled = free && n.closed, onClick = copy) { Icon(Icons.Rounded.ContentCopy, "Duplicar") }; IconButton(enabled = free && n.closed, onClick = delete) { Icon(Icons.Rounded.Delete, "Quitar") }; IconButton(onClick = close) { Icon(Icons.Rounded.Close, "Cerrar") } }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (up.isNotEmpty()) Chips { up.take(4).forEach { x -> FilterChip(false, { go(x.index) }, { Text("En: ${HtmlEdit.label(x)}") }) } }
            fields.forEach { f -> OutlinedTextField(st.typed[f.key] ?: f.value, { v -> if (v == f.value) st.typed.remove(f.key) else st.typed[f.key] = v.take(4_000) }, Modifier.fillMaxWidth(), label = { Text(f.label) }, minLines = 1, maxLines = if (f.long) 5 else 3) }
            if (fields.isEmpty() && n.children.any(HtmlEdit::editable)) Hint("Toca en la página lo que quieras cambiar de aquí dentro.") else if (fields.isEmpty() && image(n) == null) Hint("No tiene textos propios. Puedes moverlo, duplicarlo, quitarlo o cambiar su estilo.")
            Wrap { if (st.typed.isNotEmpty()) Button(enabled = free, onClick = save) { Text("Guardar") }; if (image(n) != null) OutlinedButton(enabled = free, onClick = photo) { Text("Cambiar foto") }; OutlinedButton(enabled = free && n.closed, onClick = ask) { Text("Pedir a la IA") } }
            if (n.tag != "img") { Hint("Alineación"); val now = HtmlEdit.styleOf(n, "text-align"); Chips { listOf("left" to "Izquierda", "center" to "Centro", "right" to "Derecha").forEach { (v, l) -> FilterChip(now == v, { style("text-align", if (now == v) null else v) }, { Text(l) }) } }
                Hint("Tamaño de letra"); val size = HtmlEdit.styleOf(n, "font-size"); Chips { listOf("0.85em" to "Pequeña", "1.25em" to "Grande", "1.6em" to "Muy grande").forEach { (v, l) -> FilterChip(size == v, { style("font-size", if (size == v) null else v) }, { Text(l) }) } }
                Swatches("Color del texto", HtmlEdit.styleOf(n, "color")) { style("color", it) }; Swatches("Color de fondo", HtmlEdit.styleOf(n, "background-color")) { style("background-color", it) } }
        } }
}

private val COLORS = listOf("#ffffff" to "Blanco", "#111111" to "Negro", "#d81630" to "Rojo", "#e8590c" to "Naranja", "#f2b705" to "Amarillo", "#1f7a45" to "Verde", "#0b7285" to "Turquesa", "#1d4ed8" to "Azul", "#6d28d9" to "Morado", "#be185d" to "Rosa", "#6b4226" to "Marrón", "#868e96" to "Gris")

@Composable
private fun Swatches(title: String, now: String?, set: (String?) -> Unit) { Hint(title)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { if (now != null) TextButton(onClick = { set(null) }) { Text("Quitar") }
        COLORS.forEach { (c, name) -> val on = now.equals(c, true); Box(Modifier.size(48.dp).clip(CircleShape).clickable { set(c) }.semantics { contentDescription = "$title: $name"; role = Role.Button; selected = on }, contentAlignment = Alignment.Center) { Box(Modifier.size(34.dp).clip(CircleShape).background(hex(c)).border(if (on) 3.dp else 1.dp, if (on) Rose else Line, CircleShape)) } } } }
private fun hex(c: String) = Color(0xFF000000 or (CssTheme.color(c) ?: 0).toLong())

@Composable
internal fun Choice(title: String, detail: String = "", onClick: () -> Unit) = Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) { Text(title); if (detail.isNotEmpty()) Text(detail, color = Mist, style = MaterialTheme.typography.bodySmall) }
@Composable
internal fun ListDialog(title: String, close: () -> Unit, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) = AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { LazyColumn(Modifier.heightIn(max = 460.dp), content = content) }, confirmButton = { TextButton(onClick = close) { Text("Cerrar") } })

@Composable
private fun PaintDialog(now: Map<String, String>, close: () -> Unit, set: (String, Map<String, String>) -> Unit) { var own by remember { mutableStateOf(now["acento"].orEmpty()) }; val ok = CssTheme.color(own) != null
    ListDialog("Colores y letra", close) {
        if (now.isEmpty()) { item { Hint("Esta página no usa colores compartidos. Añade una sección de NEXUS y se prepararán, o cambia el color de cada parte tocándola.") }; return@ListDialog }
        item { SectionTitle("Combinaciones") }
        items(Palette.entries.toList()) { x -> Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { close(); set("colores", x.values) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (k in listOf("fondo", "tarjeta", "texto", "acento")) Box(Modifier.size(24.dp).clip(CircleShape).background(hex(x.values.getValue(k))).border(1.dp, Line, CircleShape)); Text(x.label, Modifier.weight(1f).padding(start = 8.dp)); if (x.values.all { (k, v) -> now[k].equals(v, true) }) Text("Actual", color = Rose, style = MaterialTheme.typography.bodySmall) } }
        item { SectionTitle("Color principal") }; item { Swatches("Color principal", now["acento"]) { c -> if (c != null) { close(); set("color principal", mapOf("acento" to c, "sobre" to CssTheme.over(c))) } } }
        item { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(own, { own = it.take(7) }, Modifier.weight(1f), label = { Text("Otro, como #D81630") }, singleLine = true, isError = own.isNotEmpty() && !ok); Button(enabled = ok, onClick = { close(); set("color principal", mapOf("acento" to own.trim(), "sobre" to CssTheme.over(own.trim()))) }) { Text("Usar") } } }
        item { SectionTitle("Letra") }; items(WebFont.entries.toList()) { f -> Choice(f.label, if (now["letra"] == f.css) "Actual" else "") { close(); set("letra", mapOf("letra" to f.css)) } } }
}

@Composable
private fun BusinessDialog(phone: String, money: String, close: () -> Unit, set: (String, String) -> Unit) { var n by rememberSaveable { mutableStateOf(phone) }; var m by rememberSaveable { mutableStateOf(money) }
    AlertDialog(onDismissRequest = close, title = { Text("WhatsApp y moneda") }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { OutlinedTextField(n, { n = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("WhatsApp del negocio") }, placeholder = { Text("51987654321") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)); OutlinedTextField(m, { m = it.take(5) }, Modifier.fillMaxWidth(), label = { Text("Moneda del pedido") }, singleLine = true); Hint("Con código de país y solo cifras. Ahí llegan los pedidos y mensajes de la página; quien la abra podrá ver el número.") } },
        confirmButton = { TextButton(onClick = { close(); set(n, m) }) { Text("Guardar") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

/** Cambiar una página por una plantilla enseñando antes qué se reemplaza. Conserva el WhatsApp, la moneda y los colores. */
@Composable
private fun TemplateDialog(p: CodeProject, page: String, doc: HtmlDoc?, s: CodeSettings, read: (String) -> String?, locked: Set<String>, close: () -> Unit, use: (Map<String, String>) -> Unit) { var kind by remember { mutableStateOf<ProjectKind?>(null) }; val k = kind
    if (k == null) { ListDialog("Usar plantilla", close) { items(Templates.pages.toList()) { x -> Choice(x.label, x.detail) { kind = x } } }; return }
    val dir = Paths.folder(page).let { if (it.isEmpty()) "" else "$it/" }; val files = remember(k) { val body = doc?.body; val made = Templates.page(k, Site(p.name, whatsapp = body?.attr("data-whatsapp").orEmpty(), money = body?.attr("data-moneda")?.ifEmpty { null } ?: s.money)).mapKeys { dir + it.key }.toMutableMap(); made.remove(dir + "index.html")?.let { made[page] = it }
        val old = doc?.source?.let { WebStudio.theme(page, it, read) }?.let(read)?.let(CssTheme::read).orEmpty().associate { it.name to it.value }.filterKeys { it in Palette.NIGHT.values || it == "letra" }; if (old.size >= 7) made[dir + "estilo.css"]?.let { made[dir + "estilo.css"] = CssTheme.set(it, old) }
        // Tus fotos no se pisan: solo se añaden las imágenes que falten.
        made.filter { (f, _) -> Paths.ext(f) != "svg" || read(f) == null } }
    val replaced = files.filter { (f, t) -> read(f)?.let { it != t } == true }.keys; val blocked = replaced.filter { ToolPolicy.locked(it, locked) }
    AlertDialog(onDismissRequest = close, title = { Text(k.label) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(if (replaced.isEmpty()) "No se reemplaza nada tuyo." else "Se reemplaza lo que hay ahora en: ${replaced.joinToString()}."); Hint("Los textos y secciones que escribiste en esos archivos dejarán de verse. Tus demás archivos y fotos se quedan. Con Deshacer vuelve todo como estaba."); if (blocked.isNotEmpty()) Hint("Protegiste ${blocked.joinToString()}. Quita antes la protección en el Explorador.", Alert) } },
        confirmButton = { TextButton(enabled = blocked.isEmpty(), onClick = { close(); use(files) }) { Text("Usar plantilla") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } }) }

// --- Pedir a la IA sobre un trozo ---

/** Elegir qué pedir, ver qué se envía y cuánto puede costar, y decidir con la diferencia delante. [use] devuelve falso si esa parte cambió mientras tanto. */
@Composable
internal fun AssistDialog(ui: CodeUi, p: CodeProject, path: String, text: String, from: Int, to: Int, title: String, close: () -> Unit, use: (String) -> Boolean) {
    val part = remember { text.substring(from, to) }; var kind by rememberSaveable { mutableStateOf(AssistKind.FREE) }; var ask by rememberSaveable { mutableStateOf("") }; var cost by remember { mutableStateOf<CodeEngine.AssistCost?>(null) }; var why by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var got by remember { mutableStateOf<Proposal?>(null) }; var chosen by remember { mutableStateOf(emptySet<Int>()) }; var old by remember { mutableStateOf(false) }; val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(kind, ask) { cost = null; why = ""; if (kind == AssistKind.TESTS) return@LaunchedEffect; delay(400); try { cost = ui.engine.assistCost(p, kind, ask, path, text, from, to) } catch (e: CancellationException) { throw e } catch (e: Exception) { why = e.message.orEmpty() } }
    val g = got; val change = remember(g) { g?.takeIf { it.code.isNotEmpty() }?.let { FileChange(path, part, it.code) } }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(if (g == null) "Pedir a la IA" else if (change == null) "Explicación" else "Propuesta") }, text = { LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (g == null) {
            item { Hint(title); SelectionContainer { Text(part.trim().lines().take(5).joinToString("\n") { it.take(80) }.clip(320), Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Night).padding(8.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } }
            item { Wrap { AssistKind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) } } }
            if (kind != AssistKind.TESTS) item { OutlinedTextField(ask, { ask = it.take(1_500) }, Modifier.fillMaxWidth(), label = { Text(if (kind == AssistKind.FREE) "Qué quieres que cambie" else "Detalles (opcional)") }, minLines = 2, maxLines = 6) }
            item { if (why.isNotEmpty()) Hint(why, Alert) else if (kind == AssistKind.TESTS) Hint("Las pruebas van en otro archivo: se lo pido al agente, y allí verás el coste antes de ejecutar.") else cost?.let { c -> Hint("Se envía este trozo y lo de alrededor (${c.letters} letras), no el proyecto entero. Hasta ${AiEngine.usd(c.usd)}. " + if (kind.changes) "Verás el cambio antes de aplicarlo." else "No cambia nada.") } ?: Hint("Calculando el coste…") }
            if (busy) item { Hint("Preguntando…", Accent) }
        } else { if (g.note.isNotEmpty()) item { SelectionContainer { Text(g.note) } }; if (change != null) item { DiffCard(change, chosen, { i, on -> chosen = if (on) chosen + i else chosen - i }) }; if (old) item { Hint("Cambiaste esa parte mientras tanto, así que no la he tocado. Tu versión está intacta y la propuesta sigue aquí para copiarla.", Alert); SelectionContainer { Text(g.code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } }
    } }, confirmButton = {
        if (g != null) { if (change != null && !old) TextButton(enabled = chosen.isNotEmpty(), onClick = { if (use(if (chosen.size == change.hunks.size) g.code else Diff.apply(part, change.hunks, chosen))) close() else old = true }) { Text(if (chosen.size == change.hunks.size) "Aplicar" else "Aplicar lo elegido") } else TextButton(onClick = close) { Text("Cerrar") } }
        else if (kind == AssistKind.TESTS) TextButton(onClick = { close(); ui.selected.clear(); ui.selected += path; ui.mode = CodeMode.AGENT; ui.goal = "Escribe pruebas para esta parte de $path, sin cambiar lo que hace:\n${part.clip(1_200)}"; ui.section = CodeSection.AGENT }) { Text("Ir al agente") }
        else TextButton(enabled = !busy && cost != null && (kind != AssistKind.FREE || ask.isNotBlank()), onClick = { busy = true; why = ""; scope.launch { try { got = ui.engine.assist(p, kind, ask, path, text, from, to).also { x -> chosen = if (x.code.isEmpty()) emptySet() else FileChange(path, part, x.code).hunks.indices.toSet() } } catch (e: CancellationException) { throw e } catch (e: Exception) { why = e.message ?: "No se pudo" } finally { busy = false } } }) { Text("Pedir") }
    }, dismissButton = { if (g == null || change != null) TextButton(onClick = close) { Text(if (g == null) "Cancelar" else "Descartar") } })
}
