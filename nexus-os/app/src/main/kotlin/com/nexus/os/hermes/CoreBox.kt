package com.nexus.os.hermes

import android.util.Base64
import com.nexus.os.core.code.Hash
import com.nexus.os.core.code.Tar
import com.nexus.os.core.hermes.HermesSetup
import com.nexus.os.terminal.Termux

class CoreException(message: String) : Exception(message)
data class BoxFile(val path: String, val size: Long)
data class BoxState(val state: String, val step: String, val version: String, val alive: Boolean)

/** El motor dentro de Termux: instalarlo, encenderlo y ver sus archivos. Las órdenes son fijas; lo variable viaja como argumento o por la entrada. */
class CoreBox(private val termux: Termux) {
    fun missing(): String? = when { !termux.installed() -> "TERMUX"; !termux.permitted() -> "PERMISO"; else -> null }

    suspend fun state(): BoxState { place(); val r = engine("estado"); val m = r.lines().associate { it.substringBefore('=') to it.substringAfter('=', "") }; return BoxState(m["estado"].orEmpty(), m["etapa"].orEmpty(), m["version"].orEmpty(), m["vivo"] == "si") }
    /** Tarda varios minutos. Si NEXUS se cierra, la instalación sigue en Termux y [state] cuenta cómo va. */
    suspend fun install() { place(); engine("instalar", 60 * 60_000L) }
    suspend fun start() = engine("iniciar", 60_000)
    suspend fun stop() { engine("parar", 60_000) }
    suspend fun uninstall() { place(); engine("quitar", 10 * 60_000L) }
    suspend fun engineLog(): String = sh("tail -c 6000 \"$D/motor.log\" 2>/dev/null; echo; tail -n 15 \"$D/hermes/logs/errors.log\" 2>/dev/null; true")

    private suspend fun place() { sh("mkdir -p \"$D\" && cat > \"$D/motor.sh.nuevo\" && mv \"$D/motor.sh.nuevo\" \"$D/motor.sh\"", stdin = HermesSetup.script) }
    private suspend fun engine(action: String, timeout: Long = 60_000): String { val r = termux.raw("bash", listOf(HOME_SCRIPT, action, HermesSetup.COMMIT, HermesSetup.VERSION), "~", timeout = timeout); if (r.exitCode == null) throw CoreException(r.output)
        if (r.exitCode != 0) throw CoreException("El motor no pudo «$action»: " + r.output.lines().filter { it.isNotBlank() }.takeLast(4).joinToString(" · ").take(400)); return r.output }

    /** Configuración y guardián. Se borra lo que hubiera en complementos: solo puede cargar el de NEXUS. */
    suspend fun configure(files: Map<String, String>) { val pack = Base64.encodeToString(Tar.gz(files.map { (p, t) -> p to t.toByteArray() }), Base64.NO_WRAP)
        sh("mkdir -p \"$D/hermes\" \"$D/trabajo\" && rm -rf \"$D/hermes/plugins\" && base64 -d | tar xzf - -C \"$D/hermes\" && chmod 600 \"$D/hermes/.env\" \"$D/hermes/config.yaml\"", stdin = pack) }

    suspend fun list(folder: String, depth: Int = 6): List<BoxFile> = sh("cd \"$D/\$1\" 2>/dev/null && find . -maxdepth $depth -type f -not -path '*/node_modules/*' -not -path '*/.venv/*' -not -path '*/.git/*' -not -path '*/__pycache__/*' -printf '%s %P\\n' | head -n 400", safe(folder)).lines()
        .mapNotNull { l -> l.substringBefore(' ').toLongOrNull()?.let { BoxFile(l.substringAfter(' '), it) } }.sortedBy { it.path }

    suspend fun bytes(path: String, max: Long = 400_000): ByteArray { val p = safe(path); val size = sh("stat -c %s \"$D/\$1\"", p).trim().toLongOrNull() ?: throw CoreException("No existe $path"); if (size > max) throw CoreException("«${path.substringAfterLast('/')}» pesa demasiado para verlo aquí (${size / 1024} KB)")
        val out = java.io.ByteArrayOutputStream(); var at = 0L; while (at < size) { out.write(Base64.decode(sh("tail -c +\$2 \"$D/\$1\" | head -c $CHUNK | base64 -w0", p, "${at + 1}").trim(), Base64.DEFAULT)); at += CHUNK }
        val all = out.toByteArray(); if (sh("sha256sum < \"$D/\$1\"", p).take(64) != Hash.of(all)) throw CoreException("El archivo cambió mientras se leía. Prueba otra vez"); return all }
    suspend fun text(path: String): String = bytes(path).let { b -> if (b.any { it == 0.toByte() }) throw CoreException("No es un archivo de texto") else b.decodeToString() }
    suspend fun textOrEmpty(path: String): String = if (sh("[ -f \"$D/\$1\" ] && echo si || echo no", safe(path)).trim() == "si") text(path) else ""
    suspend fun write(path: String, text: String) { if (text.length > 60_000) throw CoreException("El texto es demasiado largo"); sh("mkdir -p \"\$(dirname \"$D/\$1\")\" && base64 -d > \"$D/\$1.nuevo\" && mv \"$D/\$1.nuevo\" \"$D/\$1\"", safe(path), stdin = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)) }
    /** Borra un archivo o una carpeta que el usuario eligió, siempre dentro de una de las tres suyas. */
    suspend fun delete(path: String) { val p = safe(path); if (p.count { it == '/' } < 1) throw CoreException("No se puede borrar la carpeta entera"); sh("rm -rf \"$D/\$1\"", p) }

    private suspend fun sh(script: String, vararg args: String, stdin: String? = null): String { val r = termux.raw("bash", listOf("-c", script, "nexus") + args, "~", stdin, 120_000); if (r.exitCode == null) throw CoreException(r.output); if (r.exitCode != 0) throw CoreException("Termux no pudo hacerlo: ${r.output.take(200)}"); return r.output }

    companion object {
        private const val D = "\$HOME/.nexus-core"; private const val HOME_SCRIPT = "/data/data/com.termux/files/home/.nexus-core/motor.sh"; private const val CHUNK = 45_000L
        /** Solo su trabajo, su memoria y sus habilidades. Nada de subir carpetas. */
        fun safe(path: String): String { val p = path.trim('/'); if (p.split('/').any { it == ".." || it == "." || it.isEmpty() } || p.any { it < ' ' } || FOLDERS.none { p == it || p.startsWith("$it/") }) throw CoreException("Ruta no permitida"); return p }
        private val FOLDERS = listOf("trabajo", "hermes/memories", "hermes/skills")
    }
}
