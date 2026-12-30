package com.nexus.os.core.code

enum class LineKind(val mark: Char) { SAME(' '), ADDED('+'), REMOVED('-') }
data class DiffLine(val kind: LineKind, val text: String, val old: Int?, val new: Int?)
/** Un grupo de cambios cercanos, que se puede aprobar o rechazar por separado. */
data class Hunk(val oldStart: Int, val oldCount: Int, val newStart: Int, val newCount: Int, val lines: List<DiffLine>) {
    val added get() = lines.count { it.kind == LineKind.ADDED }
    val removed get() = lines.count { it.kind == LineKind.REMOVED }
    val title get() = "@@ -$oldStart,$oldCount +$newStart,$newCount @@"
}

object Diff {
    fun split(t: String): List<String> = if (t.isEmpty()) emptyList() else t.split('\n')

    private class Op(val kind: LineKind, val a: Int, val b: Int)

    fun hunks(old: String, new: String, context: Int = 3): List<Hunk> {
        if (old == new) return emptyList()
        val a = split(old); val b = split(new); val ops = ops(a, b); val out = ArrayList<Hunk>(); var i = 0
        while (i < ops.size) {
            if (ops[i].kind == LineKind.SAME) { i++; continue }
            val from = maxOf(0, i - context); var last = i; var j = i
            while (j < ops.size && j - last <= context * 2) { if (ops[j].kind != LineKind.SAME) last = j; j++ }
            val to = minOf(ops.size, last + context + 1); val part = ops.subList(from, to)
            val lines = part.map { o -> DiffLine(o.kind, if (o.kind == LineKind.ADDED) b[o.b] else a[o.a], (o.a + 1).takeIf { o.kind != LineKind.ADDED }, (o.b + 1).takeIf { o.kind != LineKind.REMOVED }) }
            val oc = part.count { it.kind != LineKind.ADDED }; val nc = part.count { it.kind != LineKind.REMOVED }
            out += Hunk(if (oc == 0) part[0].a else part[0].a + 1, oc, if (nc == 0) part[0].b else part[0].b + 1, nc, lines); i = to
        }
        return out
    }

    /** Aplica solo los grupos elegidos al texto original del que salieron. */
    fun apply(old: String, hunks: List<Hunk>, chosen: Set<Int>): String {
        val a = split(old); val out = ArrayList<String>(); var at = 0
        hunks.forEachIndexed { n, h ->
            val start = if (h.oldCount == 0) h.oldStart else h.oldStart - 1
            while (at < start) out += a[at++]
            for (l in h.lines) {
                if (l.kind != LineKind.ADDED && a.getOrNull(at) != l.text) fail("El archivo cambió desde que se preparó este cambio")
                when (l.kind) { LineKind.SAME -> { out += l.text; at++ }; LineKind.REMOVED -> { if (n !in chosen) out += l.text; at++ }; LineKind.ADDED -> if (n in chosen) out += l.text }
            }
        }
        while (at < a.size) out += a[at++]
        return out.joinToString("\n")
    }

    fun unified(path: String, old: String?, new: String?): String {
        val h = hunks(old.orEmpty(), new.orEmpty()); if (h.isEmpty()) return ""
        return "--- ${if (old == null) "/dev/null" else "a/$path"}\n+++ ${if (new == null) "/dev/null" else "b/$path"}\n" + h.joinToString("\n") { x -> x.title + "\n" + x.lines.joinToString("\n") { "${it.kind.mark}${it.text}" } }
    }

    /** Myers por la diagonal, tras quitar lo que es igual al principio y al final. Con diferencias enormes se cambia el bloque entero. */
    private fun ops(a: List<String>, b: List<String>): List<Op> {
        var p = 0; while (p < a.size && p < b.size && a[p] == b[p]) p++
        var s = 0; while (s < a.size - p && s < b.size - p && a[a.size - 1 - s] == b[b.size - 1 - s]) s++
        val out = ArrayList<Op>(a.size + b.size)
        for (i in 0 until p) out += Op(LineKind.SAME, i, i)
        middle(a.subList(p, a.size - s), b.subList(p, b.size - s)).forEach { out += Op(it.kind, it.a + p, it.b + p) }
        for (i in 0 until s) out += Op(LineKind.SAME, a.size - s + i, b.size - s + i)
        return out
    }

    private fun middle(a: List<String>, b: List<String>): List<Op> {
        val n = a.size; val m = b.size
        fun whole() = List(n) { Op(LineKind.REMOVED, it, 0) } + List(m) { Op(LineKind.ADDED, n, it) }
        if (n == 0 || m == 0) return whole()
        val limit = minOf(n + m, 2_000); val v = IntArray(2 * limit + 3); val trace = ArrayList<IntArray>()
        var found = -1
        search@ for (d in 0..limit) {
            trace += v.copyOfRange(limit + 1 - d - 1, limit + 1 + d + 2)
            for (k in -d..d step 2) {
                val c = limit + 1 + k
                var x = if (k == -d || k != d && v[c - 1] < v[c + 1]) v[c + 1] else v[c - 1] + 1
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) { x++; y++ }
                v[c] = x
                if (x >= n && y >= m) { found = d; break@search }
            }
        }
        if (found < 0) return whole()
        val back = ArrayList<Op>(); var x = n; var y = m
        for (d in found downTo 0) {
            val t = trace[d]; fun at(k: Int) = t[k + d + 1]
            val k = x - y; val pk = if (k == -d || k != d && at(k - 1) < at(k + 1)) k + 1 else k - 1
            val px = if (d == 0) 0 else at(pk); val py = if (d == 0) 0 else px - pk
            while (x > px && y > py) { x--; y--; back += Op(LineKind.SAME, x, y) }
            if (d > 0) { if (x == px) { y--; back += Op(LineKind.ADDED, x, y) } else { x--; back += Op(LineKind.REMOVED, x, y) } }
        }
        // Dentro de un cambio, primero lo que se quita y después lo que se añade.
        val r = back.reversed(); val out = ArrayList<Op>(r.size); var i = 0
        while (i < r.size) { if (r[i].kind == LineKind.SAME) { out += r[i++]; continue }; val run = r.subList(i, r.size).takeWhile { it.kind != LineKind.SAME }; out += run.filter { it.kind == LineKind.REMOVED }; out += run.filter { it.kind == LineKind.ADDED }; i += run.size }
        return out
    }
}

data class Edit(val find: String, val replace: String)

/** Convierte «cambia esto por esto otro» en un texto nuevo. Si el trozo no aparece o aparece dos veces, no adivina: lo dice. */
object Edits {
    fun apply(path: String, text: String, edits: List<Edit>): String {
        val crlf = "\r\n" in text; var t = text.replace("\r\n", "\n")
        edits.forEachIndexed { n, e -> t = one(path, t, e.copy(find = e.find.replace("\r\n", "\n"), replace = e.replace.replace("\r\n", "\n")), n + 1) }
        return if (crlf) t.replace("\n", "\r\n") else t
    }

    private fun one(path: String, t: String, e: Edit, n: Int): String {
        if (CodeRedactor.MARK in e.replace && CodeRedactor.MARK !in t) fail("El cambio $n de $path escribiría un secreto oculto. Deja esa línea como está y no la incluyas")
        if (e.find.isEmpty()) { if (t.isBlank()) return e.replace; fail("El cambio $n de $path no dice qué buscar") }
        if (e.find == e.replace) fail("El cambio $n de $path no cambia nada")
        val first = t.indexOf(e.find)
        if (first >= 0) { if (t.indexOf(e.find, first + 1) >= 0) fail("El cambio $n de $path aparece ${count(t, e.find)} veces. Incluye más líneas alrededor para que sea único"); return t.replaceRange(first, first + e.find.length, e.replace) }
        // Los modelos fallan a menudo en los espacios: se acepta si, sin contarlos, hay una sola coincidencia.
        val lines = t.split('\n'); val want = e.find.trim('\n').split('\n').map { it.trim() }
        val hits = (0..lines.size - want.size).filter { i -> want.indices.all { lines[i + it].trim() == want[it] } }
        if (hits.size > 1) fail("El cambio $n de $path aparece ${hits.size} veces. Incluye más líneas alrededor para que sea único")
        val at = hits.singleOrNull() ?: fail("El cambio $n de $path no coincide con el archivo. Léelo de nuevo: puede haber cambiado")
        val real = lines[at].takeWhile(Char::isWhitespace); val given = e.find.trim('\n').split('\n').first().takeWhile(Char::isWhitespace)
        val replace = e.replace.trim('\n').split('\n').map { l -> if (l.isBlank()) "" else if (real.length >= given.length && real.endsWith(given)) real.dropLast(given.length) + l else if (l.startsWith(given)) real + l.removePrefix(given) else l }
        return (lines.take(at) + (if (e.replace.isBlank()) emptyList() else replace) + lines.drop(at + want.size)).joinToString("\n")
    }

    private fun count(t: String, f: String): Int { var n = 0; var i = t.indexOf(f); while (i >= 0) { n++; i = t.indexOf(f, i + 1) }; return n }
}
