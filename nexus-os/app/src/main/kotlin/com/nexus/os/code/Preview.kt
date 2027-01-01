package com.nexus.os.code

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.nexus.os.core.code.Exclusions
import com.nexus.os.core.code.Lang
import com.nexus.os.core.code.Look
import com.nexus.os.core.code.Paths
import com.nexus.os.core.code.Workspace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.File

data class ConsoleLine(val level: String, val text: String, val line: Int, val source: String)

/**
 * Una página del proyecto en el navegador del sistema, aislada: solo puede pedir archivos de ese proyecto, que se le sirven en una dirección inventada.
 * No tiene puente con NEXUS, ni archivos, cámara, ubicación o ventanas nuevas; y sin tu permiso, tampoco internet.
 */
object Preview {
    const val HOST = "proyecto.nexus.invalid"
    /** Cada proyecto tiene su dirección: lo que una página guarda no lo ve la de otro. Los tuyos anteriores a este cambio conservan la que tenían, para no perder lo que guardaron. */
    fun host(p: com.nexus.os.data.CodeProject, since: Long) = if (!p.external && p.createdAt < since) HOST else "p${p.id}.nexus.invalid"
    /** Para pruebas: una dirección de un solo uso, sin nada guardado. */
    internal fun once() = "u" + java.util.UUID.randomUUID().toString().take(18).replace("-", "") + ".nexus.invalid"
    fun forget(host: String) { if (host != HOST) android.webkit.WebStorage.getInstance().deleteOrigin("https://$host") }
    fun url(path: String, host: String = HOST) = "https://$host/" + path.split('/').joinToString("/") { android.net.Uri.encode(it) }

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, files: (String) -> ByteArray?, internet: () -> Boolean, console: (ConsoleLine) -> Unit, blocked: (String) -> Unit = {}, desktop: Boolean = false, gone: () -> Unit = {}, missing: (String) -> Unit = {}, host: String = HOST, /** Para diseñar: no se ejecuta el código de la página, solo el de NEXUS que lleva esta marca. */ nonce: String? = null, leaving: (String) -> Unit = {}, finished: () -> Unit = {}, /** Los sitios que aprobaste para este proyecto. */ hosts: () -> Set<String> = { emptySet() }): WebView = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false; allowContentAccess = false; setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW; javaScriptCanOpenWindowsAutomatically = false; setSupportMultipleWindows(false); builtInZoomControls = true; displayZoomControls = false; cacheMode = WebSettings.LOAD_NO_CACHE; useWideViewPort = true; loadWithOverviewMode = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        setDownloadListener { _, _, name, _, _ -> console(ConsoleLine("AVISO", "La página quiso descargar un archivo (${name.orEmpty().take(80)}). La vista previa no descarga", 0, "")) }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean { if (nonce != null) return true; val out = r.url.host != host && r.url.scheme !in setOf("data", "blob", "about"); if (out && r.isForMainFrame && r.hasGesture()) r.url.scheme?.lowercase()?.takeIf { it in setOf("http", "https", "tel", "mailto", "sms", "geo", "whatsapp") }?.let { leaving(r.url.toString().take(4_000)) }; return out }
            override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
                if (r.url.scheme in setOf("data", "blob", "about")) return null
                if (r.url.host != host) { if (r.url.scheme == "https" && (internet() || r.url.host?.lowercase() in hosts())) return null; blocked(r.url.host.orEmpty()); return reply(403, "Bloqueado", "text/plain", ByteArray(0)) }
                val path = r.url.path.orEmpty().trimStart('/').ifEmpty { "index.html" }; val bytes = files(path) ?: (if (path.startsWith("api/")) files("ejemplos/$path.json") else null)?.let { b ->
                    // Las rutas del servidor propio no existen aquí: se contesta con su ejemplo, y se dice.
                    console(ConsoleLine("AVISO", "/$path: respuesta de ejemplo. La de verdad la dará tu servidor", 0, "")); return reply(200, "OK", "application/json", b) } ?: run { if (Paths.name(path) != "favicon.ico") missing(path); return reply(404, "No existe", "text/plain", "No existe $path".toByteArray()) }
                val x = if (Lang.of(path) == Lang.MARKDOWN) reply(200, "OK", "text/html", page(Markdown.html(bytes.decodeToString()))) else if (Paths.ext(path) == "json") reply(200, "OK", if (r.isForMainFrame) "text/plain" else "application/json", bytes) else reply(200, "OK", mime(path), if (mime(path) != "text/html") bytes else (if (internet() || nonce != null) ByteArray(0) else NO_RTC) + if (desktop) wide(bytes) else bytes)
                // Los WebSocket no pasan por esta función: los corta la política de la página. WebRTC tampoco, y se quita de la página.
                return x.apply { responseHeaders = responseHeaders + ("Content-Security-Policy" to (nonce?.let { "default-src 'self' data: blob:; img-src 'self' data: blob:${if (internet()) " https:" else sites(hosts())}; style-src 'self' 'unsafe-inline' data:${sites(hosts())}; font-src 'self' data:${sites(hosts())}; script-src 'nonce-$it'; connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'" } ?: policy(internet(), hosts()))) }
            }
            override fun onRenderProcessGone(view: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { console(ConsoleLine("ERROR", "La página se bloqueó y se cerró. Pulsa Recargar", 0, "")); gone(); return true }
            override fun onPageFinished(view: WebView, url: String) = finished()
        }
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if ("Content Security Policy" in m.message().orEmpty()) { Regex("'((?:https?|wss?):[^']+)'").find(m.message())?.let { android.net.Uri.parse(it.groupValues[1]).host?.let(blocked); console(ConsoleLine("AVISO", "Bloqueado ${it.groupValues[1].take(200)}: ese sitio no está permitido en este proyecto", m.lineNumber(), m.sourceId().orEmpty().removePrefix("https://$host/"))) }; return true }
                console(ConsoleLine(when (m.messageLevel()) { ConsoleMessage.MessageLevel.ERROR -> "ERROR"; ConsoleMessage.MessageLevel.WARNING -> "AVISO"; else -> "LOG" }, m.message().orEmpty().take(4_000), m.lineNumber(), m.sourceId().orEmpty().removePrefix("https://$host/"))); return true }
            override fun onPermissionRequest(r: PermissionRequest) = r.deny()
            override fun onGeolocationPermissionsShowPrompt(origin: String, c: GeolocationPermissions.Callback) = c.invoke(origin, false, false)
            override fun onShowFileChooser(v: WebView, c: ValueCallback<Array<android.net.Uri>>, p: FileChooserParams): Boolean { c.onReceiveValue(null); return true }
            override fun onJsAlert(v: WebView, u: String, m: String, r: JsResult): Boolean { console(ConsoleLine("ALERTA", m, 0, "")); r.confirm(); return true }
            override fun onJsConfirm(v: WebView, u: String, m: String, r: JsResult): Boolean { console(ConsoleLine("PREGUNTA", "$m → sí", 0, "")); r.confirm(); return true }
            override fun onJsPrompt(v: WebView, u: String, m: String, d: String?, r: android.webkit.JsPromptResult): Boolean { r.cancel(); return true }
        }
    }

    /** Sin salto de línea, para que los números de línea de la consola sigan siendo los del archivo. */
    private val NO_RTC = "<!DOCTYPE html><script>['RTCPeerConnection','webkitRTCPeerConnection'].forEach(function(k){try{delete window[k]}catch(e){}})</script>".toByteArray()
    /** Como en una computadora: 1280 puntos de ancho, aunque la página pida el ancho del teléfono. */
    private val VIEWPORT = Regex("<meta[^>]*name\\s*=\\s*[\"']?viewport[^>]*>", RegexOption.IGNORE_CASE); private const val DESK = "<meta name=viewport content='width=1280'>"
    internal fun wide(b: ByteArray): ByteArray { val t = b.decodeToString(); return (if (VIEWPORT.containsMatchIn(t)) t.replace(VIEWPORT, DESK) else if (t.trimStart().startsWith("<!doctype", true)) t.replaceFirst(">", ">$DESK") else DESK + t).toByteArray() }
    private fun sites(all: Set<String>) = all.joinToString("") { " https://$it" }
    private fun policy(net: Boolean, all: Set<String>): String { val web = if (net) " https: wss:" else all.joinToString("") { " https://$it wss://$it" }; return "default-src 'self' data: blob: 'unsafe-inline' 'unsafe-eval'$web; form-action 'self'" }

    /** Lo que se sirve: archivos del proyecto, nunca sus claves. */
    fun files(w: Workspace): (String) -> ByteArray? = { p -> runCatching { val c = Paths.clean(p); if (Exclusions.secret(c)) null else if (w.isFolder(c)) w.bytes("$c/index.html") else w.bytes(c) }.getOrNull() }

    private fun reply(code: Int, why: String, mime: String, b: ByteArray) = WebResourceResponse(mime, if (mime.startsWith("text/") || "json" in mime || "script" in mime || "svg" in mime) "utf-8" else null, code, why, mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(b))
    private fun page(body: String) = "<!DOCTYPE html><meta charset=utf-8><meta name=viewport content='width=device-width'><style>body{background:#05080f;color:#eaf1ff;font:16px system-ui;padding:16px;line-height:1.5}pre,code{background:#14203a;border-radius:6px;padding:2px 5px}pre{padding:12px;overflow:auto}a{color:#1fe5d0}img{max-width:100%}table{border-collapse:collapse}td,th{border:1px solid #34466b;padding:6px}</style>$body".toByteArray()
    fun mime(p: String) = when (Paths.ext(p)) { "html", "htm" -> "text/html"; "css" -> "text/css"; "js", "mjs" -> "text/javascript"; "json", "webmanifest" -> "application/json"; "svg" -> "image/svg+xml"; "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "gif" -> "image/gif"; "webp" -> "image/webp"; "ico" -> "image/x-icon"; "woff2" -> "font/woff2"; "woff" -> "font/woff"; "ttf" -> "font/ttf"; "mp3" -> "audio/mpeg"; "wav" -> "audio/wav"; "mp4" -> "video/mp4"; "wasm" -> "application/wasm"; "xml" -> "text/xml"; else -> "text/plain" }
    fun visible(p: String) = Paths.ext(p) in setOf("html", "htm", "svg", "md", "markdown", "json") || Paths.ext(p) in Exclusions.IMAGES
}

/** Lo justo de Markdown para leer un README. Escapa todo el HTML: el texto puede ser de otra persona. */
object Markdown {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun line(s: String) = esc(s).replace(Regex("`([^`]+)`"), "<code>$1</code>").replace(Regex("\\*\\*([^*]+)\\*\\*"), "<b>$1</b>").replace(Regex("!\\[([^\\]]*)\\]\\(([^):]+)\\)"), "<img alt=\"$1\" src=\"$2\">").replace(Regex("\\[([^\\]]+)\\]\\((https?://[^)\\s]+|[^):\\s]+)\\)"), "<a href=\"$2\">$1</a>")
    fun html(md: String): String { val b = StringBuilder(); var code = false; var list = false
        for (raw in md.lines()) { val t = raw.trimEnd()
            if (t.trimStart().startsWith("```")) { if (list) { b.append("</ul>"); list = false }; b.append(if (code) "</pre>" else "<pre>"); code = !code; continue }
            if (code) { b.append(esc(t)).append('\n'); continue }
            val item = Regex("^\\s*(?:[-*+]|\\d+\\.)\\s+(.*)").find(t); if (item == null && list) { b.append("</ul>"); list = false }
            val h = Regex("^(#{1,6})\\s+(.*)").find(t)
            when { item != null -> { if (!list) { b.append("<ul>"); list = true }; b.append("<li>").append(line(item.groupValues[1])).append("</li>") }; h != null -> h.groupValues[1].length.let { n -> b.append("<h$n>").append(line(h.groupValues[2])).append("</h$n>") }; t.startsWith(">") -> b.append("<blockquote>").append(line(t.drop(1).trim())).append("</blockquote>"); t.isBlank() -> b.append("<p>"); else -> b.append(line(t)).append("<br>") } }
        if (code) b.append("</pre>"); if (list) b.append("</ul>"); return b.toString() }
}

data class JsResultText(val ok: Boolean, val output: String, val passed: Int? = null, val failed: Int? = null)

/** Ejecuta JavaScript del proyecto sin Node y sin internet, en el proceso aislado del navegador. Sirve para cálculos y pruebas sencillas; no hay sistema de archivos ni paquetes. */
class JsSandbox(private val context: Context) {
    suspend fun run(path: String, w: Workspace, test: Boolean = false, timeout: Long = 8_000, extra: Map<String, String> = emptyMap()): JsResultText {
        val host = Preview.once()
        val out = ArrayList<String>(); val done = CompletableDeferred<String>(); val token = java.util.UUID.randomUUID().toString(); var bad = false
        val disk = Preview.files(w); val files = { p: String -> extra[p]?.toByteArray() ?: disk(p) }; val boot = "/.nexus-inicio-$token"
        val web = withContext(Dispatchers.Main) {
            Preview.create(context, { p -> if ("/$p" == "$boot.html") "<!DOCTYPE html><script src=\"$boot.js\"></script>".toByteArray() else if ("/$p" == "$boot.js") bootstrap(path, token, test, host).toByteArray() else files(p) }, { false }, { m ->
                synchronized(out) { if (m.text.startsWith(token)) done.complete(m.text.removePrefix(token)) else if (out.sumOf { it.length } < 60_000) { if (m.level == "ERROR") bad = true; out += (if (m.level == "LOG") "" else "${m.level}: ") + m.text + if (m.level == "ERROR" && m.line > 0 && !m.source.startsWith(".nexus")) " (${m.source}:${m.line})" else "" } }
            }, host = host).apply { measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)); layout(0, 0, 400, 800); loadUrl("https://$host$boot.html") }
        }
        try {
            val end = withTimeoutOrNull(timeout) { done.await() }
            val text = synchronized(out) { out.joinToString("\n") }
            if (end == null) return JsResultText(false, (text + "\nSe detuvo: tardó más de ${timeout / 1000} segundos. Puede haber un bucle sin fin").trim())
            val n = Regex("^(\\w+):(\\d+):(\\d+)$").find(end)
            return if (test && n != null) JsResultText(n.groupValues[3] == "0" && n.groupValues[2] != "0" && !bad, text.ifEmpty { "(sin salida)" }, n.groupValues[2].toInt(), n.groupValues[3].toInt()) else JsResultText(end.startsWith("bien") && !bad, text.ifEmpty { "(sin salida)" })
        } finally { withContext(NonCancellable + Dispatchers.Main) { web.stopLoading(); runCatching { web.webViewRenderProcess?.terminate() }; web.destroy(); Preview.forget(host) } }
    }

    /** Dónde se guarda la miniatura de una tarea. Es caché: si Android la borra, no se pierde nada. */
    fun picture(task: Long) = File(File(context.cacheDir, "vistas"), "$task.jpg")

    /** Abre una página del proyecto sin enseñarla, sin internet, y cuenta los errores que da. Si se pide, guarda cómo se ve en un teléfono. */
    suspend fun look(page: String, w: Workspace, picture: File? = null, timeout: Long = 15_000, hosts: Set<String> = emptySet()): Look {
        val errors = LinkedHashSet<String>(); val outside = LinkedHashSet<String>(); val loaded = CompletableDeferred<Unit>(); val lock = Any(); val host = Preview.once()
        val d = context.resources.displayMetrics.density; val width = (360 * d).toInt(); val height = (560 * d).toInt(); var hung = true
        val web = withContext(Dispatchers.Main) {
            Preview.create(context, Preview.files(w), { false }, { m -> if (m.level == "ERROR" && !m.text.startsWith("Failed to load resource")) synchronized(lock) { if (errors.size < 8) errors += m.text.take(300) + if (m.line > 0) " (${m.source}:${m.line})" else "" } },
                { h -> if (h.isNotEmpty() && h !in FONTS) synchronized(lock) { outside += h } }, host = host, missing = { f -> synchronized(lock) { if (errors.size < 8) errors += "No se encontró $f" } }, finished = { loaded.complete(Unit) }, hosts = { hosts }).apply {
                setLayerType(View.LAYER_TYPE_SOFTWARE, null); measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)); layout(0, 0, width, height); loadUrl(Preview.url(page, host)) }
        }
        try {
            // La última respuesta confirma que la página no se quedó en un bucle.
            val ok = withTimeoutOrNull(timeout) { loaded.await(); delay(1_200); val alive = CompletableDeferred<Unit>(); withContext(Dispatchers.Main) { web.evaluateJavascript("1") { alive.complete(Unit) } }; alive.await(); true } == true
            hung = !ok; if (ok && picture != null) withContext(Dispatchers.Main) { shot(web, width, height) }?.let { b -> withContext(Dispatchers.IO) { save(b, picture) } }
            return synchronized(lock) { Look(page, errors.toList(), outside.toList(), ok) }
        } finally { withContext(NonCancellable + Dispatchers.Main) { web.stopLoading(); if (hung) runCatching { web.webViewRenderProcess?.terminate() }; web.destroy(); Preview.forget(host) } }
    }

    /** Un mensaje del simulador. [clock]: solo avanza el reloj, para que salten los recordatorios. */
    data class BotSay(val text: String, val at: Long, val group: Boolean = false, val admin: Boolean = false, val clock: Boolean = false, /** «foto», «voz», «archivo» o «ubicacion», si en vez de escribir se envía eso. */ val kind: String = "")
    /** Lo que contesta el bot. [buttons]: lo que se ve y lo que equivale a escribir. */
    data class BotReply(val text: String, val buttons: List<Pair<String, String>> = emptyList())
    /** Repite la conversación entera con el código de ahora mismo, sin conexión ni cuentas. Devuelve las respuestas a cada mensaje, o el error. */
    suspend fun simulate(w: Workspace, talk: List<BotSay>): Result<List<List<BotReply>>> {
        val mark = java.util.UUID.randomUUID().toString(); val list = org.json.JSONArray(talk.map { org.json.JSONObject().put("t", it.text).put("a", it.at).put("g", it.group).put("j", it.admin).put("r", it.clock).put("k", it.kind) })
        val r = run(SIM, w, timeout = 15_000, extra = mapOf(SIM to """
const { crearBot } = require('./src/nucleo.js');
const { enMemoria } = require('./src/memoria.js');
const config = Object.assign({}, require('./configuracion.json'), { soloAutorizados: false });
const ia = config.ia && config.ia.activa ? { responder: async function () { return '(Aquí respondería la IA. El simulador no la consulta ni gasta.)'; } } : null;
function leer(f, otro) { try { return require(f); } catch (e) { return otro; } }
const permisos = leer('./permisos.json', { internet: [], claves: [] });
const red = leer('./src/web.js', null);
const web = red ? red.webDeEjemplo({ permitidos: permisos.internet, ejemplos: leer('./ejemplos/internet.json', {}) }) : undefined;
if (ia) ia.pedir = async function () { return '(Aquí respondería la IA. El simulador no la consulta ni gasta.)'; };
const bot = crearBot({ config: config, almacen: enMemoria(), ia: ia, administradores: ['jefe'], permitidos: [], web: web, estricto: true, clave: function (n) { if (permisos.claves.indexOf(n) < 0) throw new Error('la clave ' + n + ' no está permitida: apruébala en Construir, en Permisos'); return 'clave-de-ejemplo'; } });
const PIXEL = [137,80,78,71,13,10,26,10,0,0,0,13,73,72,68,82,0,0,0,1,0,0,0,1,8,6,0,0,0,31,21,196,137,0,0,0,13,73,68,65,84,120,156,99,96,96,96,248,15,0,1,4,1,0,95,229,195,75,0,0,0,0,73,69,78,68,174,66,96,130];
function adjunto(k) { const d = { foto: ['foto.png', 'image/png', PIXEL], voz: ['', 'audio/ogg', [79, 103, 103, 83]], archivo: ['ejemplo.txt', 'text/plain', [104, 111, 108, 97]] }[k]; return d ? { tipo: k, nombre: d[0], mime: d[1], tamano: d[2].length, bajar: async function () { return new Uint8Array(d[2]); } } : undefined; }
const NOMBRES = { foto: '🖼️ Foto', video: '🎬 Video', audio: '🎵 Audio', voz: '🎤 Nota de voz', sticker: '🏷️ Sticker', archivo: '📎 Archivo' };
function ver(r) {
  let t;
  if (r.tipo === 'texto') t = r.texto;
  else if (NOMBRES[r.tipo]) t = NOMBRES[r.tipo] + ': ' + (r.ruta || r.url || r.nombre || 'hecha por tu función') + (r.pie ? '\n' + r.pie : '');
  else if (r.tipo === 'encuesta') t = '📊 ' + r.pregunta + '\n' + r.opciones.map(function (x) { return '○ ' + x; }).join('\n');
  else if (r.tipo === 'ubicacion') t = '📍 ' + (r.nombre ? r.nombre + ' ' : '') + r.lat + ', ' + r.lon;
  else t = r.tipo === 'borrar' ? '🗑 Borra el mensaje' : JSON.stringify(r);
  return { t: t, b: (r.botones || []).map(function (b) { return [b.texto, b.valor]; }) };
}
module.exports = (async function () {
  const salida = [];
  for (const m of $list) {
    let r;
    if (m.r) r = bot.pendientes(m.a).concat(bot.programadas ? await bot.programadas(m.a) : []).reduce(function (x, p) { return x.concat(p.respuestas); }, []);
    else r = await bot.recibir({ chat: m.g ? 'grupo' : 'privado', autor: m.j ? 'jefe' : 'persona', nombre: 'Ana', texto: m.t, grupo: m.g, admin: m.j, ahora: m.a, adjunto: adjunto(m.k), ubicacion: m.k === 'ubicacion' ? { lat: -17.1936, lon: -70.9353 } : undefined });
    salida.push(r.map(ver));
  }
  console.log('$mark' + JSON.stringify(salida));
})();
"""))
        val line = r.output.lineSequence().firstOrNull { it.startsWith(mark) } ?: return Result.failure(com.nexus.os.core.code.CodeException(failure(r.output)))
        val a = org.json.JSONArray(line.removePrefix(mark)); return Result.success((0 until a.length()).map { i -> a.getJSONArray(i).let { x -> (0 until x.length()).map { k -> x.getJSONObject(k).let { r -> val b = r.getJSONArray("b"); BotReply(r.getString("t"), (0 until b.length()).map { n -> b.getJSONArray(n).let { y -> y.getString(0) to y.getString(1) } }) } } } })
    }

    /** El error y por dónde pasó, sin la dirección inventada. */
    private fun failure(out: String): String { val l = out.lines(); val i = l.indexOfFirst { "rror" in it }; val t = if (i < 0) l else listOf(l[i]) + l.drop(i + 1).takeWhile { it.trimStart().startsWith("at ") }.filter { ".js:" in it && ".nexus-" !in it }.take(3); return t.joinToString("\n").replace(Regex("https://[\\w.]+\\.invalid/"), "").take(700).ifBlank { "El bot no respondió" } }

    private suspend fun shot(web: WebView, width: Int, height: Int): Bitmap? {
        val painted = CompletableDeferred<Unit>(); web.postVisualStateCallback(1, object : WebView.VisualStateCallback() { override fun onComplete(id: Long) { painted.complete(Unit) } }); withTimeoutOrNull(2_000) { painted.await() }
        val scale = 540f / width; val b = Bitmap.createBitmap(540, (height * scale).toInt(), Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(android.graphics.Color.WHITE); scale(scale, scale); web.draw(this) }
        // Una imagen lisa no enseña nada: mejor ninguna.
        val first = b.getPixel(3, 3); return b.takeIf { (3 until b.height step 9).any { y -> (3 until b.width step 9).any { x -> b.getPixel(x, y) != first } } }
    }
    private fun save(b: Bitmap, to: File) { to.parentFile!!.mkdirs(); to.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }; to.parentFile!!.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(20).forEach { it.delete() } }
    private val SIM = ".nexus-simulador.js"
    /** Sin su letra de internet, una página se ve igual de bien. */
    private val FONTS = setOf("fonts.googleapis.com", "fonts.gstatic.com")

    /** Un «require» mínimo para archivos del proyecto, con node:test y node:assert de lo más usado. */
    private fun bootstrap(path: String, token: String, test: Boolean, host: String) = """
(function(){
  var FIN=${quote(token)}, cache={}, tests=[], log=console.log.bind(console);
  function show(v){ if(typeof v==='string') return v; if(v instanceof Error) return v.stack||String(v); try{ return typeof v==='object'&&v!==null?JSON.stringify(v):String(v);}catch(e){return String(v);} }
  ['log','info','debug'].forEach(function(k){ console[k]=function(){ log(Array.from(arguments).map(show).join(' ')); }; });
  ['warn','error'].forEach(function(k){ var f=console[k].bind(console); console[k]=function(){ f(Array.from(arguments).map(show).join(' ')); }; });
  function same(a,b){ if(Object.is(a,b)) return true; if(typeof a!=='object'||typeof b!=='object'||!a||!b||Array.isArray(a)!==Array.isArray(b)) return false; var x=Object.keys(a),y=Object.keys(b); return x.length===y.length&&x.every(function(k){return same(a[k],b[k]);}); }
  function fail(m,a,b){ throw new Error('AssertionError: '+(m||'')+' '+show(a)+' / '+show(b)); }
  var assert=function(v,m){ if(!v) fail(m||'se esperaba verdadero',v,true); }; assert.ok=assert;
  assert.equal=function(a,b,m){ if(a!=b) fail(m,a,b); }; assert.strictEqual=function(a,b,m){ if(!Object.is(a,b)) fail(m,a,b); };
  assert.notStrictEqual=function(a,b,m){ if(Object.is(a,b)) fail(m,a,b); }; assert.deepEqual=assert.deepStrictEqual=function(a,b,m){ if(!same(a,b)) fail(m,a,b); };
  assert.throws=function(f,m){ var t=false; try{f();}catch(e){t=true;} if(!t) fail(m||'no lanzó un error','',''); }; assert.strict=assert;
  function test(n,o,f){ tests.push([n,f||o]); } test.test=test; test.it=test; test.describe=function(n,f){ f(); };
  function load(p){ var x=new XMLHttpRequest(); x.open('GET','/'+p.split('/').map(encodeURIComponent).join('/'),false); x.send(); return x.status===200?x.responseText:null; }
  function resolve(from,r){ var parts=(from.split('/').slice(0,-1).join('/')+'/'+r).split('/'), out=[]; parts.forEach(function(s){ if(s===''||s==='.') return; if(s==='..') out.pop(); else out.push(s); }); return out.join('/'); }
  function requireFrom(from){ return function(r){
    if(r==='node:test'||r==='test') return test; if(r==='node:assert'||r==='assert'||r==='node:assert/strict') return assert;
    if(r[0]!=='.') throw new Error("Cannot find module '"+r+"': aquí no hay paquetes de Node; usa Termux");
    var base=resolve(from,r), names=[base,base+'.js',base+'.json',base+'/index.js'];
    for(var i=0;i<names.length;i++){ if(cache[names[i]]) return cache[names[i]].exports; var t=/\.[a-z]+$/.test(names[i])?load(names[i]):null; if(t!==null) return run(names[i],t); }
    throw new Error("Cannot find module '"+r+"'"); }; }
  function run(p,t){ var m=cache[p]={exports:{}}; if(/\.json$/.test(p)){ m.exports=JSON.parse(t); return m.exports; }
    // En la misma línea que el código, para que los números de línea sean los del archivo.
    (0,eval)('(function(require,module,exports,process,__filename){'+t+'\n})\n//# sourceURL=https://$host/'+p)(requireFrom(p),m,m.exports,{argv:['node',p],env:{},exit:function(c){ if(c) throw new Error('process.exit('+c+')'); throw {salir:1}; }},p); return m.exports; }
  window.addEventListener('unhandledrejection',function(e){ console.error(show(e.reason)); });
  (async function(){ var ok=0,bad=0;
    try{ var src=load(${quote(path)}); if(src===null) throw new Error('No existe '+${quote(path)}); var salida=run(${quote(path)},src); if(salida&&typeof salida.then==='function') await salida; }catch(e){ if(!(e&&e.salir)){ console.error(show(e)); log(FIN+(${test}?'pruebas:0:1':'mal')); return; } }
    for(var i=0;i<tests.length;i++){ try{ await tests[i][1]({}); ok++; log('✓ '+tests[i][0]); }catch(e){ bad++; log('✗ '+tests[i][0]+': '+(e&&e.message||e)); } }
    await new Promise(function(r){setTimeout(r,${if (test) 20 else 250});}); log(FIN+(${test}?'pruebas:'+ok+':'+bad:'bien'));
  })();
})();
"""
    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "") + "\""
}
