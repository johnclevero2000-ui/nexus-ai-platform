package com.nexus.os.core.code

class HtmlAttr(val name: String, val value: String?, val start: Int, val end: Int)
class HtmlText(val start: Int, val end: Int, /** Tal como se lee, sin entidades. */ val text: String, val parent: HtmlNode)

/** Un elemento y dónde está exactamente en el archivo: así se cambia un trozo sin tocar el resto. */
class HtmlNode(val index: Int, val tag: String, val start: Int, val openEnd: Int, val attrs: List<HtmlAttr>, val parent: HtmlNode?) {
    val children = ArrayList<HtmlNode>(); val texts = ArrayList<HtmlText>()
    /** Dónde empieza el cierre y dónde termina el elemento entero. */
    var closeStart = openEnd; internal set
    var end = openEnd; internal set
    /** Falso si el archivo no lo cierra: se puede leer, pero no mover ni copiar. */
    var closed = false; internal set
    fun attr(name: String) = attrs.firstOrNull { it.name == name }?.let { Html.decode(it.value.orEmpty()) }
    val classes get() = attr("class").orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }
    fun inside(other: HtmlNode): Boolean { var p: HtmlNode? = this; while (p != null) { if (p === other) return true; p = p.parent }; return false }
    fun walk(f: (HtmlNode) -> Unit) { f(this); children.forEach { it.walk(f) } }
}

/** Lee HTML como lo haría un navegador en lo esencial, recordando posiciones. No lo reescribe: lo que no se toca queda igual, byte a byte. */
class HtmlDoc(val source: String) {
    val all = ArrayList<HtmlNode>(); val roots = ArrayList<HtmlNode>()

    init {
        val open = ArrayList<HtmlNode>(); var i = 0; val s = source
        fun close(n: HtmlNode, at: Int, end: Int, real: Boolean) { n.closeStart = at; n.end = end; n.closed = real }
        fun text(from: Int, to: Int) { if (from < to) open.lastOrNull()?.let { p -> val t = s.substring(from, to); if (t.isNotBlank()) { val a = from + t.length - t.trimStart().length; val b = to - (t.length - t.trimEnd().length); p.texts += HtmlText(a, b, Html.decode(s.substring(a, b)).replace(Regex("\\s+"), " "), p) } } }
        while (i < s.length) {
            val lt = s.indexOf('<', i); if (lt < 0) { text(i, s.length); break }
            if (lt > i) text(i, lt)
            if (s.startsWith("<!--", lt)) { val e = s.indexOf("-->", lt + 4); i = if (e < 0) s.length else e + 3; continue }
            val c = s.getOrNull(lt + 1)
            if (c == '!' || c == '?') { val e = s.indexOf('>', lt); i = if (e < 0) s.length else e + 1; continue }
            if (c == '/') {
                val e = s.indexOf('>', lt).let { if (it < 0) s.length else it + 1 }; val tag = s.substring(lt + 2, e).takeWhile { it.isLetterOrDigit() || it == '-' || it == ':' }.lowercase()
                val k = open.indexOfLast { it.tag == tag }
                // Un cierre sin apertura no cierra nada. Lo que quedó abierto dentro termina aquí.
                if (k >= 0) { while (open.size > k + 1) close(open.removeAt(open.size - 1), lt, lt, false); close(open.removeAt(k), lt, e, true) }
                i = e; continue
            }
            if (c == null || !c.isLetter()) { text(lt, lt + 1); i = lt + 1; continue }
            // Etiqueta de apertura: las comillas pueden llevar «>».
            var j = lt + 1; while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '-' || s[j] == ':')) j++
            val tag = s.substring(lt + 1, j).lowercase(); val attrs = ArrayList<HtmlAttr>(); var self = false
            while (j < s.length && s[j] != '>') {
                if (s[j].isWhitespace()) { j++; continue }; if (s[j] == '/') { self = s.getOrNull(j + 1) == '>'; j++; continue }
                val a = j; while (j < s.length && !s[j].isWhitespace() && s[j] !in "=>" && !(s[j] == '/' && s.getOrNull(j + 1) == '>')) j++; if (j == a) { j++; continue }
                val name = s.substring(a, j).lowercase(); var k = j; while (k < s.length && s[k].isWhitespace()) k++; var value: String? = null
                if (s.getOrNull(k) == '=') { k++; while (k < s.length && s[k].isWhitespace()) k++; val q = s.getOrNull(k)
                    if (q == '"' || q == '\'') { val e = s.indexOf(q, k + 1).let { if (it < 0) s.length else it }; value = s.substring(k + 1, e); j = minOf(e + 1, s.length) } else { val b = k; while (k < s.length && !s[k].isWhitespace() && s[k] != '>') k++; value = s.substring(b, k); j = k } }
                attrs += HtmlAttr(name, value, a, j)
            }
            val openEnd = minOf(j + 1, s.length)
            // «li», «p» o «td» se pueden escribir sin cerrar: el siguiente los cierra.
            CLOSES[tag]?.let { (ends, stop) -> while (true) { val k = open.indexOfLast { it.tag in ends }; if (k < 0 || open.drop(k + 1).any { it.tag in stop }) break; while (open.size > k) close(open.removeAt(open.size - 1), lt, lt, open.size == k) } }
            val n = HtmlNode(all.size, tag, lt, openEnd, attrs, open.lastOrNull()); all += n; n.parent?.children?.add(n) ?: roots.add(n)
            if (tag in VOID || self) { close(n, openEnd, openEnd, true); i = openEnd; continue }
            if (tag in RAW) { val e = s.indexOf("</$tag", openEnd, ignoreCase = true); if (e < 0) { close(n, s.length, s.length, false); i = s.length } else { if (tag == "title" || tag == "textarea") { open += n; text(openEnd, e); open.removeAt(open.size - 1) }; val g = s.indexOf('>', e).let { if (it < 0) s.length else it + 1 }; close(n, e, g, true); i = g }; continue }
            open += n; i = openEnd
        }
        while (open.isNotEmpty()) close(open.removeAt(open.size - 1), s.length, s.length, false)
    }

    val body get() = all.firstOrNull { it.tag == "body" }
    val head get() = all.firstOrNull { it.tag == "head" }

    private companion object {
        val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")
        val RAW = setOf("script", "style", "title", "textarea", "noscript", "template", "iframe")
        private val BLOCKS = "address article aside blockquote details div dl fieldset figure footer form h1 h2 h3 h4 h5 h6 header hr main menu nav ol p pre section table ul".split(' ')
        val CLOSES: Map<String, Pair<Set<String>, Set<String>>> = BLOCKS.associateWith { setOf("p") to setOf("button", "td", "th", "object") } +
            mapOf("li" to (setOf("li") to setOf("ul", "ol", "menu")), "dt" to (setOf("dt", "dd") to setOf("dl")), "dd" to (setOf("dt", "dd") to setOf("dl")), "option" to (setOf("option") to setOf("select", "datalist")), "tr" to (setOf("tr") to setOf("table")), "td" to (setOf("td", "th") to setOf("table", "tr")), "th" to (setOf("td", "th") to setOf("table", "tr")))
    }
}

object Html {
    fun escape(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    fun quote(t: String) = escape(t).replace("\"", "&quot;")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00a0", "copy" to "©", "aacute" to "á", "eacute" to "é", "iacute" to "í", "oacute" to "ó", "uacute" to "ú", "ntilde" to "ñ", "iquest" to "¿", "iexcl" to "¡", "middot" to "·", "mdash" to "—", "ndash" to "–", "hellip" to "…", "euro" to "€")
    fun decode(t: String): String = if ('&' !in t) t else Regex("&(#x[0-9a-fA-F]{1,6}|#\\d{1,7}|\\w{2,8});").replace(t) { m -> val k = m.groupValues[1]; (if (k[0] == '#') runCatching { String(Character.toChars(if (k[1] == 'x') k.drop(2).toInt(16) else k.drop(1).toInt())) }.getOrNull() else NAMED[k]) ?: m.value }
}

/** Un campo que se puede escribir en el editor visual. */
data class Field(val key: String, val label: String, val value: String, val long: Boolean = false)

/**
 * Los cambios del editor visual. Todos reciben el archivo y devuelven el archivo con un trozo distinto; nunca lo vuelven a generar.
 * [index] es la posición del elemento en [HtmlDoc.all] para ese mismo texto.
 */
object HtmlEdit {
    /** Lo que no se ve o no se debe tocar con el dedo. */
    private val HIDDEN = setOf("html", "head", "script", "style", "link", "meta", "title", "base", "noscript", "template", "br", "wbr", "source", "track", "param", "path", "circle", "rect", "g", "defs", "stop", "lineargradient", "line", "polyline", "polygon", "ellipse", "use", "iframe")
    private val INLINE = setOf("a", "b", "strong", "em", "i", "small", "span", "u", "mark", "code", "sup", "sub", "time", "abbr", "label", "br", "img", "svg")
    fun editable(n: HtmlNode) = n.tag !in HIDDEN && n.tag != "body" && generateSequence(n.parent) { it.parent }.any { it.tag == "body" } && generateSequence(n.parent) { it.parent }.none { it.tag == "svg" }

    /** Cómo se llama un elemento para quien no programa. */
    fun label(n: HtmlNode): String { val c = n.classes
        n.attr("data-bloque")?.let { b -> return WebBlock.entries.firstOrNull { it.name.equals(b, true) }?.label ?: "Sección" }
        return when {
            n.tag == "img" || n.tag == "picture" || n.tag == "svg" -> "Imagen"; n.tag == "button" || n.tag == "a" && c.any { "boton" in it || "btn" in it || "button" in it } || n.tag == "input" && n.attr("type") in setOf("submit", "button") -> "Botón"; n.tag == "a" -> "Enlace"
            n.tag.length == 2 && n.tag[0] == 'h' && n.tag[1].isDigit() -> "Título"; "producto" in c -> "Producto"; n.tag == "article" || c.any { it in setOf("tarjeta", "card") } -> "Tarjeta"
            n.tag == "header" -> "Encabezado"; n.tag == "footer" -> "Pie"; n.tag == "nav" -> "Menú"; n.tag == "main" -> "Contenido"; n.tag in setOf("section", "aside") -> "Sección"; n.tag in setOf("ul", "ol", "dl") -> "Lista"; n.tag == "li" -> "Elemento de lista"
            n.tag == "form" -> "Formulario"; n.tag in setOf("input", "textarea", "select") -> "Campo"; n.tag == "details" -> "Pregunta"; n.tag == "summary" -> "Pregunta"; n.tag == "table" -> "Tabla"; n.tag == "video" -> "Vídeo"
            n.tag in setOf("p", "span", "small", "strong", "b", "em", "i", "label", "td", "th", "figcaption", "blockquote", "time") || n.children.isEmpty() && n.texts.isNotEmpty() -> "Texto"; else -> "Grupo" } }

    fun fields(n: HtmlNode, max: Int = 14): List<Field> {
        val out = ArrayList<Field>(); val big = n.tag in setOf("section", "main", "header", "footer", "div", "ul", "ol")
        // De una sección, solo lo suyo: cada tarjeta o producto se cambia tocándolo.
        fun visit(x: HtmlNode, f: (HtmlNode) -> Unit) { f(x); x.children.forEach { c -> if (!(big && (c.tag in setOf("article", "li", "details", "figure", "aside", "form") || "producto" in c.classes))) visit(c, f) } }
        visit(n) { x -> if (out.size >= max) return@visit
            if (x.tag in setOf("script", "style")) return@visit
            x.texts.forEachIndexed { i, t -> if (out.size < max) out += Field("t:${x.index}:$i", name(x), t.text, t.text.length > 40) }
            fun put(a: String, label: String) { out += Field("a:${x.index}:$a", label, x.attr(a).orEmpty()) }
            if (x.tag == "img") put("alt", "Descripción de la imagen"); if (x.tag == "a" && x.attr("href")?.startsWith("#") != true) put("href", "Dirección del enlace"); if (x.tag in setOf("input", "textarea") && x.attrs.any { it.name == "placeholder" }) put("placeholder", "Texto de ayuda del campo") }
        return out
    }
    private fun name(x: HtmlNode) = when { "precio" in x.classes -> "Precio"; "nombre" in x.classes -> "Nombre"; "descripcion" in x.classes -> "Descripción"; "etiqueta" in x.classes -> "Etiqueta"; else -> label(x) }

    private class Cut(val start: Int, val end: Int, val text: String)
    private fun splice(s: String, cuts: List<Cut>): String { val b = StringBuilder(s); var last = s.length + 1; for (c in cuts.sortedByDescending { it.start }) { if (c.end > last) fail("Dos cambios tocan el mismo sitio"); b.replace(c.start, c.end, c.text); last = c.start }; return b.toString() }
    private fun node(d: HtmlDoc, index: Int) = d.all.getOrNull(index) ?: fail("Ese elemento ya no está en la página")

    /** Aplica de una vez lo escrito en los campos. Las claves son las de [fields]. */
    fun set(s: String, values: Map<String, String>): String {
        val d = HtmlDoc(s); val cuts = ArrayList<Cut>()
        for ((k, v) in values) { val (kind, i, what) = k.split(':', limit = 3).takeIf { it.size == 3 } ?: fail("Campo desconocido"); val n = node(d, i.toInt())
            if (kind == "t") { val t = n.texts.getOrNull(what.toInt()) ?: fail("Ese texto ya no está en la página"); if (t.text != v) cuts += Cut(t.start, t.end, Html.escape(v.trim()).replace("\n", if (n.tag == "textarea" || n.tag == "title") "\n" else "<br>")) }
            else if (n.attr(what).orEmpty() != v) { if (what == "href") safe(v); cuts += attr(n, what, v) } }
        return splice(s, cuts)
    }
    private fun safe(u: String) { if (Regex("^\\s*(?:javascript|data|vbscript|file)\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(u)) fail("Esa dirección no sirve para un enlace") }
    private fun attr(n: HtmlNode, name: String, value: String?): Cut { val a = n.attrs.firstOrNull { it.name == name }
        if (value == null) return if (a == null) Cut(n.openEnd, n.openEnd, "") else Cut(a.start - 1, a.end, "")
        val t = "$name=\"${Html.quote(value)}\""; if (a != null) return Cut(a.start, a.end, t); val at = n.start + 1 + n.tag.length; return Cut(at, at, " $t") }
    fun attribute(s: String, index: Int, name: String, value: String?): String = splice(s, listOf(attr(node(HtmlDoc(s), index), name, value)))

    /** Una propiedad de estilo en el propio elemento. Null la quita. */
    fun style(s: String, index: Int, property: String, value: String?): String { val n = node(HtmlDoc(s), index); if (value != null && value.any { it in ";{}<>\"" }) fail("Ese valor no es válido")
        val rest = n.attr("style").orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() && it.substringBefore(':').trim().lowercase() != property }; val all = rest + listOfNotNull(value?.let { "$property: $it" })
        return splice(s, listOf(attr(n, "style", all.joinToString("; ").ifEmpty { null }))) }
    fun styleOf(n: HtmlNode, property: String): String? = n.attr("style")?.split(';')?.firstOrNull { it.substringBefore(':').trim().lowercase() == property }?.substringAfter(':')?.trim()

    private fun whole(n: HtmlNode): HtmlNode { if (!n.closed) fail("El código de este elemento está sin cerrar: corrígelo en el editor antes de moverlo"); return n }
    /** El trozo con su sangría y su salto de línea, para que al quitarlo no quede una línea vacía. */
    private fun range(s: String, n: HtmlNode): IntRange { var a = n.start; while (a > 0 && s[a - 1] in " \t") a--; val alone = a == 0 || s[a - 1] == '\n'; var b = n.end; while (b < s.length && s[b] in " \t") b++; return if (alone && (b == s.length || s[b] == '\n')) a until minOf(b + 1, s.length) else n.start until n.end }

    fun delete(s: String, index: Int): String { val n = whole(node(HtmlDoc(s), index)); val r = range(s, n); return s.removeRange(r.first, r.last + 1) }

    /** Devuelve el archivo y el índice de la copia. Los «id» repetidos confundirían a la página: la copia lleva otros. */
    fun duplicate(s: String, index: Int): Pair<String, Int> {
        val d = HtmlDoc(s); val n = whole(node(d, index)); val used = d.all.mapNotNull { it.attr("id") }.toMutableSet(); val renamed = HashMap<String, String>(); val cuts = ArrayList<Cut>()
        n.walk { x -> x.attr("id")?.let { id -> var k = 2; val base = id.replace(Regex("-\\d+$"), ""); while ("$base-$k" in used) k++; used += "$base-$k"; renamed[id] = "$base-$k"; cuts += attr(x, "id", "$base-$k") } }
        n.walk { x -> for (a in listOf("for", "aria-labelledby", "aria-describedby", "list")) x.attr(a)?.let { renamed[it] }?.let { cuts += attr(x, a, it) }; x.attr("href")?.takeIf { it.startsWith("#") }?.let { renamed[it.drop(1)] }?.let { cuts += attr(x, "href", "#$it") } }
        val copy = splice(s.substring(0, n.end), cuts.filter { it.start >= n.start }).substring(n.start); val out = s.substring(0, n.end) + gap(s, n) + copy + s.substring(n.end)
        return out to HtmlDoc(out).all.first { it.start == n.end + gap(s, n).length }.index
    }
    private fun gap(s: String, n: HtmlNode): String { val r = range(s, n); return if (r.first == n.start && r.last + 1 == n.end) "" else "\n" + s.substring(r.first, n.start) }

    fun canMove(n: HtmlNode, by: Int): Boolean { val l = n.parent?.children?.filter(::editable) ?: return false; val i = l.indexOf(n); return n.closed && i >= 0 && l.getOrNull(i + by)?.closed == true }
    /** Cambia el sitio con el hermano de al lado; lo que haya en medio se queda donde está. */
    fun move(s: String, index: Int, by: Int): Pair<String, Int> {
        val d = HtmlDoc(s); val n = whole(node(d, index)); val l = n.parent?.children?.filter(::editable).orEmpty(); val o = whole(l.getOrNull(l.indexOf(n) + by) ?: fail("Ya está en el borde")); val (a, b) = if (by < 0) o to n else n to o
        val out = s.substring(0, a.start) + s.substring(b.start, b.end) + s.substring(a.end, b.start) + s.substring(a.start, a.end) + s.substring(b.end)
        val at = if (by < 0) a.start else b.end - (n.end - n.start); return out to HtmlDoc(out).all.first { it.start == at }.index
    }

    /** Añade [html] después de la sección que contiene a [after], o al final del contenido. Devuelve también el índice de lo nuevo. */
    fun insert(s: String, html: String, after: Int? = null): Pair<String, Int> {
        val d = HtmlDoc(s); val body = d.body ?: fail("Esta página no tiene «body»: no sé dónde poner la sección"); val main = d.all.firstOrNull { it.tag == "main" && it.closed }; val home = main ?: body
        var n = after?.let { d.all.getOrNull(it) }; while (n != null && n.parent !== home) n = n.parent
        val (at, pad) = if (n != null && n.closed) n.end to indent(s, n.start) else { val last = home.children.lastOrNull { it.tag != "script" && it.closed && (main != null || it.tag != "footer") }; if (last != null) last.end to indent(s, last.start) else home.openEnd to indent(s, home.start) + "  " }
        val lines = html.trim().lines().joinToString("\n") { if (it.isBlank()) it else pad + it }; val out = s.substring(0, at) + "\n" + lines + s.substring(at); return out to HtmlDoc(out).all.first { it.start >= at + 1 }.index
    }
    private fun indent(s: String, at: Int): String { var a = at; while (a > 0 && s[a - 1] in " \t") a--; return if (a == 0 || s[a - 1] == '\n') s.substring(a, at) else "" }

    /** Enlaza una hoja de estilos o un script si la página todavía no lo hace. */
    fun link(s: String, file: String): String {
        val d = HtmlDoc(s); val css = file.endsWith(".css"); fun same(u: String?) = u != null && u.substringBefore('?').removePrefix("./") == file
        if (d.all.any { if (css) it.tag == "link" && same(it.attr("href")) else it.tag == "script" && same(it.attr("src")) }) return s
        if (css) { val last = d.head?.children?.lastOrNull { it.tag == "link" && it.attr("rel") == "stylesheet" }; val tag = "<link rel=\"stylesheet\" href=\"$file\">"
            if (last != null) return s.substring(0, last.end) + "\n" + indent(s, last.start) + tag + s.substring(last.end); val h = d.head?.takeIf { it.closed } ?: fail("Esta página no tiene «head»: añádelo en el editor"); return s.substring(0, h.closeStart) + "  $tag\n" + s.substring(h.closeStart) }
        val b = d.body?.takeIf { it.closed } ?: fail("Esta página no tiene «body»"); return s.substring(0, b.closeStart) + "  <script src=\"$file\"></script>\n" + s.substring(b.closeStart)
    }

    /** La copia que se enseña al diseñar: cada elemento que se puede tocar lleva su número. El archivo no cambia. */
    fun marked(s: String, token: String): String { val d = HtmlDoc(s); return splice(s, d.all.filter(::editable).map { n -> val at = n.start + 1 + n.tag.length; Cut(at, at, " data-nx-$token=\"${n.index}\"") }) }
}

/** Colores y letra compartidos: las variables de «:root». */
object CssTheme {
    class Var(val name: String, val value: String, val start: Int, val end: Int)
    private fun root(css: String): IntRange? { val clean = Regex("/\\*[\\s\\S]*?\\*/").replace(css) { " ".repeat(it.value.length) }; return Regex("(?:^|[}\\s,]):root\\s*\\{([^}]*)\\}").find(clean)?.groups?.get(1)?.range }
    fun read(css: String): List<Var> { val r = root(css) ?: return emptyList(); val clean = Regex("/\\*[\\s\\S]*?\\*/").replace(css) { " ".repeat(it.value.length) }
        return Regex("--([\\w-]+)\\s*:\\s*([^;}]*?)\\s*(?=[;}]|$)").findAll(clean.substring(r.first, r.last + 1)).map { m -> val g = m.groups[2]!!.range; Var(m.groupValues[1], m.groupValues[2], r.first + g.first, r.first + g.last + 1) }.toList() }
    /** Cambia las que existen y añade las que falten. */
    fun set(css: String, values: Map<String, String>): String {
        values.values.forEach { v -> if (v.isBlank() || v.any { it in ";{}<>" }) fail("«${v.take(30)}» no es un valor válido") }
        val have = read(css); val b = StringBuilder(css); have.filter { it.name in values }.sortedByDescending { it.start }.forEach { b.replace(it.start, it.end, values.getValue(it.name)) }
        val add = values.filterKeys { k -> have.none { it.name == k } }; if (add.isEmpty()) return b.toString(); val text = add.entries.joinToString("") { "  --${it.key}: ${it.value};\n" }
        val r = root(b.toString()) ?: return ":root {\n$text}\n\n$b"; val at = r.last + 1; val old = b.substring(r.first, at).trimEnd(); val sep = if (old.isBlank() || old.endsWith(";") || old.endsWith("*/")) "" else ";"
        return b.substring(0, r.first) + old + sep + "\n" + text + b.substring(at)
    }
    fun color(v: String): Int? { val h = v.trim().removePrefix("#"); if (!v.trim().startsWith("#") || h.any { it.digitToIntOrNull(16) == null }) return null; val x = if (h.length == 3) h.map { "$it$it" }.joinToString("") else h; return if (x.length == 6) x.toInt(16) else null }
    private fun light(c: Int): Double { fun f(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }; return 0.2126 * f(c shr 16 and 255) + 0.7152 * f(c shr 8 and 255) + 0.0722 * f(c and 255) }
    fun contrast(a: Int, b: Int): Double { val x = light(a); val y = light(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
    /** Blanco o casi negro, lo que se lea mejor encima. */
    fun over(color: String): String = color(color)?.let { c -> if (contrast(c, 0xFFFFFF) >= 4.5 || contrast(c, 0xFFFFFF) >= contrast(c, 0x111111)) "#ffffff" else "#111111" } ?: "#ffffff"
}

/** Un juego de colores legible. */
enum class Palette(val label: String, val values: Map<String, String>) {
    NIGHT("Rojo y negro", colors("#0c0c0e", "#19191d", "#f7f7f9", "#b5b5bc", "#d81630", "#2c2c33")),
    LIGHT("Claro", colors("#f6f7f9", "#ffffff", "#1a1d23", "#5b6270", "#c8102e", "#e1e4ea")),
    CREAM("Crema y vino", colors("#faf5ec", "#ffffff", "#2b2118", "#6d5d4d", "#8a1c2b", "#eadfce")),
    FOREST("Verde", colors("#f3f8f3", "#ffffff", "#16241b", "#52655a", "#1f7a45", "#d9e6dc")),
    OCEAN("Azul", colors("#0b1524", "#142236", "#eef4fc", "#a9b8cc", "#2f7de1", "#24364f")),
    GOLD("Negro y dorado", colors("#0f0e0b", "#1b1914", "#f8f3e6", "#bdb39c", "#d9a93b", "#322d21"));
}
private fun colors(back: String, card: String, text: String, soft: String, accent: String, line: String) = linkedMapOf("fondo" to back, "tarjeta" to card, "texto" to text, "suave" to soft, "acento" to accent, "sobre" to CssTheme.over(accent), "borde" to line)

enum class WebFont(val label: String, val css: String) { MODERN("Moderna", "system-ui, 'Segoe UI', Roboto, sans-serif"), ROUND("Redondeada", "ui-rounded, 'Trebuchet MS', 'Nunito', system-ui, sans-serif"), CLASSIC("Clásica", "Georgia, 'Noto Serif', 'Times New Roman', serif"), TYPE("Máquina de escribir", "'Roboto Mono', 'Courier New', monospace") }
