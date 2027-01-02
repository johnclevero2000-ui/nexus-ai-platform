package com.nexus.os.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.nexus.os.core.util.fold
import com.nexus.os.data.EventLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class FileItem(val uri: Uri, val name: String, val folder: Boolean, val size: Long, val modified: Long)

/**
 * Archivos dentro de las carpetas que el usuario eligió con el selector de Android. NEXUS no pide acceso general al
 * almacenamiento, así que el resto del teléfono queda fuera de su alcance.
 */
class FileStore(private val context: Context, private val log: EventLog) {
    private val resolver = context.contentResolver

    fun authorize(tree: Uri) = resolver.takePersistableUriPermission(tree, FLAGS)

    /** La lista muestra la dirección del documento; el permiso se concedió sobre su árbol, que es lo que hay que liberar. */
    fun revoke(folder: Uri) = resolver.persistedUriPermissions
        .filter { it.uri.authority == folder.authority && DocumentsContract.getTreeDocumentId(it.uri) == DocumentsContract.getTreeDocumentId(folder) }
        .forEach { resolver.releasePersistableUriPermission(it.uri, FLAGS) }

    fun folders(): List<FileItem> = resolver.persistedUriPermissions.filter { it.isReadPermission }
        .mapNotNull { DocumentFile.fromTreeUri(context, it.uri)?.takeIf(DocumentFile::exists)?.let(::item) }

    /** El almacenamiento de Android puede tardar un instante en responder: una carpeta que no contesta no es una carpeta sin permiso. */
    suspend fun ready(): List<FileItem> = io {
        var found = folders()
        for (i in 1..4) { if (found.isNotEmpty() || !authorized()) break; kotlinx.coroutines.delay(700); found = folders() }
        found
    }
    fun authorized() = resolver.persistedUriPermissions.any { it.isReadPermission }

    suspend fun list(folder: Uri): List<FileItem> = io {
        doc(folder).listFiles().map(::item).sortedWith(compareBy({ !it.folder }, { it.name.lowercase() }))
    }

    /** Busca por nombre dentro de las carpetas autorizadas, hasta tres niveles. */
    suspend fun search(name: String, folders: List<FileItem>, limit: Int): List<FileItem> = io {
        val wanted = name.fold()
        val out = mutableListOf<FileItem>()
        var visited = 0
        fun visit(d: DocumentFile, depth: Int) {
            for (f in d.listFiles()) {
                if (out.size >= limit || visited++ > 1_500) return
                if (f.isDirectory) { if (depth < 3) visit(f, depth + 1) } else if (wanted.isEmpty() || f.name.orEmpty().fold().contains(wanted)) out += item(f)
            }
        }
        folders.forEach { visit(doc(it.uri), 1) }
        out
    }

    /** Lee texto. Rechaza binarios y archivos grandes en lugar de mostrar basura. */
    suspend fun readText(file: Uri): String = io {
        val bytes = resolver.openInputStream(file)?.use { input ->
            val buffer = ByteArray(MAX_TEXT + 1)
            var n = 0
            while (n < buffer.size) { val r = input.read(buffer, n, buffer.size - n); if (r < 0) break; n += r }
            buffer.copyOf(n)
        } ?: error("No se pudo abrir el archivo")
        check(bytes.size <= MAX_TEXT) { "El archivo supera los 512 KB que NEXUS puede mostrar" }
        check(bytes.none { it == 0.toByte() }) { "No es un archivo de texto" }
        bytes.decodeToString()
    }

    suspend fun writeText(file: Uri, text: String) = io {
        resolver.openOutputStream(file, "wt")?.use { it.write(text.toByteArray()) } ?: error("No se pudo guardar")
        log.add(EventLog.FILES, "Guardado: ${doc(file).name}")
    }

    suspend fun createText(folder: Uri, name: String): FileItem = io {
        val clean = validName(name)
        check(doc(folder).findFile(clean) == null) { "Ya existe «$clean»" }
        val mime = if (clean.endsWith(".txt")) "text/plain" else "application/octet-stream"
        item(doc(folder).createFile(mime, clean) ?: error("No se pudo crear")).also { log.add(EventLog.FILES, "Creado: $clean") }
    }

    suspend fun createFolder(folder: Uri, name: String) = io {
        val clean = validName(name)
        check(doc(folder).findFile(clean) == null) { "Ya existe «$clean»" }
        doc(folder).createDirectory(clean) ?: error("No se pudo crear")
        log.add(EventLog.FILES, "Carpeta creada: $clean")
    }

    suspend fun rename(file: Uri, name: String) = io {
        val before = doc(file).name
        check(doc(file).renameTo(validName(name))) { "No se pudo cambiar el nombre" }
        log.add(EventLog.FILES, "Renombrado: $before → $name")
    }

    /** La interfaz siempre pide confirmación antes de llegar aquí. */
    suspend fun delete(file: Uri) = io {
        val name = doc(file).name
        check(doc(file).delete()) { "No se pudo borrar" }
        log.add(EventLog.FILES, "Borrado: $name")
    }

    private fun validName(name: String) = name.trim().also { require(it.isNotEmpty() && it.length <= 120 && it.none { c -> c in "/\\:*?\"<>|" || c.isISOControl() } && it != "." && it != "..") { "Nombre no válido" } }
    private fun doc(uri: Uri): DocumentFile = DocumentFile.fromTreeUri(context, uri) ?: error("Carpeta no disponible")
    private fun item(d: DocumentFile) = FileItem(d.uri, d.name ?: "(sin nombre)", d.isDirectory, d.length(), d.lastModified())
    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private companion object {
        const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        const val MAX_TEXT = 512 * 1024
    }
}
