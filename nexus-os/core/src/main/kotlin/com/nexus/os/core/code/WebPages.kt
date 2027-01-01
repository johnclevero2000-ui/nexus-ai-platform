package com.nexus.os.core.code

/** Qué pasó al abrir la página. [errors] son de la propia página; [outside], servidores de internet que quiso usar y se cortaron. */
data class Look(val page: String, val errors: List<String>, val outside: List<String> = emptyList(), val loaded: Boolean = true, /** Si en vez de una página se ejecutaron pruebas, cuántas pasaron. */ val tests: Int? = null) {
    val clean get() = loaded && errors.isEmpty()
    fun evidence(): String = when {
        tests != null -> if (errors.isEmpty()) "pasaron $tests, sin conexión y sin tu cuenta" else errors.joinToString("; ").take(600)
        !loaded -> "$page no terminó de cargar"
        errors.isNotEmpty() -> "$page dio errores: ${errors.joinToString("; ").take(600)}"
        else -> "$page se abrió sin errores"
    } + if (outside.isEmpty()) "" else ". Quiso usar internet (${outside.take(3).joinToString()}) y aquí se abrió sin conexión"
}

/** Encuentra la página web que corresponde a unos cambios. */
object WebPages {
    private val PARTS = setOf("html", "htm", "css", "js", "mjs", "json", "svg") + Exclusions.IMAGES
    private val SOURCE = Regex("""<script[^>]*\ssrc\s*=\s*["']?[^"'\s>]+\.(?:jsx|tsx|ts|vue|svelte)\b""", RegexOption.IGNORE_CASE)
    private fun html(p: String) = Paths.ext(p) in setOf("html", "htm")
    private val order = compareBy<String>({ !Paths.name(it).startsWith("index.") }, { it.count { c -> c == '/' } }, { it })

    /** La página principal del proyecto, o null si no tiene ninguna. */
    fun main(files: Collection<String>): String? = files.filter(::html).minWithOrNull(order)

    /** La página que enseña lo que cambió: la que se tocó, o la que está en la carpeta de sus estilos, código o imágenes, subiendo. */
    fun of(files: Collection<String>, changed: Collection<String>): String? {
        val all = files.toSet(); changed.filter { html(it) && it in all }.minWithOrNull(order)?.let { return it }
        for (c in changed) { if (Paths.ext(c) !in PARTS || Paths.name(c) == "package.json") continue
            var dir = c.substringBeforeLast('/', ""); while (true) { val p = if (dir.isEmpty()) "index.html" else "$dir/index.html"; if (p in all) return p; if (dir.isEmpty()) break; dir = dir.substringBeforeLast('/', "") } }
        return null
    }

    /** React, Vue y parecidos necesitan compilarse antes: abrir su página tal cual solo enseñaría un error falso. */
    fun needsBuild(html: String) = SOURCE.containsMatchIn(html)
}
