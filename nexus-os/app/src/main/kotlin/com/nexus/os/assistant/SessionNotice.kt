package com.nexus.os.assistant

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nexus.os.Channels
import com.nexus.os.MainActivity
import com.nexus.os.R
import com.nexus.os.core.util.clip
import com.nexus.os.graph

/** Aviso fijo durante una tarea: otra forma de ver que NEXUS está actuando y de pararlo, también con el panel tapado. */
class SessionNotice(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun show(task: String) {
        val stop = PendingIntent.getBroadcast(context, 1, Intent(context, StopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(
            ID,
            Notification.Builder(context, Channels.SESSION).setSmallIcon(R.drawable.ic_logo).setContentTitle("NEXUS está controlando el teléfono")
                .setContentText(task.clip(80)).setOngoing(true).setContentIntent(open)
                .addAction(Notification.Action.Builder(null, "Detener", stop).build()).build(),
        )
    }

    /** Aviso fijo mientras dura una demostración: aprender nunca ocurre a escondidas. */
    fun teaching(app: String) {
        val finish = PendingIntent.getBroadcast(context, 3, Intent(context, FinishTeachingReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(
            TEACHING,
            Notification.Builder(context, Channels.SESSION).setSmallIcon(R.drawable.ic_logo).setContentTitle("NEXUS está aprendiendo")
                .setContentText("Registra lo que haces en $app").setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Finalizar", finish).build()).build(),
        )
    }

    fun hideTeaching() = manager.cancel(TEACHING)
    fun hide() = manager.cancel(ID)
    private companion object { const val ID = 21; const val TEACHING = 22 }
}

class FinishTeachingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { context.graph.teacher.finish() }
}

class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { context.graph.assistant.stop() }
}
