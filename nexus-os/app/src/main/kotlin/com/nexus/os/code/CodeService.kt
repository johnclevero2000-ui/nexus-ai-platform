package com.nexus.os.code

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.nexus.os.Channels
import com.nexus.os.MainActivity
import com.nexus.os.R
import com.nexus.os.core.util.clip
import com.nexus.os.graph

/** Aviso fijo mientras trabaja el agente: evita que Android lo congele al cambiar de aplicación, y permite cancelarlo desde cualquier sitio. */
class CodeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = graph.code
        if (intent?.action == CANCEL) { engine.cancel(); stopSelf(); return START_NOT_STICKY }
        val s = engine.live.value
        val cancel = PendingIntent.getService(this, 13, Intent(this, CodeService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 14, Intent(this, MainActivity::class.java).putExtra(MainActivity.CODE, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startForeground(41, Notification.Builder(this, Channels.SESSION).setSmallIcon(R.drawable.ic_logo).setContentTitle("NEXUS CODE: ${s.status.label.lowercase()}").setContentText(s.goal.clip(80)).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Cancelar", cancel).build()).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (!s.running) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val CANCEL = "com.nexus.os.CANCEL_CODE"
        fun keepAlive(context: Context, on: Boolean) {
            val i = Intent(context, CodeService::class.java)
            runCatching { if (on) ContextCompat.startForegroundService(context, i) else context.stopService(i) }.onFailure { context.graph.log.error("Aviso de NEXUS CODE", it) }
        }
    }
}
