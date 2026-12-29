package com.nexus.os.data

import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "conversations")
data class Conversation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val updatedAt: Long,
    /** Resumen acumulado de los mensajes hasta [summarizedUpTo], incluido. */
    val summary: String? = null,
    val summarizedUpTo: Long = 0,
)

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(Conversation::class, ["id"], ["conversationId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("conversationId")],
)
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    /** "user" o "assistant". */
    val role: String,
    val text: String,
    val createdAt: Long,
    /** De dónde salió la respuesta: "local", "caché", "agente", "error" o el id del modelo. */
    val source: String = "",
)

@Entity(tableName = "memories")
data class Memory(@PrimaryKey(autoGenerate = true) val id: Long = 0, val text: String, val createdAt: Long)

@Entity(tableName = "usage", indices = [Index("at")])
data class Usage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val model: String,
    val role: String,
    val promptTokens: Int,
    val completionTokens: Int,
    val costUsd: Double,
    val estimated: Boolean,
)

data class UsageTotal(val costUsd: Double, val promptTokens: Long, val completionTokens: Long, val requests: Int)
data class ModelUsage(val model: String, val costUsd: Double, val tokens: Long, val requests: Int)

@Entity(tableName = "cache")
data class CacheEntry(@PrimaryKey val key: String, val text: String, val model: String, val createdAt: Long)

@Entity(tableName = "reminders")
data class Reminder(@PrimaryKey(autoGenerate = true) val id: Long = 0, val text: String, val at: Long, val done: Boolean = false)

@Entity(tableName = "routines")
data class Routine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val minuteOfDay: Int,
    /** Bit 0 = lunes … bit 6 = domingo. */
    val days: Int,
    /** Una orden local por línea. */
    val commands: String,
    val enabled: Boolean = true,
    val lastRun: Long? = null,
    val lastResult: String? = null,
)

@Entity(tableName = "log", indices = [Index("at")])
data class LogEvent(@PrimaryKey(autoGenerate = true) val id: Long = 0, val at: Long, val kind: String, val text: String)

/** Una tarea del agente, con lo que costó en dinero, tiempo y batería. */
@Entity(tableName = "tasks", indices = [Index("at")])
data class TaskRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val task: String,
    /** "completada", "sin comprobar", "necesita ayuda" o "detenida". */
    val status: String,
    val result: String,
    /** Un paso por línea. */
    val steps: String,
    val seconds: Int,
    val tokens: Int,
    val costUsd: Double,
    /** Carga usada en mAh; null si estaba cargando o el teléfono no la mide. */
    val batteryMah: Double?,
)

/** Informe de una investigación, con sus fuentes en JSON y lo que no cuadró al comprobarlo. */
@Entity(tableName = "reports", indices = [Index("at")])
data class Report(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val topic: String,
    val title: String,
    val markdown: String,
    val sources: String,
    val notes: String,
    /** Vacío si se hizo sin IA. */
    val model: String,
    val engines: String,
    val seconds: Int,
    val tokens: Int,
    val costUsd: Double,
)

@Dao
interface NexusDao {
    // Informes
    @Insert suspend fun insert(r: Report): Long
    @Query("SELECT * FROM reports ORDER BY id DESC") fun reports(): Flow<List<Report>>
    @Query("DELETE FROM reports WHERE id = :id") suspend fun deleteReport(id: Long)

    // Tareas
    @Insert suspend fun insert(t: TaskRecord): Long
    @Query("SELECT * FROM tasks ORDER BY id DESC LIMIT 200") fun tasks(): Flow<List<TaskRecord>>
    @Query("SELECT * FROM tasks ORDER BY id DESC LIMIT 1") suspend fun lastTask(): TaskRecord?
    @Query("SELECT COALESCE(SUM(promptTokens + completionTokens),0) FROM usage WHERE at >= :since") suspend fun tokensSince(since: Long): Int
    @Query("SELECT COUNT(*) FROM messages WHERE role = 'assistant' AND source IN ('local','caché') AND createdAt >= :since") fun freeAnswersSince(since: Long): Flow<Int>

    // Copia de seguridad
    @Query("SELECT * FROM conversations ORDER BY id") suspend fun allConversations(): List<Conversation>
    @Query("SELECT * FROM messages ORDER BY id") suspend fun allMessages(): List<Message>
    @Query("SELECT * FROM routines ORDER BY id") suspend fun allRoutines(): List<Routine>

    // Conversaciones
    @Insert suspend fun insert(c: Conversation): Long
    @Query("SELECT * FROM conversations WHERE id = :id") suspend fun conversation(id: Long): Conversation?
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC") fun conversations(): Flow<List<Conversation>>
    @Query("UPDATE conversations SET updatedAt = :at WHERE id = :id") suspend fun touch(id: Long, at: Long)
    @Query("UPDATE conversations SET summary = :summary, summarizedUpTo = :upTo WHERE id = :id") suspend fun setSummary(id: Long, summary: String, upTo: Long)
    @Query("DELETE FROM conversations WHERE id = :id") suspend fun deleteConversation(id: Long)
    @Insert suspend fun insert(m: Message): Long
    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY id") fun messages(id: Long): Flow<List<Message>>
    @Query("SELECT * FROM messages WHERE conversationId = :id AND id > :after ORDER BY id") suspend fun messagesAfter(id: Long, after: Long): List<Message>

    @Transaction
    suspend fun add(m: Message): Long = insert(m).also { touch(m.conversationId, m.createdAt) }

    // Memoria
    @Insert suspend fun insert(m: Memory): Long
    @Query("SELECT * FROM memories ORDER BY id DESC") fun memories(): Flow<List<Memory>>
    @Query("SELECT * FROM memories ORDER BY id DESC") suspend fun allMemories(): List<Memory>
    @Query("DELETE FROM memories WHERE id = :id") suspend fun deleteMemory(id: Long)

    // Consumo
    @Insert suspend fun insert(u: Usage)
    @Query("SELECT COALESCE(SUM(costUsd),0) AS costUsd, COALESCE(SUM(promptTokens),0) AS promptTokens, COALESCE(SUM(completionTokens),0) AS completionTokens, COUNT(*) AS requests FROM usage WHERE at >= :since")
    fun usageSince(since: Long): Flow<UsageTotal>
    @Query("SELECT COALESCE(SUM(costUsd),0) FROM usage WHERE at >= :since") suspend fun costSince(since: Long): Double
    @Query("SELECT model, SUM(costUsd) AS costUsd, SUM(promptTokens + completionTokens) AS tokens, COUNT(*) AS requests FROM usage WHERE at >= :since GROUP BY model ORDER BY costUsd DESC")
    fun usageByModel(since: Long): Flow<List<ModelUsage>>

    // Caché
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(c: CacheEntry)
    @Query("SELECT * FROM cache WHERE `key` = :key AND createdAt >= :since") suspend fun cached(key: String, since: Long): CacheEntry?
    @Query("DELETE FROM cache WHERE createdAt < :before") suspend fun pruneCache(before: Long)
    @Query("SELECT COUNT(*) FROM cache") fun cacheSize(): Flow<Int>

    // Recordatorios
    @Insert suspend fun insert(r: Reminder): Long
    @Query("SELECT * FROM reminders WHERE done = 0 ORDER BY at") fun pendingReminders(): Flow<List<Reminder>>
    @Query("SELECT * FROM reminders WHERE done = 0 ORDER BY at") suspend fun pendingRemindersNow(): List<Reminder>
    @Query("SELECT * FROM reminders WHERE id = :id") suspend fun reminder(id: Long): Reminder?
    @Query("UPDATE reminders SET done = 1 WHERE id = :id") suspend fun completeReminder(id: Long)
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun deleteReminder(id: Long)

    // Rutinas
    @Insert suspend fun insert(r: Routine): Long
    @Update suspend fun update(r: Routine)
    @Query("SELECT * FROM routines ORDER BY minuteOfDay") fun routines(): Flow<List<Routine>>
    @Query("SELECT * FROM routines WHERE id = :id") suspend fun routine(id: Long): Routine?
    @Query("UPDATE routines SET lastRun = :at, lastResult = :result WHERE id = :id") suspend fun routineRan(id: Long, at: Long, result: String)
    @Query("DELETE FROM routines WHERE id = :id") suspend fun deleteRoutine(id: Long)

    // Registro
    @Insert suspend fun insert(e: LogEvent)
    @Query("SELECT * FROM log ORDER BY id DESC LIMIT 300") fun log(): Flow<List<LogEvent>>
    @Query("DELETE FROM log WHERE at < :before") suspend fun pruneLog(before: Long)
    @Query("DELETE FROM log") suspend fun clearLog()
}

@Database(
    entities = [Conversation::class, Message::class, Memory::class, Usage::class, CacheEntry::class, Reminder::class, Routine::class, LogEvent::class, TaskRecord::class, Report::class],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class NexusDatabase : RoomDatabase() {
    abstract fun dao(): NexusDao
}
