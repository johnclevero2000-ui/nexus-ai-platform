package com.nexus.os.core.code

/** Operaciones del editor visual que tocan varios archivos. Leen con [read] y devuelven lo que habría que escribir; no escriben nada. */
object WebStudio {
    class Result(val files: Map<String, String>, /** El elemento nuevo o cambiado, para dejarlo elegido. */ val index: Int)

    /** Una ruta escrita en la página, vista desde la raíz del proyecto. Null si es de internet o sale de él. */
    fun resolve(page: String, href: String?): String? {
        val u = href?.substringBefore('#')?.substringBefore('?')?.trim().orEmpty(); if (u.isEmpty() || Regex("^(?:[a-zA-Z][\\w+.-]*:|//)").containsMatchIn(u)) return null
        val parts = ArrayList<String>(if (u.startsWith("/")) emptyList() else Paths.folder(page).split('/').filter { it.isNotEmpty() }); for (x in u.split('/')) when (x) { "", "." -> Unit; ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.size - 1); else -> parts += x }
        return parts.joinToString("/").takeIf(Paths::ok)
    }
    fun styles(page: String, html: String): List<String> = HtmlDoc(html).all.filter { it.tag == "link" && it.attr("rel").orEmpty().contains("stylesheet", true) }.mapNotNull { resolve(page, it.attr("href")) }.distinct()
    /** La hoja de estilos donde están los colores compartidos. */
    fun theme(page: String, html: String, read: (String) -> String?): String? = styles(page, html).firstOrNull { p -> read(p)?.let { CssTheme.read(it).isNotEmpty() } == true }

    private fun here(page: String, file: String) = Paths.folder(page).let { if (it.isEmpty()) file else "$it/$file" }

    fun add(page: String, block: WebBlock, site: Site, after: Int?, read: (String) -> String?): Result {
        var html = read(page) ?: fail("No existe «$page»"); val d = HtmlDoc(html); if (block == WebBlock.CATALOGO && d.all.any { it.attr("data-bloque") == block.id }) fail("Esta página ya tiene un catálogo. Para añadir un producto, toca uno y duplícalo")
        var (text, images) = block.build(site); val ids = d.all.mapNotNull { it.attr("id") }.toSet(); if (block.id in ids) { var n = 2; while ("${block.id}-$n" in ids) n++; text = text.replaceFirst("id=\"${block.id}\"", "id=\"${block.id}-$n\"") }
        if (block == WebBlock.PORTADA && d.all.any { it.tag == "h1" }) text = text.replace("<h1>", "<h2>").replace("</h1>", "</h2>").replace("#contenido", "#"); else if (block == WebBlock.PORTADA) text = text.replace("#contenido", "#")
        val out = LinkedHashMap<String, String>(); val (new, at) = HtmlEdit.insert(html, text, after); val start = HtmlDoc(new).all[at].start; html = HtmlEdit.link(new, WebBlocks.CSS_FILE); val shift = html.length - new.length; if (block.script) html = HtmlEdit.link(html, WebBlocks.JS_FILE)
        for ((p, t) in images) here(page, p).let { if (read(it) == null) out[it] = t }; val css = here(page, WebBlocks.CSS_FILE); val script = here(page, WebBlocks.JS_FILE)
        if (read(css) == null) out[css] = WebBlocks.CSS; if (block.script && read(script) == null) out[script] = WebBlocks.JS
        // Los colores: los suyos si los tiene, completando lo que falte; si no, unos claros que no cambian el resto de su página.
        val theme = theme(page, html) { out[it] ?: read(it) }
        if (theme == null) out[css] = CssTheme.set(out[css] ?: read(css)!!, Palette.LIGHT.values) else { val now = out[theme] ?: read(theme)!!; complete(now).let { if (it != now) out[theme] = it } }
        out[page] = html; return Result(out, HtmlDoc(html).all.first { it.start == start + shift }.index)
    }
    /** Añade los colores que usan las secciones y la página todavía no define. */
    private fun complete(css: String): String { val v = CssTheme.read(css).associate { it.name to it.value }; val dark = v["texto"]?.let(CssTheme::color)?.let { CssTheme.contrast(it, 0) > CssTheme.contrast(it, 0xFFFFFF) } ?: false; val base = if (dark) Palette.NIGHT.values else Palette.LIGHT.values
        val accent = v["acento"] ?: base.getValue("acento"); return CssTheme.set(css, base.filterKeys { it !in v } + (if ("sobre" in v) emptyMap() else mapOf("sobre" to CssTheme.over(accent)))) }

    /** Cambia colores o letra. Si la página no tiene colores compartidos, lo dice en vez de inventarlos. */
    fun paint(page: String, values: Map<String, String>, read: (String) -> String?): Map<String, String> { val html = read(page) ?: fail("No existe «$page»"); val f = theme(page, html, read) ?: fail("Esta página no usa colores compartidos. Añade una sección de NEXUS o pide al agente que los prepare"); return mapOf(f to CssTheme.set(read(f)!!, values)) }

    /** Número de WhatsApp y moneda, en la etiqueta «body». */
    fun business(html: String, whatsapp: String, money: String): String { val n = whatsapp.filter(Char::isDigit); if (n.isNotEmpty() && n.length !in 8..15) fail("Escribe el número con el código de país y solo cifras. Por ejemplo, 51 y los nueve dígitos"); if (money.length > 5) fail("La moneda es un símbolo corto, como S/")
        val b = HtmlDoc(html).body ?: fail("Esta página no tiene «body»"); val one = HtmlEdit.attribute(html, b.index, "data-whatsapp", n); return HtmlEdit.attribute(one, b.index, "data-moneda", money.trim().ifEmpty { "S/" }) }

    /** Un servidor propio en Node.js, sin dependencias: para claves que no pueden verse y datos de varias personas. Solo lo que falte. */
    fun server(name: String, hosts: Collection<String>, keys: Collection<String>, read: (String) -> String?): Map<String, String> {
        fun res(p: String) = (WebStudio::class.java.getResourceAsStream(p) ?: fail("Falta la plantilla $p")).use { it.readBytes().decodeToString() }
        val all = linkedMapOf("servidor/index.js" to res("/nexus-web/servidor/index.js"), "servidor/rutas.js" to res("/nexus-web/servidor/rutas.js"), "servidor/web.js" to res("/nexus-bot/src/web.js"), "servidor/memoria.js" to res("/nexus-bot/src/memoria.js"), "servidor/almacen.js" to res("/nexus-bot/src/almacen.js"),
            "pruebas/ayuda.js" to res("/nexus-web/pruebas/ayuda.js"), "pruebas/servidor.test.js" to res("/nexus-web/pruebas/servidor.test.js"), "ejemplos/internet.json" to "{}\n", "ejemplos/api/estado.json" to "{ \"bien\": true }\n", Permits.FILE to Permits.text(hosts, keys), ".env.example" to env(keys),
            "package.json" to "{\n  \"name\": \"${Templates.slug(name)}\",\n  \"version\": \"1.0.0\",\n  \"private\": true,\n  \"engines\": { \"node\": \">=20.3\" },\n  \"scripts\": { \"start\": \"node servidor/index.js\", \"test\": \"node --test\" }\n}\n")
        val out = all.filterKeys { read(it) == null }.toMutableMap(); val ignore = read(".gitignore").orEmpty(); val need = listOf(".env", "memoria/", "node_modules/").filter { it !in ignore.lines() }; if (need.isNotEmpty()) out[".gitignore"] = ignore.trimEnd().let { if (it.isEmpty()) "" else "$it\n" } + need.joinToString("\n") + "\n"
        return out }
    fun env(keys: Collection<String>) = "# Copia este archivo como .env y complétalo ahí. El archivo .env no se sube ni se comparte.\nPUERTO=3000\n" + (if (keys.isEmpty()) "" else "# Te las da cada servicio\n" + keys.sorted().joinToString("") { "$it=\n" })
    fun hasServer(files: Collection<String>) = "servidor/rutas.js" in files

    /** Ruta libre para una imagen nueva. */
    fun imagePath(page: String, name: String, ext: String, exists: (String) -> Boolean): Pair<String, String> { val base = Templates.slug(name).take(24).ifEmpty { "foto" }; var n = 1; while (true) { val f = "img/$base${if (n == 1) "" else "-$n"}.$ext"; val full = here(page, f); if (!exists(full)) return full to f; n++ } }
}
