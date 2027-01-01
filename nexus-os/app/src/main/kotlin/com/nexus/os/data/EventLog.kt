package com.nexus.os.data

import android.util.Log
import com.nexus.os.BuildConfig
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.util.clip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Registro local de actividad y errores. Todo pasa por el ocultador de secretos antes de guardarse. */
class EventLog(private val dao: NexusDao, private val scope: CoroutineScope) {
    fun add(kind: String, text: String) {
        val safe = Redactor.redact(text).clip(600)
        if (BuildConfig.DEBUG) Log.i("NEXUS", "$kind: $safe")
        scope.launch { runCatching { dao.insert(LogEvent(at = System.currentTimeMillis(), kind = kind, text = safe)) } }
    }

    fun error(where: String, e: Throwable) = add(ERROR, "$where: ${e.javaClass.simpleName} ${e.message.orEmpty()}")

    companion object {
        const val AGENT = "agente"
        const val RADAR = "radar"
        const val ERROR = "error"
        const val ROUTINE = "rutina"
        const val TERMINAL = "terminal"
        const val REMINDER = "recordatorio"
        const val FILES = "archivos"
        const val DIAGNOSTIC = "diagnóstico"
        const val RESEARCH = "investigación"
        const val SECURITY = "seguridad"
        const val SKILL = "habilidad"
        const val AGENTS = "agentes"
        const val CODE = "código"
    }
}
