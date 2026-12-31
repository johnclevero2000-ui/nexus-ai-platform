package com.nexus.os.core.motion

/** Qué enseña el núcleo animado. El orden es la prioridad cuando coinciden varias cosas. */
enum class Pulse { ERROR, LISTENING, EXECUTING, THINKING, IDLE }

/**
 * Traduce lo que pasa de verdad en NEXUS al estado del núcleo. No consulta a ninguna IA ni recuerda nada: se calcula cada vez con los datos actuales,
 * así que un trabajo terminado o cancelado deja de contar en cuanto su estado real cambia.
 */
object Pulses {
    /** Un trabajo en marcha y el chat al que pertenece. Null: no es de ninguno, por ejemplo una tarea lanzada desde el panel flotante. */
    data class Work(val busy: Boolean, val chat: Long?)

    /** [turn] espera a la IA; [phone] tiene una tarea en pantalla y [acting] dice si está tocando algo ahora mismo. */
    fun of(visible: Long?, error: Boolean, listening: Boolean, turn: Work, phone: Work, acting: Boolean): Pulse {
        fun mine(w: Work) = w.busy && (w.chat == null || w.chat == visible)
        return when {
            error -> Pulse.ERROR
            listening -> Pulse.LISTENING
            mine(phone) && acting -> Pulse.EXECUTING
            mine(turn) || mine(phone) -> Pulse.THINKING
            else -> Pulse.IDLE
        }
    }
}
