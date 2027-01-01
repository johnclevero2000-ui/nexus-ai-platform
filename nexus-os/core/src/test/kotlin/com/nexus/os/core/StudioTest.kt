package com.nexus.os.core

import com.nexus.os.core.code.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StudioTest {
    private val out = System.getenv("NEXUS_ESTUDIO")
    private fun dump(dir: String, f: Map<String, String>) { out?.let { o -> f.forEach { (p, t) -> File(o, "$dir/$p").apply { parentFile.mkdirs() }.writeText(t) } } }
    private val page = """<!DOCTYPE html>
<html lang="es">
<head>
  <title>Mi tienda</title>
  <link rel="stylesheet" href="estilo.css">
</head>
<body>
  <!-- un <b>comentario</b> -->
  <main>
    <section id="uno">
      <h1>Hola &amp; adiós</h1>
      <p>Pulsaste <strong id="veces">0</strong> veces.</p>
      <img src="a.png" alt='Una "foto"'>
      <a class="boton" href="x.html?a=1&amp;b=2">Ir</a>
    </section>
    <section id="dos"><ul><li>A<li>B</ul></section>
  </main>
  <script>const a = "<p>no soy html</p>"; if (1 < 2) document.title = '</div>';</script>
</body>
</html>
"""
    private fun HtmlDoc.one(f: (HtmlNode) -> Boolean) = all.first(f)

    @Test fun leeElHtmlConSusPosiciones() {
        val d = HtmlDoc(page); val h = d.one { it.tag == "h1" }; assertEquals("Hola & adiós", h.texts.single().text); assertEquals("<h1>Hola &amp; adiós</h1>", page.substring(h.start, h.end)); assertEquals("Una \"foto\"", d.one { it.tag == "img" }.attr("alt")); assertEquals("x.html?a=1&b=2", d.one { it.tag == "a" }.attr("href"))
        assertEquals(2, d.all.count { it.tag == "li" }); assertEquals(listOf("A", "B"), d.all.filter { it.tag == "li" }.map { it.texts.single().text }); assertTrue("lo de dentro de un script no son elementos", d.all.none { it.tag == "div" } && d.all.count { it.tag == "p" } == 1); assertTrue(d.all.none { it.tag == "b" })
        // Un archivo roto no rompe el lector.
        for (s in listOf("", "<", "<p", "<p class=", "</p>", "<div><p>a</div>b", "a < b", "<!--", "<script>", "<a href='x>", "<p>a<p>b", "<table><tr><td>1<td>2<tr><td>3</table>", "\u0000<x/>", "<div/><img/><br>x")) { val x = HtmlDoc(s); x.all.forEach { n -> assertTrue(s, n.start <= n.openEnd && n.openEnd <= n.closeStart && n.closeStart <= n.end && n.end <= s.length); n.parent?.let { p -> assertTrue("$s ${n.tag}", n.start >= p.openEnd && n.end <= maxOf(p.closeStart, p.end)) } } }
    }

    @Test fun soloCambiaElTrozoTocado() {
        val d = HtmlDoc(page); val s = d.one { it.attr("id") == "uno" }; val f = HtmlEdit.fields(s); assertEquals(listOf("Hola & adiós", "Pulsaste", "0", "veces.", "Una \"foto\"", "x.html?a=1&b=2", "Ir").sorted(), f.map { it.value }.sorted())
        val t = HtmlEdit.set(page, mapOf(f.first { it.value == "Hola & adiós" }.key to "Café <nuevo>", f.first { it.label == "Descripción de la imagen" }.key to "Mi \"café\"")); assertEquals(page.replace("Hola &amp; adiós", "Café &lt;nuevo&gt;").replace("alt='Una \"foto\"'", "alt=\"Mi &quot;café&quot;\""), t); assertEquals("nada cambió", page, HtmlEdit.set(page, f.associate { it.key to it.value }))
        assertThrows(CodeException::class.java) { HtmlEdit.set(page, mapOf(f.first { it.value.startsWith("x.html") }.key to "javascript:alert(1)")) }
        // Mover y volver deja el archivo igual, byte a byte.
        val (m, i) = HtmlEdit.move(page, s.index, 1); assertTrue(m.indexOf("id=\"dos\"") < m.indexOf("id=\"uno\"")); assertEquals("uno", HtmlDoc(m).all[i].attr("id")); assertEquals(page, HtmlEdit.move(m, i, -1).first); assertThrows(CodeException::class.java) { HtmlEdit.move(page, s.index, -1) }
        assertFalse(HtmlEdit.canMove(s, -1)); assertTrue(HtmlEdit.canMove(s, 1))
        val (c, j) = HtmlEdit.duplicate(page, s.index); val copy = HtmlDoc(c).all[j]; assertEquals("uno-2", copy.attr("id")); assertEquals(1, Regex("id=\"veces\"").findAll(c).count()); assertTrue("veces-2" in c); assertEquals("borrar la copia lo deja como estaba", page, HtmlEdit.delete(c, j))
        val st = HtmlEdit.style(page, s.index, "text-align", "center"); assertEquals("center", HtmlEdit.styleOf(HtmlDoc(st).all[s.index], "text-align")); assertEquals("quitarlo deja el archivo igual", page, HtmlEdit.style(st, s.index, "text-align", null)); assertThrows(CodeException::class.java) { HtmlEdit.style(page, s.index, "color", "red;} body{") }
        assertTrue(HtmlEdit.editable(s)); assertFalse(HtmlEdit.editable(d.one { it.tag == "script" })); assertFalse(HtmlEdit.editable(d.one { it.tag == "title" })); val mk = HtmlEdit.marked(page, "k"); assertEquals(d.all.count(HtmlEdit::editable), Regex("data-nx-k=").findAll(mk).count()); assertEquals(page, mk.replace(Regex(" data-nx-k=\"\\d+\""), ""))
        // Sin cerrar, se lee pero no se mueve.
        val bad = "<body><main><section><h1>a</h1><section>b</section></main></body>"; assertThrows(CodeException::class.java) { HtmlEdit.delete(bad, HtmlDoc(bad).one { it.tag == "section" }.index) }
    }

    @Test fun anadeSeccionesACualquierPagina() {
        val old = mapOf("index.html" to page, "estilo.css" to ":root {\n  --fondo: #0b1020;\n  --acento: #1fe5d0;\n  --texto: #eaf1ff;\n}\n"); val r = WebStudio.add("index.html", WebBlock.CATALOGO, Site("Mi tienda"), HtmlDoc(page).one { it.attr("id") == "uno" }.index) { old[it] }
        val h = r.files.getValue("index.html"); assertTrue(h.indexOf("id=\"uno\"") < h.indexOf("data-bloque=\"catalogo\"") && h.indexOf("data-bloque=\"catalogo\"") < h.indexOf("id=\"dos\"")); assertTrue("bloques.css" in h && "bloques.js" in h); assertEquals("catalogo", HtmlDoc(h).all[r.index].attr("id")); assertTrue("img/producto-1.svg" in r.files); assertEquals("texto legible sobre el acento que ya tenía", "#111111", CssTheme.read(r.files.getValue("estilo.css")).first { it.name == "sobre" }.value)
        assertTrue("lo mío sigue ahí", h.contains("const a = \"<p>no soy html</p>\"")); val now = old + r.files; assertThrows("un solo catálogo", CodeException::class.java) { WebStudio.add("index.html", WebBlock.CATALOGO, Site("x"), null) { now[it] } }
        val two = WebStudio.add("index.html", WebBlock.TEXTO, Site("x"), null) { now[it] }; val three = WebStudio.add("index.html", WebBlock.TEXTO, Site("x"), null) { (now + two.files)[it] }; assertEquals(setOf("index.html"), three.files.keys); assertTrue("texto-2" in three.files.getValue("index.html")); assertEquals(1, Regex("href=\"bloques.css\"").findAll(three.files.getValue("index.html")).count())
        // En una subcarpeta, las rutas son las suyas.
        val sub = WebStudio.add("web/a.html", WebBlock.GALERIA, Site("x"), null) { mapOf("web/a.html" to page)[it] }; assertEquals(setOf("web/a.html", "web/bloques.css") + (1..4).map { "web/img/galeria-$it.svg" }, sub.files.keys); assertTrue(CssTheme.read(sub.files.getValue("web/bloques.css")).isNotEmpty())
        assertThrows(CodeException::class.java) { HtmlEdit.insert("<p>suelto</p>", "<section></section>") }
    }

    @Test fun coloresYLetra() {
        val css = "/* :root { --no: 1 } */\n:root {\n  --fondo: #000; /* fondo */\n  --letra: 'A b', serif\n}\np { color: red; }\n"; assertEquals(listOf("fondo", "letra"), CssTheme.read(css).map { it.name }); val n = CssTheme.set(css, mapOf("fondo" to "#ffffff", "acento" to "#d81630")); assertTrue(n, "--fondo: #ffffff; /* fondo */" in n && "--acento: #d81630;" in n && "--letra: 'A b', serif;" in n); assertEquals(listOf("fondo", "letra", "acento"), CssTheme.read(n).map { it.name })
        assertEquals(":root {\n  --a: 1;\n}\n\np{}", CssTheme.set("p{}", mapOf("a" to "1"))); assertThrows(CodeException::class.java) { CssTheme.set(css, mapOf("fondo" to "red; } body { display: none")) }; assertEquals(0xFF0000, CssTheme.color("#f00")); assertNull(CssTheme.color("red"))
        for (p in Palette.entries) { fun c(k: String) = CssTheme.color(p.values.getValue(k))!!
            for ((a, b) in listOf("texto" to "fondo", "texto" to "tarjeta", "suave" to "fondo", "suave" to "tarjeta", "sobre" to "acento")) assertTrue("${p.label}: $a sobre $b ${CssTheme.contrast(c(a), c(b))}", CssTheme.contrast(c(a), c(b)) >= 4.5) }
    }

    @Test fun plantillasWebCompletas() {
        for (k in Templates.pages) { val f = Templates.page(k, Site("Avefénix & \"Co\"", whatsapp = "51999888777")); dump("web/$k", f); val h = f.getValue("index.html"); val d = HtmlDoc(h); assertEquals("$k un solo h1", 1, d.all.count { it.tag == "h1" }); val ids = d.all.mapNotNull { it.attr("id") }; assertEquals(ids.size, ids.toSet().size)
            d.all.filter { it.tag == "a" }.mapNotNull { it.attr("href") }.filter { it.startsWith("#") }.forEach { assertTrue("$k enlace $it", it.drop(1) in ids) }; d.all.filter { it.tag == "img" }.forEach { assertTrue("$k ${it.attr("src")}", it.attr("src") in f.keys); assertTrue(!it.attr("alt").isNullOrBlank()) }
            assertFalse("sin internet", Regex("(?:src|href)=\"https?:").containsMatchIn(h)); assertTrue(d.all.filter { it.tag !in setOf("link", "meta", "img", "input") }.all { it.closed }); assertFalse("€" in h || "Púlsame" in h); f.forEach { (p, t) -> assertNull("$k $p ${Checker.check(p, t)}", Checker.check(p, t).firstOrNull { it.error }) } }
        for (p in Palette.entries) dump("paletas/$p", Templates.page(ProjectKind.CATALOG, Site("Avefénix", p, WebFont.entries[p.ordinal % 4])))
        dump("antigua", WebStudio.add("index.html", WebBlock.CATALOGO, Site("x"), null) { mapOf("index.html" to page, "estilo.css" to "body { font-family: sans-serif; }")[it] }.files + ("estilo.css" to "body { font-family: sans-serif; }"))
    }

    @Test fun avisaSiFaltaInformacion() {
        for (g in listOf("quiero que muestre un catalogo de productos", "crea una página web", "haz una tienda", "Hazme una web para mi negocio")) assertTrue(g, WebBrief.thin(g)); for (g in listOf("cambia el color del botón", "corrige el error de app.js", "haz más grande el menú de la página", "quiero quitar la tienda de la página", "crea una página con 3 productos: café 18, miel 25", "", "Crea una tienda de ropa para niños con fondo claro, botones verdes, tarjetas grandes y un apartado para explicar los envíos a provincia")) assertFalse(g, WebBrief.thin(g))
        assertEquals("crea una web\nDe qué trata: café\nWhatsApp para pedidos: 51", WebBrief.join("crea una web ", "café", "", " ", "51")); assertTrue("S/" in WebBrief.guide("S/"))
    }

    // --- Bots ---

    @Test fun botsCompletosYSinClaves() {
        for (c in BotChannel.entries) for (all in listOf(false, true)) { val s = BotSpec("Café \"Ñandú\" & Co", c, features = if (all) BotFeature.entries.filter { it.blocked(c) == null }.toSet() else emptySet(), private = all, custom = "Saluda", sample = "¿cuál es \"la\" clave?", expected = "azul", hosts = setOf("api.ejemplo.com"), keys = setOf("MAPA_CLAVE")); val f = Bots.create(s); dump("bots/${c.id}-${if (all) "todo" else "nada"}", f)
            f.forEach { (p, t) -> assertTrue(p, Paths.ok(p)); assertNull("$c $p ${Checker.check(p, t)}", Checker.check(p, t).firstOrNull { it.error }); assertFalse(p, Exclusions.secret(p)); assertEquals(p, t, CodeRedactor.redact(t)) }
            assertEquals(all, "src/ia.js" in f); assertEquals("solo su canal", 1, f.keys.count { it.startsWith("src/canales/") && "enviar" !in it }); assertEquals(c == BotChannel.WHATSAPP_BAILEYS, "baileys" in f.getValue("package.json")); assertTrue(f.getValue(".env.example").lines().filter { "=" in it && !it.startsWith("#") }.all { it.endsWith("=") || it.startsWith("PUERTO") || it.startsWith("WHATSAPP_VERSION") }); assertEquals(s, Bots.read(f.getValue(Bots.MANIFEST))); assertEquals(s, Bots.draft(Bots.draft(s))); assertTrue(Bots.simulable(f.keys)); assertEquals("npm test", CodeCommands.tests(f.keys.toList(), f["package.json"])) }
        assertTrue(Bots.problems(BotSpec("x", BotChannel.WHATSAPP_CLOUD, features = setOf(BotFeature.MODERATION))).any { "no atiende grupos" in it }); assertTrue(Bots.problems(BotSpec("", prefix = "a")).size >= 2); assertTrue(Bots.problems(BotSpec("x", features = setOf(BotFeature.HOURS), from = "18:00", to = "9")).isNotEmpty())
        assertTrue("una clave en un texto se rechaza", Bots.problems(BotSpec("x", welcome = "token ghp_" + "a1B2c3D4e5F6g7H8i9J0")).any { ".env" in it }); assertThrows(CodeException::class.java) { Bots.files(BotSpec("")) }
        for (x in listOf("auth_info_baileys/creds.json", "sesion/creds.json", "sesion/pre-key-12.json", "sesion/app-state-sync-key-AAA.json", "sessions/session-519@s.json")) assertTrue(x, Exclusions.secret(x)); for (x in listOf("src/session.json", "src/sesion.js", "datos/catalogo.json", "session-utils.js")) assertFalse(x, Exclusions.secret(x))
    }

    @Test fun reconfigurarRespetaLoTuyo() {
        val a = BotSpec("Tienda", features = setOf(BotFeature.ANSWERS, BotFeature.NOTES)); val disk = Bots.create(a).toMutableMap(); fun put(u: Bots.Update) = u.changes.forEach { c -> assertEquals(c.path, disk[c.path], c.before); if (c.after == null) disk.remove(c.path) else disk[c.path] = c.after!! }
        assertTrue("sin cambios no hay nada que hacer", Bots.update(a, disk::get).changes.isEmpty())
        disk["src/nucleo.js"] += "// mío\n"; disk["src/comandos/propios.js"] = "module.exports = [require('./saludo.js')];\n"; disk["src/comandos/saludo.js"] = "// mío\n"
        val b = a.copy(features = setOf(BotFeature.CATALOG), welcome = "Buenas"); val u = Bots.update(b, disk::get); assertEquals(setOf("src/nucleo.js", "src/comandos/propios.js"), u.kept.toSet()); put(u)
        assertTrue("// mío" in disk.getValue("src/nucleo.js") && "src/comandos/saludo.js" in disk); assertFalse("lo que ya no hace falta se quita", "src/comandos/nota.js" in disk); assertTrue("src/comandos/catalogo.js" in disk && "Buenas" in disk.getValue("configuracion.json")); assertEquals(b, Bots.read(disk.getValue(Bots.MANIFEST))); assertTrue(Bots.update(b, disk::get).let { it.changes.isEmpty() && it.kept.size == 2 })
        // Lo que borraste no vuelve solo, y lo editado que sobra tampoco se borra.
        disk.remove("README.md"); disk["src/comandos/catalogo.js"] += "// mío\n"; val v = Bots.update(a, disk::get); assertTrue("README.md" in v.kept && "src/comandos/catalogo.js" in v.kept); assertTrue(v.changes.none { it.path in v.kept })
        // Sin ficha, todo lo que ya existe cuenta como tuyo.
        val u2 = Bots.update(a) { if (it == "index.js") "mío" else null }; assertEquals(listOf("index.js"), u2.kept)
    }

    @Test fun entiendeLaIdea() { assertEquals(setOf(BotFeature.ANSWERS, BotFeature.CATALOG), Bots.named("un bot de Telegram para vender en mi tienda").features); assertEquals(BotChannel.WHATSAPP_BAILEYS, Bots.named("bot de WhatsApp que modere mi grupo").channel); assertTrue(BotFeature.MODERATION in Bots.named("bot de WhatsApp que modere mi grupo").features); assertFalse(BotFeature.AI in Bots.named("bot para mi familia").features)
        assertEquals("sin forzar ventas", emptySet<BotFeature>(), Bots.named("un bot que cuente chistes").features); assertEquals(setOf(BotFeature.TRIVIA, BotFeature.WEATHER), Bots.named("trivia y el clima de Moquegua").features) }

    // --- IA sobre un trozo, protección y voz ---

    @Test fun pideSoloElTrozo() {
        val code = "const a = 1;\n\nfunction suma(x, y) {\n  return x - y;\n}\n\nconst b = 2;\n"; val at = code.indexOf("x - y"); val r = Assist.range("a.js", code, at, at); val part = code.substring(r.first, r.last + 1); assertEquals("sin elegir nada, la función entera", "function suma(x, y) {\n  return x - y;\n}\n", part); assertEquals("const a = 1;\n", Assist.range("a.js", code, 2, 5).let { code.substring(it.first, it.last + 1) })
        val m = Assist.messages(AssistKind.FIX, "suma bien", "a.js", code, r.first, r.last + 1, "GUÍA"); assertTrue("TROZO:\nfunction suma" in m[1].text && "GUÍA" in m[0].text); assertFalse("GUÍA" in Assist.messages(AssistKind.EXPLAIN, "", "a.js", code, r.first, r.last + 1, "GUÍA")[0].text)
        val p = Assist.read(AssistKind.FIX, "Aquí va:\n```json\n{\"code\":\"function suma(x, y) {\\n  return x + y;\\n}\",\"note\":\"Signo\"}\n```", part); assertEquals("Signo", p.note); assertEquals(code.replace("x - y", "x + y"), Assist.place(code, part, r.first, p.code))
        // Si cambiaste otra parte, se aplica en su sitio. Si cambiaste esa, no.
        val moved = "// nuevo\n$code"; assertEquals(moved.replace("x - y", "x + y"), Assist.place(moved, part, r.first, p.code)); assertNull(Assist.place(code.replace("x - y", "x * y"), part, r.first, p.code))
        for (bad in listOf("no sé", "{\"note\":\"x\"}", "{\"code\":\"  \"}", "{\"code\":\"function suma() {\\n  // resto igual\\n}\"}", "{\"code\":\"${CodeRedactor.MARK}\"}", "{\"code\":\"cortad")) assertThrows(bad, CodeException::class.java) { Assist.read(AssistKind.FIX, bad, part) }
        assertEquals("hola", Assist.read(AssistKind.EXPLAIN, " hola ", part).note); assertThrows(CodeException::class.java) { Assist.check(".env", "A=1", 0, 3) }; assertThrows(CodeException::class.java) { Assist.check("a.js", "x = 'ghp_${"a1B2c3D4e5F6g7H8i9J0"}'", 0, 30) }; assertThrows(CodeException::class.java) { Assist.check("a.js", "   ", 0, 3) }
    }

    @Test fun loProtegidoNoSeToca() {
        val pol = ToolPolicy(CodeMode.AGENT, ToolPolicy.DEFAULT + (ToolKind.WRITE to Permission.AUTO), locked = setOf("src/mio.js", "textos")); fun v(t: Tool, p: String, to: String? = null) = pol.decide(Call(t, listOfNotNull("path" to p, to?.let { "to" to it }).toMap(), emptyMap(), emptyList()), false)
        assertTrue(v(Tool.propose_patch, "src/mio.js") is Verdict.Deny); assertTrue(v(Tool.create_file, "textos/a.txt") is Verdict.Deny); assertTrue("tampoco borrando la carpeta que lo contiene", v(Tool.delete_file, "src") is Verdict.Deny); assertTrue(v(Tool.rename_file, "a.js", "src/mio.js") is Verdict.Deny); assertTrue(v(Tool.propose_patch, "src/otro.js") is Verdict.Allow); assertTrue("leer sí", v(Tool.read_file, "src/mio.js") is Verdict.Allow)
    }

    @Test fun ordenesDelEstudio() {
        for (o in listOf("diseña mi página", "abre el editor visual", "cambia los colores de mi página web")) assertEquals(o, CodeOrder.Design, CodeOrders.parse(o)); for (o in listOf("simula mi bot", "prueba el bot")) assertEquals(o, CodeOrder.Simulate, CodeOrders.parse(o))
        for ((o, k) in listOf("crea una tienda para vender ropa" to ProjectKind.CATALOG, "hazme una página web con mis productos" to ProjectKind.CATALOG, "crea una página web" to ProjectKind.WEB, "crea una página web que dibuje fractales y los anime" to ProjectKind.IDEA, "crea un portafolio web" to ProjectKind.PORTFOLIO, "crea un bot de Telegram para mi negocio" to ProjectKind.BOT, "crea una aplicación de inventario" to ProjectKind.ANDROID, "crea una aplicación web de gastos" to ProjectKind.WEBAPP)) assertEquals(o, k, (CodeOrders.parse(o) as? CodeOrder.Create)?.kind)
        for (o in listOf("haz un catálogo de mis libros leídos", "prueba", "busca una tienda cerca")) assertFalse(o, CodeOrders.parse(o) is CodeOrder.Create)
    }
}
