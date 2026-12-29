package com.nexus.os.core.ai

enum class Role { CHAT, AGENT, VISION }

/** Elige el modelo: el que fijó el usuario si sirve para la tarea; si no, el más barato que cumpla lo necesario. */
object ModelSelector {
    fun pick(models: List<ModelInfo>, role: Role, needTokens: Int, preferred: String? = null): ModelInfo? {
        fun fits(m: ModelInfo) = m.available && m.priced &&
            (role != Role.VISION || m.vision) &&
            (m.contextLength ?: Int.MAX_VALUE) >= needTokens

        models.firstOrNull { it.id == preferred && fits(it) }?.let { return it }
        return models.filter { fits(it) && !it.thinking }.minWithOrNull(compareBy({ blended(it) }, { it.id }))
    }

    /** Las conversaciones leen bastante más de lo que escriben: 3 partes de entrada por 1 de salida. */
    fun blended(m: ModelInfo): Double = (3 * (m.inputPerMTok ?: 0.0) + (m.outputPerMTok ?: 0.0)) / 4
}
