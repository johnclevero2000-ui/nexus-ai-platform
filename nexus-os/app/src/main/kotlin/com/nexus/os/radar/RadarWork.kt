package com.nexus.os.radar

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nexus.os.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit

/** Trabajo periódico. Lo lanza Android cuando le conviene: no hay servicio permanente ni alarma que despierte el teléfono. */
class RadarSchedule(private val context: Context, private val settings: RadarSettingsStore) {
    private val work get() = WorkManager.getInstance(context)

    /** [opening]: la aplicación acaba de arrancar, quizá para ejecutar justo un resumen. Entonces no se toca lo que ya está programado: reemplazarlo lo cancelaría. */
    fun apply(opening: Boolean = false) {
        val s = settings.value
        if (s.mode == RadarMode.MANUAL) work.cancelUniqueWork(SYNC)
        else work.enqueueUniquePeriodicWork(
            SYNC, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<RadarWorker>(s.mode.minutes.toLong(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (s.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()).build(),
        )
        DigestKind.entries.forEach { digest(it, if (opening) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE) }
    }

    /** Desde el propio resumen: el siguiente espera a que este termine. */
    suspend fun chain(kind: DigestKind) { if (work.getWorkInfosForUniqueWorkFlow(name(kind)).first().none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }) digest(kind, ExistingWorkPolicy.APPEND_OR_REPLACE) }

    private fun digest(kind: DigestKind, policy: ExistingWorkPolicy) {
        val at = settings.value.digests[kind] ?: run { work.cancelUniqueWork(name(kind)); return }
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(at / 60, at % 60)
        if (kind == DigestKind.WEEKLY) next = next.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        if (!next.isAfter(now)) next = next.plusDays(if (kind == DigestKind.WEEKLY) 7 else 1)
        work.enqueueUniqueWork(name(kind), policy, OneTimeWorkRequestBuilder<DigestWorker>().setInitialDelay(Duration.between(now, next).toMillis(), TimeUnit.MILLISECONDS).setInputData(workDataOf(KIND to kind.name)).build())
    }

    /** Hora estimada de la próxima consulta según Android. */
    fun next(): Flow<Long?> = work.getWorkInfosForUniqueWorkFlow(SYNC).map { l -> l.firstOrNull { it.state == WorkInfo.State.ENQUEUED }?.nextScheduleTimeMillis?.takeIf { it < Long.MAX_VALUE } }

    companion object { const val SYNC = "radar"; const val KIND = "kind"; private fun name(k: DigestKind) = "radar-resumen-${k.name}" }
}

class RadarWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val g = applicationContext.graph
        // Los fallos y las esperas ya quedan anotados con su propia espera: reintentar aquí sería insistir.
        return try { g.radar.sync(Trigger.PERIODIC); Result.success() } catch (e: CancellationException) { throw e } catch (e: Exception) { g.log.error("Radar", e); Result.success() }
    }
}

class DigestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val g = applicationContext.graph
        val kind = DigestKind.entries.firstOrNull { it.name == inputData.getString(RadarSchedule.KIND) } ?: return Result.success()
        g.radarSchedule.chain(kind)
        try { g.radarNotifier.digest(g.radarAnalyst.digest(kind.title, System.currentTimeMillis() - kind.hours * 3_600_000L)) } catch (e: CancellationException) { throw e } catch (e: Exception) { g.log.error("Resumen del radar", e) }
        return Result.success()
    }
}
