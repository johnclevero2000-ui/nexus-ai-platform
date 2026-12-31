package com.nexus.os.agents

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
import com.nexus.os.graph

/** Aviso fijo mientras trabajan los especialistas. Nunca muestra la consulta ni la respuesta. */
class AgentService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = graph.agents
        if (intent?.action == STOP) { engine.stop(); stopSelf(); return START_NOT_STICKY }
        val s = engine.live.value
        val stop = PendingIntent.getService(this, 15, Intent(this, AgentService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 16, Intent(this, MainActivity::class.java).putExtra(MainActivity.AGENTS, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startForeground(42, Notification.Builder(this, Channels.SESSION).setSmallIcon(R.drawable.ic_logo).setContentTitle("NEXUS AGENTS").setContentText(s.status.label).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Detener", stop).build()).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (!s.running) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val STOP = "com.nexus.os.STOP_AGENTS"
        fun keepAlive(context: Context, on: Boolean) {
            val i = Intent(context, AgentService::class.java)
            runCatching { if (on) ContextCompat.startForegroundService(context, i) else context.stopService(i) }.onFailure { context.graph.log.error("Aviso de NEXUS AGENTS", it) }
        }
    }
}
