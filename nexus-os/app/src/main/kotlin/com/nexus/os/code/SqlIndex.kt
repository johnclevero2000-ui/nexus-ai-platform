package com.nexus.os.code

import android.database.sqlite.SQLiteDatabase
import com.nexus.os.core.code.CodeIndex
import com.nexus.os.core.code.FileInfo
import com.nexus.os.core.code.Outline
import com.nexus.os.core.code.Symbol
import com.nexus.os.core.code.SymbolKind
import java.io.File

/** El índice de un proyecto, en su propia base de datos SQLite con búsqueda de texto. Se puede borrar: se vuelve a crear leyendo los archivos. */
class SqlIndex(file: File) : CodeIndex, AutoCloseable {
    private val db: SQLiteDatabase = open(file)
    @Volatile private var cached: List<FileInfo>? = null
    private var byPath: Map<String, FileInfo>? = null

    private fun open(f: File): SQLiteDatabase {
        f.parentFile?.mkdirs()
        val d = runCatching { SQLiteDatabase.openOrCreateDatabase(f, null) }.getOrElse { SQLiteDatabase.deleteDatabase(f); SQLiteDatabase.openOrCreateDatabase(f, null) }
        d.enableWriteAheadLogging()
        if (d.version != VERSION) {
            for (t in listOf("files", "symbols", "imports", "words")) d.execSQL("DROP TABLE IF EXISTS $t")
            d.execSQL("CREATE TABLE files (id INTEGER PRIMARY KEY, path TEXT NOT NULL UNIQUE, size INTEGER, modified INTEGER, hash TEXT, lines INTEGER, entry INTEGER, test INTEGER)")
            d.execSQL("CREATE TABLE symbols (file INTEGER, name TEXT COLLATE NOCASE, kind TEXT, line INTEGER, last INTEGER, signature TEXT, parent TEXT)"); d.execSQL("CREATE INDEX s_file ON symbols(file)"); d.execSQL("CREATE INDEX s_name ON symbols(name)")
            d.execSQL("CREATE TABLE imports (file INTEGER, what TEXT, tail TEXT)"); d.execSQL("CREATE INDEX i_file ON imports(file)"); d.execSQL("CREATE INDEX i_tail ON imports(tail)")
            d.execSQL("CREATE VIRTUAL TABLE words USING fts4(text)")
            d.version = VERSION
        }
        return d
    }

    @Synchronized private fun load(): List<FileInfo> = cached ?: db.rawQuery("SELECT path,size,modified,hash,lines,entry,test FROM files ORDER BY path", null).use { c -> buildList { while (c.moveToNext()) add(FileInfo(c.getString(0), c.getLong(1), c.getLong(2), c.getString(3), c.getInt(4), c.getInt(5) == 1, c.getInt(6) == 1)) } }.also { l -> cached = l; byPath = l.associateBy { it.path } }
    @Synchronized private fun dirty() { cached = null; byPath = null }
    override fun files() = load()
    @Synchronized override fun file(path: String): FileInfo? { load(); return byPath!![path] }
    private fun id(path: String): Long? = db.rawQuery("SELECT id FROM files WHERE path = ?", arrayOf(path)).use { if (it.moveToFirst()) it.getLong(0) else null }

    override fun put(f: FileInfo, o: Outline) { batch {
        id(f.path)?.let(::drop)
        db.compileStatement("INSERT INTO files (path,size,modified,hash,lines,entry,test) VALUES (?,?,?,?,?,?,?)").use { s ->
            s.bindString(1, f.path); s.bindLong(2, f.size); s.bindLong(3, f.modified); s.bindString(4, f.hash); s.bindLong(5, f.lines.toLong()); s.bindLong(6, if (f.entry) 1 else 0); s.bindLong(7, if (f.test) 1 else 0)
            val id = s.executeInsert()
            if (o.symbols.isNotEmpty()) db.compileStatement("INSERT INTO symbols VALUES (?,?,?,?,?,?,?)").use { x -> for (y in o.symbols) { x.bindLong(1, id); x.bindString(2, y.name); x.bindString(3, y.kind.name); x.bindLong(4, y.line.toLong()); x.bindLong(5, y.end.toLong()); x.bindString(6, y.signature); x.bindString(7, y.parent); x.executeInsert() } }
            if (o.imports.isNotEmpty()) db.compileStatement("INSERT INTO imports VALUES (?,?,?)").use { x -> for (y in o.imports) { x.bindLong(1, id); x.bindString(2, y); x.bindString(3, y.substringAfterLast('/').substringAfterLast('.', y.substringAfterLast('/')).ifEmpty { y }.let { t -> if (Regex("\\.(js|ts|css|html|dart|h|py|sh)$").containsMatchIn(y)) y.substringAfterLast('/') else t }); x.executeInsert() } }
            db.compileStatement("INSERT INTO words (docid,text) VALUES (?,?)").use { x -> x.bindLong(1, id); x.bindString(2, o.words.joinToString(" ")); x.executeInsert() }
        }
    } }

    private fun drop(id: Long) { val a = arrayOf<Any>(id); for (q in listOf("DELETE FROM symbols WHERE file = ?", "DELETE FROM imports WHERE file = ?", "DELETE FROM words WHERE docid = ?", "DELETE FROM files WHERE id = ?")) db.execSQL(q, a) }
    override fun touch(path: String, size: Long, modified: Long) { db.execSQL("UPDATE files SET size = ?, modified = ? WHERE path = ?", arrayOf<Any>(size, modified, path)); dirty() }
    override fun remove(paths: List<String>) { batch { paths.forEach { p -> id(p)?.let(::drop) }; dirty() } }

    private fun symbols(sql: String, vararg a: String): List<Pair<String, Symbol>> = db.rawQuery("SELECT f.path, s.name, s.kind, s.line, s.last, s.signature, s.parent FROM symbols s JOIN files f ON f.id = s.file $sql", a).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to Symbol(c.getString(1), SymbolKind.valueOf(c.getString(2)), c.getInt(3), c.getInt(4), c.getString(5), c.getString(6))) } }
    override fun symbols(path: String) = symbols("WHERE f.path = ? ORDER BY s.line", path).map { it.second }
    override fun find(name: String, exact: Boolean, limit: Int) = if (exact) symbols("WHERE s.name = ? COLLATE BINARY LIMIT $limit", name) else symbols("WHERE s.name LIKE ? ESCAPE '!' ORDER BY length(s.name) LIMIT $limit", "%" + name.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%")
    override fun containing(word: String, limit: Int): List<String> { val w = word.filter { it.isLetterOrDigit() }; if (w.isEmpty()) return emptyList(); return paths("SELECT f.path FROM words w JOIN files f ON f.id = w.docid WHERE w.text MATCH ? LIMIT $limit", "\"$w\"") }
    override fun imports(path: String) = paths("SELECT i.what FROM imports i JOIN files f ON f.id = i.file WHERE f.path = ?", path)
    override fun importing(suffix: String, limit: Int) = paths("SELECT DISTINCT f.path FROM imports i JOIN files f ON f.id = i.file WHERE i.tail = ? LIMIT $limit", suffix)
    private fun paths(sql: String, vararg a: String): List<String> = db.rawQuery(sql, a).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    override fun <T> batch(work: () -> T): T {
        if (db.inTransaction()) return work()
        db.beginTransactionNonExclusive()
        try { return work().also { db.setTransactionSuccessful() } } finally { db.endTransaction(); dirty() }
    }
    override fun close() = db.close()
    companion object { private const val VERSION = 1 }
}
