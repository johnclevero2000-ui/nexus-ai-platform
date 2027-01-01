package com.nexus.os.automation

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nexus.os.Channels
import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.command.Schedule
import com.nexus.os.data.EventLog
import com.nexus.os.data.NexusDao
import com.nexus.os.data.Routine
import com.nexus.os.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Rutinas programadas con WorkManager. Solo aceptan órdenes locales: una rutina nunca lanza el agente ni gasta tokens
 * mientras no estás mirando.
 */
class Routines(private val context: Context, private val dao: NexusDao) {
    private val work get() = WorkManager.getInstance(context)

    suspend fun save(r: Routine): Routine {
        val saved = if (r.id == 0L) r.copy(id = dao.insert(r)) else r.also { dao.update(it) }
        schedule(saved)
        return saved
    }

    suspend fun delete(id: Long) { work.cancelUniqueWork(name(id)); dao.deleteRoutine(id) }

    fun schedule(r: Routine) = enqueue(r, ExistingWorkPolicy.REPLACE)

    private fun enqueue(r: Routine, policy: ExistingWorkPolicy) {
        val next = next(r, LocalDateTime.now())
        if (!r.enabled || next == null) { work.cancelUniqueWork(name(r.id)); return }
        val delay = Duration.between(LocalDateTime.now(), next).toMillis().coerceAtLeast(0)
        work.enqueueUniqueWork(name(r.id), policy, OneTimeWorkRequestBuilder<RoutineWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).setInputData(workDataOf(ID to r.id)).build())
    }

    /** Desde la propia ejecución: deja la siguiente esperando a que esta termine. No depende de que la aplicación siga viva después. */
    suspend fun chain(r: Routine) { if (!waiting(name(r.id))) enqueue(r, ExistingWorkPolicy.APPEND_OR_REPLACE) }
    private suspend fun waiting(name: String) = work.getWorkInfosForUniqueWorkFlow(name).first().any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }

    /** Al abrir la aplicación o reiniciar: ninguna rutina encendida se queda sin su próxima vez. [moved]: cambió la hora del teléfono. */
    suspend fun restore(moved: Boolean = false) = dao.allRoutines().filter { it.enabled }.forEach { enqueue(it, if (moved) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP) }

    fun scheduleMaintenance() = work.enqueueUniquePeriodicWork(
        "mantenimiento", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<MaintenanceWorker>(1, TimeUnit.DAYS).build(),
    )

    companion object {
        const val ID = "id"
        private fun name(id: Long) = "rutina-$id"

        fun days(mask: Int): Set<DayOfWeek> = DayOfWeek.entries.filter { mask shr (it.value - 1) and 1 == 1 }.toSet()
        fun next(r: Routine, now: LocalDateTime) = Schedule.next(LocalTime.of(r.minuteOfDay / 60, r.minuteOfDay % 60), days(r.days), now)

        /** Primera línea que una rutina no puede ejecutar, o null si todas valen. */
        fun invalidLine(commands: String): String? = commands.lines().map { it.trim() }.filter { it.isNotEmpty() }.firstOrNull { !allowed(it) }

        private fun allowed(line: String) = when (LocalCommandParser.parse(line, LocalDateTime.now())) {
            is LocalCommand.SetVolume, is LocalCommand.StepVolume, is LocalCommand.Torch, is LocalCommand.Say, is LocalCommand.OpenApp,
            is LocalCommand.OpenUrl, is LocalCommand.WebSearch, LocalCommand.ReadNotifications, LocalCommand.TellTime, LocalCommand.TellDate,
            LocalCommand.Battery, LocalCommand.Home, is LocalCommand.Notice -> true
            else -> false
        }
    }
}

class RoutineWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = applicationContext.graph
        val routine = graph.dao.routine(inputData.getLong(Routines.ID, -1))?.takeIf { it.enabled } ?: return Result.success()
        // Antes de nada, la siguiente: aunque una orden falle o Android cierre la aplicación, la rutina sigue repitiéndose.
        graph.routines.chain(routine)
        val lines = routine.commands.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val report = lines.map { line ->
            val command = LocalCommandParser.parse(line, LocalDateTime.now())
            if (command == null || Routines.invalidLine(line) != null) "✗ $line: orden no válida"
            else if (command is LocalCommand.Notice) command.text
            else try { graph.commands.run(command, background = true).let { (if (it.ok) "✓ " else "✗ ") + it.text } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { graph.log.error("Rutina «${routine.name}»", e); "✗ $line: ${e.message ?: "no se pudo hacer"}" }
        }
        val text = report.joinToString("\n")
        graph.dao.routineRan(routine.id, System.currentTimeMillis(), text)
        graph.log.add(EventLog.ROUTINE, "${routine.name}: $text")
        notify(applicationContext, routine.id.toInt(), routine.name, text, Channels.ROUTINES)
        return Result.success()
    }
}

/** Limpieza diaria de caché y registro. No usa la red. */
class MaintenanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val now = System.currentTimeMillis()
        applicationContext.graph.dao.run { pruneCache(now - 7 * DAY); pruneLog(now - 30 * DAY) }
        return Result.success()
    }
    private companion object { const val DAY = 86_400_000L }
}
