package com.nexus.os.core.ai

enum class Role { CHAT, AGENT, VISION }

/**
 * Elige el modelo: el que fijó el usuario si sirve para la tarea; si no, el más barato que sea bueno de verdad.
 * «Bueno» se mide con la puntuación que publica el proveedor, comparada con la del mejor modelo de precio razonable. Sin puntuaciones, decide el precio.
 */
object ModelSelector {
    /** Parte de la puntuación del mejor que debe alcanzar el económico, y la que debe alcanzar el mayor. */
    private const val DECENT = 0.80
    private const val STRONG = 0.95
    /** Techos en USD por millón de tokens mezclados. Un modelo carísimo no puede subir el listón ni salir elegido solo. */
    private const val CHEAP_CAP = 0.60
    private const val STRONG_CAP = 1.50
    private val cheapest = compareBy<ModelInfo>({ blended(it) }, { -(it.quality ?: 0.0) }, { it.id })

    fun pick(models: List<ModelInfo>, role: Role, needTokens: Int, preferred: String? = null): ModelInfo? {
        val ok = models.filter { fits(it, role, needTokens) }
        ok.firstOrNull { it.id == preferred }?.let { return it }
        return decent(ok.filter { !it.alwaysThinks }.ifEmpty { ok.filter { !it.thinking } }).minWithOrNull(cheapest)
    }

    /** Un modelo claramente mejor que [than], el más barato de los mejores. Null si no hay puntuaciones o no hay ninguno. */
    fun stronger(models: List<ModelInfo>, role: Role, needTokens: Int, than: ModelInfo): ModelInfo? =
        above(models.filter { fits(it, role, needTokens) && !it.alwaysThinks }, STRONG, STRONG_CAP)?.minWithOrNull(cheapest)?.takeIf { it.id != than.id && it.quality!! > (than.quality ?: 0.0) }

    /** Deja fuera los que están muy por debajo del mejor. Si nadie tiene puntuación, no quita ninguno. */
    fun decent(models: List<ModelInfo>): List<ModelInfo> = above(models, DECENT, CHEAP_CAP) ?: models
    /** De [models], el más barato de los mejores. */
    fun strong(models: List<ModelInfo>): ModelInfo? = above(models, STRONG, STRONG_CAP)?.minWithOrNull(cheapest)

    private fun above(models: List<ModelInfo>, part: Double, cap: Double): List<ModelInfo>? {
        val known = models.filter { it.quality != null }; val fair = known.filter { blended(it) <= cap }.ifEmpty { known }
        val best = fair.maxOfOrNull { it.quality!! } ?: return null
        return fair.filter { it.quality!! >= best * part }
    }
    private fun fits(m: ModelInfo, role: Role, need: Int) = m.available && m.priced && (role != Role.VISION || m.vision) && (m.contextLength ?: Int.MAX_VALUE) >= need

    /** Las conversaciones leen bastante más de lo que escriben: 3 partes de entrada por 1 de salida. */
    fun blended(m: ModelInfo): Double = (3 * (m.inputPerMTok ?: 0.0) + (m.outputPerMTok ?: 0.0)) / 4
}
