package com.nexus.os.hermes

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nexus.os.graph
import kotlinx.coroutines.launch

/** Despierta a NEXUS a la hora de una tarea programada del motor, aunque esté apagado. */
class CoreAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { val g = context.graph; if (g.coreSettings.wakeAt == 0L) return; CoreService.keepAlive(context, true); g.scope.launch { g.core.wake() } }

    companion object {
        private fun intent(c: Context) = PendingIntent.getBroadcast(c, 19, Intent(c, CoreAlarm::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        /** [at] cero: quitarla. Una hora pasada suena en un minuto. */
        fun set(c: Context, at: Long) { val m = c.getSystemService(AlarmManager::class.java); if (at <= 0) return m.cancel(intent(c)); val t = maxOf(at, System.currentTimeMillis() + 60_000)
            if (m.canScheduleExactAlarms()) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, intent(c)) else m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, intent(c)) }
    }
}
