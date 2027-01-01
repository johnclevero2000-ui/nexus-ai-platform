package com.nexus.os.code

import android.content.Context
import android.net.Uri
import android.os.StatFs
import androidx.documentfile.provider.DocumentFile
import com.nexus.os.core.code.CodeException
import com.nexus.os.core.code.CodeIndex
import com.nexus.os.core.code.ContinuityDocs
import com.nexus.os.core.code.Dependencies
import com.nexus.os.core.code.Exclusions
import com.nexus.os.core.code.FileChange
import com.nexus.os.core.code.GitHub
import com.nexus.os.core.code.Hash
import com.nexus.os.core.code.IndexReport
import com.nexus.os.core.code.Indexer
import com.nexus.os.core.code.Lang
import com.nexus.os.core.code.NoteKind
import com.nexus.os.core.code.Paths
import com.nexus.os.core.code.ProjectKind
import com.nexus.os.core.code.ProjectMap
import com.nexus.os.core.code.ProjectNote
import com.nexus.os.core.code.RepoInfo
import com.nexus.os.core.code.SafeZip
import com.nexus.os.core.code.Sync
import com.nexus.os.core.code.Templates
import com.nexus.os.core.code.TreeEntry
import com.nexus.os.core.code.Workspace
import com.nexus.os.core.code.ZipLimits
import com.nexus.os.core.code.ZipReport
import com.nexus.os.data.CodeDao
import com.nexus.os.data.CodeNote
import com.nexus.os.data.CodePoint
import com.nexus.os.data.CodeProject
import com.nexus.os.data.EventLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Un proyecto abierto: su carpeta, su índice y con qué se compara. */
class OpenProject(val dir: File, val workspace: Workspace, val index: CodeIndex) {
    val base = File(dir, "base.tsv"); val originals = File(dir, "originals"); val points = File(dir, "points"); val drafts = File(dir, "drafts")
    internal val lock = Mutex(); internal val hashes = HashMap<String, Triple<Long, Long, String>>()
    /** Ruta → huella de Git de la última sincronización. */
    @Volatile var snapshot: Map<String, String> = if (base.exists()) base.readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[1] to it[0] } }.toMap() else emptyMap()
        internal set
}

/**
 * Los proyectos viven en la carpeta privada de la aplicación, uno al lado de otro y sin verse entre sí. Todo cambio pasa por [apply]: guarda antes un punto
 * de restauración, escribe todo o nada y pone al día el índice.
 */
class Projects(private val context: Context, private val dao: CodeDao, private val log: EventLog, private val settings: CodeSettingsStore) {
    private val root = File(context.filesDir, "code")
    private val open = ConcurrentHashMap<Long, OpenProject>()
    private val _version = MutableStateFlow(0L)
    /** Sube cada vez que cambia un archivo: la vista previa y las listas se refrescan con esto. */
    val version: StateFlow<Long> = _version.asStateFlow()
    private fun bump() { _version.value += 1 }

    private fun dir(id: Long) = File(root, id.toString())
    fun of(id: Long): OpenProject = open.getOrPut(id) { val d = dir(id); OpenProject(d, Workspace(File(d, "files")), SqlIndex(File(d, "index.db"))) }
    fun exclusions(p: CodeProject) = Exclusions(p.exclusions.lines())

    /** Suelta la memoria y la base de datos del índice de los proyectos que no están en uso. */
    fun release(except: Long) = open.keys.filter { it != except }.forEach { id -> open.remove(id)?.let { (it.index as? AutoCloseable)?.close() } }

    fun freeBytes(): Long = StatFs(context.filesDir.path).availableBytes
    private fun room(bytes: Long) { if (freeBytes() < bytes + 200L * 1024 * 1024) throw CodeException("Queda poco espacio en el teléfono (${freeBytes() / 1_048_576} MB)") }

    // --- Crear, importar y exportar ---

    private suspend fun make(p: CodeProject, fill: suspend (Workspace) -> CodeProject): CodeProject = withContext(Dispatchers.IO) {
        val name = p.name.trim().take(80).ifEmpty { "Proyecto" }; val now = System.currentTimeMillis(); val id = dao.insert(p.copy(name = name, createdAt = now, openedAt = now))
        try {
            val done = fill(of(id).workspace).copy(id = id, name = name, createdAt = now, openedAt = now); dao.update(done); baseline(id); reindex(done); settings.update { it.copy(active = id) }; log.add(EventLog.CODE, "Proyecto creado: $name"); bump(); done
        } catch (e: Throwable) { withContext(NonCancellable) { dao.deleteProject(id); wipe(id) }; throw e }
    }

    suspend fun create(kind: ProjectKind, name: String, site: com.nexus.os.core.code.Site = com.nexus.os.core.code.Site(name, money = settings.value.money)): CodeProject = make(CodeProject(name = name, kind = kind.name, createdAt = 0, openedAt = 0)) { w ->
        Templates.files(kind, name, site).forEach { (path, text) -> w.write(path, text) }; if (kind == ProjectKind.CUSTOM) w.write("README.md", "# $name\n"); CodeProject(name = name, kind = kind.name, createdAt = 0, openedAt = 0)
    }

    /** Un proyecto con archivos ya preparados, como un bot o una página con tus datos. */
    suspend fun create(name: String, kind: String, files: Map<String, String>): CodeProject = make(CodeProject(name = name, kind = kind, createdAt = 0, openedAt = 0)) { w -> files.forEach { (p, t) -> w.write(p, t) }; CodeProject(name = name, kind = kind, createdAt = 0, openedAt = 0) }

    // --- Protegido de la IA ---

    /** Archivos y carpetas que solo cambias tú. Está fuera del proyecto: ni se exporta ni lo puede editar un agente. */
    fun locked(id: Long): Set<String> = File(dir(id), "protegidos").takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }?.toSet().orEmpty()
    suspend fun lock(id: Long, path: String, on: Boolean) = withContext(Dispatchers.IO) { of(id).lock.withLock { val all = locked(id).let { if (on) it + path else it - path }; File(dir(id), "protegidos").apply { parentFile!!.mkdirs(); writeText(all.joinToString("\n")) } }; bump() }

    // --- Tu idea y sus permisos ---

    private val plans = java.util.concurrent.ConcurrentHashMap<Long, com.nexus.os.core.code.Blueprint>(); private val planLock = Mutex()
    private fun planFile(id: Long) = File(dir(id), "plan.json")
    /** El plan por partes y lo que permitiste. Fuera del proyecto, como lo protegido: un agente no puede darse permisos ni un ZIP traerlos puestos. */
    fun plan(id: Long): com.nexus.os.core.code.Blueprint = plans.getOrPut(id) { planFile(id).takeIf { it.exists() }?.let { f -> runCatching { com.nexus.os.core.code.Blueprints.decode(f.readText()) }.getOrNull() } ?: com.nexus.os.core.code.Blueprint() }
    suspend fun plan(id: Long, change: (com.nexus.os.core.code.Blueprint) -> com.nexus.os.core.code.Blueprint): com.nexus.os.core.code.Blueprint = withContext(Dispatchers.IO + NonCancellable) { planLock.withLock { val b = change(plan(id)); val f = planFile(id); f.parentFile!!.mkdirs(); val tmp = File(f.path + ".nuevo"); tmp.writeText(com.nexus.os.core.code.Blueprints.encode(b)); if (!tmp.renameTo(f)) throw CodeException("No se pudo guardar el plan"); plans[id] = b; b } }.also { bump() }

    fun host(p: CodeProject) = Preview.host(p, settings.value.isolatedSince)

    private val limits get() = ZipLimits(total = minOf(500L, settings.value.maxZipMb * 4L) * 1024 * 1024)

    suspend fun importZip(uri: Uri, name: String): Pair<CodeProject, ZipReport> {
        var report: ZipReport? = null
        val p = make(CodeProject(name = name.removeSuffix(".zip"), kind = "IMPORT", external = true, createdAt = 0, openedAt = 0)) { w ->
            // Muchos ZIP llevan todo dentro de una sola carpeta: se quita para no tener que entrar en ella.
            val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1; if (size > settings.value.maxZipMb * 1_048_576L) throw CodeException("El ZIP pesa más de ${settings.value.maxZipMb} MB"); room(maxOf(size, 0) * 3)
            val single = stream(uri).use { i -> java.util.zip.ZipInputStream(i).use { z -> var top: String? = null; var one = true; var n = 0; while (one && n < 20_000) { val e = runCatching { z.nextEntry }.getOrNull() ?: break; n++; val t = e.name.replace('\\', '/').substringBefore('/', ""); if (t.isEmpty() || top != null && t != top) one = false; top = t }; one && n > 1 } }
            report = stream(uri).use { SafeZip.extract(it, w, limits, strip = single) }; CodeProject(name = name, kind = "IMPORT", external = true, createdAt = 0, openedAt = 0)
        }
        return p to report!!
    }
    private fun stream(uri: Uri) = context.contentResolver.openInputStream(uri) ?: throw CodeException("No se pudo abrir el archivo")

    /** Copia una carpeta que autorizaste con el selector de Android. La original no se toca. */
    suspend fun importFolder(tree: Uri): CodeProject {
        val from = DocumentFile.fromTreeUri(context, tree) ?: throw CodeException("Android no dio acceso a esa carpeta")
        return make(CodeProject(name = from.name ?: "Carpeta", kind = "IMPORT", createdAt = 0, openedAt = 0)) { w ->
            var n = 0; var bytes = 0L; val skip = Exclusions(); val pending = ArrayDeque(listOf(from to ""))
            while (pending.isNotEmpty()) { val (d, at) = pending.removeLast(); for (f in d.listFiles()) { val path = at + (f.name ?: continue); if (!Paths.ok(path)) continue
                if (f.isDirectory) { if (!skip.folderIgnored(f.name!!)) pending.addLast(f to "$path/") } else { if (++n > 20_000) throw CodeException("La carpeta tiene más de 20.000 archivos"); if (f.length() > Workspace.MAX_FILE) continue; bytes += f.length(); if (bytes > limits.total) throw CodeException("La carpeta pesa demasiado"); w.write(path, stream(f.uri).use { it.readBytes() }) } } }
            if (n == 0) throw CodeException("La carpeta está vacía"); CodeProject(name = from.name ?: "Carpeta", kind = "IMPORT", createdAt = 0, openedAt = 0)
        }
    }

    suspend fun importRepo(github: GitHub, info: RepoInfo, branch: String, commit: String, mine: Boolean, self: Boolean = false, only: String = ""): Pair<CodeProject, ZipReport> {
        room(info.sizeKb * 1024 * 3); val zip = github.zip(info.name, commit, settings.value.maxZipMb * 1_048_576L); var report: ZipReport? = null
        val seed = CodeProject(name = info.name.substringAfter('/') + if (self) " (NEXUS OS)" else "", kind = "GITHUB", repo = info.name, branch = branch, baseBranch = branch, baseCommit = commit, external = !mine, self = self, license = info.license, createdAt = 0, openedAt = 0)
        val p = make(seed) { w -> report = SafeZip.extract(ByteArrayInputStream(zip), w, limits, strip = true) { path -> path.takeIf { only.isEmpty() || it.startsWith(only) || it.startsWith(".github/") } }; seed }
        return p to report!!
    }

    suspend fun duplicate(p: CodeProject): CodeProject = make(p.copy(id = 0, name = p.name + " (copia)", repo = "", branch = "", baseBranch = "", baseCommit = "", self = false)) { w ->
        val from = of(p.id).workspace; from.walk(null) { n -> w.write(n.path, from.bytes(n.path)) }; locked(p.id).takeIf { it.isNotEmpty() }?.let { all -> File(w.root.parentFile, "protegidos").writeText(all.joinToString("\n")) }; planFile(p.id).takeIf { it.exists() }?.copyTo(File(w.root.parentFile, "plan.json"), true); p.copy(repo = "", branch = "", baseBranch = "", baseCommit = "", self = false)
    }

    suspend fun exportZip(p: CodeProject, to: Uri): ZipReport = withContext(Dispatchers.IO) { (context.contentResolver.openOutputStream(to, "wt") ?: throw CodeException("No se pudo escribir ahí")).use { SafeZip.pack(of(p.id).workspace, it, exclusions(p)) }.also { log.add(EventLog.CODE, "Exportado: ${p.name}, ${it.files} archivos") } }

    suspend fun rename(p: CodeProject, name: String) = dao.update(p.copy(name = name.trim().take(80).ifEmpty { p.name }))
    suspend fun update(p: CodeProject) = dao.update(p)
    suspend fun activate(id: Long) { dao.project(id)?.let { dao.update(it.copy(openedAt = System.currentTimeMillis())); settings.update { s -> s.copy(active = id) }; release(id) } }

    suspend fun delete(p: CodeProject) = withContext(Dispatchers.IO + NonCancellable) {
        dao.deleteProject(p.id); dao.deleteTasks(p.id); dao.deleteNotes(p.id); dao.deletePoints(p.id); dao.deleteRuns(p.id); wipe(p.id); plans.remove(p.id); withContext(Dispatchers.Main) { runCatching { Preview.forget(host(p)) } }
        if (settings.value.active == p.id) { val next = dao.allProjects().firstOrNull()?.id ?: 0; settings.update { it.copy(active = next) } }; log.add(EventLog.CODE, "Proyecto borrado: ${p.name}"); bump()
    }
    private fun wipe(id: Long) { open.remove(id)?.let { (it.index as? AutoCloseable)?.close() }; dir(id).deleteRecursively() }

    // --- Índice ---

    suspend fun reindex(p: CodeProject, progress: (Int) -> Unit = {}): IndexReport = withContext(Dispatchers.IO) { val o = of(p.id); val job = currentCoroutineContext(); o.lock.withLock { Indexer.update(o.workspace, o.index, exclusions(p), alive = { job.isActive }, progress = progress) } }

    // --- Cambios ---

    /** Escribe un grupo de cambios. Comprueba antes que nadie haya tocado los archivos, y si algo falla a mitad lo deja como estaba. */
    suspend fun apply(p: CodeProject, changes: List<FileChange>, label: String): Long = withContext(Dispatchers.IO + NonCancellable) {
        val o = of(p.id); val w = o.workspace
        o.lock.withLock {
            for (c in changes) { val now = w.file(c.path).takeIf { it.isFile }?.let { w.text(c.path, Workspace.MAX_FILE) }; if (now != c.before) throw CodeException("«${c.path}» cambió desde que se preparó este cambio. No se escribió nada") }
            room(changes.sumOf { (it.after?.length ?: 0) * 2L })
            val id = point(p, o, changes.map { it.path }, label)
            try { changes.forEach { c -> keepOriginal(o, c.path); if (c.after == null) w.delete(c.path) else w.write(c.path, c.after!!) } } catch (e: Exception) { put(o, id); dao.deletePoint(id); File(o.points, "$id").deleteRecursively(); throw e }
            changes.forEach { Indexer.one(w, o.index, it.path, exclusions(p)) }; bump(); id
        }
    }

    /** Lo que tú escribes en el editor: sin punto de restauración, porque el editor ya deshace. */
    suspend fun save(p: CodeProject, path: String, text: String) = withContext(Dispatchers.IO + NonCancellable) { val o = of(p.id); o.lock.withLock { keepOriginal(o, path); o.workspace.write(path, text); draft(p.id, path).delete(); Indexer.one(o.workspace, o.index, path, exclusions(p)) }; bump() }
    suspend fun newFile(p: CodeProject, path: String, data: ByteArray = ByteArray(0)) = withContext(Dispatchers.IO) { val o = of(p.id); o.lock.withLock { if (o.workspace.exists(path)) throw CodeException("Ya existe «$path»"); o.workspace.write(path, data); Indexer.one(o.workspace, o.index, path, exclusions(p)) }; bump() }
    suspend fun newFolder(p: CodeProject, path: String) = withContext(Dispatchers.IO) { of(p.id).workspace.mkdir(path); bump() }

    /** Mover, copiar y borrar carpetas enteras. Borrar guarda antes un punto de restauración. */
    suspend fun move(p: CodeProject, from: String, to: String) = tree(p, from) { w -> w.move(from, to) }
    suspend fun copy(p: CodeProject, from: String, to: String) = tree(p, null) { w -> w.copy(from, to) }
    suspend fun remove(p: CodeProject, path: String) = tree(p, path) { w -> w.delete(path) }
    private suspend fun tree(p: CodeProject, touched: String?, work: (Workspace) -> Unit) = withContext(Dispatchers.IO + NonCancellable) {
        val o = of(p.id)
        o.lock.withLock { if (touched != null) { val inside = under(o.workspace, touched); if (inside.isNotEmpty()) { point(p, o, inside, "Antes de mover o borrar ${Paths.name(touched)}"); inside.forEach { keepOriginal(o, it) } } }; work(o.workspace); Indexer.update(o.workspace, o.index, exclusions(p)) }; bump()
    }
    private fun under(w: Workspace, path: String): List<String> { if (!w.isFolder(path)) return listOf(path); val all = ArrayList<String>(); w.walk(null) { if (it.path.startsWith("$path/")) all += it.path }; if (all.size > 3_000) throw CodeException("Son demasiados archivos de una vez (${all.size})"); return all }

    // --- Puntos de restauración ---

    private suspend fun point(p: CodeProject, o: OpenProject, paths: List<String>, label: String): Long {
        val list = paths.distinct(); val id = dao.insert(CodePoint(projectId = p.id, at = System.currentTimeMillis(), label = label.take(120), files = list.joinToString("\n") { (if (o.workspace.file(it).isFile) "" else "+") + it }))
        val d = File(o.points, "$id").also { it.mkdirs() }
        list.forEachIndexed { i, path -> val f = o.workspace.file(path); if (f.isFile) f.copyTo(File(d, "$i"), overwrite = true) }
        // Los toques del editor visual son muchos y pequeños: que no echen a los demás.
        val all = dao.pointsNow(p.id); (all.drop(MAX_POINTS) + all.filter { it.label.startsWith(DESIGN) }.drop(MAX_DESIGN)).distinctBy { it.id }.forEach { old -> dao.deletePoint(old.id); File(o.points, "${old.id}").deleteRecursively() }
        return id
    }
    private suspend fun put(o: OpenProject, id: Long): List<String> { val x = dao.point(id) ?: throw CodeException("Ese punto de restauración ya no existe"); val d = File(o.points, "$id")
        return x.files.lines().mapIndexed { i, l -> if (l.startsWith("+")) l.drop(1).also { if (o.workspace.exists(it)) o.workspace.delete(it) } else { o.workspace.write(l, File(d, "$i").readBytes()); l } } }

    /** Vuelve a ese punto. Antes guarda cómo está ahora, así que restaurar también se puede deshacer. */
    suspend fun restore(p: CodeProject, id: Long): Int = withContext(Dispatchers.IO + NonCancellable) {
        val o = of(p.id); val x = dao.point(id) ?: throw CodeException("Ese punto de restauración ya no existe")
        o.lock.withLock { val paths = x.files.lines().map { it.removePrefix("+") }; point(p, o, paths, "Antes de restaurar «${x.label.take(60)}»"); put(o, id); paths.forEach { Indexer.one(o.workspace, o.index, it, exclusions(p)) }; bump(); log.add(EventLog.CODE, "Restaurados ${paths.size} archivos en ${p.name}"); paths.size }
    }
    suspend fun checkpoint(p: CodeProject, label: String): Long = withContext(Dispatchers.IO) { val o = of(p.id); o.lock.withLock { val c = Sync.status(o.workspace, o.snapshot, exclusions(p), o.hashes); point(p, o, (c.added + c.modified).ifEmpty { throw CodeException("No hay cambios que guardar") }, label) } }

    // --- Comparar con lo original ---

    private fun baseline(id: Long) { val o = of(id); setBase(o, Sync.snapshot(o.workspace)) }
    private fun setBase(o: OpenProject, s: Map<String, String>) { o.base.writeText(s.entries.joinToString("\n") { "${it.value}\t${it.key}" }); o.snapshot = s; o.originals.deleteRecursively() }
    private fun keepOriginal(o: OpenProject, path: String) { val h = o.snapshot[path] ?: return; val f = o.workspace.file(path); if (!f.isFile) return; val to = File(o.originals, h); if (to.exists() || f.length() > Workspace.MAX_FILE) return; val b = f.readBytes(); if (Hash.git(b) == h) { o.originals.mkdirs(); to.writeBytes(b) } }

    suspend fun status(p: CodeProject): Sync.Status = withContext(Dispatchers.IO) { val o = of(p.id); o.lock.withLock { Sync.status(o.workspace, o.snapshot, exclusions(p), o.hashes) } }
    /** Los cambios con su texto anterior. Los archivos que no son texto salen sin contenido. */
    suspend fun changes(p: CodeProject, only: Set<String>? = null): List<FileChange> { val s = status(p); val o = of(p.id)
        return withContext(Dispatchers.IO) { s.all.filter { only == null || it in only }.map { path -> val old = o.snapshot[path]?.let { File(o.originals, it) }?.takeIf { it.exists() }?.readBytes(); val now = o.workspace.file(path).takeIf { it.isFile && it.length() <= Workspace.MAX_TEXT }?.readBytes(); fun t(b: ByteArray?) = b?.let { if (it.take(8_000).any { x -> x == 0.toByte() }) "(archivo binario, ${it.size} bytes)" else it.decodeToString() }
            FileChange(path, if (path in s.added) null else t(old) ?: "(contenido anterior no disponible)", if (path in s.deleted) null else t(now) ?: "(archivo grande)") } } }
    suspend fun discard(p: CodeProject, path: String) = withContext(Dispatchers.IO + NonCancellable) { val o = of(p.id); o.lock.withLock { val h = o.snapshot[path]; val f = h?.let { File(o.originals, it) }; if (h != null && f?.exists() != true) throw CodeException("No guardo el contenido original de «$path»"); point(p, o, listOf(path), "Antes de descartar ${Paths.name(path)}"); if (h == null) o.workspace.delete(path) else o.workspace.write(path, f!!.readBytes()); Indexer.one(o.workspace, o.index, path, exclusions(p)) }; bump() }

    /** Tras publicar: lo publicado pasa a ser lo original. */
    suspend fun published(p: CodeProject, commit: String, branch: String, paths: List<String>): CodeProject = withContext(Dispatchers.IO + NonCancellable) { val o = of(p.id); o.lock.withLock { val s = LinkedHashMap(o.snapshot); paths.forEach { x -> val f = o.workspace.file(x); if (f.isFile) s[x] = Hash.git(f.readBytes()) else s.remove(x) }; setBase(o, s) }; p.copy(baseCommit = commit, branch = branch).also { dao.update(it); bump() } }

    /** Une un proyecto local a un repositorio recién creado: todo cuenta como nuevo. */
    suspend fun detach(p: CodeProject) = withContext(Dispatchers.IO) { val o = of(p.id); o.lock.withLock { setBase(o, emptyMap()) }; dao.update(p); bump() }

    /** Trae lo nuevo de GitHub. Si un archivo cambió en los dos lados no toca nada y devuelve cuáles, para que elijas: [mineWins] dice, por archivo, si se queda el tuyo. */
    suspend fun pull(p: CodeProject, remote: List<TreeEntry>, commit: String, mineWins: Map<String, Boolean> = emptyMap(), blob: suspend (String) -> ByteArray): Triple<CodeProject, Int, List<String>> = withContext(Dispatchers.IO) {
        val o = of(p.id); val scope = if (p.self) remote.filter { it.path.startsWith("nexus-os/") || it.path.startsWith(".github/") } else remote; val mine = status(p).all.toSet(); val conflict = ArrayList<String>(); val fresh = ArrayList<Pair<String, ByteArray>>()
        val need = scope.filter { Paths.ok(it.path) && it.size <= Workspace.MAX_FILE && o.snapshot[it.path] != it.sha }; if (need.size > 300) throw CodeException("Cambiaron ${need.size} archivos: importa el repositorio de nuevo")
        for (e in need) if (e.path in mine) { val here = o.workspace.file(e.path).takeIf { it.isFile }?.let { Hash.git(it.readBytes()) }; if (here != e.sha) when (mineWins[e.path]) { null -> conflict += e.path; false -> fresh += e.path to blob(e.sha); true -> Unit } } else fresh += e.path to blob(e.sha)
        if (conflict.isNotEmpty()) return@withContext Triple(p, 0, conflict)
        val gone = o.snapshot.keys - scope.map { it.path }.toSet(); val there = scope.associate { it.path to it.sha }
        withContext(NonCancellable) { o.lock.withLock { val del = gone.filter { it !in mine && o.workspace.exists(it) }; point(p, o, fresh.map { it.first } + del, "Antes de sincronizar"); fresh.forEach { (x, b) -> o.workspace.write(x, b) }; del.forEach(o.workspace::delete); val old = o.originals.listFiles().orEmpty().associate { it.name to it.readBytes() }; setBase(o, there); o.originals.mkdirs(); mine.forEach { x -> there[x]?.let { h -> old[h]?.let { File(o.originals, h).writeBytes(it) } } }; Indexer.update(o.workspace, o.index, exclusions(p)) } }
        Triple(p.copy(baseCommit = commit).also { dao.update(it); bump() }, fresh.size, conflict)
    }

    // --- Borradores ---

    fun draft(id: Long, path: String) = File(of(id).drafts, Hash.of(path).take(24))
    /** Lo que estabas escribiendo si la aplicación se cerró sin guardar. */
    suspend fun recovered(id: Long, path: String): String? = withContext(Dispatchers.IO) { draft(id, path).takeIf { it.exists() }?.readText()?.takeIf { it != runCatching { of(id).workspace.text(path) }.getOrNull() } }
    suspend fun keepDraft(id: Long, path: String, text: String?) = withContext(Dispatchers.IO) { val f = draft(id, path); if (text == null) f.delete() else { f.parentFile!!.mkdirs(); f.writeText(text) }; Unit }

    // --- Memoria del proyecto ---

    suspend fun note(p: CodeProject, kind: NoteKind, text: String) { val t = com.nexus.os.core.code.CodeRedactor.redact(text.trim()).take(600); if (t.isNotEmpty() && dao.notesNow(p.id).none { it.kind == kind.name && it.text == t }) dao.insert(CodeNote(projectId = p.id, kind = kind.name, text = t, at = System.currentTimeMillis())) }
    suspend fun notes(id: Long): List<ProjectNote> = dao.notesNow(id).mapNotNull { n -> NoteKind.entries.firstOrNull { it.name == n.kind }?.let { ProjectNote(it, n.text, n.at) } }

    fun facts(p: CodeProject): String { val o = of(p.id); val files = o.index.files(); if (files.isEmpty()) return ""; val langs = files.groupBy { it.lang }.filterKeys { it != Lang.TEXT }.entries.sortedByDescending { e -> e.value.sumOf { it.lines } }.take(5).joinToString { "${it.key.label} (${it.value.sumOf { f -> f.lines }} líneas)" }
        val deps = files.filter { Paths.name(it.path).lowercase() in Dependencies.FILES }.flatMap { f -> runCatching { Dependencies.of(f.path, o.workspace.text(f.path)) }.getOrDefault(emptyList()) }.map { it.name }.distinct()
        return "- Tecnologías: $langs\n- Archivos: ${files.size}\n- Entrada: ${files.filter { it.entry && !it.test }.take(4).joinToString { it.path }.ifEmpty { "sin identificar" }}\n- Pruebas: ${files.count { it.test }} archivos" + (if (deps.isEmpty()) "" else "\n- Dependencias: ${deps.take(25).joinToString()}") + if (p.repo.isEmpty()) "" else "\n- Repositorio: ${p.repo}, rama ${p.branch}" }

    /** Prepara los documentos de continuidad. No escribe: devuelve los cambios para que los apruebes. */
    suspend fun docs(p: CodeProject): List<FileChange> = withContext(Dispatchers.IO) { val w = of(p.id).workspace; ContinuityDocs.build(p.name, notes(p.id), facts(p), ProjectMap.text(of(p.id).index, 900)) { w.textOrNull(it) }.map { (f, t) -> FileChange(f, w.textOrNull(f), t) } }

    companion object { private const val MAX_POINTS = 60; private const val MAX_DESIGN = 30; const val DESIGN = "Diseño: " }
}
