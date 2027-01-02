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

/** Presupuesto propio de una parte de la aplicación, siempre dentro del total. [model] fija un modelo; si no sirve o no tiene precio, no se usa. */
data class Purse(val name: String, val label: String, val dailyUsd: Double, val monthlyUsd: Double, val model: String? = null, /** Sus reservas se guardan en la base de datos. */ val durable: Boolean = false)
data class Estimate(val model: String, val promptTokens: Int, val maxTokens: Int, val worstUsd: Double)

class AiAnswer(val text: String, val model: String, val fromCache: Boolean, val truncated: Boolean, val tokens: Int = 0, val costUsd: Double = 0.0, val promptTokens: Int = 0)

/** Único punto por el que se gasta: elige modelo, respeta el presupuesto, usa la caché y anota el consumo. */
class AiEngine(
    private val client: OpenUncensoredClient,
    private val catalog: CatalogRepository,
    private val dao: NexusDao,
    private val settings: SettingsStore,
) {
    private val gate = Mutex()
    private var reserved = 0.0
    private val held = mutableMapOf<String, Double>()
    /** Reservas guardadas de NEXUS AGENTS que siguen sin un coste confirmado. Ocupan presupuesto para toda la aplicación. */
    @Volatile var outstanding: suspend (since: Long) -> Double = { 0.0 }

    suspend fun complete(
        role: Role,
        messages: List<ChatMessage>,
        maxTokens: Int,
        json: Boolean = false,
        /** Texto que identifica la pregunta para la caché. Null = no guardar. Vacío = usar la petición completa. */
        cacheAs: String? = null,
        temperature: Double = 0.4,
        purse: Purse? = null,
        onDelta: suspend (String) -> Unit = {},
    ): AiAnswer {
        val s = settings.value
        val prompt = Tokens.estimate(messages)
        val model = choose(role, prompt + maxTokens, purse)
        val request = ChatRequest(model.id, messages, maxTokens, temperature, json)

        val key = when {
            cacheAs == null || !s.cacheEnabled -> null
            cacheAs.isEmpty() -> CacheKey.of(request)
            else -> CacheKey.of(request.copy(messages = listOf(messages.first(), ChatMessage("user", cacheAs))))
        }
        key?.let { dao.cached(it, System.currentTimeMillis() - CACHE_AGE) }?.let { return AiAnswer(it.text, it.model, fromCache = true, truncated = false) }

        val worst = Budget.cost(model, prompt, maxTokens)
        reserve(worst, purse)
        val partial = StringBuilder()
        try {
            val r = client.chat(request) { partial.append(it); onDelta(it) }
            val cost = record(model, purse?.name ?: role.name, r)
            if (r.text.isEmpty()) throw AiException(502, "empty", "El modelo devolvió una respuesta vacía")
            if (key != null && !r.truncated) dao.insert(CacheEntry(key, r.text, model.id, System.currentTimeMillis()))
            return AiAnswer(r.text, model.id, fromCache = false, truncated = r.truncated, tokens = r.promptTokens + r.completionTokens, costUsd = cost, promptTokens = r.promptTokens)
        } catch (e: Exception) {
            // Si la petición pudo llegar a procesarse se anota una estimación: el límite nunca se queda corto.
            val rejected = e is AiException && (e.status in 300..499 || e.code == "empty")
            val sent = e is CancellationException || partial.isNotEmpty() || (e is AiException && (e.status >= 500 || e.code == "timeout" || e.code == "network"))
            if (!rejected && sent) withContext(NonCancellable) {
                record(model, purse?.name ?: role.name, ChatResult("", prompt, Tokens.estimate(partial.toString()), null, estimated = true, truncated = true))
            }
            throw e
        } finally {
            withContext(NonCancellable) { gate.withLock { reserved -= worst; purse?.let { held[it.name] = (held[it.name] ?: 0.0) - worst } } }
        }
    }

    private suspend fun choose(role: Role, tokens: Int, purse: Purse?): ModelInfo {
        val s = settings.value
        // En ahorro extremo se ignora el modelo fijado a mano: siempre el más barato que sirva.
        val preferred = purse?.model ?: if (s.saver) null else when (role) { Role.CHAT -> s.chatModel; Role.AGENT -> s.agentModel; Role.VISION -> s.visionModel }
        return ModelSelector.pick(catalog.current(), role, tokens, preferred) ?: throw AiException(404, "no_model", "No hay ningún modelo con precio conocido para esta tarea. Actualiza el catálogo en Ajustes")
    }

    /** Coste máximo de una consulta antes de hacerla. No gasta. */
    suspend fun estimate(messages: List<ChatMessage>, maxTokens: Int, purse: Purse? = null, role: Role = Role.CHAT): Estimate {
        val prompt = Tokens.estimate(messages)
        val model = choose(role, prompt + maxTokens, purse)
        return Estimate(model.id, prompt, maxTokens, Budget.cost(model, prompt, maxTokens))
    }

    // --- Reservas que sobreviven a un cierre de la aplicación ---

    /** Modelo y tarifa que quedarán fijos durante toda la tarea. */
    suspend fun pick(role: Role, tokens: Int, purse: Purse? = null): ModelInfo = choose(role, tokens, purse)
    /** Uno claramente mejor que [than] para la misma tarea, o null. No gasta. */
    suspend fun stronger(role: Role, tokens: Int, than: ModelInfo): ModelInfo? = ModelSelector.stronger(catalog.current(), role, tokens, than)
    /** Lo que queda antes del límite más cercano: el diario, el mensual o el del propio módulo. */
    suspend fun left(purse: Purse): Double = gate.withLock { val s = settings.value; val day = startOfDay(); val month = startOfMonth(); val mine = held[purse.name] ?: 0.0
        minOf(s.dailyUsd - dao.costSince(day) - reserved - outstanding(day), s.monthlyUsd - dao.costSince(month) - reserved - outstanding(month), purse.monthlyUsd - dao.costOf(purse.name, month) - mine - if (purse.durable) outstanding(month) else 0.0) }
    /** Comprueba los límites y guarda la reserva en un solo paso: dos consultas a la vez no pueden contar el mismo saldo. */
    suspend fun hold(worstUsd: Double, purse: Purse, save: suspend () -> Unit) = gate.withLock { check(worstUsd, purse); save() }
    /** Cambia una reserva por su coste real sin que otra consulta vea el saldo a medias. */
    suspend fun reconcile(change: suspend () -> Unit) = withContext(NonCancellable) { gate.withLock { change() } }
    /** Una sola petición, sin repetirla ni guardarla en la caché. Quien llama ya tiene la reserva y anota el resultado. */
    suspend fun once(model: ModelInfo, messages: List<ChatMessage>, maxTokens: Int, onDelta: suspend (String) -> Unit = {}): ChatResult = client.chat(ChatRequest(model.id, messages, maxTokens, 0.3, false), onDelta)

    /** Para el motor de NEXUS AGENT CORE, que hace la petición por su cuenta: comprueba los límites y reserva el peor caso. Devuelve cómo cerrarla con lo que costó; null si se rechazó sin cobrar. */
    suspend fun lend(model: ModelInfo, promptTokens: Int, maxTokens: Int, purse: Purse): suspend (com.nexus.os.core.hermes.RelayUsage?) -> Double {
        val worst = Budget.cost(model, promptTokens, maxTokens); reserve(worst, purse); var open = true
        return { u -> withContext(NonCancellable) {
            val cost = if (u == null) 0.0 else record(model, purse.name, ChatResult("", u.prompt, u.completion, u.costUsd, u.estimated, false))
            gate.withLock { if (open) { open = false; reserved -= worst; held[purse.name] = (held[purse.name] ?: 0.0) - worst } }; cost } }
    }

    private suspend fun reserve(worst: Double, purse: Purse?) = gate.withLock {
        check(worst, purse)
        if (purse != null) held[purse.name] = (held[purse.name] ?: 0.0) + worst
        reserved += worst
    }

    private suspend fun check(worst: Double, purse: Purse?) {
        val s = settings.value
        val spent = Spent(dao.costSince(startOfDay()) + reserved + outstanding(startOfDay()), dao.costSince(startOfMonth()) + reserved + outstanding(startOfMonth()))
        val decision = Budget.check(BudgetLimits(s.dailyUsd, s.monthlyUsd), spent, worst)
        if (decision is BudgetDecision.Denied) {
            throw AiException(
                0, "budget",
                "Esta consulta podría superar tu límite ${decision.period} de ${usd(decision.limitUsd)} (gastado: ${usd(decision.spentUsd)}). Puedes cambiarlo en Consumo",
            )
        }
        if (purse != null) {
            val h = held[purse.name] ?: 0.0
            suspend fun mine(since: Long) = h + if (purse.durable) outstanding(since) else 0.0
            val own = Budget.check(BudgetLimits(purse.dailyUsd, purse.monthlyUsd), Spent(dao.costOf(purse.name, startOfDay()) + mine(startOfDay()), dao.costOf(purse.name, startOfMonth()) + mine(startOfMonth())), worst)
            if (own is BudgetDecision.Denied) throw AiException(0, "budget", "Esta consulta podría superar el límite ${own.period} de ${purse.label}, de ${usd(own.limitUsd)} (gastado: ${usd(own.spentUsd)}). Puedes cambiarlo en su configuración")
        }
    }

    private suspend fun record(model: ModelInfo, role: String, r: ChatResult): Double {
        val cost = r.costUsd?.takeIf { it > 0 } ?: Budget.cost(model, r.promptTokens, r.completionTokens)
        dao.insert(
            Usage(
                at = System.currentTimeMillis(), model = model.id, role = role, promptTokens = r.promptTokens,
                completionTokens = r.completionTokens, costUsd = cost, estimated = r.estimated || (r.costUsd ?: 0.0) <= 0,
            ),
        )
        return cost
    }

    companion object {
        private const val CACHE_AGE = 7 * 24 * 3_600_000L
        fun startOfDay(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun startOfMonth(): Long = LocalDate.now().withDayOfMonth(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun usd(v: Double): String = String.format(Locale.US, if (v == 0.0 || v >= 0.01) "US$%.2f" else if (v >= 0.00001) "US$%.5f" else "US$%.8f", v)
        /** Sin redondear a cero ni perder los céntimos pequeños. */
        fun exact(v: Double): String = if (v == 0.0) "US$0" else "US$" + java.math.BigDecimal(v).round(java.math.MathContext(4)).stripTrailingZeros().toPlainString()
    }
}
