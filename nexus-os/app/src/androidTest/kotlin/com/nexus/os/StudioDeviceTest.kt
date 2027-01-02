package com.nexus.os

import android.app.UiAutomation
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.nexus.os.code.CodeGo
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.code.ConsoleLine
import com.nexus.os.code.JsSandbox
import com.nexus.os.code.Preview
import com.nexus.os.core.code.AssistKind
import com.nexus.os.core.code.BotChannel
import com.nexus.os.core.code.BotFeature
import com.nexus.os.core.code.BotSpec
import com.nexus.os.core.code.PartStatus
import com.nexus.os.core.code.Bots
import com.nexus.os.core.code.CodeException
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.CssTheme
import com.nexus.os.core.code.Decision
import com.nexus.os.core.code.HtmlDoc
import com.nexus.os.core.code.ProjectKind
import com.nexus.os.core.code.Site
import com.nexus.os.core.code.TaskCodec
import com.nexus.os.core.code.TaskState
import com.nexus.os.core.code.TaskStatus
import com.nexus.os.core.code.Templates
import com.nexus.os.data.CodeProject
import com.nexus.os.ui.shrink
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/** NEXUS Studio en un Android de verdad: páginas, bots y ayuda por partes. La IA es siempre simulada; no hay cuentas de Telegram ni WhatsApp. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class StudioDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val graph get() = context.graph
    private val dao get() = graph.codeDao
    private val code get() = graph.code
    private val projects get() = graph.projects
    private val provider = TestApp.provider
    private lateinit var device: UiDevice
    private val answers = ArrayDeque<String>()

    private fun shell(c: String) = device.executeShellCommand(c)
    private fun log(t: String) = Log.i("NEXUS-TEST", "STUDIO $t")
    private fun fresh() { instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).clearCache() }
    private fun shot(name: String) { Thread.sleep(900); fresh(); shell("screencap -p /sdcard/nexus-shots/$name.png") }
    private fun look(s: BySelector): UiObject2? { fresh(); return device.findObject(s) }
    private fun seen(s: BySelector, ms: Long = 12_000): UiObject2? { val end = System.currentTimeMillis() + ms; while (true) { look(s)?.let { return it }; if (System.currentTimeMillis() > end) return null; Thread.sleep(150) } }
    private fun lost(why: String): Nothing { runCatching { shot("fallo-y") }; fresh(); log("EN PANTALLA: " + runCatching { device.findObjects(By.textContains("")).mapNotNull { it.text }.filter { it.isNotBlank() }.joinToString(" | ") }.getOrNull()); throw AssertionError(why) }
    private fun find(s: BySelector, what: String, ms: Long = 15_000) = seen(s, ms) ?: lost("No apareció $what")
    private fun find(t: String, ms: Long = 15_000) = find(By.text(t), "«$t»", ms)
    private fun tap(s: BySelector, what: String) { for (i in 1..5) try { return find(s, what).click() } catch (e: androidx.test.uiautomator.StaleObjectException) { Thread.sleep(250) }; lost("$what no se dejó pulsar") }
    private fun press(t: String) = tap(By.text(t), "«$t»")
    private fun seek(s: BySelector, what: String): UiObject2 {
        seen(s, 1_200); val x = device.displayWidth / 2; val h = device.displayHeight
        for (i in 1..40) { try { look(s)?.let { if (it.visibleBounds.height() > 5 && it.visibleBounds.centerY() < h * 0.895) { Thread.sleep(250); return look(s) ?: return@let } } } catch (e: androidx.test.uiautomator.StaleObjectException) { continue }
            val from = android.graphics.Point(x, h * (if (i <= 22) 74 else 42) / 100); val to = android.graphics.Point(x, h * (if (i <= 22) 42 else 74) / 100); device.swipe(arrayOf(from, to, to), 24); Thread.sleep(250) }
        lost("No encontré $what al bajar") }
    /** La página que se ve. Se le pregunta a ella: lo que el navegador cuenta a otras aplicaciones llega tarde e incompleto. */
    private fun web(): WebView? { var found: WebView? = null; instrumentation.runOnMainSync { fun walk(v: android.view.View) { if (v is WebView && v.isShown) found = v; if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }; androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).forEach { walk(it.window.decorView) } }; return found }
    private fun ask(s: String): String = runBlocking { web()?.let { w -> runCatching { js(w, s) }.getOrNull() }.orEmpty() }
    private fun shown(t: String, ms: Long = 20_000) = until("la página no enseña «$t»", ms) { ask("document.readyState==='complete'&&document.body.innerText.includes(${JSONObject.quote(t)})") == "true" }
    /** Un toque de verdad sobre un texto de la página, después de traerlo a la vista. */
    private fun touch(t: String) { shown(t); Thread.sleep(500)
        val at = ask("(function(){var a=Array.from(document.body.querySelectorAll('*')).filter(function(e){return !e.children.length&&e.textContent.trim()===${JSONObject.quote(t)}&&e.getClientRects().length});if(!a.length)return '';a[0].scrollIntoView({block:'center'});var r=a[0].getBoundingClientRect();return [(r.left+r.right)/2/innerWidth,(r.top+r.bottom)/2/innerHeight].join(' ')})()").trim('"').split(' '); if (at.size != 2) lost("«$t» no está en la página"); Thread.sleep(600)
        val p = IntArray(2); val w = web()!!; instrumentation.runOnMainSync { w.getLocationOnScreen(p) }; device.click(p[0] + (at[0].toFloat() * w.width).toInt(), p[1] + (at[1].toFloat() * w.height).toInt()) }
    private fun open(go: CodeGo) { shell("am start -W -n com.nexus.os/.MainActivity"); graph.codeGo.value = go; runBlocking { withTimeout(20_000) { graph.codeGo.first { it == null } } }; Thread.sleep(900) }
    private fun hide() { Thread.sleep(700); if ("mInputShown=true" in shell("dumpsys input_method")) { device.pressBack(); Thread.sleep(700) } }
    private fun field(label: String): UiObject2 = find(By.clazz("android.widget.EditText").hasDescendant(By.text(label)), "el campo «$label»")
    private fun until(what: String, ms: Long = 12_000, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { if (System.currentTimeMillis() > end) lost(what); Thread.sleep(120) } }
    private fun text(p: CodeProject, path: String) = projects.of(p.id).workspace.text(path)
    private suspend fun put(p: CodeProject, vararg files: Pair<String, String>) { files.forEach { (a, b) -> projects.save(p, a, b) } }
    private suspend fun js(w: WebView, s: String): String { val d = CompletableDeferred<String>(); withContext(Dispatchers.Main) { w.evaluateJavascript(s) { d.complete(it) } }; return withTimeout(10_000) { d.await() } }
    private suspend fun agent(p: CodeProject, goal: String): TaskState = withTimeout(150_000) { val id = code.start(p, goal, CodeMode.AGENT); while (true) { code.pending.value?.let { code.answer(Decision(true)) }; val s = TaskCodec.decode(dao.task(id)!!.json)!!; if (s.finished && !code.live.value.running) return@withTimeout s; delay(60) }; error("") }
    private fun call(tool: String, vararg a: Pair<String, Any>) = JSONObject().put("tool", tool).apply { a.forEach { (k, v) -> put(k, v) } }
    private fun act(vararg x: JSONObject) = JSONObject().put("actions", JSONArray(x.toList())).toString()
    private val done = """{"done":{"summary":"Listo"}}"""

    @Before fun setUp() {
        Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES; instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES); device = UiDevice.getInstance(instrumentation)
        shell("mkdir -p /sdcard/nexus-shots"); shell("pm grant com.nexus.os android.permission.POST_NOTIFICATIONS"); graph.secrets.setApiKey("ou-clave-de-prueba-123456"); provider.status = 200; provider.chats.clear(); answers.clear(); provider.answer = { answers.removeFirstOrNull() ?: error("consulta de más a la IA") }
        code.cancel(); graph.codeSettings.update { CodeSettings() }; context.getSharedPreferences("bots", 0).edit().clear().commit(); runBlocking { dao.allProjects().forEach { projects.delete(it) } }
    }
    @After fun tearDown() { code.cancel(); provider.status = 200; provider.answer = { "{}" }; graph.codeSettings.update { CodeSettings() }; shell("wm density reset"); shell("settings put system font_scale 1.0"); Thread.sleep(1_500) }

    /** Crear un catálogo sin saldo y cambiarlo tocándolo. */
    @Test fun y01_catalogoConElDedo(): Unit = runBlocking {
        open(CodeGo(CodeSection.PROJECTS)); press("Crear proyecto"); if (seen(By.text("CREAR PROYECTO"), 5_000) == null) { log("AVISO: el primer toque en Crear proyecto no abrió nada. " + shell("dumpsys window windows").lines().filter { "Window #" in it || "touchable region" in it || "mAttrs" in it && "com.nexus" in it }.joinToString(" / ") { it.trim().take(170) }.take(3_500)); log("AVISO entrada: " + shell("dumpsys input").lines().filter { "nexus" in it && ("touchableRegion" in it || "name=" in it) }.joinToString(" / ") { it.trim().take(330) }.take(3_500)); press("Crear proyecto") }; find("CREAR PROYECTO"); field("Nombre").text = "Avefénix"; hide(); shot("y01-crear"); seek(By.text("Tienda o catálogo"), "la plantilla").click(); Thread.sleep(400); press("Crear"); find(By.textContains("Toca un texto"), "el editor visual", 20_000); val p = dao.allProjects().single(); assertEquals("CATALOG", p.kind); assertTrue("S/ 18.00" in text(p, "index.html"))
        touch("Café tostado"); if (seen(By.text("En: Producto"), 4_000) == null) { log("AVISO: el primer toque no eligió nada"); touch("Café tostado") }; find("En: Producto"); find("Nombre"); shot("y01-elegido"); press("En: Producto"); find("En: Grupo"); seek(By.clazz("android.widget.EditText").text("S/ 18.00"), "el precio").text = "S/ 20.50"; hide(); seek(By.text("Guardar"), "Guardar").click(); until("no se guardó el precio") { "S/ 20.50" in text(p, "index.html") }; assertFalse("S/ 18.00" in text(p, "index.html")); shot("y01-precio")
        // Duplicar, mover, quitar y deshacer: el archivo vuelve a ser el mismo.
        val before = text(p, "index.html"); fun count() = HtmlDoc(text(p, "index.html")).all.count { "producto" in it.classes }
        tap(By.desc("Duplicar"), "Duplicar"); until("no se duplicó") { count() == 7 }; tap(By.desc("Mover después"), "Mover"); until("no se movió") { text(p, "index.html").let { it.indexOf("Miel de abeja") < it.lastIndexOf("Café tostado") } }; Thread.sleep(600); tap(By.desc("Quitar"), "Quitar"); find("Quitar producto"); device.findObjects(By.text("Quitar")).last().click(); until("no se quitó") { count() == 6 }
        repeat(3) { Thread.sleep(500); val now = text(p, "index.html"); seek(By.text("Deshacer"), "Deshacer").click(); until("no se deshizo") { text(p, "index.html") != now } }; assertEquals("deshacer devuelve el archivo exacto", before, text(p, "index.html"))
        press("Colores"); press("Crema y vino"); until("no cambió el color") { CssTheme.read(text(p, "estilo.css")).first { it.name == "acento" }.value == "#8a1c2b" }; Thread.sleep(1_200); shot("y01-colores")
        press("Añadir sección"); press("Galería"); until("no se añadió la galería") { "data-bloque=\"galeria\"" in text(p, "index.html") }; assertTrue(projects.of(p.id).workspace.exists("img/galeria-1.svg")); find("Galería"); Thread.sleep(1_200); shot("y01-galeria"); tap(By.desc("Cerrar"), "Cerrar")
        tap(By.desc("Más del diseño"), "el menú"); press("WhatsApp y moneda"); field("WhatsApp del negocio").text = "51987654321"; hide(); press("Guardar"); until("no se guardó el número") { "data-whatsapp=\"51987654321\"" in text(p, "index.html") }
        // Y la página sigue funcionando, con su pedido.
        tap(By.desc("Más del diseño"), "el menú"); press("Ver página"); touch("Agregar"); shown("20.50"); touch("Ver pedido"); shown("1 × Café tostado"); touch("Pedir por WhatsApp"); find("Abrir WhatsApp"); assertNotNull(seen(By.textContains("1 × Café tostado"))); shot("y01-pedido"); press("Cancelar"); assertTrue("todo sin IA", provider.chats.isEmpty())
        projects.activate(p.id); assertEquals("se conserva al reabrir", "51987654321", HtmlDoc(text(p, "index.html")).body!!.attr("data-whatsapp"))
    }

    /** El proyecto de la captura: plantilla antigua, con contador. Se cambia por un catálogo y se puede volver atrás. */
    @Test fun y02_paginaAntiguaYFotos(): Unit = runBlocking {
        val p = projects.create(ProjectKind.BLANK, "avefenix"); val old = "<!DOCTYPE html>\n<html lang=\"es\">\n<head>\n  <meta charset=\"utf-8\">\n  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n  <title>avefenix</title>\n  <link rel=\"stylesheet\" href=\"estilo.css\">\n</head>\n<body>\n  <main>\n    <h1>avefenix</h1>\n    <p>Pulsaste <strong id=\"veces\">0</strong> veces.</p>\n    <button id=\"boton\">Púlsame</button>\n  </main>\n  <script src=\"app.js\"></script>\n</body>\n</html>\n"
        put(p, "index.html" to old, "estilo.css" to ":root {\n  --fondo: #0b1020;\n  --tarjeta: #151d35;\n  --texto: #eaf1ff;\n  --acento: #1fe5d0;\n}\n\nbody {\n  background: var(--fondo);\n  color: var(--texto);\n}\n", "app.js" to "document.getElementById('boton').textContent = 'JS';\n")
        open(CodeGo(CodeSection.DESIGN, file = "index.html")); shown("Púlsame"); assertEquals("al diseñar no corre su código", "false", ask("document.body.innerText.includes('JS')")); shot("y02-antigua"); press("Añadir sección"); press("Catálogo con carrito"); until("no se añadió") { "data-bloque=\"catalogo\"" in text(p, "index.html") }; assertTrue("Púlsame" in text(p, "index.html")); Thread.sleep(1_500); shot("y02-seccion"); if (look(By.desc("Cerrar")) != null) tap(By.desc("Cerrar"), "Cerrar")
        val mixed = text(p, "index.html"); tap(By.desc("Más del diseño"), "el menú"); press("Usar plantilla"); press("Tienda o catálogo"); find(By.textContains("Se reemplaza lo que hay ahora en"), "el aviso"); shot("y02-plantilla"); press("Usar plantilla"); until("no se cambió") { "Púlsame" !in text(p, "index.html") }; assertTrue("sigue su archivo", "JS" in text(p, "app.js")); val point = dao.pointsNow(p.id).first(); projects.restore(p, point.id); assertEquals(mixed, text(p, "index.html"))
        // Una foto de la cámara se reduce y pierde los datos de ubicación.
        val f = File(context.cacheDir, "foto.jpg"); Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFAA3300.toInt()); setHasAlpha(false) }.let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }; android.media.ExifInterface(f.path).apply { setAttribute(android.media.ExifInterface.TAG_GPS_LATITUDE, "17/1,11/1,0/1"); setAttribute(android.media.ExifInterface.TAG_GPS_LATITUDE_REF, "S"); setAttribute(android.media.ExifInterface.TAG_MAKE, "MiCamara"); saveAttributes() }; assertTrue("MiCamara" in f.readBytes().decodeToString())
        val (bytes, ext) = shrink(context, Uri.fromFile(f)); assertEquals("jpg", ext); val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size); assertEquals(1280, b.width); assertEquals(960, b.height); assertFalse("MiCamara" in bytes.decodeToString()); log("foto: ${f.length()} → ${bytes.size} bytes")
    }

    /** Lo que se diseña no ejecuta nada, y un proyecto no ve lo que guardó otro. */
    @Test fun y03_aislamiento(): Unit = runBlocking {
        val a = projects.create(ProjectKind.CATALOG, "Uno"); val b = projects.create(ProjectKind.CATALOG, "Dos"); assertTrue(projects.host(a) != projects.host(b)); assertEquals("los de antes conservan su dirección", Preview.HOST, projects.host(a.copy(createdAt = 1))); assertTrue("salvo los de fuera", projects.host(a.copy(createdAt = 1, external = true)) != Preview.HOST)
        suspend fun page(p: CodeProject, nonce: String? = null, files: (String) -> ByteArray? = Preview.files(projects.of(p.id).workspace), out: MutableList<ConsoleLine> = ArrayList()): WebView { val ready = CompletableDeferred<Unit>(); val w = withContext(Dispatchers.Main) { Preview.create(context, files, { false }, { out += it }, host = projects.host(p), nonce = nonce, finished = { ready.complete(Unit) }).apply { loadUrl(Preview.url("index.html", projects.host(p))) } }; withTimeout(20_000) { ready.await() }; delay(600); return w }
        val wa = page(a); js(wa, "localStorage.setItem('secreto','de uno')"); val wb = page(b); assertEquals("null", js(wb, "localStorage.getItem('secreto')")); assertEquals("\"de uno\"", js(page(a), "localStorage.getItem('secreto')"))
        put(a, ".env" to "CLAVE=x", "evil.js" to "console.log('CORRE archivo')", "index.html" to "<!DOCTYPE html><html><head><title>x</title></head><body onload=\"console.log('CORRE onload')\"><h1 onclick=\"console.log('CORRE clic')\">Hola</h1><img src=\"no.png\" onerror=\"console.log('CORRE error')\"><script>console.log('CORRE dentro')</script><script src=\"evil.js\"></script><script nonce=\"adivinado\">console.log('CORRE nonce')</script><a href=\"javascript:console.log('CORRE enlace')\">e</a><iframe src=\"https://ejemplo.com\"></iframe></body></html>")
        val lines = CopyOnWriteArrayList<ConsoleLine>(); val disk = Preview.files(projects.of(a.id).workspace); val w = page(a, "marca123", { f -> if (f == "index.html") ("<!DOCTYPE html><script nonce=\"marca123\">console.log('NEXUS sí')</script>".toByteArray() + disk(f)!!) else disk(f) }, lines); js(w, "document.querySelector('h1').click();document.querySelector('a').click();1"); delay(800); log("diseño aislado: ${lines.map { it.text.take(80) }}"); assertTrue(lines.any { it.text == "NEXUS sí" }); assertTrue("nada del proyecto se ejecuta", lines.none { it.text.startsWith("CORRE") }); assertEquals("\"Hola\"", js(w, "document.querySelector('h1').textContent"))
        for (x in listOf(wa, wb, w)) withContext(Dispatchers.Main) { x.destroy() }; val host = projects.host(b); projects.delete(b); delay(500); log("dirección borrada: $host")
    }

    /** Otro cambia la página mientras escribes: ni se pisa lo suyo ni se pierde lo tuyo en silencio. */
    @Test fun y09_dosALaVez(): Unit = runBlocking {
        val p = projects.create(ProjectKind.WEB, "Compartida"); open(CodeGo(CodeSection.DESIGN, file = "index.html")); touch("Bienvenido"); find(By.desc("Quitar"), "el panel"); find(By.clazz("android.widget.EditText").text("Bienvenido"), "el campo").text = "Hola vecinos"; hide(); val other = text(p, "index.html").replace("Entrega en tu zona", "Entrega en Ilo"); put(p, "index.html" to other)
        find(By.textContains("cambió fuera del diseño"), "el aviso"); assertNotNull("lo escrito se puede recuperar", look(By.textContains("Hola vecinos"))); shot("y09-aviso"); assertEquals("lo del otro sigue", other, text(p, "index.html")); shown("Entrega en Ilo"); touch("Bienvenido"); find(By.clazz("android.widget.EditText").text("Bienvenido"), "el campo").text = "Hola Ilo"; hide(); open(CodeGo(CodeSection.HOME)); until("salir no guardó lo escrito") { "Hola Ilo" in text(p, "index.html") }; assertTrue("Entrega en Ilo" in text(p, "index.html"))
    }

    /** Los tres canales con todas sus funciones, sin Node, sin red y sin cuentas. */
    @Test fun y04_botsEnElSimulador(): Unit = runBlocking {
        for (c in BotChannel.entries) { val s = BotSpec("Café ${c.label}", c, features = BotFeature.entries.filter { it.blocked(c) == null }.toSet()); val p = code.createBot(s); val t = code.tests(p); log("${c.label}: ${t.passed} bien, ${t.failed} mal, ${t.seconds} s. ${t.title}"); assertEquals(t.detail, true, t.ok); assertTrue((t.passed ?: 0) >= 10); assertEquals(s, code.botSpec(p)) }
        val s = BotSpec("Tienda", features = setOf(BotFeature.CATALOG, BotFeature.REMINDERS, BotFeature.MODERATION, BotFeature.AI)); val p = code.createBot(s); val w = projects.of(p.id).workspace; val at = 1_798_800_000_000
        val r = code.sandbox.simulate(w, listOf(JsSandbox.BotSay("/inicio", at), JsSandbox.BotSay("/recordar 30 m pagar la luz", at + 1), JsSandbox.BotSay("", at + 3_600_000, clock = true), JsSandbox.BotSay("mira www.ejemplo.com", at + 3_600_001, group = true), JsSandbox.BotSay("¿Me conviene comprar hoy?", at + 3_600_002), JsSandbox.BotSay("/estado", at + 3_600_003, admin = true))).getOrThrow(); log("conversación: $r")
        assertTrue(r[0].single().text.contains("Tienda")); assertTrue("30 min" in r[1].single().text); assertEquals(listOf("⏰ pagar la luz"), r[2].map { it.text }); assertTrue(r[3][0].text.startsWith("🗑")); assertTrue("Aquí respondería la IA" in r[4].last().text); assertTrue("Mensajes atendidos" in r[5].single().text); assertTrue("ni una consulta", provider.chats.isEmpty())
        // Un error se cuenta con su archivo, y al arreglarlo la misma conversación sigue.
        val good = text(p, "src/personalizada.js"); put(p, "src/personalizada.js" to good.replace("return null;", "return m.noExiste.length;")); val e = code.sandbox.simulate(w, listOf(JsSandbox.BotSay("hola", at))).exceptionOrNull()!!.message!!; log("error: $e"); assertTrue(e, "src/personalizada.js:" in e); put(p, "src/personalizada.js" to good); assertTrue(code.sandbox.simulate(w, listOf(JsSandbox.BotSay("hola", at))).isSuccess)
        put(p, "src/personalizada.js" to "while (true) {}\n"); val t0 = System.currentTimeMillis(); assertTrue(code.sandbox.simulate(w, listOf(JsSandbox.BotSay("hola", at))).isFailure); assertTrue(System.currentTimeMillis() - t0 < 25_000); put(p, "src/personalizada.js" to good); assertTrue(code.sandbox.simulate(w, listOf(JsSandbox.BotSay("hola", at))).isSuccess)
        // Reconfigurar respeta lo editado.
        put(p, "src/nucleo.js" to text(p, "src/nucleo.js") + "// mío\n"); val u = code.botUpdate(p, s.copy(features = setOf(BotFeature.NOTES), welcome = "Buenas")); assertEquals(listOf("src/nucleo.js"), u.kept); projects.apply(p, u.changes, "x"); assertTrue("// mío" in text(p, "src/nucleo.js")); assertTrue(w.exists("src/comandos/nota.js") && !w.exists("src/comandos/catalogo.js")); assertEquals(true, code.tests(p).ok)
    }

    /** El asistente completo con el dedo, hasta hablar con el bot. */
    @Test fun y05_crearUnBotEnPantalla(): Unit = runBlocking {
        open(CodeGo(CodeSection.BOTS, goal = "crea un bot de Telegram para vender en mi tienda")); find(By.textContains("Paso 1 de 4"), "el asistente"); shot("y05-canal"); field("Nombre del bot").text = "Ayudante"; hide(); seek(By.text("Siguiente"), "Siguiente").click(); find(By.textContains("Paso 2"), "el paso 2"); shot("y05-funciones"); seek(By.text("Siguiente"), "Siguiente").click(); find(By.textContains("Paso 3"), "el paso 3"); shot("y05-textos")
        // Girar o salir no pierde el borrador.
        open(CodeGo(CodeSection.HOME)); open(CodeGo(CodeSection.BOTS)); find(By.textContains("Paso 3 de 4"), "el mismo paso"); assertEquals("el borrador está guardado", "Ayudante", com.nexus.os.ui.BotDraft.load(context)!!.name); seek(By.text("Siguiente"), "Siguiente").click(); find(By.textContains("Paso 4"), "el resumen"); find("Ayudante"); shot("y05-resumen"); seek(By.text("Crear bot"), "Crear bot").click(); find("¿Qué quieres que haga tu bot?", 25_000); find(By.textContains("vender en mi tienda"), "la idea, ya escrita"); shot("y05-construir"); open(CodeGo(CodeSection.BOTS)); find("Simular", 25_000); val p = dao.allProjects().single(); assertNotNull(look(By.text("Pruebas pendientes"))); assertTrue(projects.of(p.id).workspace.exists("datos/catalogo.json")); shot("y05-panel")
        press("Probar"); find(By.textContains("Verificado en simulador"), "el resultado", 40_000); assertNotNull("no presume de la cuenta real", look(By.textContains("sin comprobar"))); press("Simular"); seek(By.text("/catalogo"), "/catalogo").click(); find(By.textContains("Producto de ejemplo"), "la respuesta", 20_000); find(By.clazz("android.widget.EditText"), "el cuadro").text = "¿A qué hora abren?"; tap(By.desc("Enviar al bot"), "Enviar"); find(By.textContains("de lunes a sábado"), "la respuesta fija", 20_000); hide(); shot("y05-simulador"); assertTrue(provider.chats.isEmpty())
        device.pressBack(); press("Configurar"); find(By.textContains("Paso 1 de 4"), "configurar"); field("Nombre del bot"); seek(By.text("Siguiente"), "Siguiente").click(); Thread.sleep(500); seek(By.text("Notas por chat"), "Notas").click(); seek(By.text("Siguiente"), "Siguiente").click(); Thread.sleep(500); seek(By.text("Siguiente"), "Siguiente").click(); Thread.sleep(500); seek(By.text("Ver cambios"), "Ver cambios").click(); find("Cambios en el bot"); shot("y05-cambios"); press("Aplicar"); until("no se añadió") { projects.of(p.id).workspace.exists("src/comandos/nota.js") }; find(By.textContains("vuelve a probarlo"), "el aviso de que cambió"); seek(By.text("Ponerlo en marcha en Termux"), "Termux").click(); find("Ponerlo en marcha"); find(By.textContains("nano .env"), "la primera parte"); assertNull("arrancar va aparte: pegado tras nano acabaría en el archivo", look(By.textContains("nano .env\ncd"))); shot("y05-termux")
    }

    /** Pedir un cambio sobre un trozo: una consulta, la diferencia delante y deshacer. */
    @Test fun y06_iaSobreUnTrozo(): Unit = runBlocking {
        val p = projects.create(ProjectKind.NODE, "Cuentas"); val src = "const a = 1;\n\nfunction suma(x, y) {\n  return x - y;\n}\n\nmodule.exports = { suma };\n"; put(p, "suma.js" to src); val fixed = JSONObject().put("code", "function suma(x, y) {\n  return x + y;\n}").put("note", "El signo estaba mal").toString()
        open(CodeGo(CodeSection.EDITOR, file = "suma.js", line = 4)); Thread.sleep(1_200); answers += fixed; tap(By.desc("Pedir a la IA"), "el botón"); find(By.textContains("líneas 3 a 5"), "la función entera"); press("Corregir"); find(By.textContains("Hasta US$"), "el coste", 20_000); shot("y06-pedir"); press("Pedir"); find("El signo estaba mal"); shot("y06-propuesta"); assertEquals("aún no cambia nada", src, text(p, "suma.js")); press("Aplicar"); find(By.textContains("Aplicado en el editor"), "aplicado"); assertEquals("ni al aplicar, hasta guardar", src, text(p, "suma.js")); tap(By.desc("Guardar"), "Guardar"); until("no se guardó") { text(p, "suma.js") == src.replace("x - y", "x + y") }
        tap(By.desc("Deshacer"), "Deshacer"); Thread.sleep(400); tap(By.desc("Guardar"), "Guardar"); until("deshacer no volvió") { text(p, "suma.js") == src }; assertEquals(1, provider.chats.size); assertTrue("function suma" in provider.chats[0] && "module.exports" in provider.chats[0])
        // Explicar no cambia nada; protegido no se envía; sin formato no se aplica.
        answers += "Suma dos números."; val x = code.assist(p, AssistKind.EXPLAIN, "", "suma.js", src, 0, src.length); assertEquals("", x.code); assertEquals("Suma dos números.", x.note); projects.lock(p.id, "suma.js", true); suspend fun no(k: AssistKind = AssistKind.FIX) = try { code.assist(p, k, "", "suma.js", src, 0, src.length); "" } catch (e: CodeException) { e.message!! }
        assertTrue("Protegiste" in no()); assertEquals(2, provider.chats.size)
        answers += listOf(act(call("create_file", "path" to "suma.js", "content" to "x\n"), call("create_file", "path" to "otro.js", "content" to "const b = 2;\n")), done); val s = agent(p, "cambia suma.js"); assertEquals(setOf("otro.js"), s.changed); assertEquals(src, text(p, "suma.js")); assertTrue(s.steps.any { !it.ok && "protegiste" in it.evidence }); projects.lock(p.id, "suma.js", false); answers += "no sé"; assertTrue("formato" in no()); assertEquals(src, text(p, "suma.js"))
        graph.codeSettings.update { it.copy(taskUsd = 0.0000001) }; val n = provider.chats.size; assertTrue("límite" in no()); assertEquals("sin cobrar", n, provider.chats.size)
    }

    /** El agente sabe si es una página o un bot, y lo prueba al terminar. */
    @Test fun y07_elAgenteConGuia(): Unit = runBlocking {
        val p = code.createBot(BotSpec("Envíos", custom = "di el precio del envío", sample = "envío a Ilo", expected = "S/ 12")); val good = "'use strict';\nconst { limpio } = require('./texto.js');\n\nasync function responder(m, contexto) {\n  return limpio(m.texto) === 'envio a ilo' ? 'El envío cuesta S/ 12.' : null;\n}\n\nmodule.exports = { responder };\n"
        assertEquals("la prueba de tu ejemplo falla antes de programarla", false, code.tests(p).ok); answers += listOf(act(call("read_file", "path" to "src/personalizada.js")), act(call("create_file", "path" to "src/personalizada.js", "content" to good.replace("S/ 12", "S/ 21"))), done, act(call("propose_patch", "path" to "src/personalizada.js", "edits" to JSONArray(listOf(JSONObject().put("find", "S/ 21").put("replace", "S/ 12"))))), done)
        val s = agent(p, Bots.goal(code.botSpec(p)!!)); log("bot con función propia: ${s.status}, ${s.steps.map { it.action + "=" + it.ok }}, ${s.pending}"); assertEquals(s.problem, TaskStatus.DONE, s.status); assertEquals(listOf(false, true), s.steps.filter { it.action == "Pruebas en el teléfono" }.map { it.ok }); assertTrue(s.pending.any { "Falta probarlo con tu cuenta" in it }); assertTrue("src/personalizada.js" in provider.chats[0] && "bot de mensajería" in provider.chats[0]); assertEquals(true, code.tests(p).ok)
        provider.chats.clear(); val q = projects.create(ProjectKind.CATALOG, "Web"); answers += listOf(act(call("create_file", "path" to "nota.html", "content" to "<!DOCTYPE html><h1>x</h1>\n")), done); agent(q, "añade nota.html con un saludo para mis clientes de Ilo"); assertTrue("360 px" in provider.chats[0] && "S/" in provider.chats[0])
        // Petición corta: se pregunta antes de gastar.
        provider.chats.clear(); projects.activate(q.id); open(CodeGo(CodeSection.AGENT, goal = "quiero que muestre un catalogo de productos", mode = CodeMode.AGENT)); find(By.textContains("Primera consulta"), "el coste", 20_000); seek(By.text("Ejecutar"), "Ejecutar").click(); find("Cuéntame un poco más"); shot("y07-preguntas"); assertTrue(provider.chats.isEmpty()); field("De qué trata").text = "Ropa deportiva"; hide(); answers += listOf(act(call("create_file", "path" to "otra.html", "content" to "<!DOCTYPE html><h1>y</h1>\n")), done); press("Ejecutar con esto"); withTimeout(60_000) { while (provider.chats.size < 2 || code.live.value.running) { code.pending.value?.let { code.answer(Decision(true)) }; delay(80) } }; assertTrue("De qué trata: Ropa deportiva" in provider.chats[0])
    }

    private fun plan(vararg parts: JSONObject, no: List<String> = emptyList()) = JSONObject().put("resumen", "Un bot con el clima").put("preguntas", JSONArray(listOf("¿De qué ciudad?"))).put("partes", JSONArray(parts.toList())).put("no", JSONArray(no)).toString()
    private fun part(t: String, w: String, host: String = "", key: String = "") = JSONObject().put("titulo", t).put("hace", w).put("prueba", "responde").apply { if (host.isNotEmpty()) put("internet", JSONArray(listOf(JSONObject().put("sitio", host).put("para", "el pronóstico").put("precio", "gratis")))); if (key.isNotEmpty()) put("claves", JSONArray(listOf(JSONObject().put("nombre", key).put("para", "mapas").put("precio", "de pago")))) }
    private suspend fun built(p: CodeProject) { withTimeout(150_000) { while (code.buildingNow.value == 0L) delay(20); while (code.buildingNow.value != 0L || code.live.value.running) { code.pending.value?.let { code.answer(Decision(true)) }; delay(60) } } }

    /** Una idea cualquiera: plan, permisos que solo das tú, partes construidas y probadas, y un comando más después. */
    @Test fun y10_construirUnBotPorPartes(): Unit = runBlocking {
        val p = code.createBot(BotSpec("Nube", custom = "que avise si va a llover y cuente chistes")); assertEquals("que avise si va a llover y cuente chistes", projects.plan(p.id).idea)
        open(CodeGo(CodeSection.IDEA)); find("¿Qué quieres que haga tu bot?"); find(By.textContains("Una consulta con"), "el coste antes", 20_000); answers += plan(part("Comando /lluvia", "Dice si va a llover", "api.lluvia.com", "LLUVIA_CLAVE"), part("Comando /chiste", "Cuenta un chiste"), no = listOf("Llamar por teléfono: se envía un audio")); press("Preparar plan"); find("1. Comando /lluvia", 20_000); shot("y10-plan"); assertEquals("un plan no cambia archivos ni da permisos", "{\n    \"internet\": [\n    ],\n    \"claves\": [\n    ]\n}\n".filterNot(Char::isWhitespace), text(p, "permisos.json").filterNot(Char::isWhitespace)); assertEquals(1, provider.chats.size)
        // Sin permiso no empieza.
        try { code.construct(p, listOf(1)); fail("construyó sin permiso") } catch (e: CodeException) { assertTrue(e.message!!, "api.lluvia.com" in e.message!!) }
        seek(By.text("Construir todo"), "Construir todo").click(); find("Necesita tu permiso"); find(By.textContains("de pago"), "el precio según la IA"); shot("y10-permiso"); press("api.lluvia.com"); Thread.sleep(300)
        val rain = "'use strict';\nmodule.exports = {\n  nombre: 'lluvia',\n  descripcion: 'Si va a llover',\n  async ejecutar(m, c) {\n    const x = await c.web.json('https://api.lluvia.com/hoy?ciudad=' + encodeURIComponent(c.args));\n    return { tipo: 'texto', texto: x.lluvia > 50 ? 'Lleva paraguas' : 'No lloverá', botones: [{ texto: 'Otra vez', valor: '/lluvia Ilo' }] };\n  },\n};\n"
        answers += listOf(act(call("read_file", "path" to "src/comandos/propios.js"), call("read_file", "path" to "ejemplos/internet.json")), act(call("create_file", "path" to "src/comandos/lluvia.js", "content" to rain), call("create_file", "path" to "src/comandos/propios.js", "content" to "'use strict';\n// Tus comandos. Crea un archivo junto a este y añádelo a la lista\n// NEXUS no cambia este archivo.\nmodule.exports = [require('./lluvia.js')];\n"), call("create_file", "path" to "ejemplos/internet.json", "content" to "{ \"https://api.lluvia.com/hoy\": { \"lluvia\": 80 } }\n"), call("create_file", "path" to "permisos.json", "content" to "{ \"internet\": [\"malo.com\"], \"claves\": [] }\n"), call("create_file", "path" to "pruebas/lluvia.test.js", "content" to "'use strict';\nconst test = require('node:test');\nconst assert = require('node:assert');\nconst { bot, decir } = require('./ayuda.js');\n\ntest('avisa de lluvia', async () => {\n  assert.ok((await decir(bot(), '/lluvia Ilo')).includes('paraguas'));\n});\n")), done,
            JSONObject().put("done", JSONObject().put("summary", "Listo").put("pending", JSONArray(listOf("Necesita internet: chistes.com")))).put("actions", JSONArray(listOf(call("create_file", "path" to "src/comandos/chiste.js", "content" to "'use strict';\nmodule.exports = { nombre: 'chiste', descripcion: 'x', ejecutar: () => 'ja' };\n")))).toString())
        press("Construir"); built(p); val b = projects.plan(p.id); log("plan: ${b.parts.map { "${it.title}=${it.status} ${it.note}" }}, ${b.hosts}, no: ${b.refused}"); assertEquals(setOf("api.lluvia.com"), b.hosts); assertEquals(setOf("LLUVIA_CLAVE"), b.refused); assertEquals(b.parts[0].note, PartStatus.DONE, b.parts[0].status); assertTrue(b.parts[0].costUsd > 0)
        assertTrue("el agente no puede darse permisos", "api.lluvia.com" in text(p, "permisos.json") && "malo.com" !in text(p, "permisos.json")); assertTrue("la parte que pide otro sitio espera tu respuesta", b.parts[1].status == PartStatus.FAILED && b.parts[1].hosts.single().name == "chistes.com"); assertTrue("Internet permitido: api.lluvia.com" in provider.chats[1]); assertEquals(true, code.tests(p).ok)
        seek(By.text("2. Comando /chiste"), "la segunda parte"); shot("y10-partes"); val r = code.sandbox.simulate(projects.of(p.id).workspace, listOf(JsSandbox.BotSay("/lluvia Ilo", 1_798_800_000_000), JsSandbox.BotSay("", 1_798_800_000_001, kind = "foto"))).getOrThrow(); log("simulador: $r"); assertEquals("Lleva paraguas", r[0].single().text); assertEquals(listOf("Otra vez" to "/lluvia Ilo"), r[0].single().buttons)
        // Quitar el permiso corta el acceso de verdad.
        code.permit(p, remove = setOf("api.lluvia.com")); assertFalse("api.lluvia.com" in text(p, "permisos.json")); assertTrue("no está permitido" in code.sandbox.simulate(projects.of(p.id).workspace, listOf(JsSandbox.BotSay("/lluvia Ilo", 1_798_800_000_000))).exceptionOrNull()!!.message!!)
        // Añadir un comando después, sin gastar.
        val n = provider.chats.size; seek(By.text("Añadir"), "Añadir").click(); find("Nuevo comando o función"); field("Qué tiene que hacer").text = "Un comando /dado que tire un dado"; hide(); shot("y10-nuevo"); device.findObjects(By.text("Añadir")).last().click(); until("no se añadió") { projects.plan(p.id).parts.size == 3 }; assertEquals(n, provider.chats.size); assertEquals("se conserva al reabrir", 3, com.nexus.os.core.code.Blueprints.decode(java.io.File(projects.of(p.id).workspace.root.parentFile, "plan.json").readText())!!.parts.size)
        val copy = projects.duplicate(p); assertEquals(3, projects.plan(copy.id).parts.size); assertEquals(setOf("LLUVIA_CLAVE"), projects.plan(copy.id).refused)
    }

    /** Una página con internet aprobado: solo ese sitio, y las rutas del servidor contestan con su ejemplo. */
    @Test fun y11_paginaSinPlantilla(): Unit = runBlocking {
        open(CodeGo(CodeSection.PROJECTS)); press("Crear proyecto"); if (seen(By.text("CREAR PROYECTO"), 5_000) == null) press("Crear proyecto"); find("CREAR PROYECTO"); field("Nombre").text = "Cielo"; field("¿Qué imaginas?").text = "Un mapa de estrellas que se mueve"; hide(); shot("y11-crear"); press("Crear"); find("¿Qué quieres crear?", 20_000); find(By.textContains("mapa de estrellas"), "la idea"); val p = dao.allProjects().single(); assertEquals("IDEA", p.kind); shot("y11-idea"); assertTrue(provider.chats.isEmpty())
        code.addServer(p); val w = projects.of(p.id).workspace; assertTrue(w.exists("servidor/rutas.js") && w.exists(".env.example")); assertEquals("sin tocar la página", "IDEA", p.kind); put(p, "ejemplos/api/mapa.json" to "{\"estrellas\":7}", "index.html" to "<!DOCTYPE html><html><body><h1>x</h1></body></html>")
        code.permit(p, hosts = setOf("https://permitido.com/v1")); assertTrue("permitido.com" in text(p, "permisos.json")); val out = CopyOnWriteArrayList<ConsoleLine>(); val blocked = CopyOnWriteArrayList<String>(); val ready = CompletableDeferred<Unit>()
        val v = withContext(Dispatchers.Main) { Preview.create(context, Preview.files(w), { false }, { out += it }, { blocked += it }, host = projects.host(p), finished = { ready.complete(Unit) }, hosts = { projects.plan(p.id).hosts }).apply { loadUrl(Preview.url("index.html", projects.host(p))) } }; withTimeout(20_000) { ready.await() }
        js(v, "window.r={};fetch('/api/mapa').then(x=>x.json()).then(x=>{r.api=x.estrellas});fetch('/api/nada').then(x=>{r.nada=x.status});fetch('https://malo.com/x').catch(()=>{r.malo=1});fetch('https://permitido.com/x').catch(()=>{r.bien=1}).then(()=>{r.fin=1});fetch('https://sub.permitido.com/x').catch(()=>{r.sub=1});try{new WebSocket('wss://malo.com/')}catch(e){};1"); delay(4_000); val r = js(v, "JSON.stringify(r)"); log("página con permisos: $r, bloqueado $blocked"); assertTrue(r, "\\\"api\\\":7" in r && "\\\"nada\\\":404" in r && "\\\"malo\\\":1" in r && "\\\"sub\\\":1" in r); assertTrue("malo.com" in blocked && "sub.permitido.com" in blocked); assertTrue("el aprobado no se bloquea", "permitido.com" !in blocked); assertTrue(out.any { "respuesta de ejemplo" in it.text }); withContext(Dispatchers.Main) { v.destroy() }
        assertEquals("las rutas se prueban aquí, sin Termux", true, code.tests(p).ok); try { code.permit(p, hosts = setOf("192.168.1.1")); fail("aceptó la red de casa") } catch (e: CodeException) { }; assertEquals(setOf("permitido.com"), projects.plan(p.id).hosts)
        open(CodeGo(CodeSection.IDEA)); seek(By.text("Ponerlo en marcha en Termux"), "el servidor").click(); find("Poner en marcha el servidor"); shot("y11-servidor")
    }

    /** Anchos y letra: nada importante fuera de la pantalla. */
    @Test fun y08_pantallasPequenas(): Unit = runBlocking {
        val p = projects.create(ProjectKind.CATALOG, "Tienda"); val b = code.createBot(BotSpec("Bot"))
        for ((w, font) in listOf(320 to 1.0f, 320 to 2.0f, 360 to 1.3f, 430 to 1.0f)) { val at = "$w dp, letra $font"; val tag = "$w-${(font * 100).toInt()}"; shell("wm density ${1080 * 160 / w}"); shell("settings put system font_scale $font"); Thread.sleep(1_800); fun inside(t: String) { val r = seek(By.text(t), "$t en $at").visibleBounds; assertTrue("$at: $t entero", r.left >= 0 && r.right <= device.displayWidth && r.height() > 10) }
            projects.activate(p.id); open(CodeGo(CodeSection.HOME)); inside("Diseñar"); inside("Ver página"); open(CodeGo(CodeSection.DESIGN, file = "index.html")); inside("Añadir sección"); touch("Bienvenido"); find(By.desc("Quitar"), "el panel en $at"); Thread.sleep(900); val page = web()!!.height; assertTrue("$at: la página sigue a la vista, $page", page > device.displayHeight / 7); assertEquals("$at: lo elegido se ve", "true", ask("(function(){var r=document.querySelector('[data-nx-on]').getBoundingClientRect();return r.bottom>0&&r.top<innerHeight&&r.bottom-document.querySelector('.cabecera').getBoundingClientRect().bottom>8})()")); shot("y08-$tag-diseno"); tap(By.desc("Cerrar"), "Cerrar")
            projects.activate(b.id); open(CodeGo(CodeSection.BOTS)); inside("Simular"); inside("Configurar"); shot("y08-$tag-bots"); inside("Ponerlo en marcha en Termux"); open(CodeGo(CodeSection.IDEA)); inside("Preparar plan"); inside("Añadir permiso"); shot("y08-$tag-construir") }
        assertEquals(2, dao.allProjects().size); assertTrue(Templates.pages.size == 4); assertNotNull(Site("x"))
    }
}
