package com.nexus.os.core.code

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class Node(val path: String, val folder: Boolean, val size: Long, val modified: Long) { val name get() = Paths.name(path) }

/**
 * La carpeta de un proyecto. Todo acceso pasa por aquí y comprueba la ruta real, así que ni «..» ni un enlace simbólico llevan fuera de [root].
 * No comprueba permisos del agente: eso es cosa de [ToolPolicy].
 */
class Workspace(val root: File) {
    private val base = root.also { it.mkdirs() }.canonicalFile

    fun file(path: String): File {
        val f = File(base, Paths.clean(path)); var p: File? = f
        while (p != null && p != base) { if (Files.isSymbolicLink(p.toPath())) fail("«$path» es un enlace: no se sigue"); p = p.parentFile }
        if (p == null || !f.canonicalPath.startsWith(base.path + File.separator)) fail("«$path» está fuera del proyecto")
        return f
    }

    fun exists(path: String) = file(path).exists()
    fun isFolder(path: String) = file(path).isDirectory
    fun size(path: String) = file(path).length()

    fun bytes(path: String, max: Long = MAX_FILE): ByteArray {
        val f = file(path); if (!f.isFile) fail("No existe el archivo «$path»")
        if (f.length() > max) fail("«$path» pesa ${f.length() / 1024} KB: demasiado para abrirlo")
        return f.readBytes()
    }

    fun text(path: String, max: Long = MAX_TEXT): String {
        val b = bytes(path, max); if (b.take(8_000).any { it == 0.toByte() }) fail("«$path» no es un archivo de texto")
        return b.decodeToString()
    }

    fun textOrNull(path: String): String? = if (file(path).isFile) text(path) else null

    /** Escribe en un archivo temporal y lo cambia de golpe: si el teléfono se apaga a mitad, queda el anterior entero. */
    fun write(path: String, data: ByteArray) {
        val f = file(path); if (f.isDirectory) fail("«$path» es una carpeta")
        if (data.size > MAX_FILE) fail("«$path» sería demasiado grande")
        f.parentFile!!.let { if (!it.isDirectory && !it.mkdirs()) fail("No se pudo crear la carpeta de «$path»") }
        val tmp = File(f.parentFile, ".nexus-${System.nanoTime()}.tmp")
        try { tmp.writeBytes(data); Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) } finally { tmp.delete() }
    }
    fun write(path: String, text: String) = write(path, text.toByteArray())

    fun mkdir(path: String) { val f = file(path); if (f.exists()) fail("Ya existe «$path»"); if (!f.mkdirs()) fail("No se pudo crear «$path»") }

    fun delete(path: String) {
        val f = file(path); if (!f.exists()) fail("No existe «$path»")
        // Se borra de abajo arriba sin seguir enlaces.
        Files.walk(f.toPath()).use { s -> s.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }

    fun move(from: String, to: String) {
        val a = file(from); val b = file(to); if (!a.exists()) fail("No existe «$from»"); if (b.exists()) fail("Ya existe «$to»")
        if ("$to/".startsWith("$from/")) fail("No se puede mover una carpeta dentro de sí misma")
        b.parentFile!!.mkdirs(); Files.move(a.toPath(), b.toPath())
    }

    fun copy(from: String, to: String) {
        val a = file(from); val b = file(to); if (!a.exists()) fail("No existe «$from»"); if (b.exists()) fail("Ya existe «$to»")
        if ("$to/".startsWith("$from/")) fail("No se puede copiar una carpeta dentro de sí misma")
        b.parentFile!!.mkdirs(); a.copyRecursively(b)
    }

    fun list(folder: String = ""): List<Node> {
        val d = if (folder.isEmpty()) base else file(folder)
        return d.listFiles().orEmpty().filter { !hidden(it) }.map { node(it) }.sortedWith(compareBy({ !it.folder }, { it.name.lowercase() }))
    }

    /** Recorre el proyecto. Con [skip] no entra en carpetas excluidas; no sigue enlaces. */
    fun walk(skip: Exclusions? = Exclusions(), max: Int = MAX_FILES, visit: (Node) -> Unit) {
        var n = 0; val pending = ArrayDeque(listOf(base))
        while (pending.isNotEmpty()) for (f in pending.removeLast().listFiles().orEmpty()) {
            if (hidden(f)) continue
            if (f.isDirectory) { if (skip == null || !skip.folderIgnored(f.name)) pending.addLast(f) } else if (f.isFile) { val x = node(f); if (skip == null || !skip.ignored(x.path)) { if (++n > max) return; visit(x) } }
        }
    }
    fun files(skip: Exclusions? = Exclusions(), max: Int = MAX_FILES): List<Node> = ArrayList<Node>().also { l -> walk(skip, max) { l += it } }.sortedBy { it.path }

    private fun hidden(f: File) = f.name == ".git" || f.name.startsWith(".nexus-") || Files.isSymbolicLink(f.toPath())
    private fun node(f: File) = Node(f.path.removePrefix(base.path + File.separator).replace(File.separatorChar, '/'), f.isDirectory, if (f.isFile) f.length() else 0, f.lastModified())

    companion object {
        const val MAX_TEXT = 2L * 1024 * 1024
        const val MAX_FILE = 25L * 1024 * 1024
        const val MAX_FILES = 60_000
    }
}

data class ZipLimits(val files: Int = 20_000, val total: Long = 300L * 1024 * 1024, val each: Long = Workspace.MAX_FILE, val ratio: Int = 200)
data class ZipReport(val files: Int, val bytes: Long, val skipped: List<String>)

/** ZIP de origen desconocido: puede traer rutas que salen de la carpeta, enlaces, miles de archivos o gigas comprimidos en un kilobyte. */
object SafeZip {
    /** [strip] quita la carpeta única de arriba, como la que añade GitHub. Si algo no es seguro, se detiene sin dejar nada. */
    fun extract(input: InputStream, into: Workspace, limits: ZipLimits = ZipLimits(), strip: Boolean = false, keep: (String) -> String? = { it }): ZipReport {
        val counted = Counter(input); var files = 0; var total = 0L; val skipped = ArrayList<String>(); val buffer = ByteArray(32 * 1024)
        ZipInputStream(counted).use { zip ->
            while (true) {
                val e = try { zip.nextEntry } catch (x: Exception) { fail("El ZIP está dañado") } ?: break
                if (e.isDirectory) continue
                var name = e.name.replace('\\', '/'); if (strip) name = name.substringAfter('/', "")
                if (name.isEmpty()) continue
                if (name.split('/').any { it == ".." } || name.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(name)) fail("El ZIP intenta escribir fuera del proyecto («${name.take(60)}»). No se importó")
                val wanted = keep(name) ?: continue
                if (!Paths.ok(wanted)) { skipped += name.take(80); continue }
                if (++files > limits.files) fail("El ZIP trae más de ${limits.files} archivos")
                val out = ByteArrayOutputStream(); var over = false
                while (true) {
                    val n = try { zip.read(buffer) } catch (x: Exception) { fail("El ZIP está dañado") }; if (n < 0) break
                    total += n; if (total > limits.total) fail("El ZIP ocupa más de ${limits.total / 1_048_576} MB al descomprimirse")
                    if (total > 5_000_000 && total / maxOf(1, counted.count) > limits.ratio) fail("El ZIP está comprimido de forma sospechosa. No se importó")
                    if (!over) { out.write(buffer, 0, n); if (out.size() > limits.each) { over = true; out.reset() } }
                }
                if (over) { skipped += "$wanted (muy grande)"; files--; continue }
                into.write(wanted, out.toByteArray())
            }
        }
        if (files == 0) fail("El ZIP no trae archivos que se puedan importar")
        return ZipReport(files, total, skipped)
    }

    /** [secrets] a falso deja fuera claves y credenciales. */
    fun pack(from: Workspace, to: OutputStream, skip: Exclusions? = Exclusions(), secrets: Boolean = false): ZipReport {
        var n = 0; var bytes = 0L; val left = ArrayList<String>()
        ZipOutputStream(to.buffered()).use { zip ->
            from.walk(null) { f ->
                if (skip != null && f.path.split('/').dropLast(1).any(skip::folderIgnored)) return@walk
                if (!secrets && Exclusions.secret(f.path)) { left += f.path; return@walk }
                zip.putNextEntry(ZipEntry(f.path).apply { time = f.modified }); from.file(f.path).inputStream().use { it.copyTo(zip) }; zip.closeEntry(); n++; bytes += f.size
            }
        }
        return ZipReport(n, bytes, left)
    }

    private class Counter(private val i: InputStream) : InputStream() {
        var count = 0L
        override fun read() = i.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int) = i.read(b, off, len).also { if (it > 0) count += it }
        override fun close() = i.close()
    }
}

/** Un paquete .tar.gz pequeño: es lo que Termux sabe abrir sin instalar nada. */
object Tar {
    fun gz(files: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(out).use { g ->
            for ((path, data) in files) {
                val name = path.toByteArray()
                if (name.size > 99) { val body = name + 0; g.write(header("././@LongLink".toByteArray(), body.size, 'L')); g.write(body); g.write(ByteArray((512 - body.size % 512) % 512)) }
                g.write(header(name.copyOf(minOf(99, name.size)), data.size, '0')); g.write(data); g.write(ByteArray((512 - data.size % 512) % 512))
            }
            g.write(ByteArray(1024))
        }
        return out.toByteArray()
    }

    private fun header(name: ByteArray, size: Int, type: Char): ByteArray {
        val h = ByteArray(512); fun put(s: String, at: Int) = s.toByteArray().copyInto(h, at)
        name.copyInto(h); put("0000644\u0000", 100); put("0000000\u0000", 108); put("0000000\u0000", 116); put("%011o\u0000".format(size), 124); put("%011o\u0000".format(System.currentTimeMillis() / 1000), 136)
        put("        ", 148); h[156] = type.code.toByte(); put("ustar\u000000", 257)
        put("%06o\u0000 ".format(h.sumOf { it.toInt() and 0xFF }), 148); return h
    }
}
