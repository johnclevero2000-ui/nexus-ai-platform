package com.nexus.os.core.radar

import kotlin.math.min
import kotlin.random.Random

class Reply(val status: Int, headers: Map<String, String>, val body: String) {
    val headers = headers.mapKeys { it.key.lowercase() }
    fun header(name: String) = headers[name.lowercase()]
}

/** Lo que se sabe de la cuota de un servicio. [blockedUntil] manda sobre todo lo demás. */
data class Quota(val limit: Int? = null, val remaining: Int? = null, val resetAt: Long? = null, val blockedUntil: Long = 0, val failures: Int = 0, val reason: String = "", /** Nombre real de la cuota según el servicio: «core», «search»… */ val resource: String = "", /** Consultas hechas con tu cuenta de GitHub. */ val auth: Boolean = false)

/**
 * Cuándo se puede volver a preguntar. Sigue lo que pide cada servicio: Retry-After, la hora de reinicio o, si no dice nada, una espera que se
 * duplica con cada fallo y lleva una parte al azar para que muchos teléfonos no vuelvan a la vez.
 */
object QuotaPolicy {
    private const val MINUTE = 60_000L
    const val MAX_WAIT = 6 * 60 * MINUTE

    fun after(q: Quota, r: Reply, now: Long, random: Random = Random.Default): Quota {
        val remaining = r.header("x-ratelimit-remaining")?.toIntOrNull() ?: r.header("ratelimit-remaining")?.toIntOrNull() ?: r.header("ratelimit")?.let { Regex("r=(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val limit = r.header("x-ratelimit-limit")?.toIntOrNull() ?: r.header("ratelimit-limit")?.toIntOrNull()
        val reset = (r.header("x-ratelimit-reset") ?: r.header("ratelimit-reset"))?.toLongOrNull()?.let { if (it > 1_000_000_000) it * 1000 else now + it * 1000 }
            ?: r.header("ratelimit")?.let { Regex("t=(\\d+)").find(it)?.groupValues?.get(1)?.toLongOrNull() }?.let { now + it * 1000 }
        val known = Quota(limit ?: q.limit, remaining ?: q.remaining, reset ?: q.resetAt, resource = r.header("x-ratelimit-resource") ?: q.resource, auth = q.auth)
        return when (r.status) {
            in 200..399, 404, 410, 451 -> known
            403, 429 -> {
                val failures = q.failures + 1
                val asked = r.header("retry-after")?.trim()?.toLongOrNull()?.times(1000)
                val until = when { asked != null -> now + asked; remaining == 0 && reset != null -> reset + 1_000; else -> now + backoff(failures, random) }
                known.copy(blockedUntil = until.coerceIn(now + 1_000, now + MAX_WAIT), failures = failures, reason = if (r.status == 429 || remaining == 0) "se agotó la cuota" else "el servicio pidió esperar")
            }
            else -> known.copy(blockedUntil = now + backoff(q.failures + 1, random), failures = q.failures + 1, reason = "el servicio respondió ${r.status}")
        }
    }

    /** Sin conexión no se castiga al servicio: se reintenta pronto. */
    fun offline(q: Quota, now: Long) = q.copy(blockedUntil = now + 20_000, reason = "sin conexión")

    fun backoff(failures: Int, random: Random = Random.Default): Long { val base = min(MAX_WAIT, MINUTE shl (failures - 1).coerceIn(0, 9)); return base + random.nextLong(base / 3 + 1) }

    /** Milisegundos que faltan para poder preguntar, o cero. [reserve] deja un margen para lo que pida el usuario a mano. */
    fun wait(q: Quota, now: Long, reserve: Int = 0): Long = when {
        q.blockedUntil > now -> q.blockedUntil - now
        q.remaining != null && q.remaining <= reserve && q.resetAt != null && q.resetAt > now -> q.resetAt - now
        else -> 0
    }
}

/** Lo que se le enseña al usuario de cada fuente. */
enum class SourceState(val label: String) { ACTIVE("Activa"), OFF("Apagada"), SETUP("Pendiente de configuración"), OFFLINE("Temporalmente sin conexión"), LIMITED("Limitada por su cuota"), FAILING("No responde bien"), UNSUPPORTED("No compatible");
    companion object {
        fun of(enabled: Boolean, lastRun: Long, error: String, quotas: List<Quota>, now: Long): SourceState = when {
            !enabled -> OFF
            quotas.any { it.blockedUntil > now && it.reason == "sin conexión" } || "conexión" in error -> OFFLINE
            quotas.any { QuotaPolicy.wait(it, now) > 0 } || "cuota" in error || "esperar" in error -> LIMITED
            error.isNotEmpty() -> FAILING
            else -> ACTIVE
        }
    }
}
