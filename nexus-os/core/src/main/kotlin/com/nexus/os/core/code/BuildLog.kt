package com.nexus.os.core.code

import com.nexus.os.core.util.clip

data class BuildError(val file: String, val line: Int, val message: String) { override fun toString() = if (file.isEmpty()) message else "$file${if (line > 0) ":$line" else ""}: $message" }
data class LogReading(val errors: List<BuildError>, val excerpt: String, /** Explicación local de un error conocido, sin IA. */ val explanation: String, val passed: Int?, val failed: Int?)

/** De un registro de miles de líneas, las que importan. Todo en el teléfono: a la IA solo le llega el extracto. */
object BuildLog {
    private val STAMP = Regex("^\\uFEFF?\\d{4}-\\d\\d-\\d\\dT[\\d:.]+Z "); private val ANSI = Regex("\\u001B\\[[0-9;]*[A-Za-z]")
    private val PLACES = listOf(
        Regex("^e: (?:file://)?(\\S+?\\.kts?):(\\d+):\\d+:? (.+)"), Regex("^(\\S+\\.java):(\\d+): error: (.+)"), Regex("^(\\S+\\.tsx?)[(:](\\d+)[,:]\\d+\\)?:? (?:- )?error (TS\\d+: .+)"),
        Regex("^(\\S+\\.dart):(\\d+):\\d+: Error: (.+)"), Regex("^(\\S+\\.(?:c|cc|cpp|h|hpp)):(\\d+):\\d+: (?:fatal )?error: (.+)"), Regex("^\\s*--> (\\S+\\.rs):(\\d+):\\d+()"), Regex("^\\.?/?(\\S+\\.go):(\\d+):\\d+: (.+)"), Regex("^(\\S+\\.sh): line (\\d+): (.+)"), Regex("^(\\S+\\.(?:m?js|cjs)):(\\d+)()$"),
    )
    private val PY = Regex("^\\s*File \"([^\"]+)\", line (\\d+)"); private val PYERR = Regex("^((?:\\w+\\.)*\\w*(?:Error|Exception|Interrupt|Warning)): ?(.*)")
    private val GENERAL = Regex("(?i)\\b(error|exception|failed|failure|fatal|cannot|could not|unresolved|not found|denied|no such file)\\b"); private val NOISE = Regex("(?i)0 (errors|failures|failed)|warning: |error-prone|errorprone|--continue|npm ERR! A complete log|deprecat|^\\s*at |if-no-files-found")

    private val KNOWN = listOf(
        Regex("Unresolved reference:? '?([\\w.]+)") to "El código usa «%s», que no existe o no está importado.", Regex("ModuleNotFoundError: No module named '([^']+)'") to "Falta instalar el paquete de Python «%s».", Regex("Cannot find module '([^']+)'") to "Falta el módulo «%s»: revisa la ruta o instala las dependencias.",
        Regex("SyntaxError: (.+)") to "Hay un error de escritura en el código: %s.", Regex("IndentationError: (.+)") to "La sangría de Python no es correcta: %s.", Regex("NameError: name '([^']+)' is not defined") to "Se usa «%s» sin haberlo definido.", Regex("SDK location not found") to "No se encuentra el SDK de Android: compílalo en GitHub Actions, que ya lo trae.",
        Regex("Could not resolve ([\\w.:\\-]+)") to "No se pudo descargar la dependencia «%s»: revisa su nombre, su versión y la conexión.", Regex("Type mismatch.*?required:? '?([\\w.<>?]+)|expected type is '([^']+)'") to "Se pasó un dato de otro tipo; se esperaba «%s».", Regex("(?i)out of memory|OutOfMemoryError|Java heap space") to "La compilación se quedó sin memoria.", Regex("(?i)No space left on device") to "No queda espacio libre.",
        Regex("(?i)permission denied") to "El sistema no dio permiso para esa acción.", Regex("(?i)command not found|inaccessible or not found") to "Falta instalar ese programa.", Regex("(?i)(?:connection|network).*(?:refused|reset|unreachable|timed out)|Could not resolve host") to "Falló la conexión a internet durante la compilación: suele bastar con repetirla.", Regex("AssertionError|assert") to "Una prueba esperaba otro resultado.", Regex("ZeroDivisionError") to "Se divide entre cero.",
        Regex("KeyError: (.+)") to "Se busca la clave %s, que no está en el diccionario.", Regex("(?i)TypeError: (.+)") to "Se usa un valor de un tipo que no corresponde: %s.", Regex("(?i)ReferenceError: (\\S+) is not defined") to "Se usa «%s» sin haberlo definido.",
    )

    fun read(raw: String, files: List<String> = emptyList()): LogReading {
        val lines = raw.lineSequence().map { ANSI.replace(STAMP.replace(it, ""), "").trimEnd('\r').removePrefix("##[error]") }.toList(); val errors = LinkedHashSet<BuildError>()
        lines.forEachIndexed { i, l ->
            if (l.length > 1_000) return@forEachIndexed
            PLACES.firstNotNullOfOrNull { it.find(l) }?.let { m -> val msg = m.groupValues[3].ifEmpty { (listOfNotNull(lines.getOrNull(i - 1)) + lines.drop(i + 1).take(8)).firstOrNull { x -> GENERAL.containsMatchIn(x) || x.startsWith("error") || PYERR.containsMatchIn(x) }.orEmpty() }; errors += BuildError(local(m.groupValues[1], files), m.groupValues[2].toInt(), msg.trim().clip(300)) }
            PYERR.find(l)?.takeIf { !l.startsWith(" ") && "Warning" !in it.groupValues[1] }?.let { m ->
                // En una traza de Python, el último archivo del proyecto es el que interesa.
                val at = lines.subList(maxOf(0, i - 40), i).mapNotNull { PY.find(it) }.map { local(it.groupValues[1], files) to it.groupValues[2].toInt() }
                val own = at.lastOrNull { it.first in files } ?: at.lastOrNull(); errors += BuildError(own?.first.orEmpty(), own?.second ?: 0, l.trim().clip(300)) }
        }
        val marks = lines.indices.filter { GENERAL.containsMatchIn(lines[it]) && !NOISE.containsMatchIn(lines[it]) }
        val around = (if (errors.isNotEmpty()) lines.indices.filter { i -> errors.any { e -> e.message.isNotEmpty() && e.message.take(60) in lines[i] } }.take(12) else marks.take(12)).flatMap { (it - 2)..(it + 4) }.filter { it in lines.indices }.distinct().sorted()
        val excerpt = (if (around.isEmpty()) lines.takeLast(30) else around.map { lines[it] }).filter { it.isNotBlank() }.joinToString("\n") { it.clip(300) }.clip(4_000)
        val text = lines.joinToString("\n"); val focus = errors.joinToString("\n") { it.message }.ifEmpty { excerpt }
        val why = KNOWN.firstNotNullOfOrNull { (r, t) -> r.find(focus)?.let { m -> t.format(m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.trim()?.trimEnd('.')?.clip(120).orEmpty()) } }.orEmpty()
        val py = Regex("Ran (\\d+) tests? in").findAll(text).lastOrNull()?.groupValues?.get(1)?.toInt(); val pyBad = Regex("FAILED \\((.*)\\)").find(text)?.let { Regex("=(\\d+)").findAll(it.value).sumOf { x -> x.groupValues[1].toInt() } }
        val nodeOk = Regex("(?m)^(?:# |ℹ )pass (\\d+)").find(text)?.groupValues?.get(1)?.toInt(); val nodeBad = Regex("(?m)^(?:# |ℹ )fail (\\d+)").find(text)?.groupValues?.get(1)?.toInt(); val pt = Regex("(?:(\\d+) failed, )?(\\d+) passed").find(text)
        val (ok, bad) = when { py != null -> py - (pyBad ?: 0) to (pyBad ?: 0); nodeOk != null -> nodeOk to (nodeBad ?: 0); pt != null -> pt.groupValues[2].toInt() to (pt.groupValues[1].toIntOrNull() ?: 0); else -> null to null }
        return LogReading(errors.take(20), CodeRedactor.redact(excerpt), why, ok, bad)
    }

    /** «/home/runner/work/x/x/app/src/A.kt» → «app/src/A.kt», si ese archivo existe en el proyecto. */
    private fun local(p: String, files: List<String>): String { val c = p.removePrefix("file://").removePrefix("./"); return files.filter { c == it || c.endsWith("/$it") }.maxByOrNull { it.length } ?: Regex("^/home/runner/work/[^/]+/[^/]+/").replace(c, "") }
}
