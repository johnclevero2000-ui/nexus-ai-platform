package com.nexus.os.radar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.nexus.os.MainActivity
import com.nexus.os.R
import com.nexus.os.core.radar.Ago
import com.nexus.os.core.radar.Alerts
import com.nexus.os.core.radar.Blurb
import com.nexus.os.core.radar.Channel
import com.nexus.os.core.radar.News
import com.nexus.os.core.radar.NewsType
import com.nexus.os.core.util.clip
import com.nexus.os.data.RadarRepository
import com.nexus.os.graph
import kotlinx.coroutines.launch

/** Avisos del radar. Solo muestran datos que dio la fuente: lo que no se sabe, no aparece. */
class RadarNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() = Channel.entries.forEach { c ->
        manager.createNotificationChannel(NotificationChannel(c.id, c.label, when (c) { Channel.PRIORITY -> NotificationManager.IMPORTANCE_HIGH; Channel.TREND, Channel.DIGEST -> NotificationManager.IMPORTANCE_LOW; else -> NotificationManager.IMPORTANCE_DEFAULT }))
    }

    fun allowed() = manager.areNotificationsEnabled()

    fun one(n: News, r: RadarRepository, top: Int) {
        val versions = n.type in setOf(NewsType.NEW_RELEASE, NewsType.PRERELEASE, NewsType.NEW_APK)
        val now = System.currentTimeMillis()
        val facts = listOfNotNull(
            "${r.score}/100", r.categoryList.firstOrNull()?.label, n.at?.let { (if (versions) "publicada hace " else if (n.type == NewsType.NEW_REPO || n.type == NewsType.AUTHOR_REPO) "creado hace " else "hace ") + Ago.text(now - it) },
            r.stars?.let { "$it ★" }, r.language.takeIf { it.isNotEmpty() }, when (r.hasApk) { true -> "con APK"; false -> "sin APK"; null -> null }, r.sourceId.label,
        ).joinToString(" · ")
        val about = r.spanish.ifEmpty { Blurb.of(r.project(), r.hasApk == true) }
        val text = "$about\n$facts" + if (r.spanish.isEmpty() && r.description.isNotEmpty()) "\n«${r.description.clip(160)}»" else ""
        val b = base(Alerts.channel(n, top)).setContentTitle("${n.type.label}: ${n.title}".clip(110)).setSubText(r.owner).setContentText(about).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(detail(r.id, false))
        // Android enseña tres botones; el resto está en la pantalla del proyecto, al tocar el aviso.
        if (versions) b.addAction(action("Ver versiones", web(r, if (r.source == "GITHUB") "${r.url}/releases" else r.url, 1))) else b.addAction(action("Abrir proyecto", web(r, r.url, 1)))
        b.addAction(action("Analizar con IA", detail(r.id, true)))
        b.addAction(if (n.followed) action("Silenciar", order(MUTE, r.id)) else action("Guardar", order(SAVE, r.id)))
        manager.notify(TAG, r.id.toInt(), b.build())
    }

    /** Muchas novedades en un solo aviso. */
    fun group(list: List<News>, repos: Map<Long, RadarRepository>) {
        val style = Notification.InboxStyle()
        list.take(6).forEach { n -> style.addLine("${n.score} · ${n.title}" + (repos[n.projectId]?.let { ": ${it.spanish.ifEmpty { Blurb.of(it.project(), it.hasApk == true) }}" } ?: "").clip(80)) }
        if (list.size > 6) style.setSummaryText("y ${list.size - 6} más")
        val title = "${list.size} proyectos más para ti"
        manager.notify(TAG, GROUP, base(Alerts.channel(list.first(), 101)).setContentTitle(title).setContentText(list.take(3).joinToString(", ") { it.title.substringAfter('/') }).setStyle(style.setBigContentTitle(title)).setContentIntent(radar()).build())
    }

    fun digest(text: String) = manager.notify(TAG, DIGEST, base(Channel.DIGEST).setContentTitle(text.lines().first().clip(90)).setContentText(text.lines().drop(1).firstOrNull { it.startsWith("•") } ?: "Sin novedades destacadas").setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(radar()).build())

    fun dismiss(id: Long) = manager.cancel(TAG, id.toInt())

    private fun base(c: Channel) = Notification.Builder(context, c.id).setSmallIcon(R.drawable.ic_logo).setAutoCancel(true).setCategory(Notification.CATEGORY_RECOMMENDATION).setColor(0xFF1FE5D0.toInt())
    private fun action(label: String, intent: PendingIntent) = Notification.Action.Builder(null, label, intent).build()
    private fun app() = Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    private fun radar() = PendingIntent.getActivity(context, 40, app().putExtra(MainActivity.RADAR, 0L), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun detail(id: Long, analyze: Boolean) = PendingIntent.getActivity(context, (id * 2 + if (analyze) 1 else 0).toInt() + 1_000, app().putExtra(MainActivity.RADAR, id).putExtra(MainActivity.ANALYZE, analyze), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun web(r: RadarRepository, url: String, slot: Int) = PendingIntent.getActivity(context, r.id.toInt() * 2 + slot, Intent(Intent.ACTION_VIEW, Uri.parse(url)), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun order(what: String, id: Long) = PendingIntent.getBroadcast(context, id.toInt(), Intent(context, RadarReceiver::class.java).setAction(what).putExtra(MainActivity.RADAR, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    companion object { const val TAG = "radar"; const val GROUP = -1; const val DIGEST = -2; const val SAVE = "com.nexus.os.RADAR_SAVE"; const val MUTE = "com.nexus.os.RADAR_MUTE" }
}

/** Botones de los avisos que no abren la aplicación. No está exportado: ninguna otra aplicación puede usarlo. */
class RadarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val g = context.graph
        val id = intent.getLongExtra(MainActivity.RADAR, -1)
        val result = goAsync()
        g.scope.launch {
            try {
                when (intent.action) { RadarNotifier.SAVE -> g.radar.mark(id, Mark.FAVORITE); RadarNotifier.MUTE -> g.radar.mark(id, Mark.MUTE) }
                g.radarNotifier.dismiss(id)
            } finally { result.finish() }
        }
    }
}
