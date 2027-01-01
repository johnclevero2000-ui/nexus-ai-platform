package com.nexus.os.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class ChatMessage(val role: String, val text: String, val imageJpegBase64: String? = null)

data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val maxTokens: Int,
    val temperature: Double = 0.4,
    val jsonOutput: Boolean = false,
)

data class ChatResult(
    val text: String,
    val promptTokens: Int,
    val completionTokens: Int,
    /** Coste real informado por el proveedor; null si no lo informó. */
    val costUsd: Double?,
    /** Verdadero si los tokens no vinieron del proveedor y se estimaron por longitud. */
    val estimated: Boolean,
    val truncated: Boolean,
)

class AiException(val status: Int, val code: String?, message: String) : IOException(message) {
    /** Merece la pena reintentar: corte de red, saturación o caída del proveedor. */
    val transient: Boolean get() = code == "network" || code == "unreached" || code == "timeout" || status == 429 || status >= 500
}

/**
 * Cliente de OpenUncensored, el único proveedor. La URL es constante: ningún texto de pantalla, respuesta del modelo
 * ni ajuste puede redirigir la clave a otro servidor. [baseUrl] solo se cambia en las pruebas.
 */
class OpenUncensoredClient(
    private val apiKey: () -> String?,
    private val baseUrl: String = BASE_URL,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** El catálogo es público: funciona aunque todavía no haya clave. No genera consumo. */
    suspend fun modelsJson(): String = get("/models?available=true")

    /** Clasificación pública de modelos, en la web del mismo proveedor. No lleva la clave ni ningún dato tuyo. */
    suspend fun rankingsJson(): String = get(if (baseUrl == BASE_URL) RANKINGS_URL else baseUrl.removeSuffix("/v1") + "/api/rankings.json")

    /** Saldo restante en USD. No genera consumo; también sirve para comprobar que la clave es válida. */
    suspend fun remainingUsd(): Double? {
        val data = json.parseToJsonElement(get("/credits", auth = true)).jsonObject["data"] as? JsonObject
        return data?.get("remaining_usd").number()
    }

    suspend fun chat(request: ChatRequest, onDelta: suspend (String) -> Unit = {}): ChatResult {
        val connection = open("/chat/completions", auth = true)
        return connection.use {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream")
            outputStream.use { it.write(encode(request).toString().toByteArray()) }
            check(this)
            readStream(this, request, onDelta)
        }
    }

    private suspend fun readStream(c: HttpURLConnection, request: ChatRequest, onDelta: suspend (String) -> Unit): ChatResult {
        val text = StringBuilder()
        var usage: JsonObject? = null
        var finish: String? = null
        var closed = false
        c.inputStream.bufferedReader().use { reader ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = reader.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.substring(5).trim()
                if (payload == "[DONE]") { closed = true; break }
                val chunk = runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: continue
                (chunk["error"] as? JsonObject)?.let { throw AiException(502, it["code"].text(), "El proveedor interrumpió la respuesta") }
                (chunk["usage"] as? JsonObject)?.let { usage = it }
                val choice = (chunk["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                choice["finish_reason"].text()?.let { finish = it }
                val delta = (choice["delta"] as? JsonObject)?.get("content").text()
                if (!delta.isNullOrEmpty()) {
                    text.append(delta)
                    onDelta(delta)
                }
            }
        }
        if (!closed && finish == null) throw AiException(502, "truncated_stream", "La respuesta llegó incompleta")
        val prompt = usage?.get("prompt_tokens").number()?.toInt() ?: 0
        val completion = usage?.get("completion_tokens").number()?.toInt() ?: 0
        val reported = prompt > 0
        return ChatResult(
            text = text.toString().trim(),
            promptTokens = if (reported) prompt else Tokens.estimate(request.messages),
            completionTokens = if (reported) completion else Tokens.estimate(text.toString()),
            costUsd = usage?.get("cost").number()?.takeIf { it >= 0 },
            estimated = !reported,
            truncated = finish == "length",
        )
    }

    internal fun encode(r: ChatRequest): JsonObject = buildJsonObject {
        put("model", r.model)
        putJsonArray("messages") {
            r.messages.forEach { m ->
                addJsonObject {
                    put("role", m.role)
                    if (m.imageJpegBase64 == null) put("content", m.text)
                    else putJsonArray("content") {
                        addJsonObject { put("type", "text"); put("text", m.text) }
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", "data:image/jpeg;base64,${m.imageJpegBase64}") }
                        }
                    }
                }
            }
        }
        put("max_tokens", r.maxTokens)
        put("temperature", r.temperature)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        // Sin razonamiento oculto: se paga como salida y las tareas de la app no lo necesitan.
        put("reasoning_effort", "none")
        if (r.jsonOutput) putJsonObject("response_format") { put("type", "json_object") }
        // Nunca OpenRouter, ruta más barata y sin cambiar a otro modelo cuyo precio no se ha comprobado.
        putJsonObject("routing") {
            putJsonArray("ignore") { add("openrouter") }
            put("strategy", "cost")
            put("allow_fallbacks", false)
        }
    }

    private suspend fun get(path: String, auth: Boolean = false): String =
        open(path, auth).use {
            check(this)
            inputStream.bufferedReader().readText()
        }

    private fun open(path: String, auth: Boolean): HttpURLConnection {
        val key = apiKey()?.trim().orEmpty()
        if (auth && key.isEmpty()) throw AiException(401, "missing_key", "Falta la clave de OpenUncensored")
        return (URL(if (path.startsWith("/")) baseUrl + path else path).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "NEXUS-OS-Android")
            if (key.isNotEmpty() && auth) setRequestProperty("Authorization", "Bearer $key")
        }
    }

    /**
     * Ejecuta la petición en IO. Si se cancela, vuelve al instante sin esperar a la red: leer de un socket no se puede
     * interrumpir, así que la conexión se cierra aparte. El botón de parada no depende de la velocidad de internet.
     */
    private suspend fun <T> HttpURLConnection.use(block: suspend HttpURLConnection.() -> T): T {
        val c = this
        val io = CoroutineScope(Dispatchers.IO)
        val work = io.async {
            try {
                c.block()
            } catch (e: AiException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                throw if (e is SocketTimeoutException && "connect" in e.message.orEmpty().lowercase()) AiException(0, "unreached", "No pude conectar con OpenUncensored")
                else if (e is SocketTimeoutException) AiException(0, "timeout", "OpenUncensored tardó demasiado en responder")
                // Sin conexión establecida no se envió nada; con un corte a medias no se puede saber.
                else if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.NoRouteToHostException) AiException(0, "unreached", "Sin conexión con OpenUncensored (${e.javaClass.simpleName})")
                else AiException(0, "network", "Sin conexión con OpenUncensored (${e.javaClass.simpleName})")
            } finally {
                runCatching { c.disconnect() }
            }
        }
        try {
            return work.await()
        } catch (e: CancellationException) {
            work.cancel()
            Thread { runCatching { c.disconnect() } }.apply { isDaemon = true }.start()
            throw e
        }
    }

    /** El cuerpo del error no se muestra tal cual: podría repetir la petición. Solo se conserva su código. */
    private fun check(c: HttpURLConnection) {
        val status = c.responseCode
        if (status in 200..299) return
        val body = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
        val code = runCatching { (json.parseToJsonElement(body!!).jsonObject["error"] as? JsonObject)?.get("code").text() }.getOrNull()
        throw AiException(status, code, explain(status))
    }

    companion object {
        const val BASE_URL = "https://api.openuncensored.com/v1"
        const val RANKINGS_URL = "https://openuncensored.com/api/rankings.json"

        fun explain(status: Int): String = when (status) {
            401, 403 -> "OpenUncensored rechazó la clave. Revísala en Configuración"
            402 -> "Tu cuenta de OpenUncensored no tiene saldo"
            404 -> "El modelo elegido ya no existe. Actualiza el catálogo"
            429 -> "Demasiadas solicitudes. Espera unos segundos"
            in 300..399 -> "Respuesta inesperada del proveedor ($status)"
            in 500..599 -> "OpenUncensored no está disponible ahora ($status)"
            else -> "El proveedor rechazó la solicitud ($status)"
        }
    }
}
