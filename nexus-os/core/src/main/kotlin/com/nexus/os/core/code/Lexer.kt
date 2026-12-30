package com.nexus.os.core.code

enum class Tok { PLAIN, KEYWORD, TYPE, STRING, NUMBER, COMMENT, FUNCTION, ANNOTATION, TAG, ATTRIBUTE, OPERATOR, BRACKET, VARIABLE, HEADING }

data class Token(val start: Int, val end: Int, val kind: Tok)

/**
 * Analizador por líneas para los 18 lenguajes. El estado que pasa de una línea a otra es un entero, así que el editor solo vuelve a mirar lo que
 * cambia. Lo usan el resaltado, el índice y la comprobación de llaves: los tres ven lo mismo.
 */
class Lexer(val lang: Lang) {
    class Line(val tokens: List<Token>, val state: Int)

    fun line(text: CharSequence, state: Int = 0): Line = when (lang) {
        Lang.HTML, Lang.XML -> markup(text, state)
        Lang.MARKDOWN -> markdown(text, state)
        else -> code(lang, text, state)
    }

    // Estados: 0 normal · 1..99 comentario de bloque (profundidad) · 100+n cadena triple n · 200 plantilla ` · 300 dentro de una etiqueta ·
    // 310 comentario HTML · 1000+x JavaScript dentro de <script> · 2000+x CSS dentro de <style>. En las etiquetas: 301 y 302 recuerdan si abrían script o style.
    private fun code(l: Lang, s: CharSequence, from: Int): Line {
        val out = ArrayList<Token>(); var i = 0; var st = from; val n = s.length
        fun at(p: String, k: Int = i) = k + p.length <= n && (p.indices).all { s[k + it] == p[it] }
        while (i < n) {
            if (st in 1..99) {
                val b = l.block!!; val a = i
                while (i < n && st > 0) if (at(b.second)) { i += b.second.length; st-- } else if (l.nested && at(b.first)) { i += b.first.length; if (st < 99) st++ } else i++
                out += Token(a, i, Tok.COMMENT); continue
            }
            if (st in 100..199) {
                val q = l.triple[st - 100]; val a = i
                while (i < n) { if (s[i] == '\\' && l != Lang.KOTLIN) i += 2 else if (at(q)) { i += 3; st = 0; break } else i++ }
                i = minOf(i, n); out += Token(a, i, Tok.STRING); continue
            }
            if (st == 200) {
                val a = i
                while (i < n) { if (s[i] == '\\' && l != Lang.GO) i += 2 else if (s[i] == '`') { i++; st = 0; break } else i++ }
                i = minOf(i, n); out += Token(a, i, Tok.STRING); continue
            }
            val c = s[i]
            if (c == ' ' || c == '\t') { i++; continue }
            if (l.block != null && at(l.block.first)) { out += Token(i, i + 2, Tok.COMMENT); i += 2; st = 1; continue }
            if (l.line.any { at(it) } && !(l == Lang.CSS) && !(c == '#' && l in HASH_NEEDS_SPACE && i > 0 && s[i - 1] !in " \t;(")) { out += Token(i, n, Tok.COMMENT); i = n; continue }
            val t = l.triple.indexOfFirst { at(it) }
            if (t >= 0) { out += Token(i, i + 3, Tok.STRING); i += 3; st = 100 + t; continue }
            if (c == '`' && l.template) { out += Token(i, i + 1, Tok.STRING); i++; st = 200; continue }
            if (c == '/' && (l == Lang.JAVASCRIPT || l == Lang.TYPESCRIPT)) { val e = regex(s, i, out); out += Token(i, e ?: (i + 1), if (e != null) Tok.STRING else Tok.OPERATOR); i = e ?: (i + 1); continue }
            if (c in l.quotes || (l == Lang.RUST && c == '\'' && Regex("^'(\\\\.[^']*|[^'\\\\])'").containsMatchIn(s.subSequence(i, minOf(n, i + 12))))) {
                val a = i++
                while (i < n && s[i] != c) { if (s[i] == '\\' && l != Lang.SQL) i++ else if (c == '"' && l in INTERPOLATES && s[i] == '$' && s.getOrNull(i + 1) == '{') { i = expression(s, i + 2); continue }; i++ }
                val closed = i < n; i = minOf(i + 1, n)
                val key = closed && l in setOf(Lang.JSON, Lang.YAML) && Regex("^\\s*:").containsMatchIn(s.subSequence(i, n))
                out += Token(a, i, if (key) Tok.ATTRIBUTE else Tok.STRING); continue
            }
            if (c.isDigit() && (i == 0 || !s[i - 1].isLetterOrDigit() && s[i - 1] != '_')) {
                val a = i; while (i < n && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '.' && i + 1 < n && s[i + 1].isDigit())) i++
                out += Token(a, i, Tok.NUMBER); continue
            }
            if (c == '@' && l != Lang.CSS && i + 1 < n && s[i + 1].isLetter() || c == '#' && l == Lang.RUST && at("#[") || c == '#' && l in setOf(Lang.C, Lang.CPP)) {
                val a = i++; while (i < n && (s[i].isLetterOrDigit() || s[i] in "_.[" )) i++
                out += Token(a, i, Tok.ANNOTATION); continue
            }
            if (c == '$' && l == Lang.BASH || l == Lang.CSS && at("--")) {
                val a = i; i += if (c == '$') 1 else 2
                if (i < n && s[i] == '{') { while (i < n && s[i] != '}') i++; i = minOf(i + 1, n) } else while (i < n && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '-' && l == Lang.CSS)) i++
                out += Token(a, maxOf(i, a + 1), Tok.VARIABLE); continue
            }
            if (c.isLetter() || c == '_' || c == '$' || l == Lang.CSS && c in "@.#-" && i + 1 < n && (s[i + 1].isLetter() || s[i + 1] == '-')) {
                val a = i++
                while (i < n && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '$' || s[i] == '-' && l in setOf(Lang.CSS, Lang.BASH, Lang.YAML) || l == Lang.TEXT && s[i] in ".-")) i++
                out += Token(a, i, word(l, s, a, i)); continue
            }
            out += Token(i, i + 1, if (c in "()[]{}") Tok.BRACKET else Tok.OPERATOR); i++
        }
        return Line(out, st)
    }

    /** Salta lo que va dentro de «${ }», que puede llevar sus propias comillas y llaves. */
    private fun expression(s: CharSequence, from: Int): Int {
        var i = from; var depth = 1
        while (i < s.length) { when (s[i]) { '{' -> depth++; '}' -> if (--depth == 0) return i + 1; '\'' -> if (s.getOrNull(i + 2) == '\'') i += 2 else if (s.getOrNull(i + 1) == '\\' && s.getOrNull(i + 3) == '\'') i += 3
            '"' -> { i++; while (i < s.length && s[i] != '"') { if (s[i] == '\\') i++ else if (s[i] == '$' && s.getOrNull(i + 1) == '{') { i = expression(s, i + 2); continue }; i++ } } }; i++ }
        return s.length
    }

    private fun word(l: Lang, s: CharSequence, a: Int, b: Int): Tok {
        val w = s.subSequence(a, b).toString(); var j = b; while (j < s.length && s[j] == ' ') j++
        val next = s.getOrNull(j)
        return when {
            l == Lang.CSS -> if (w[0] == '@') Tok.KEYWORD else if (w[0] in ".#") Tok.TAG else if (next == ':' && s.indexOf(';').let { it > b } ) Tok.ATTRIBUTE else if (next == '(') Tok.FUNCTION else Tok.PLAIN
            l == Lang.YAML || l == Lang.TEXT -> if (next == ':' && l == Lang.YAML || next == '=' && l == Lang.TEXT) Tok.ATTRIBUTE else if (w in l.keywordSet) Tok.KEYWORD else Tok.PLAIN
            (if (l == Lang.SQL) w.lowercase() else w) in l.keywordSet -> Tok.KEYWORD
            (if (l == Lang.SQL) w.lowercase() else w) in l.typeSet -> Tok.TYPE
            next == '(' -> Tok.FUNCTION
            w[0].isUpperCase() && w.any { it.isLowerCase() } && l != Lang.BASH -> Tok.TYPE
            else -> Tok.PLAIN
        }
    }

    /** ¿Empieza aquí una expresión regular, o es una división? Decide lo que haya justo antes. */
    private fun regex(s: CharSequence, at: Int, before: List<Token>): Int? {
        val p = before.lastOrNull { it.kind != Tok.COMMENT }
        val divides = p != null && (p.kind in setOf(Tok.NUMBER, Tok.STRING, Tok.PLAIN, Tok.TYPE, Tok.FUNCTION) || p.kind == Tok.BRACKET && s[p.start] in ")]}" || p.kind == Tok.KEYWORD && s.subSequence(p.start, p.end).toString() in setOf("this", "null", "true", "false", "super"))
        if (divides) return null
        var i = at + 1; var set = false
        while (i < s.length) { when (s[i]) { '\\' -> i++; '[' -> set = true; ']' -> set = false; '/' -> if (!set) { i++; while (i < s.length && s[i].isLetter()) i++; return if (i > at + 2) i else null } }; i++ }
        return null
    }

    private fun markup(s: CharSequence, from: Int): Line {
        val out = ArrayList<Token>(); var i = 0; var st = from; val n = s.length
        fun find(p: String, k: Int) = s.toString().indexOf(p, k, ignoreCase = true)
        while (i < n) when {
            st >= 1000 -> {
                val js = st < 2000; val end = find(if (js) "</script" else "</style", i); val stop = if (end < 0) n else end
                val r = code(if (js) Lang.JAVASCRIPT else Lang.CSS, s.subSequence(i, stop), st % 1000)
                r.tokens.forEach { out += Token(it.start + i, it.end + i, it.kind) }
                i = stop; st = if (end < 0) (if (js) 1000 else 2000) + r.state else 0
            }
            st == 310 -> { val e = find("-->", i); val stop = if (e < 0) n else e + 3; out += Token(i, stop, Tok.COMMENT); i = stop; if (e >= 0) st = 0 }
            st in 300..302 -> {
                val c = s[i]
                when {
                    c == '>' -> { val self = i > 0 && s[i - 1] == '/'; out += Token(i, i + 1, Tok.TAG); i++; st = if (self || lang == Lang.XML) 0 else when (st) { 301 -> 1000; 302 -> 2000; else -> 0 } }
                    c == '"' || c == '\'' -> { val e = s.toString().indexOf(c, i + 1); val stop = if (e < 0) n else e + 1; out += Token(i, stop, Tok.STRING); i = stop }
                    c.isLetter() || c in "_:@#" -> { val a = i; while (i < n && (s[i].isLetterOrDigit() || s[i] in "-_:.@#")) i++; if (i == a) i++; out += Token(a, i, Tok.ATTRIBUTE) }
                    c == ' ' || c == '\t' -> i++
                    else -> { out += Token(i, i + 1, if (c == '/') Tok.TAG else Tok.OPERATOR); i++ }
                }
            }
            find("<!--", i) == i -> { out += Token(i, i + 4, Tok.COMMENT); i += 4; st = 310 }
            s[i] == '<' && i + 1 < n && (s[i + 1].isLetter() || s[i + 1] in "/!?") -> {
                val a = i; i += if (s[i + 1] in "/!?") 2 else 1
                val b = i; while (i < n && (s[i].isLetterOrDigit() || s[i] in "-_:.")) i++
                val name = s.subSequence(b, i).toString().lowercase(); out += Token(a, i, Tok.TAG)
                st = if (s[a + 1] == '/' || lang == Lang.XML) 300 else when (name) { "script" -> 301; "style" -> 302; else -> 300 }
            }
            s[i] == '&' -> { val a = i++; while (i < n && s[i].isLetterOrDigit() || i < n && s[i] in "#;" ) i++; out += Token(a, i, Tok.NUMBER) }
            else -> { val a = i; while (i < n && s[i] != '<' && s[i] != '&') i++; if (i == a) i++; if (s.subSequence(a, i).isNotBlank()) out += Token(a, i, Tok.PLAIN) }
        }
        return Line(out, st)
    }

    private fun markdown(s: CharSequence, from: Int): Line {
        val t = s.toString(); val trimmed = t.trimStart()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) return Line(listOf(Token(0, t.length, Tok.STRING)), if (from == 0) 1 else 0)
        if (from == 1) return Line(if (t.isEmpty()) emptyList() else listOf(Token(0, t.length, Tok.STRING)), 1)
        if (Regex("^#{1,6} ").containsMatchIn(t)) return Line(listOf(Token(0, t.length, Tok.HEADING)), 0)
        val out = MD.findAll(t).map { m -> Token(m.range.first, m.range.last + 1, when (m.value[0]) { '`' -> Tok.STRING; '[' -> Tok.FUNCTION; '>' -> Tok.COMMENT; else -> Tok.KEYWORD }) }.toList()
        return Line(out, 0)
    }

    /** Todas las líneas con sus fichas. */
    fun all(text: String): List<Line> { var st = 0; return text.split('\n').map { l -> line(l.removeSuffix("\r"), st).also { st = it.state } } }

    private companion object {
        val INTERPOLATES = setOf(Lang.KOTLIN, Lang.DART)
        val HASH_NEEDS_SPACE = setOf(Lang.BASH, Lang.YAML, Lang.TEXT)
        val MD = Regex("`[^`]+`|\\*\\*[^*]+\\*\\*|\\[[^\\]]+\\]\\([^)]+\\)|^\\s*(?:[-*+]|\\d+\\.) |^>.*")
    }
}
