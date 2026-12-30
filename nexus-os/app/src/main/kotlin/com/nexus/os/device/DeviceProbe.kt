package com.nexus.os.device

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import com.nexus.os.core.radar.DeviceProfile

/** Lo que Android dice de este teléfono, sin permisos especiales. */
class DeviceProbe(private val context: Context) {
    fun profile(): DeviceProfile {
        val m = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val pm = context.packageManager
        val features = listOfNotNull(
            "Vulkan".takeIf { pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL) }, "NFC".takeIf { pm.hasSystemFeature(PackageManager.FEATURE_NFC) }, "Cámara".takeIf { pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }, "Micrófono".takeIf { pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) },
            "Llaves seguras (StrongBox)".takeIf { pm.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE) }, "Instrucciones de 8 bits (dotprod)".takeIf { "asimddp" in cpu }, "Matrices de 8 bits (i8mm)".takeIf { "i8mm" in cpu },
        )
        return DeviceProfile("${Build.MANUFACTURER.replaceFirstChar(Char::uppercase)} ${Build.MODEL}", Build.VERSION.SDK_INT, Build.VERSION.RELEASE, m.totalMem, m.availMem, Build.SUPPORTED_ABIS.toList(), listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { it.isNotBlank() && it != Build.UNKNOWN }.joinToString(" "),
            Runtime.getRuntime().availableProcessors(), runCatching { StatFs(context.filesDir.path).availableBytes }.getOrNull(), features)
    }
    /** Capacidades del procesador. No todos los teléfonos dejan leerlas. */
    private val cpu: Set<String> by lazy { runCatching { java.io.File("/proc/cpuinfo").useLines { l -> l.firstOrNull { it.startsWith("Features") }?.substringAfter(':')?.trim()?.split(' ')?.toSet() } }.getOrNull().orEmpty() }
}
