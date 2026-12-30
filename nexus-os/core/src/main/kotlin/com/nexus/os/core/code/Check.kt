package com.nexus.os.core.code

import kotlinx.serialization.json.Json

data class Problem(val line: Int, val column: Int, val message: String, val error: Boolean = true) { override fun toString() = "línea $line: $message" }

/** Comprobación local y gratuita. Encuentra errores de escritura; no sustituye a un compilador y nunca dice que un programa «funciona». */
object Checker {
    private val CONFLICT = Regex("^(<{7} |={7}$|>{7} )")
    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")
    private val OPTIONAL = setOf("p", "li", "td", "tr", "th", "dt", "dd", "option", "thead", "tbody", "tfoot", "html", "body", "head", "colgroup", "rt", "rp")

    fun check(path: String, text: String): List<Problem> {
        val lang = Lang.of(path); val lines = text.split('\n').map { it.removeSuffix("\r") }
        if (text.length > 1_000_000) return emptyList()
        val out = ArrayList<Problem>()
        lines.forEachIndexed { i, l -> if (CONFLICT.containsMatchIn(l) && lang != Lang.MARKDOWN) out += Problem(i + 1, 1, "Quedó una marca de conflicto de Git") }
        if (CodeRedactor.MARK in text) out += Problem(text.substringBefore(CodeRedactor.MARK).count { it == '\n' } + 1, 1, "Quedó un hueco donde había un secreto oculto")
        when (lang) {
            Lang.JSON -> json(path, text)?.let { out += it }
            Lang.XML, Lang.HTML -> markup(lang, lines, out)
            Lang.YAML -> yaml(lines, out)
            Lang.MARKDOWN, Lang.TEXT -> Unit
            else -> { brackets(lang, lines, out); if (lang == Lang.PYTHON) python(lines, out) }
        }
        return out.sortedBy { it.line }.take(50)
    }

    private fun json(path: String, text: String): Problem? {
        if (text.isBlank()) return Problem(1, 1, "El archivo está vacío")
        if (Paths.ext(path) == "jsonc" || Paths.name(path).startsWith("tsconfig")) return null
        val e = runCatching { Json.parseToJsonElement(text) }.exceptionOrNull() ?: return null
        val at = Regex("offset (\\d+)").find(e.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, text.length) ?: 0
        val before = text.substring(0, at)
        return Problem(before.count { it == '\n' } + 1, at - before.lastIndexOf('\n'), "JSON no válido cerca de «${text.drop(maxOf(0, at - 10)).take(25).replace('\n', ' ').trim()}»")
    }

    private fun brackets(lang: Lang, lines: List<String>, out: MutableList<Problem>) {
        val lexer = Lexer(lang); var st = 0; val open = ArrayDeque<Triple<Char, Int, Int>>(); var opened = 1
        lines.forEachIndexed { i, l ->
            val before = st; val r = lexer.line(l, st); st = r.state; if (before == 0 && st != 0) opened = i + 1
            for (t in r.tokens) {
                if (t.kind == Tok.STRING && lang !in setOf(Lang.BASH, Lang.SQL) && t.end == l.length && st == 0 && before == 0) {
                    val q = l[t.start]; if (q in "\"'" && (t.end - t.start == 1 || l[t.end - 1] != q || l.substring(t.start + 1, t.end - 1).takeLastWhile { it == '\\' }.length % 2 == 1) && !l.trimEnd().endsWith("\\")) out += Problem(i + 1, t.start + 1, "Falta cerrar unas comillas")
                }
                if (t.kind != Tok.BRACKET || lang == Lang.BASH) continue
                val c = l[t.start]
                if (c in "([{") open.addLast(Triple(c, i + 1, t.start + 1))
                else {
                    val want = when (c) { ')' -> '('; ']' -> '['; else -> '{' }; val top = open.lastOrNull()
                    if (top == null) { out += Problem(i + 1, t.start + 1, "Sobra «$c»: no hay nada abierto"); return }
                    if (top.first != want) { out += Problem(i + 1, t.start + 1, "Se cierra «$c», pero lo último abierto es «${top.first}» de la línea ${top.second}"); return }
                    open.removeLast()
                }
            }
        }
        if (st in 1..99) out += Problem(opened, 1, "Hay un comentario sin cerrar")
        if (st >= 100) out += Problem(opened, 1, "Hay un texto sin cerrar")
        open.lastOrNull()?.let { out += Problem(it.second, it.third, "«${it.first}» no se cierra") }
    }

    private val PY_BLOCK = Regex("^\\s*(?:async\\s+)?(?:if|elif|else|for|while|def|class|try|except|finally|with)\\b")
    private fun python(lines: List<String>, out: MutableList<Problem>) {
        val lexer = Lexer(Lang.PYTHON); var st = 0; var depth = 0; var expects = -1; var from = 0; val stack = ArrayDeque(listOf(0)); var tabs = false; var spaces = false; var continued = false
        lines.forEachIndexed { i, l ->
            val before = st; val r = lexer.line(l, st); st = r.state
            val code = r.tokens.filter { it.kind != Tok.COMMENT }
            val inside = before != 0 || depth > 0 || continued
            for (t in code) if (t.kind == Tok.BRACKET) depth += if (l[t.start] in "([{") 1 else -1
            if (code.isEmpty()) return@forEachIndexed
            val lead = l.takeWhile(Char::isWhitespace)
            if (!inside) {
                if ('\t' in lead) tabs = true; if (' ' in lead) spaces = true
                val w = lead.sumOf { (if (it == '\t') 8 else 1).toInt() }
                if (expects >= 0 && w <= expects) { out += Problem(i + 1, 1, "Falta el contenido del bloque de la línea $from: esta línea debería ir más adentro"); return }
                if (expects < 0 && w > stack.last()) { out += Problem(i + 1, 1, "Sangría inesperada"); return }
                if (w > stack.last()) stack.addLast(w)
                while (stack.last() > w) stack.removeLast()
                if (stack.last() != w) { out += Problem(i + 1, 1, "La sangría no coincide con ningún bloque anterior"); return }
                expects = -1
            }
            continued = l.trimEnd().endsWith("\\")
            if (depth <= 0 && st == 0 && !continued) {
                val last = code.last(); val colon = l.substring(last.start, last.end) == ":"
                if (colon) { expects = stack.last(); from = i + 1 }
                else if (!inside && PY_BLOCK.containsMatchIn(l) && code.none { l.substring(it.start, it.end) == ":" }) { out += Problem(i + 1, l.length, "Faltan los dos puntos al final"); return }
            }
        }
        if (expects >= 0) out += Problem(from, 1, "El bloque está vacío: añade contenido o «pass»")
        if (tabs && spaces) out += Problem(1, 1, "Mezcla tabuladores y espacios en la sangría", error = false)
    }

    private fun yaml(lines: List<String>, out: MutableList<Problem>) = lines.forEachIndexed { i, l ->
        if (l.takeWhile(Char::isWhitespace).contains('\t')) out += Problem(i + 1, 1, "YAML no admite tabuladores en la sangría")
    }

    private fun markup(lang: Lang, lines: List<String>, out: MutableList<Problem>) {
        val lexer = Lexer(lang); var st = 0; val open = ArrayDeque<Pair<String, Int>>(); var pending: Pair<String, Int>? = null
        lines.forEachIndexed { i, l ->
            val r = lexer.line(l, st)
            for (t in r.tokens) if (t.kind == Tok.TAG) {
                val s = l.substring(t.start, t.end)
                when {
                    s == ">" -> { val p = pending; pending = null; if (p != null && !(t.start > 0 && l[t.start - 1] == '/') && !(lang == Lang.HTML && p.first in VOID)) open.addLast(p) }
                    s == "/" -> Unit
                    s.startsWith("</") -> {
                        pending = null; val name = s.drop(2).let { if (lang == Lang.HTML) it.lowercase() else it }
                        if (lang == Lang.HTML) while (open.isNotEmpty() && open.last().first != name && open.last().first in OPTIONAL && open.any { it.first == name }) open.removeLast()
                        val top = open.lastOrNull()
                        when { top?.first == name -> open.removeLast(); lang == Lang.HTML && name in OPTIONAL -> Unit
                            else -> { out += Problem(i + 1, t.start + 1, if (top == null) "Se cierra </$name> sin haberse abierto" else "Se cierra </$name>, pero falta cerrar <${top.first}> de la línea ${top.second}"); return } }
                    }
                    s.startsWith("<!") || s.startsWith("<?") -> pending = null
                    s.startsWith("<") -> pending = s.drop(1).let { if (lang == Lang.HTML) it.lowercase() else it } to i + 1
                }
            }
            st = r.state
        }
        if (st == 310) out += Problem(lines.size, 1, "Hay un comentario sin cerrar")
        open.lastOrNull { !(lang == Lang.HTML && it.first in OPTIONAL) }?.let { out += Problem(it.second, 1, "<${it.first}> no se cierra") }
    }
}

object Formatter {
    private val pretty = Json { prettyPrint = true; @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class) run { prettyPrintIndent = "  " } }

    /** Ordena sangrías y espacios sin cambiar lo que hace el código. Devuelve el mismo texto si no es seguro tocarlo. */
    fun format(path: String, text: String): String {
        val lang = Lang.of(path)
        if (lang == Lang.JSON) return runCatching { pretty.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), Json.parseToJsonElement(text)) + "\n" }.getOrDefault(text)
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        val lexer = Lexer(lang); var st = 0; var depth = 0; val out = ArrayList<String>(lines.size)
        if (lang.braces && Checker.check(path, text).any { it.error }) return text
        for (l in lines) {
            val before = st; val r = lexer.line(l, st); st = r.state
            // Dentro de un comentario o de un texto de varias líneas, los espacios importan.
            if (before != 0 || !lang.braces) { out += if (before in 100..299) l else l.trimEnd().let { if (lang == Lang.MARKDOWN && l.endsWith("  ")) "$it  " else it }; depth += delta(l, r.tokens); continue }
            val body = l.trim(); if (body.isEmpty()) { out += ""; continue }
            val closing = r.tokens.takeWhile { it.kind == Tok.BRACKET && l[it.start] in ")]}" }.size
            val label = Regex("^(case\\b.*|default)\\s*:").containsMatchIn(body) && lang != Lang.KOTLIN
            val chained = body.startsWith(".") || body.startsWith("?.") || body.startsWith("&&") || body.startsWith("||") || body.startsWith("?:")
            val own = l.takeWhile(Char::isWhitespace).length
            val want = maxOf(0, depth - closing) * lang.indent
            // Una continuación («= algo» partido en dos líneas) conserva la sangría de más que tuviera.
            val extra = if (chained || label || own > want && out.lastOrNull { it.isNotBlank() }?.let { CONTINUES.containsMatchIn(it) } == true) maxOf(if (chained) lang.indent else 0, minOf(own - want, lang.indent * 2)).coerceAtLeast(0) else 0
            out += " ".repeat(want + extra) + body
            depth = maxOf(0, depth + delta(l, r.tokens))
        }
        return out.joinToString("\n").trimEnd('\n') + "\n"
    }

    private val CONTINUES = Regex("(=|->|=>|\\+|-|\\*|&&|\\|\\||\\?|:|,|else|return)\\s*$")
    /** Varias llaves abiertas en la misma línea solo suman un nivel, que es como se escribe normalmente. */
    private fun delta(l: String, t: List<Token>) = t.filter { it.kind == Tok.BRACKET }.sumOf { (if (l[it.start] in "([{") 1 else -1).toInt() }
}
