package com.nexus.os.device

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import com.nexus.os.core.command.AppMatcher
import kotlin.math.roundToInt

data class InstalledApp(val label: String, val packageName: String)

class DeviceControls(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val camera = context.getSystemService(CameraManager::class.java)

    fun setVolume(percent: Int): Int {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * percent / 100.0).roundToInt(), AudioManager.FLAG_SHOW_UI)
        return volume()
    }

    fun stepVolume(up: Boolean): Int {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        return volume()
    }

    fun volume(): Int = (100.0 * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt()

    /** Falso si el teléfono no tiene linterna o la cámara está en uso. */
    fun torch(on: Boolean): Boolean = runCatching {
        val id = camera.cameraIdList.first { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        camera.setTorchMode(id, on)
    }.isSuccess

    fun battery(): Pair<Int, Boolean> = context.getSystemService(BatteryManager::class.java).let {
        it.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) to it.isCharging
    }

    fun apps(): List<InstalledApp> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { InstalledApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }

    fun findApp(name: String): InstalledApp? = apps().let { all -> AppMatcher.best(name, all.map { it.label })?.let(all::get) }

    /** [from] es la actividad visible o el servicio de accesibilidad: solo ellos pueden abrir otras apps. */
    fun open(app: InstalledApp, from: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName) ?: return false
        return start(from, intent)
    }

    /** Abre la aplicación desde su pantalla principal, no donde se quedó: así una habilidad empieza siempre igual. */
    fun openFresh(packageName: String, from: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return start(from, intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    /** La pantalla de inicio del teléfono no es una aplicación que se pueda enseñar. */
    fun isHome(packageName: String): Boolean =
        context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName == packageName

    fun openUrl(url: String, from: Context): Boolean = start(from, Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))

    fun search(query: String, from: Context): Boolean = openUrl("https://www.google.com/search?q=" + Uri.encode(query), from)

    private fun start(from: Context, intent: Intent) = runCatching { from.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
}
