package com.nexus.os.ai

import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.Budget
import com.nexus.os.core.ai.BudgetDecision
import com.nexus.os.core.ai.BudgetLimits
import com.nexus.os.core.ai.CacheKey
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.ChatRequest
import com.nexus.os.core.ai.ChatResult
import com.nexus.os.core.ai.ModelInfo
import com.nexus.os.core.ai.ModelSelector
import com.nexus.os.core.ai.OpenUncensoredClient
import com.nexus.os.core.ai.Role
import com.nexus.os.core.ai.Spent
import com.nexus.os.core.ai.Tokens
import com.nexus.os.data.CacheEntry
import com.nexus.os.data.NexusDao
import com.nexus.os.data.SettingsStore
import com.nexus.os.data.Usage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class AiAnswer(val text: String, val model: String, val fromCache: Boolean, val truncated: Boolean)

/** Único punto por el que se gasta: elige modelo, respeta el presupuesto, usa la caché y anota el consumo. */
class AiEngine(
    private val client: OpenUncensoredClient,
    private val catalog: CatalogRepository,
    private val dao: NexusDao,
    private val settings: SettingsStore,
) {
    private val gate = Mutex()
    private var reserved = 0.0

    suspend fun complete(
        role: Role,
        messages: List<ChatMessage>,
        maxTokens: Int,
        json: Boolean = false,
        /** Texto que identifica la pregunta para la caché. Null = no guardar. Vacío = usar la petición completa. */
        cacheAs: String? = null,
        temperature: Double = 0.4,
        onDelta: suspend (String) -> Unit = {},
    ): AiAnswer {
        val s = settings.value
        val prompt = Tokens.estimate(messages)
        // En ahorro extremo se ignora el modelo fijado a mano: siempre el más barato que sirva.
        val preferred = if (s.saver) null else when (role) { Role.CHAT -> s.chatModel; Role.AGENT -> s.agentModel; Role.VISION -> s.visionModel }
        val model = ModelSelector.pick(catalog.current(), role, prompt + maxTokens, preferred)
            ?: throw AiException(404, "no_model", "No hay ningún modelo disponible para esta tarea. Actualiza el catálogo en Ajustes")
        val request = ChatRequest(model.id, messages, maxTokens, temperature, json)

        val key = when {
            cacheAs == null || !s.cacheEnabled -> null
            cacheAs.isEmpty() -> CacheKey.of(request)
            else -> CacheKey.of(request.copy(messages = listOf(messages.first(), ChatMessage("user", cacheAs))))
        }
        key?.let { dao.cached(it, System.currentTimeMillis() - CACHE_AGE) }?.let { return AiAnswer(it.text, it.model, fromCache = true, truncated = false) }

        val worst = Budget.cost(model, prompt, maxTokens)
        reserve(worst)
        val partial = StringBuilder()
        try {
            val r = client.chat(request) { partial.append(it); onDelta(it) }
            record(model, role, r)
            if (r.text.isEmpty()) throw AiException(502, "empty", "El modelo devolvió una respuesta vacía")
            if (key != null && !r.truncated) dao.insert(CacheEntry(key, r.text, model.id, System.currentTimeMillis()))
            return AiAnswer(r.text, model.id, fromCache = false, truncated = r.truncated)
        } catch (e: Exception) {
            // Si la petición pudo llegar a procesarse se anota una estimación: el límite nunca se queda corto.
            val rejected = e is AiException && (e.status in 300..499 || e.code == "empty")
            val sent = e is CancellationException || partial.isNotEmpty() || (e is AiException && (e.status >= 500 || e.code == "timeout"))
            if (!rejected && sent) withContext(NonCancellable) {
                record(model, role, ChatResult("", prompt, Tokens.estimate(partial.toString()), null, estimated = true, truncated = true))
            }
            throw e
        } finally {
            withContext(NonCancellable) { gate.withLock { reserved -= worst } }
        }
    }

    private suspend fun reserve(worst: Double) = gate.withLock {
        val s = settings.value
        val spent = Spent(dao.costSince(startOfDay()) + reserved, dao.costSince(startOfMonth()) + reserved)
        val decision = Budget.check(BudgetLimits(s.dailyUsd, s.monthlyUsd), spent, worst)
        if (decision is BudgetDecision.Denied) {
            throw AiException(
                0, "budget",
                "Esta consulta podría superar tu límite ${decision.period} de ${usd(decision.limitUsd)} (gastado: ${usd(decision.spentUsd)}). Puedes cambiarlo en Consumo",
            )
        }
        reserved += worst
    }

    private suspend fun record(model: ModelInfo, role: Role, r: ChatResult) {
        val cost = r.costUsd?.takeIf { it > 0 } ?: Budget.cost(model, r.promptTokens, r.completionTokens)
        dao.insert(
            Usage(
                at = System.currentTimeMillis(), model = model.id, role = role.name, promptTokens = r.promptTokens,
                completionTokens = r.completionTokens, costUsd = cost, estimated = r.estimated || (r.costUsd ?: 0.0) <= 0,
            ),
        )
    }

    companion object {
        private const val CACHE_AGE = 7 * 24 * 3_600_000L
        fun startOfDay(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun startOfMonth(): Long = LocalDate.now().withDayOfMonth(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun usd(v: Double): String = String.format(Locale.US, if (v != 0.0 && v < 0.01) "US$%.5f" else "US$%.2f", v)
    }
}
