package com.nexus.os.core.hermes

import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.OpenUncensoredClient
import com.nexus.os.core.ai.Tokens
import com.nexus.os.core.ai.number
import com.nexus.os.core.ai.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

data class RelayUsage(val prompt: Int, val completion: Int, val costUsd: Double?, val estimated: Boolean, val cached: Int = 0)

/** Permiso para una consulta: a dónde va, con qué clave, y dónde se anota lo que costó. La reserva ya está hecha. */
interface RelayTicket {
    val baseUrl: String; val key: String?; val model: String; val maxTokens: Int; val openUncensored: Boolean
    /** Se llama siempre una vez. Null: el proveedor la rechazó sin cobrar. */
    suspend fun settle(usage: RelayUsage?)
}
/** Abre una consulta o lanza [AiException] con el motivo, por ejemplo el presupuesto. [aux]: tareas internas del motor, que van al modelo barato. */
fun interface RelayDesk { suspend fun open(aux: Boolean, promptTokens: Int): RelayTicket }
/** Cómo se adelgaza una consulta: [off] son las herramientas que se iban a negar. Null: se envía tal cual. */
class RelayDiet(val off: Set<ToolGroup>)

/**
 * El motor pide los modelos a NEXUS y NEXUS al proveedor. Así la clave nunca sale de la aplicación, el límite de gasto se comprueba antes de cada
 * consulta y se apunta el coste real. El motor no puede elegir modelo ni proveedor: solo «principal» o «auxiliar».
 */
class LlmRelay(private val diet: () -> RelayDiet? = { null }, private val desk: RelayDesk) {
    constructor(desk: RelayDesk) : this({ null }, desk)
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun chat(body: String): LocalReply {
        val raw = runCatching { json.parseToJsonElement(body) as JsonObject }.getOrNull() ?: return error(400, "bad_request", "Petición no válida")
        if (raw["messages"] !is JsonArray) return error(400, "bad_request", "Faltan los mensajes"); val o = diet()?.let { Diet.apply(raw, it.off) } ?: raw
        val prompt = estimate(o); val wantsStream = o["stream"].text() == "true"
        val t = try { desk.open(o["model"].text() == AUX, prompt) } catch (e: AiException) { return error(if (e.code == "budget") 402 else if (e.status in 400..499) e.status else 503, e.code ?: "nexus", e.message.orEmpty()) }
        var settled = false
        suspend fun settle(u: RelayUsage?) { if (!settled) { settled = true; withContext(NonCancellable) { t.settle(u) } } }
        val c = try { withContext(Dispatchers.IO) { connect(t, rewrite(o, t)) } } catch (e: CancellationException) { settle(RelayUsage(prompt, 0, null, true)); throw e } catch (e: IOException) { settle(if (e is java.net.UnknownHostException || e is java.net.ConnectException) null else RelayUsage(prompt, 0, null, true)); return error(503, "network", "Sin conexión con el proveedor de IA") }
        val status = try { c.responseCode } catch (e: IOException) { settle(RelayUsage(prompt, 0, null, true)); c.disconnect(); return error(504, "timeout", "El proveedor de IA tardó demasiado") }
        if (status !in 200..299) { settle(if (status in 300..499) null else RelayUsage(prompt, 0, null, true)); c.disconnect(); return error(if (status == 429) 429 else if (status >= 500) 503 else if (status in 300..399) 502 else status, "provider_$status", explain(status)) }
        // Siempre se pide en vivo, para conocer el consumo aunque se corte. Si el motor no lo quería así, se junta aquí.
        if (!wantsStream) { val all = Gather(json); var broken = false
            try { withContext(Dispatchers.IO) { c.inputStream.bufferedReader().forEachLine { all.add(it) } } } catch (e: IOException) { broken = true } finally { settle(all.usage(prompt)); runCatching { c.disconnect() } }
            return if (broken || !all.ended) error(503, "truncated", "La respuesta llegó incompleta") else LocalReply(200, all.whole(t.model).toString()) }
        return LocalReply(200, type = "text/event-stream", stream = { out ->
            val all = Gather(json)
            try { withContext(Dispatchers.IO) { c.inputStream.bufferedReader().use { r -> while (true) { val l = r.readLine() ?: break; all.add(l); out.write(l.toByteArray()); out.write(10); if (l.isEmpty()) out.flush() } } } }
            finally { settle(all.usage(prompt)); runCatching { c.disconnect() } } })
    }

    /** Lo que de verdad sale hacia el proveedor: el modelo y el tope los pone NEXUS. */
    internal fun rewrite(o: JsonObject, t: RelayTicket): JsonObject = buildJsonObject {
        o.forEach { (k, v) -> if (k in PASS) put(k, v) }
        put("model", t.model); put("stream", true); putJsonObject("stream_options") { put("include_usage", true) }
        put("max_tokens", minOf(t.maxTokens, (o["max_tokens"] ?: o["max_completion_tokens"]).number()?.toInt()?.takeIf { it > 0 } ?: t.maxTokens))
        // Razonar en oculto se paga como respuesta. Las familias que siempre razonan ya quedan fuera al elegir modelo.
        if (t.openUncensored) { put("reasoning_effort", "none"); putJsonObject("routing") { put("ignore", buildJsonArray { add("openrouter") }); put("strategy", "cost"); put("allow_fallbacks", false) } }
    }

    private fun connect(t: RelayTicket, body: JsonObject): HttpURLConnection = (URL(t.baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; doOutput = true; instanceFollowRedirects = false; connectTimeout = 15_000; readTimeout = 120_000
        setRequestProperty("Content-Type", "application/json; charset=utf-8"); setRequestProperty("Accept", "text/event-stream"); setRequestProperty("User-Agent", "NEXUS-OS-Android"); t.key?.let { setRequestProperty("Authorization", "Bearer $it") }
        outputStream.use { it.write(body.toString().toByteArray()) }
    }

    private fun error(status: Int, code: String, message: String) = LocalReply(status, buildJsonObject { putJsonObject("error") { put("message", message); put("code", code); put("type", "nexus_error") } }.toString())
    private fun explain(s: Int) = when (s) { 401, 403 -> "El proveedor de IA rechazó la clave. Revísala en NEXUS"; 402 -> "La cuenta del proveedor de IA no tiene saldo"; 404 -> "El modelo elegido ya no existe"; 429 -> "Demasiadas consultas seguidas"; in 500..599 -> "El proveedor de IA no está disponible"; else -> "El proveedor de IA rechazó la consulta ($s)" }

    /** Junta una respuesta que llega a trozos. */
    private class Gather(private val json: Json) {
        private val text = StringBuilder(); private var used: JsonObject? = null; private var finish: String? = null; private val calls = sortedMapOf<Int, Triple<String, StringBuilder, StringBuilder>>(); var ended = false
        fun add(line: String) { if (!line.startsWith("data:")) return; val d = line.substring(5).trim(); if (d == "[DONE]") { ended = true; return }
            val o = runCatching { json.parseToJsonElement(d) as? JsonObject }.getOrNull() ?: return; (o["usage"] as? JsonObject)?.let { used = it }
            val c = (o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return; c["finish_reason"].text()?.let { finish = it; ended = true }; val m = c["delta"] as? JsonObject ?: return; m["content"].text()?.let(text::append)
            (m["tool_calls"] as? JsonArray)?.forEach { x -> val k = x as? JsonObject ?: return@forEach; val f = k["function"] as? JsonObject; val i = k["index"].number()?.toInt() ?: 0
                val at = calls.getOrPut(i) { Triple(k["id"].text() ?: "call_$i", StringBuilder(), StringBuilder()) }; f?.get("name").text()?.let(at.second::append); f?.get("arguments").text()?.let(at.third::append) } }
        fun usage(prompt: Int): RelayUsage { val p = used?.get("prompt_tokens").number()?.toInt() ?: 0; val said = Tokens.estimate(text.toString()) + calls.values.sumOf { Tokens.estimate(it.third.toString()) + 8 }
            return if (p > 0) RelayUsage(p, used?.get("completion_tokens").number()?.toInt() ?: said, used?.get("cost").number()?.takeIf { it > 0 }, false, (used?.get("prompt_tokens_details") as? JsonObject)?.get("cached_tokens").number()?.toInt() ?: 0) else RelayUsage(prompt, said, null, true) }
        fun whole(model: String) = buildJsonObject { put("id", "nexus"); put("object", "chat.completion"); put("model", model)
            put("choices", buildJsonArray { add(buildJsonObject { put("index", 0); put("finish_reason", finish ?: "stop"); putJsonObject("message") { put("role", "assistant"); put("content", text.toString())
                if (calls.isNotEmpty()) put("tool_calls", buildJsonArray { calls.values.forEach { (id, n, a) -> add(buildJsonObject { put("id", id); put("type", "function"); putJsonObject("function") { put("name", n.toString()); put("arguments", a.toString()) } }) } }) } }) })
            used?.let { put("usage", it) } }
    }

    companion object {
        const val MAIN = "nexus-principal"; const val AUX = "nexus-auxiliar"
        private val PASS = setOf("messages", "tools", "tool_choice", "parallel_tool_calls", "temperature", "top_p", "stop", "response_format", "max_tokens")
        /** El JSON de las herramientas ocupa menos tokens de los que parece; se cuenta de más a propósito, para que la reserva no se quede corta. */
        fun estimate(o: JsonObject): Int = (o["messages"].toString().length + o["tools"]?.toString().orEmpty().length) / 3
    }
}

/** Otro proveedor compatible con la API de OpenAI. Sin precio no se usa: un coste desconocido no es gratis. */
data class AiProvider(val id: String, val label: String, val baseUrl: String, val model: String, val inputPerMTok: Double?, val outputPerMTok: Double?, val auxModel: String = "") {
    val local get() = host(baseUrl) in setOf("127.0.0.1", "localhost")
    val ready get() = problem() == null
    fun problem(): String? = when {
        host(baseUrl) == null -> "La dirección no es válida"
        "openrouter" in baseUrl.lowercase() -> "OpenRouter no se usa en NEXUS"
        !baseUrl.startsWith("https://") && !local -> "La dirección tiene que empezar por https://"
        URI(baseUrl).userInfo != null || URI(baseUrl).query != null -> "Quita el usuario o los parámetros de la dirección"
        model.isBlank() -> "Falta el nombre exacto del modelo"
        !local && (inputPerMTok == null || outputPerMTok == null) -> "Escribe el precio por millón de tokens, tal como lo publica el proveedor"
        (inputPerMTok ?: 0.0) < 0 || (outputPerMTok ?: 0.0) < 0 -> "El precio no puede ser negativo"
        else -> null }
    companion object {
        /** Solo direcciones oficiales. Los modelos y precios los escribe el usuario: cambian y aquí no se inventan. */
        val KNOWN = listOf("DeepSeek" to "https://api.deepseek.com/v1", "Venice" to "https://api.venice.ai/api/v1", "OpenUncensored" to OpenUncensoredClient.BASE_URL, "Modelo en este teléfono" to "http://127.0.0.1:8080/v1")
        private fun host(u: String) = runCatching { URI(u.trim()).host?.lowercase() }.getOrNull()
    }
}
