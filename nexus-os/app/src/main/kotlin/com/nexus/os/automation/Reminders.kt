package com.nexus.os.automation

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nexus.os.Channels
import com.nexus.os.MainActivity
import com.nexus.os.R
import com.nexus.os.data.EventLog
import com.nexus.os.data.NexusDao
import com.nexus.os.data.Reminder
import com.nexus.os.graph
import kotlinx.coroutines.launch

/** Recordatorios puntuales con AlarmManager: suenan a la hora exacta aunque el teléfono esté en reposo. */
class Reminders(private val context: Context, private val dao: NexusDao) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    suspend fun add(text: String, at: Long): Reminder {
        val r = Reminder(text = text, at = at)
        return r.copy(id = dao.insert(r)).also(::schedule)
    }

    /** Con los avisos apagados, Android se los come sin decir nada. */
    fun visible(channel: String = Channels.REMINDERS) = context.getSystemService(NotificationManager::class.java).let { m -> m.areNotificationsEnabled() && m.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE }

    suspend fun cancel(id: Long) {
        alarms.cancel(pending(id))
        dao.deleteReminder(id)
    }

    /** Android olvida las alarmas al reiniciar o actualizar la app. Las vencidas mientras estuvo apagado suenan enseguida. */
    suspend fun rescheduleAll() = dao.pendingRemindersNow().forEach(::schedule)

    private fun schedule(r: Reminder) {
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending(r.id))
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending(r.id))
    }

    private fun pending(id: Long) = PendingIntent.getBroadcast(
        context, id.toInt(), Intent(context, ReminderReceiver::class.java).putExtra(ID, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object { const val ID = "id" }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = context.graph
        val result = goAsync()
        graph.scope.launch {
            try {
                val r = graph.dao.reminder(intent.getLongExtra(Reminders.ID, -1))?.takeIf { !it.done } ?: return@launch
                notify(context, r.id.toInt(), "Recordatorio", r.text, Channels.REMINDERS)
                graph.dao.completeReminder(r.id)
                graph.log.add(EventLog.REMINDER, r.text)
            } finally {
                result.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val moved = intent.action == Intent.ACTION_TIMEZONE_CHANGED || intent.action == Intent.ACTION_TIME_CHANGED
        if (!moved && intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val result = goAsync()
        context.graph.scope.launch { try { context.graph.reminders.rescheduleAll(); context.graph.routines.restore(moved); com.nexus.os.hermes.CoreAlarm.set(context, context.graph.coreSettings.wakeAt) } finally { result.finish() } }
    }
}

internal fun notify(context: Context, id: Int, title: String, text: String, channel: String) {
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    context.getSystemService(NotificationManager::class.java).notify(
        channel, id,
        Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_logo).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER).build(),
    )
}
