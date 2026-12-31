package com.nexus.os

import android.app.Service
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * Enciende y apaga el aviso fijo de un trabajo largo. Cada encendido promete a Android que se mostrará un aviso; si el servicio se detiene antes
 * de cumplirlo, Android cierra la aplicación. Por eso nunca se detiene desde fuera: se apaga por número de encendido, que Android ignora si hay otro en camino.
 */
class KeepAlive(private val type: Class<out Service>, private val label: String) {
    @Volatile private var wanted = false
    @Volatile private var up: Pair<Service, Int>? = null

    fun set(context: Context, on: Boolean) {
        wanted = on
        // En segundo plano Android puede negarse. El trabajo sigue igual, solo que sin esa garantía.
        runCatching { if (on) ContextCompat.startForegroundService(context, Intent(context, type)) else up?.let { (s, id) -> s.stopSelfResult(id) } }.onFailure { context.graph.log.error(label, it) }
    }
    /** Después de mostrar el aviso. Si el trabajo ya terminó mientras Android arrancaba el servicio, se apaga aquí. */
    fun shown(s: Service, startId: Int) { up = s to startId; if (!wanted) s.stopSelfResult(startId) }
    fun ended(s: Service) { if (up?.first === s) up = null }
}
