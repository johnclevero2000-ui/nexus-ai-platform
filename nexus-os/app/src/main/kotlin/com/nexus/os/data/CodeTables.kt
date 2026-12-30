package com.nexus.os.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Un proyecto de NEXUS CODE. Sus archivos están en la carpeta privada de la aplicación; aquí, solo sus datos. */
@Entity(tableName = "code_projects")
data class CodeProject(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: String,
    /** «usuario/proyecto» en GitHub, o vacío. */
    val repo: String = "",
    val branch: String = "",
    /** Rama desde la que se trabaja: a ella apuntan los pull requests. */
    val baseBranch: String = "",
    /** Último commit con el que se sincronizó. */
    val baseCommit: String = "",
    /** El código lo escribió otra persona: todo lo que se ejecute se pregunta. */
    val external: Boolean = false,
    /** Es el código de la propia NEXUS OS. */
    val self: Boolean = false,
    val permissions: String = "",
    val exclusions: String = "",
    val license: String = "",
    val createdAt: Long,
    val openedAt: Long,
)

@Entity(tableName = "code_tasks", indices = [Index("projectId")])
data class CodeTask(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long, val goal: String, val mode: String, val status: String,
    /** Estado completo, para poder retomarla. */
    val json: String,
    val createdAt: Long, val updatedAt: Long, val tokensIn: Int = 0, val tokensOut: Int = 0, val costUsd: Double = 0.0, val savedPercent: Int? = null,
)

@Entity(tableName = "code_notes", indices = [Index("projectId")])
data class CodeNote(@PrimaryKey(autoGenerate = true) val id: Long = 0, val projectId: Long, val kind: String, val text: String, val at: Long)

/** Punto de restauración. El contenido anterior de cada archivo está en la carpeta «points». */
@Entity(tableName = "code_points", indices = [Index("projectId")])
data class CodePoint(@PrimaryKey(autoGenerate = true) val id: Long = 0, val projectId: Long, val at: Long, val label: String, /** Una ruta por línea; las que no existían empiezan por «+». */ val files: String)

@Entity(tableName = "code_runs", indices = [Index("projectId")])
data class CodeRun(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long, val at: Long,
    /** ORDEN, PRUEBAS o COMPILACION. */
    val kind: String, val title: String,
    /** Null mientras sigue en marcha. */
    val ok: Boolean?, val detail: String, val seconds: Int = 0, val passed: Int? = null, val failed: Int? = null, val remoteId: Long = 0, val url: String = "",
)

@Dao
interface CodeDao {
    @Insert suspend fun insert(p: CodeProject): Long
    @Update suspend fun update(p: CodeProject)
    @Query("SELECT * FROM code_projects ORDER BY openedAt DESC") fun projects(): Flow<List<CodeProject>>
    @Query("SELECT * FROM code_projects ORDER BY openedAt DESC") suspend fun allProjects(): List<CodeProject>
    @Query("SELECT * FROM code_projects WHERE id = :id") suspend fun project(id: Long): CodeProject?
    @Query("SELECT * FROM code_projects WHERE id = :id") fun projectFlow(id: Long): Flow<CodeProject?>
    @Query("DELETE FROM code_projects WHERE id = :id") suspend fun deleteProject(id: Long)
    @Query("DELETE FROM code_tasks WHERE projectId = :id") suspend fun deleteTasks(id: Long)
    @Query("DELETE FROM code_notes WHERE projectId = :id") suspend fun deleteNotes(id: Long)
    @Query("DELETE FROM code_points WHERE projectId = :id") suspend fun deletePoints(id: Long)
    @Query("DELETE FROM code_runs WHERE projectId = :id") suspend fun deleteRuns(id: Long)

    @Insert suspend fun insert(t: CodeTask): Long
    @Query("UPDATE code_tasks SET status = :status, json = :json, updatedAt = :at, tokensIn = :tin, tokensOut = :tout, costUsd = :cost, savedPercent = :saved WHERE id = :id")
    suspend fun saveTask(id: Long, status: String, json: String, at: Long, tin: Int, tout: Int, cost: Double, saved: Int?)
    @Query("SELECT * FROM code_tasks WHERE id = :id") suspend fun task(id: Long): CodeTask?
    @Query("SELECT * FROM code_tasks WHERE id = :id") fun taskFlow(id: Long): Flow<CodeTask?>
    @Query("SELECT * FROM code_tasks WHERE projectId = :project ORDER BY id DESC LIMIT 100") fun tasks(project: Long): Flow<List<CodeTask>>
    @Query("SELECT * FROM code_tasks ORDER BY id DESC LIMIT 1") suspend fun lastTask(): CodeTask?
    @Query("SELECT * FROM code_tasks WHERE status NOT IN ('DONE','ERROR','CANCELLED')") suspend fun openTasks(): List<CodeTask>
    @Query("DELETE FROM code_tasks WHERE id = :id") suspend fun deleteTask(id: Long)

    @Insert suspend fun insert(n: CodeNote): Long
    @Query("UPDATE code_notes SET text = :text WHERE id = :id") suspend fun editNote(id: Long, text: String)
    @Query("SELECT * FROM code_notes WHERE projectId = :project ORDER BY at DESC") fun notes(project: Long): Flow<List<CodeNote>>
    @Query("SELECT * FROM code_notes WHERE projectId = :project ORDER BY at DESC") suspend fun notesNow(project: Long): List<CodeNote>
    @Query("DELETE FROM code_notes WHERE id = :id") suspend fun deleteNote(id: Long)

    @Insert suspend fun insert(p: CodePoint): Long
    @Query("SELECT * FROM code_points WHERE projectId = :project ORDER BY id DESC") fun points(project: Long): Flow<List<CodePoint>>
    @Query("SELECT * FROM code_points WHERE projectId = :project ORDER BY id DESC") suspend fun pointsNow(project: Long): List<CodePoint>
    @Query("SELECT * FROM code_points WHERE id = :id") suspend fun point(id: Long): CodePoint?
    @Query("DELETE FROM code_points WHERE id = :id") suspend fun deletePoint(id: Long)

    @Insert suspend fun insert(r: CodeRun): Long
    @Update suspend fun update(r: CodeRun)
    @Query("SELECT * FROM code_runs WHERE projectId = :project ORDER BY id DESC LIMIT 60") fun runs(project: Long): Flow<List<CodeRun>>
    @Query("SELECT * FROM code_runs WHERE projectId = :project ORDER BY id DESC LIMIT 60") suspend fun runsNow(project: Long): List<CodeRun>
}
