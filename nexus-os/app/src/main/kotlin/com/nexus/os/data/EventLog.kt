package com.nexus.os.data

import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.util.clip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Registro local de actividad y errores. Todo pasa por el ocultador de secretos antes de guardarse. */
class EventLog(private val dao: NexusDao, private val scope: CoroutineScope) {
    fun add(kind: String, text: String) {
        val safe = Redactor.redact(text).clip(600)
        scope.launch { dao.insert(LogEvent(at = System.currentTimeMillis(), kind = kind, text = safe)) }
    }

    fun error(where: String, e: Throwable) = add(ERROR, "$where: ${e.javaClass.simpleName} ${e.message.orEmpty()}")

    companion object {
        const val AGENT = "agente"
        const val ERROR = "error"
        const val ROUTINE = "rutina"
        const val TERMINAL = "terminal"
        const val REMINDER = "recordatorio"
        const val FILES = "archivos"
    }
}
