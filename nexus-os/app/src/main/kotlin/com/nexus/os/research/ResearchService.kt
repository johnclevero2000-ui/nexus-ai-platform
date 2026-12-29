package com.nexus.os.research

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

/** Aviso fijo durante una investigación: evita que Android congele la app al cambiar a otra, y permite cancelar. */
class ResearchService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val state = graph.research.state.value
        if (intent?.action == CANCEL) { graph.research.cancel(); stopSelf(); return START_NOT_STICKY }
        val cancel = PendingIntent.getService(this, 3, Intent(this, ResearchService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(
            31,
            Notification.Builder(this, Channels.SESSION).setSmallIcon(R.drawable.ic_logo).setContentTitle("NEXUS está investigando").setContentText(state.topic.clip(80))
                .setOngoing(true).setContentIntent(open).addAction(Notification.Action.Builder(null, "Cancelar", cancel).build()).build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        // Pudo terminar antes de que Android arrancara el servicio.
        if (!state.running) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val CANCEL = "com.nexus.os.CANCEL_RESEARCH"

        fun keepAlive(context: Context, on: Boolean) {
            val intent = Intent(context, ResearchService::class.java)
            // En segundo plano Android puede negarse. La investigación sigue igual, solo que sin esa garantía.
            runCatching { if (on) ContextCompat.startForegroundService(context, intent) else context.stopService(intent) }
                .onFailure { context.graph.log.error("Aviso de investigación", it) }
        }
    }
}
