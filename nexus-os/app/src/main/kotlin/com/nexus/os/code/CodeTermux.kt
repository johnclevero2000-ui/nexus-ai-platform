package com.nexus.os.code

import android.util.Base64
import com.nexus.os.core.code.CodeException
import com.nexus.os.core.code.Exclusions
import com.nexus.os.core.code.Tar
import com.nexus.os.core.code.Workspace
import com.nexus.os.core.terminal.CommandReviewer
import com.nexus.os.core.terminal.Review
import com.nexus.os.terminal.TerminalResult
import com.nexus.os.terminal.Termux
import java.security.MessageDigest

/**
 * Puente con Termux. Termux no puede ver la carpeta de NEXUS, así que antes de ejecutar se le pasa una copia del proyecto, sin claves, por la entrada
 * de la propia orden. Lo que cambie allí no vuelve solo: se pide con [bring].
 */
class CodeTermux(private val termux: Termux) {
    fun ready(): String? = when { !termux.installed() -> "Termux no está instalado. Los pasos están en el manual"; !termux.permitted() -> "Falta el permiso «Usar Termux» en Ajustes → Permisos"; else -> null }
    fun folder(id: Long) = "${CommandReviewer.HOME}/nexus-code/$id"
    private val sent = HashMap<Long, String>()

    /** Copia lo que haga falta. Devuelve cuántos archivos y qué quedó fuera. */
    suspend fun send(id: Long, w: Workspace, skip: Exclusions): Pair<Int, List<String>> {
        val files = ArrayList<Pair<String, ByteArray>>(); val left = ArrayList<String>(); var total = 0L
        w.walk(null) { n ->
            if (n.path.split('/').dropLast(1).any(skip::folderIgnored)) return@walk
            if (Exclusions.secret(n.path)) { left += n.path; return@walk }
            total += n.size; if (total > MAX) throw CodeException("El proyecto pesa más de ${MAX / 1_048_576} MB: para esto usa GitHub Actions"); files += n.path to w.bytes(n.path)
        }
        val pack = Tar.gz(files); val hash = MessageDigest.getInstance("SHA-256").digest(files.joinToString("\n") { (p, b) -> p + com.nexus.os.core.code.Hash.of(b) }.toByteArray()).joinToString("") { "%02x".format(it) }
        if (sent[id] == hash && shell("test -f \"$1/.nexus-listo\"", id).exitCode == 0) return files.size to left
        check(shell("rm -rf \"$1.nuevo\" && mkdir -p \"$1.nuevo\"", id), "preparar la carpeta")
        for (from in pack.indices step CHUNK) check(shell("base64 -d >> \"$1.nuevo/p.tgz\"", id, Base64.encodeToString(pack.copyOfRange(from, minOf(pack.size, from + CHUNK)), Base64.NO_WRAP)), "copiar el proyecto")
        val sum = MessageDigest.getInstance("SHA-256").digest(pack).joinToString("") { "%02x".format(it) }
        // Se comprueba que llegó entero antes de cambiar una carpeta por la otra. Las dependencias instaladas se conservan.
        val r = shell("cd \"$1.nuevo\" && echo \"\$2  p.tgz\" | sha256sum -c - >/dev/null && mkdir f && tar xzf p.tgz -C f && for d in node_modules .venv; do if [ -d \"$1/\$d\" ]; then mv \"$1/\$d\" f/; fi; done && touch f/.nexus-listo && rm -rf \"$1\" && mv f \"$1\" && rm -rf \"$1.nuevo\"", id, extra = listOf(sum))
        check(r, "abrir el proyecto en Termux"); sent[id] = hash; return files.size to left
    }

    /** Ejecuta una orden ya revisada y aprobada, dentro de la copia del proyecto. */
    suspend fun run(id: Long, c: Review.Accepted, timeout: Long = if (c.program in INSTALLERS) 40 * 60_000L else 10 * 60_000L): TerminalResult = termux.raw("bash", listOf("-c", (if (c.program in INSTALLERS) "export DEBIAN_FRONTEND=noninteractive DPKG_FORCE=confdef,confold; exec </dev/null; " else "") + "echo $$ > \"$0.pid\"; exec \"$@\"", folder(id), c.program) + c.args, folder(id), timeout = timeout, title = (listOf(c.program) + c.args).joinToString(" "))
    /** Deja el bot en su propia carpeta, ~/bots/nombre. Lo que ya hubiera allí —claves, sesión, memoria— se conserva: la copia no lo lleva. */
    suspend fun install(id: Long, name: String, into: String = "bots"): String { val r = shell("mkdir -p \"\$HOME/$3/$2\" && cp -R \"$1/.\" \"\$HOME/$3/$2/\" && rm -f \"\$HOME/$3/$2/.nexus-listo\"", id, extra = listOf(name, into)); check(r, "copiarlo a Termux"); return "~/$into/$name" }

    /** Pide a la orden en marcha, y a lo que ella lanzó, que terminen. */
    suspend fun cancel(id: Long) { runCatching { shell("p=$(cat \"$1.pid\") && pkill -TERM -P \"\$p\"; kill -TERM \"\$p\"; rm -f \"$1.pid\"", id) } }

    /** Qué archivos de texto quedaron distintos en Termux, y su contenido. Los secretos y las carpetas de dependencias no se traen. */
    suspend fun bring(id: Long, w: Workspace, skip: Exclusions): List<Pair<String, String>> {
        val list = shell("cd \"$1\" && find . -type f -size -200k -not -path '*/node_modules/*' -not -path '*/.venv/*' -not -path '*/__pycache__/*' -not -path './.git/*' -exec sha256sum {} + | head -c 90000", id); check(list, "mirar la carpeta de Termux")
        val out = ArrayList<Pair<String, String>>()
        for (l in list.output.lines()) { val h = l.substringBefore("  ", ""); val path = l.substringAfter("  ./", ""); if (h.length != 64 || path.isEmpty() || path == ".nexus-listo" || !com.nexus.os.core.code.Paths.ok(path) || skip.ignored(path) || Exclusions.secret(path)) continue
            if (w.file(path).isFile && com.nexus.os.core.code.Hash.of(w.bytes(path)) == h) continue
            if (out.size >= 40) throw CodeException("Cambiaron más de 40 archivos en Termux")
            val r = shell("base64 -w0 \"$1/\$2\"", id, extra = listOf(path)); val b = runCatching { Base64.decode(r.output.trim(), Base64.DEFAULT) }.getOrNull() ?: continue
            // La salida se comprueba con la huella: si Termux la recortó, no se usa.
            if (com.nexus.os.core.code.Hash.of(b) != h || b.any { it == 0.toByte() }) continue; out += path to b.decodeToString() }
        return out
    }

    /** Versión de cada herramienta, o null si no está. */
    suspend fun tools(): Map<String, String?> {
        val r = termux.raw("bash", listOf("-c", TOOLS.joinToString("; ") { (n, a) -> "if command -v $n >/dev/null; then echo \"$n=$($n $a 2>&1 | head -n1)\"; else echo \"$n=\"; fi" }), "~", timeout = 60_000, title = "consultar herramientas")
        if (r.exitCode == null) throw CodeException(r.output)
        val seen = r.output.lines().associate { it.substringBefore('=') to it.substringAfter('=', "").trim() }; return TOOLS.associate { (n, _) -> n to seen[n]?.takeIf { it.isNotEmpty() && "CANNOT LINK" !in it } }
    }

    /** Las órdenes de este archivo son fijas; lo variable viaja como argumento, nunca dentro del texto. */
    private suspend fun shell(script: String, id: Long, stdin: String? = null, extra: List<String> = emptyList()) = termux.raw("bash", listOf("-c", script, "nexus", folder(id)) + extra, "~", stdin, 120_000, title = null)
    private fun check(r: TerminalResult, what: String) { if (r.exitCode != 0) throw CodeException("No se pudo $what: ${r.output.take(200)}") }

    companion object { private const val MAX = 12L * 1_048_576; private const val CHUNK = 60_000
        /** Descargan de internet: tardan, y sin esto podrían quedarse esperando una respuesta que nadie ve. */
        private val INSTALLERS = setOf("pkg", "apt", "pip", "pip3", "npm")
        private val TOOLS = listOf("git" to "--version", "gh" to "--version", "python" to "--version", "node" to "--version", "java" to "-version", "gradle" to "--version", "clang" to "--version", "go" to "version", "rustc" to "--version") }
}
