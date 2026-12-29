package com.nexus.os.core.ai

import kotlin.math.ceil

object Tokens {
    /** Estimación prudente: el español ronda 3,2 caracteres por token en los tokenizadores habituales. */
    fun estimate(text: String): Int = ceil(text.length / 3.0).toInt()

    /** Una imagen reducida a 768 px de ancho. Valor alto a propósito, solo se usa para reservar presupuesto. */
    const val IMAGE = 1_600

    fun estimate(messages: List<ChatMessage>): Int =
        messages.sumOf { 6 + estimate(it.text) + if (it.imageJpegBase64 != null) IMAGE else 0 }
}

/** Límites en USD. Cero significa «sin gasto permitido», no «sin límite». */
data class BudgetLimits(val dailyUsd: Double, val monthlyUsd: Double)

data class Spent(val todayUsd: Double, val monthUsd: Double)

sealed interface BudgetDecision {
    data object Allowed : BudgetDecision
    data class Denied(val period: String, val limitUsd: Double, val spentUsd: Double, val worstCaseUsd: Double) : BudgetDecision
}

object Budget {
    fun cost(model: ModelInfo, promptTokens: Int, completionTokens: Int): Double =
        (promptTokens * (model.inputPerMTok ?: 0.0) + completionTokens * (model.outputPerMTok ?: 0.0)) / 1_000_000

    /** Se comprueba el peor caso ANTES de llamar: así un límite no se supera por una respuesta larga. */
    fun check(limits: BudgetLimits, spent: Spent, worstCaseUsd: Double): BudgetDecision = when {
        spent.todayUsd + worstCaseUsd > limits.dailyUsd ->
            BudgetDecision.Denied("diario", limits.dailyUsd, spent.todayUsd, worstCaseUsd)
        spent.monthUsd + worstCaseUsd > limits.monthlyUsd ->
            BudgetDecision.Denied("mensual", limits.monthlyUsd, spent.monthUsd, worstCaseUsd)
        else -> BudgetDecision.Allowed
    }
}
