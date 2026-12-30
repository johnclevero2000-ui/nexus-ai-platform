package com.nexus.os.core.code

import com.nexus.os.core.ai.Tokens
import com.nexus.os.core.safety.InjectionGuard
import kotlin.math.ln

data class FileInfo(val path: String, val size: Long, val modified: Long, val hash: String, val lines: Int, val entry: Boolean, val test: Boolean) { val lang get() = Lang.of(path) }

/** El índice de un proyecto. La aplicación lo guarda en SQLite; las pruebas, en memoria. */
interface CodeIndex {
    fun files(): List<FileInfo>
    fun file(path: String): FileInfo? = files().firstOrNull { it.path == path }
    fun put(f: FileInfo, o: Outline)
    fun touch(path: String, size: Long, modified: Long)
    fun remove(paths: List<String>)
    fun symbols(path: String): List<Symbol>
    fun find(name: String, exact: Boolean, limit: Int = 40): List<Pair<String, Symbol>>
    /** Archivos que contienen la palabra, como mucho [limit]. */
    fun containing(word: String, limit: Int = 400): List<String>
    fun imports(path: String): List<String>
    /** Quién importa algo que termina así. */
    fun importing(suffix: String, limit: Int = 40): List<String>
    /** Agrupa escrituras. */
    fun <T> batch(work: () -> T): T = work()
}

class MemoryIndex : CodeIndex {
    private val all = LinkedHashMap<String, Pair<FileInfo, Outline>>()
    override fun files() = all.values.map { it.first }
    override fun put(f: FileInfo, o: Outline) { all[f.path] = f to o }
    override fun touch(path: String, size: Long, modified: Long) { all[path]?.let { all[path] = it.first.copy(size = size, modified = modified) to it.second } }
    override fun remove(paths: List<String>) = paths.forEach { all.remove(it) }
    override fun symbols(path: String) = all[path]?.second?.symbols.orEmpty()
    override fun find(name: String, exact: Boolean, limit: Int) = all.flatMap { (p, v) -> v.second.symbols.filter { if (exact) it.name == name else it.name.contains(name, true) }.map { p to it } }.take(limit)
    override fun containing(word: String, limit: Int) = all.filter { word in it.value.second.words }.keys.take(limit)
    override fun imports(path: String) = all[path]?.second?.imports.orEmpty()
    override fun importing(suffix: String, limit: Int) = all.filter { v -> v.value.second.imports.any { it == suffix || it.endsWith(".$suffix") || it.endsWith("/$suffix") } }.keys.take(limit)
}

data class IndexReport(val total: Int, val updated: Int, val removed: Int, val skippedLarge: Int, val millis: Long)

/** Pone el índice al día leyendo solo lo que cambió. */
object Indexer {
    const val MAX = 1_500_000L

    fun update(w: Workspace, index: CodeIndex, skip: Exclusions = Exclusions(), max: Int = Workspace.MAX_FILES, alive: () -> Boolean = { true }, progress: (Int) -> Unit = {}): IndexReport {
        val t = System.nanoTime(); val known = index.files().associateBy { it.path }.toMutableMap(); val pending = ArrayList<Node>(); var total = 0; var large = 0
        w.walk(skip, max) { n ->
            if (Exclusions.secret(n.path)) return@walk
            total++; val k = known.remove(n.path)
            if (n.size > MAX) { large++; if (k != null) index.remove(listOf(n.path)); return@walk }
            if (k == null || k.size != n.size || k.modified != n.modified) pending += n
        }
        var updated = 0
        pending.chunked(200).forEach { group ->
            index.batch {
                for (n in group) {
                    if (!alive()) return@batch
                    val b = runCatching { w.bytes(n.path, MAX) }.getOrNull() ?: continue
                    val hash = Hash.of(b)
                    if (index.file(n.path)?.hash == hash) { index.touch(n.path, n.size, n.modified); continue }
                    if (b.take(8_000).any { it == 0.toByte() }) { index.remove(listOf(n.path)); continue }
                    val o = Outliner.of(n.path, b.decodeToString()); updated++
                    index.put(FileInfo(n.path, n.size, n.modified, hash, o.lines, o.entry, o.test), o)
                }
            }
            progress(updated)
        }
        if (known.isNotEmpty() && alive()) index.batch { index.remove(known.keys.toList()) }
        return IndexReport(total, updated, known.size, large, (System.nanoTime() - t) / 1_000_000)
    }

    /** Un solo archivo, al guardarlo. */
    fun one(w: Workspace, index: CodeIndex, path: String, skip: Exclusions = Exclusions()) {
        val f = w.file(path)
        if (!f.isFile || skip.ignored(path) || Exclusions.secret(path) || f.length() > MAX) { index.remove(listOf(path)); return }
        val b = f.readBytes(); if (b.take(8_000).any { it == 0.toByte() }) return
        val o = Outliner.of(path, b.decodeToString()); index.put(FileInfo(path, f.length(), f.lastModified(), Hash.of(b), o.lines, o.entry, o.test), o)
    }
}

/** Archivos relacionados por sus importaciones. */
object Relations {
    fun uses(index: CodeIndex, path: String): List<String> {
        val files = index.files().map { it.path }.toSet(); val folder = Paths.folder(path)
        return index.imports(path).flatMap { i -> resolve(i, folder, files, index) }.filter { it != path }.distinct().take(30)
    }

    fun usedBy(index: CodeIndex, path: String): List<String> {
        val name = Paths.name(path).substringBeforeLast('.'); val names = (listOf(name, Paths.name(path)) + index.symbols(path).filter { it.parent.isEmpty() }.map { it.name }.take(12)).distinct()
        val files = index.files().map { it.path }.toSet()
        return names.flatMap { index.importing(it) }.distinct().filter { it != path && path in uses0(index, it, files) }.take(30)
    }

    private fun uses0(index: CodeIndex, path: String, files: Set<String>) = index.imports(path).flatMap { resolve(it, Paths.folder(path), files, index) }

    private fun resolve(import: String, folder: String, files: Set<String>, index: CodeIndex): List<String> {
        if (import.startsWith(".") || import.startsWith("/") || '/' in import || Regex("\\.(js|css|html|dart|h|hpp|sh)$").containsMatchIn(import)) {
            val base = if (import.startsWith("/")) import.drop(1) else normal(if (folder.isEmpty()) import else "$folder/$import") ?: return emptyList()
            val short = import.substringAfter(':').substringAfter('/')
            return (TRY.map { base + it } + listOf(short, "lib/$short")).filter { it in files }.take(1)
        }
        val dots = import.replace("::", "/").replace('.', '/')
        listOf("$dots.py", "$dots/__init__.py", "$dots.rs", if (folder.isEmpty()) "$dots.py" else "$folder/$dots.py", if (folder.isEmpty()) "$dots.rs" else "$folder/$dots.rs").firstOrNull { it in files }?.let { return listOf(it) }
        val last = import.substringAfterLast('.').substringAfterLast(':'); if (last.length < 3) return emptyList()
        return index.find(last, true, 5).filter { it.second.parent.isEmpty() }.map { it.first }.distinct().let { l -> l.filter { Paths.folder(it).endsWith(import.substringBeforeLast('.', "").replace('.', '/')) }.ifEmpty { l.take(1) } }
    }

    private val TRY = listOf("", ".js", ".ts", ".tsx", ".jsx", ".mjs", ".dart", ".py", "/index.js", "/index.ts", "/index.tsx")
    private fun normal(p: String): String? { val out = ArrayDeque<String>(); for (s in p.split('/')) when (s) { "", "." -> Unit; ".." -> if (out.isEmpty()) return null else out.removeLast(); else -> out.addLast(s) }; return out.joinToString("/") }
}

data class Fragment(val path: String, val from: Int, val to: Int, val total: Int, val text: String, val why: String) {
    val tokens get() = Tokens.estimate(text) + 12
    val header get() = "### $path" + if (from == 1 && to >= total) " (completo, $total líneas)" else " (líneas $from-$to de $total)"
}

/** Lo que se manda al modelo y cuánto se ahorra frente a mandarlo todo. [fullTokens] es lo que ocuparía el proyecto entero, medido, no supuesto. */
class ContextPack(val fragments: List<Fragment>, val map: String, val fullTokens: Long, val suspicious: Boolean) {
    val tokens get() = fragments.sumOf { it.tokens } + Tokens.estimate(map)
    val text get() = (if (map.isEmpty()) "" else "Mapa del proyecto (rutas y símbolos):\n$map\n\n") + fragments.joinToString("\n\n") { it.header + "\n" + it.text }
}

/**
 * Elige lo mínimo que hace falta para una petición: primero lo que nombraste, luego lo que coincide por palabras poco comunes, y de los archivos
 * largos solo las funciones que vienen al caso. Todo se calcula en el teléfono.
 */
class ContextEngine(private val index: CodeIndex, private val read: (String) -> String?) {
    fun build(goal: String, budget: Int, focus: List<String> = emptyList(), withMap: Boolean = true): ContextPack {
        val files = index.files(); val byPath = files.associateBy { it.path }; val full = files.sumOf { it.size } / 3
        val words = Words.query(goal); val score = HashMap<String, Double>(); val why = HashMap<String, String>()
        fun add(p: String, s: Double, w: String) { if (p !in byPath) return; score.merge(p, s, Double::plus); why.putIfAbsent(p, w) }
        focus.forEach { add(it, 1_000.0, "elegido por ti") }
        for (m in Regex("[\\w./-]+\\.[A-Za-z]{1,8}").findAll(goal)) files.filter { it.path.endsWith("/" + m.value.trimStart('/')) || it.path == m.value }.take(5).forEach { add(it.path, 200.0, "lo nombras") }
        // Vale más un archivo que habla de varias ideas de la petición que otro que repite una sola.
        val ideas = HashMap<String, Int>(); val name = HashMap<String, Set<String>>()
        for (group in Words.concepts(goal)) {
            val best = HashMap<String, Pair<Double, String>>()
            for ((n, w) in group.withIndex()) {
                val hit = index.containing(w, 2_000); if (hit.isEmpty()) continue
                val idf = ln(1.0 + files.size.toDouble() / hit.size) * (if (n == 0) 1.0 else 0.8)
                for (p in hit) { val v = idf * (if (w in name.getOrPut(p) { Words.of(Paths.name(p)) }) 3.0 else 1.0); if (v > (best[p]?.first ?: 0.0)) best[p] = v to w }
            }
            best.forEach { (p, v) -> add(p, v.first * (if (byPath[p]?.test == true) 0.5 else 1.0) * (if (Lang.of(p) == Lang.MARKDOWN) 0.4 else 1.0), "habla de «${v.second}»"); ideas.merge(p, 1, Int::plus) }
        }
        ideas.forEach { (p, n) -> if (n > 1) score.computeIfPresent(p) { _, v -> if (v < 200) v * (1 + 0.35 * (n - 1)) else v } }
        val named = Regex("[A-Za-z_][\\w]{2,}").findAll(goal).map { it.value }.filter { it.any(Char::isUpperCase) || '_' in it || "$it(" in goal }.toList()
        val symbolHits = (named + words.take(20)).flatMap { index.find(it, true, 10) }
        symbolHits.forEach { (p, s) -> add(p, if (s.name in named) 40.0 else 6.0, "define ${s.name}") }
        if (score.isEmpty()) files.filter { it.entry }.take(3).forEach { add(it.path, 1.0, "punto de entrada") }
        // Un paso más allá de lo mejor: lo que usa.
        score.entries.sortedByDescending { it.value }.take(2).map { it.key to it.value }.forEach { (p, s) -> Relations.uses(index, p).take(4).forEach { add(it, s * 0.15, "lo usa $p") } }

        val map = if (withMap) ProjectMap.text(index, minOf(700, budget / 5), score.entries.sortedByDescending { it.value }.map { it.key }.take(25)) else ""
        var left = budget - Tokens.estimate(map); val out = ArrayList<Fragment>(); var suspicious = false
        for ((p, _) in score.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key }).take(14)) {
            if (left < 120) break
            val text = clean(p, read(p) ?: continue).also { suspicious = suspicious || it.second }.first
            for (f in cut(p, text, words + named, if (p in focus) left else minOf(left, maxOf(1_000, budget / 4)), why[p].orEmpty())) if (f.tokens <= left) { out += f; left -= f.tokens }
        }
        return ContextPack(out, map, full, suspicious)
    }

    private fun cut(path: String, text: String, words: List<String>, max: Int, why: String): List<Fragment> {
        val lines = text.split('\n')
        if (Tokens.estimate(text) + 12 <= minOf(max, 1_600) || lines.size <= 60 && Tokens.estimate(text) + 12 <= max) return listOf(Fragment(path, 1, lines.size, lines.size, text, why))
        val set = words.toSet()
        val ranked = index.symbols(path).filter { it.end - it.line < 400 && it.end <= lines.size }.map { s ->
            val name = Words.of(s.name + " " + s.parent); val body = Words.of(lines.subList(s.line - 1, s.end).joinToString("\n"))
            s to (name.count { it in set } * 5 + (if (s.name in set) 20 else 0) + body.count { it in set })
        }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Symbol, Int>> { it.second }.thenBy { it.first.end - it.first.line })
        val picked = ArrayList<IntRange>(); var used = 0
        fun take(from: Int, to: Int) { val r = maxOf(1, from)..minOf(lines.size, to); if (picked.any { it.first <= r.first && it.last >= r.last }) return; val cost = Tokens.estimate(lines.subList(r.first - 1, r.last).joinToString("\n")) + 12; if (used + cost <= max) { picked += r; used += cost } }
        val head = lines.indexOfLast { Regex("^\\s*(import|from|#include|use|package|const .*require)\\b").containsMatchIn(it) }.let { if (it in 0..80) it + 1 else 0 }
        if (head in 1..12) take(1, head)
        ranked.take(8).forEach { (s, _) -> take(s.line - 1, s.end) }
        if (ranked.isEmpty()) lines.withIndex().filter { (_, l) -> Words.of(l).any { it in set } }.take(3).forEach { take(it.index - 12, it.index + 25) }
        if (picked.isEmpty() || picked.size == 1 && ranked.isEmpty()) take(1, minOf(lines.size, 60))
        val merged = ArrayList<IntRange>(); picked.sortedBy { it.first }.forEach { r -> val l = merged.lastOrNull(); if (l != null && r.first <= l.last + 3) merged[merged.size - 1] = l.first..maxOf(l.last, r.last) else merged += r }
        return merged.map { Fragment(path, it.first, it.last, lines.size, lines.subList(it.first - 1, it.last).joinToString("\n"), why) }
    }

    companion object {
        /** Quita secretos y, de los textos para personas, las órdenes dirigidas a la IA. Avisa si el código traía alguna. */
        fun clean(path: String, text: String): Pair<String, Boolean> {
            val safe = CodeRedactor.redact(text); val g = InjectionGuard.clean(safe)
            return (if (Lang.of(path) in setOf(Lang.MARKDOWN, Lang.TEXT) && Paths.ext(path) in setOf("md", "markdown", "txt", "log", "")) g.text else safe) to g.suspicious
        }
    }
}

/** Un mapa breve: carpetas, archivos importantes y qué hay dentro. */
object ProjectMap {
    fun text(index: CodeIndex, maxTokens: Int, first: List<String> = emptyList()): String {
        val files = index.files(); val order = (first + files.filter { it.entry }.map { it.path } + files.filter { !it.test && it.lang.symbols && it.lang != Lang.MARKDOWN }.sortedByDescending { it.lines }.map { it.path }).distinct()
        val b = StringBuilder(); val limit = maxTokens * 3
        folders(files).take(12).joinTo(b, "; ", "Carpetas: ", "\n") { "${it.first.ifEmpty { "(raíz)" }} ${it.second}" }
        for (p in order) { val s = index.symbols(p).filter { it.parent.isEmpty() && it.kind != SymbolKind.SELECTOR }.map { it.name }.distinct().take(8); val line = p + (if (s.isEmpty()) "" else ": " + s.joinToString(", ")) + "\n"; if (b.length + line.length > limit) break; b.append(line) }
        return b.toString().trim()
    }

    fun folders(files: List<FileInfo>): List<Pair<String, Int>> = files.groupingBy { it.path.split('/').dropLast(1).take(3).joinToString("/") }.eachCount().toList().sortedByDescending { it.second }

    data class Box(val folder: String, val files: Int, val lines: Int, val uses: List<String>, val main: List<String>)
    /** Para dibujarlo: cada carpeta, y de qué otras depende. */
    fun boxes(index: CodeIndex, max: Int = 14): List<Box> {
        val files = index.files().filter { it.lang.symbols }; if (files.isEmpty()) return emptyList()
        val common = files.map { Paths.folder(it.path).split('/') }.reduce { a, b -> a.zip(b).takeWhile { it.first == it.second }.map { it.first } }
        fun group(p: String): String { val parts = Paths.folder(p).split('/').filter { it.isNotEmpty() }.drop(common.count { it.isNotEmpty() }); val deep = parts.indexOfLast { it in LAYOUT }; return (if (deep >= 0) parts.take(1) + parts.drop(deep + 1).dropWhile { it in setOf("com", "org", "io", "net") || it.length <= 2 }.take(4) else parts.take(2)).joinToString("/") }
        val groups = files.groupBy { group(it.path) }.entries.sortedByDescending { it.value.sumOf { f -> f.lines } }.take(max)
        return groups.map { (g, l) -> Box(g, l.size, l.sumOf { it.lines }, l.sortedByDescending { it.lines }.take(25).flatMap { Relations.uses(index, it.path) }.map(::group).filter { it != g }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(4).map { it.key }, l.sortedByDescending { it.lines }.take(3).map { Paths.name(it.path) }) }
    }
    private val LAYOUT = setOf("java", "kotlin")
}

/** Dependencias declaradas, leídas de los archivos de cada ecosistema. */
object Dependencies {
    data class Dep(val name: String, val version: String, val from: String)
    fun of(path: String, text: String): List<Dep> {
        val n = Paths.name(path).lowercase(); fun all(r: String, v: Int = 2) = Regex(r, RegexOption.MULTILINE).findAll(text).map { Dep(it.groupValues[1], it.groupValues.getOrElse(v) { "" }, path) }.toList()
        return when {
            n == "package.json" -> runCatching { val o = kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
                listOf("dependencies", "devDependencies").flatMap { k -> (o[k] as? kotlinx.serialization.json.JsonObject)?.map { Dep(it.key, it.value.toString().trim('"'), path) }.orEmpty() } }.getOrDefault(emptyList())
            n.startsWith("requirements") && n.endsWith(".txt") -> all("^\\s*([A-Za-z][\\w.\\-\\[\\]]*)\\s*(?:[=~<>!]=?\\s*([\\w.]+))?")
            n == "pyproject.toml" -> all("^\\s*[\"']([A-Za-z][\\w.\\-]*)\\s*(?:[=~<>!]=?\\s*([\\w.]+))?[^\"']*[\"'],?\\s*$")
            n == "build.gradle.kts" || n == "build.gradle" -> all("^\\s*(?:implementation|api|kapt|ksp|testImplementation|androidTestImplementation|compileOnly|debugImplementation|classpath)\\s*[( ]\\s*(?:platform\\()?[\"']([\\w.\\-]+:[\\w.\\-]+)(?::([\\w.\\-]+))?") + all("^\\s*(?:implementation|api|ksp|testImplementation)\\(libs\\.([\\w.]+)\\)")
            n == "libs.versions.toml" -> all("module\\s*=\\s*\"([\\w.\\-]+:[\\w.\\-]+)\"(?:,\\s*version(?:\\.ref)?\\s*=\\s*\"([\\w.\\-]+)\")?")
            n == "pubspec.yaml" -> all("^  ([a-z_][\\w]*):\\s*[\\^]?([\\w.]+)?\\s*$")
            n == "go.mod" -> all("^\\s*(?:require\\s+)?([\\w.\\-]+\\.[a-z]+/[\\w./\\-]+)\\s+(v[\\w.\\-]+)")
            n == "cargo.toml" -> text.substringAfter("[dependencies]", "").substringBefore("\n[").let { t -> Regex("^([\\w-]+)\\s*=\\s*(?:\"([^\"]+)\"|\\{[^}]*version\\s*=\\s*\"([^\"]+)\")?", RegexOption.MULTILINE).findAll(t).map { Dep(it.groupValues[1], it.groupValues[2] + it.groupValues[3], path) }.toList() }
            else -> emptyList()
        }
    }
    val FILES = setOf("package.json", "requirements.txt", "requirements-dev.txt", "pyproject.toml", "build.gradle.kts", "build.gradle", "libs.versions.toml", "pubspec.yaml", "go.mod", "cargo.toml")
}
