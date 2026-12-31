package com.nexus.os.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Separa memorias y permisos. Los especialistas de un proyecto nunca ven nada de otro. */
@Entity(tableName = "agent_projects")
data class AgentProject(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, /** Recursos permitidos. Vacío = los de fábrica. */ val grants: String = "", val createdAt: Long) {
    /** Identificador que usa el núcleo: nunca el nombre que escribiste. */
    val key get() = "p$id"
}

@Entity(tableName = "agent_tasks", indices = [Index("projectId"), Index("at")])
data class AgentTask(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val projectId: Long, val at: Long, val question: String, val mode: String,
    /** Especialistas en orden, separados por comas. */
    val team: String, val status: String, val model: String = "", val answer: String = "", val problem: String = "", val capMicros: Long = 0, val spentMicros: Long = 0,
    /** Lo que se hizo de verdad a partir de la respuesta, una línea por acción y con su resultado. */
    @ColumnInfo(defaultValue = "") val actions: String = "",
)

/** Una reserva de saldo: una petición como mucho. Mientras no haya un coste confirmado cuenta por su máximo. */
@Entity(tableName = "agent_charges", indices = [Index("taskId"), Index("status")])
data class AgentCharge(@PrimaryKey val id: String, val taskId: Long, val step: Int, val agent: String, val model: String, /** Tarifa fijada, en USD por millón de tokens. */ val inPerM: Double, val outPerM: Double, val maxOutput: Int, val maxMicros: Long, val costMicros: Long = 0, val status: String, val at: Long)

/** Privada de un especialista dentro de un proyecto. */
@Entity(tableName = "agent_memories", indices = [Index("projectId", "agent")])
data class AgentMemory(@PrimaryKey(autoGenerate = true) val id: Long = 0, val projectId: Long, val agent: String, val text: String, val pinned: Boolean = false, val at: Long)

/** Permiso para que otro especialista del mismo proyecto vea un recuerdo concreto. */
@Entity(tableName = "agent_shares", primaryKeys = ["memoryId", "agent"], foreignKeys = [ForeignKey(AgentMemory::class, ["id"], ["memoryId"], onDelete = ForeignKey.CASCADE)])
data class AgentShare(val memoryId: Long, val agent: String)

@Dao
interface AgentDao {
    @Insert suspend fun insert(p: AgentProject): Long
    @Update suspend fun update(p: AgentProject)
    @Query("SELECT * FROM agent_projects ORDER BY id") fun projects(): Flow<List<AgentProject>>
    @Query("SELECT * FROM agent_projects ORDER BY id") suspend fun allProjects(): List<AgentProject>
    @Query("SELECT * FROM agent_projects WHERE id = :id") suspend fun project(id: Long): AgentProject?
    @Query("DELETE FROM agent_projects WHERE id = :id") suspend fun deleteProject(id: Long)
    @Query("DELETE FROM agent_memories WHERE projectId = :id") suspend fun deleteMemoriesOf(id: Long)
    @Query("DELETE FROM agent_tasks WHERE projectId = :id") suspend fun deleteTasksOf(id: Long)

    @Insert suspend fun insert(t: AgentTask): Long
    @Query("SELECT * FROM agent_tasks WHERE projectId = :project ORDER BY id DESC LIMIT 100") fun tasks(project: Long): Flow<List<AgentTask>>
    @Query("SELECT * FROM agent_tasks WHERE id = :id") suspend fun task(id: Long): AgentTask?
    @Query("SELECT * FROM agent_tasks ORDER BY id DESC LIMIT 1") suspend fun lastTask(): AgentTask?
    @Query("UPDATE agent_tasks SET status = :status, problem = :problem WHERE id = :id") suspend fun status(id: Long, status: String, problem: String = "")
    @Query("UPDATE agent_tasks SET status = :status, answer = :answer, problem = :problem WHERE id = :id") suspend fun finish(id: Long, status: String, answer: String, problem: String)
    @Query("UPDATE agent_tasks SET model = :model WHERE id = :id") suspend fun model(id: Long, model: String)
    @Query("UPDATE agent_tasks SET spentMicros = spentMicros + :micros WHERE id = :id") suspend fun spent(id: Long, micros: Long)
    @Query("UPDATE agent_tasks SET actions = CASE WHEN actions = '' THEN :line ELSE actions || char(10) || :line END WHERE id = :id") suspend fun action(id: Long, line: String)
    @Query("UPDATE agent_tasks SET status = 'INTERRUPTED', problem = :why WHERE status IN ('PREPARING','WAITING','RUNNING')") suspend fun interrupt(why: String)
    @Query("DELETE FROM agent_tasks WHERE id = :id") suspend fun deleteTask(id: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(c: AgentCharge)
    @Query("SELECT * FROM agent_charges WHERE id = :id") suspend fun charge(id: String): AgentCharge?
    @Query("SELECT * FROM agent_charges WHERE taskId = :task ORDER BY at, step") suspend fun charges(task: Long): List<AgentCharge>
    @Query("SELECT * FROM agent_charges WHERE status = 'REVIEW' ORDER BY at DESC") fun toReview(): Flow<List<AgentCharge>>
    /** Solo cambia si sigue en el estado esperado: nadie concilia dos veces la misma reserva. */
    @Query("UPDATE agent_charges SET status = :to, costMicros = :cost WHERE id = :id AND status = :from") suspend fun move(id: String, from: String, to: String, cost: Long = 0): Int
    @Query("UPDATE agent_charges SET status = 'RELEASED' WHERE status = 'RESERVED'") suspend fun releaseUnsent(): Int
    @Query("UPDATE agent_charges SET status = 'REVIEW' WHERE status = 'SENT'") suspend fun reviewUncertain(): Int
    @Query("SELECT COALESCE(SUM(maxMicros), 0) FROM agent_charges WHERE status IN ('RESERVED','SENT','REVIEW') AND at >= :since") suspend fun heldSince(since: Long): Long

    @Insert suspend fun insert(m: AgentMemory): Long
    @Update suspend fun update(m: AgentMemory)
    @Query("SELECT * FROM agent_memories WHERE projectId = :project ORDER BY agent, pinned DESC, id DESC") fun memories(project: Long): Flow<List<AgentMemory>>
    @Query("SELECT * FROM agent_memories WHERE id = :id") suspend fun memory(id: Long): AgentMemory?
    @Query("SELECT * FROM agent_memories") suspend fun allMemories(): List<AgentMemory>
    /** Lo propio y lo que otro compartió con él, siempre dentro del mismo proyecto. */
    @Query("SELECT * FROM agent_memories WHERE projectId = :project AND (agent = :agent OR id IN (SELECT memoryId FROM agent_shares WHERE agent = :agent)) ORDER BY pinned DESC, id DESC") suspend fun visible(project: Long, agent: String): List<AgentMemory>
    @Query("DELETE FROM agent_memories WHERE id = :id") suspend fun deleteMemory(id: Long)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(s: AgentShare)
    @Query("DELETE FROM agent_shares WHERE memoryId = :id") suspend fun unshare(id: Long)
    @Query("SELECT s.* FROM agent_shares s JOIN agent_memories m ON m.id = s.memoryId WHERE m.projectId = :project") fun shares(project: Long): Flow<List<AgentShare>>
}
