package com.nexus.os.device

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.safety.SensitiveDetector
import com.nexus.os.core.util.clip

data class NoticeText(val app: String, val title: String, val text: String)

/** Lee las notificaciones solo cuando el usuario lo pide. No guarda ni envía ninguna. */
class NotificationReader : NotificationListenerService() {
    override fun onListenerConnected() { current = this }
    override fun onListenerDisconnected() { if (current === this) current = null }

    fun read(detector: SensitiveDetector): List<NoticeText> = activeNotifications.orEmpty()
        .filter { it.packageName != packageName && !it.isOngoing && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
        .sortedByDescending { it.postTime }
        .mapNotNull { sbn ->
            val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
            if (detector.blockedApp(sbn.packageName, app) != null) return@mapNotNull NoticeText(app, "", "Aviso privado, no lo leo")
            val e = sbn.notification.extras
            val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            if (title.isBlank() && text.isBlank()) null
            // Se examinan juntos: el título suele decir «código» y el texto traer solo los números.
            else Redactor.redact("$title\u0000$text").split('\u0000').let { NoticeText(app, it[0].clip(80), it.getOrElse(1) { "" }.clip(240)) }
        }.distinct().take(12)

    companion object {
        @Volatile var current: NotificationReader? = null
            private set

        fun isEnabled(context: Context) = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        fun component(context: Context) = ComponentName(context, NotificationReader::class.java)
    }
}
