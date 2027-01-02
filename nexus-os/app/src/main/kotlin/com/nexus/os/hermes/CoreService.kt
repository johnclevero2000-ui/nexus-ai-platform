package com.nexus.os.hermes

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.nexus.os.Channels
import com.nexus.os.KeepAlive
import com.nexus.os.MainActivity
import com.nexus.os.R
import com.nexus.os.graph

/** Aviso fijo mientras el motor está encendido. Su botón lo detiene todo. No muestra lo que pediste ni lo que respondió. */
class CoreService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { alive.ended(this); super.onDestroy() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { graph.core.halt(); stopSelfResult(startId); return START_NOT_STICKY }
        startForeground(ID, note(this, graph.core.live.value.headline(), true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); alive.shown(this, startId); return START_NOT_STICKY
    }

    /** Desde Android 15 este tipo de servicio solo puede durar unas horas al día. Se apaga bien, sin que Android cierre la aplicación. */
    override fun onTimeout(startId: Int, fgsType: Int) { graph.core.tired(); stopSelf() }

    companion object {
        private const val STOP = "com.nexus.os.STOP_CORE"; private const val ID = 43; private const val ASK = 44
        private val alive = KeepAlive(CoreService::class.java, "Aviso de NEXUS AGENT CORE")
        fun keepAlive(context: Context, on: Boolean) = alive.set(context, on)
        private fun open(c: Context) = PendingIntent.getActivity(c, 18, Intent(c, MainActivity::class.java).putExtra(MainActivity.CORE, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        private fun note(c: Context, text: String, fixed: Boolean) = Notification.Builder(c, if (fixed) Channels.SESSION else Channels.REMINDERS).setSmallIcon(R.drawable.ic_logo).setContentTitle("NEXUS AGENT CORE").setContentText(text).setOngoing(fixed).setOnlyAlertOnce(fixed).setAutoCancel(!fixed).setContentIntent(open(c))
            .apply { if (fixed) addAction(Notification.Action.Builder(null, "Detener todo", PendingIntent.getService(c, 17, Intent(c, CoreService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build()) }.build()
        /** Necesita tu permiso o ya terminó, y no estás mirando. */
        fun tell(c: Context, text: String) { runCatching { c.getSystemService(NotificationManager::class.java).notify(ASK, note(c, text, false)) } }
        fun hush(c: Context) { runCatching { c.getSystemService(NotificationManager::class.java).cancel(ASK) } }
        fun refresh(c: Context, text: String) { runCatching { if (c.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == ID }) c.getSystemService(NotificationManager::class.java).notify(ID, note(c, text, true)) } }
    }
}
