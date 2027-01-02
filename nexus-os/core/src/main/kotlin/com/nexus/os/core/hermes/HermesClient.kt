package com.nexus.os.core.hermes

import com.nexus.os.core.ai.number
import com.nexus.os.core.ai.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder

class HermesException(val status: Int, val code: String?, message: String) : IOException(message)

/** Permiso que pide el motor. Se responde con su identidad exacta: una respuesta vieja no puede autorizar otra cosa. */
data class Approval(val promptId: String, val generation: Long, val command: String, val reason: String, val choices: List<String>, val deadline: Long)

/** Lo que cuenta el motor mientras trabaja. */
sealed interface HermesEvent {
    val seq: Int
    data class Text(override val seq: Int, val delta: String) : HermesEvent
    data class ToolStart(override val seq: Int, val id: String, val tool: String, val preview: String) : HermesEvent
    data class ToolEnd(override val seq: Int, val id: String, val tool: String, val seconds: Double, val error: Boolean, val preview: String) : HermesEvent
    data class Ask(override val seq: Int, val approval: Approval) : HermesEvent
    data class Settled(override val seq: Int, val promptId: String) : HermesEvent
    data class Helper(override val seq: Int, val done: Boolean, val text: String) : HermesEvent
    /** Estado final. [state]: completed, failed, cancelled o interrupted. */
    data class End(override val seq: Int, val state: String, val output: String, val error: String?, val input: Int, val generated: Int) : HermesEvent
    data class Other(override val seq: Int, val name: String) : HermesEvent
}

data class RunStatus(val id: String, val state: String, val session: String?, val output: String, val error: String?, val approvals: List<Approval>, val admission: String?, val generation: Long?) {
    val over get() = state in OVER
    companion object { val OVER = setOf("completed", "failed", "cancelled", "interrupted") }
}
data class HermesSession(val id: String, val title: String, val messages: Int, val tools: Int, val at: Long)
data class HermesMessage(val role: String, val text: String, val tool: String?)
data class HermesSkill(val name: String, val description: String, val category: String)
data class HermesJob(val id: String, val name: String, val prompt: String, val schedule: String, val enabled: Boolean, val next: String?, val last: String?)

object HermesEvents {
    private val json = Json { ignoreUnknownKeys = true }

    /** Una línea «data:» del motor. Null si no es un suceso. */
    fun parse(data: String): HermesEvent? {
        val o = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return null
        val seq = o["seq"].number()?.toInt() ?: -1; fun s(k: String) = o[k].text().orEmpty()
        return when (val name = o["event"].text() ?: return null) {
            "message.delta" -> HermesEvent.Text(seq, s("delta"))
            "message.interim" -> if (s("already_streamed") == "true") HermesEvent.Other(seq, name) else HermesEvent.Text(seq, s("text") + "\n")
            "tool.started" -> HermesEvent.ToolStart(seq, s("tool_call_id"), s("tool"), s("preview").take(600))
            "tool.completed" -> HermesEvent.ToolEnd(seq, s("tool_call_id"), s("tool"), o["duration"].number() ?: 0.0, s("error") == "true", s("preview").take(600))
            "approval.request" -> approval(o)?.let { HermesEvent.Ask(seq, it) } ?: HermesEvent.Other(seq, name)
            "approval.settled", "approval.responded" -> HermesEvent.Settled(seq, s("prompt_id"))
            "subagent.start" -> HermesEvent.Helper(seq, false, s("goal").ifEmpty { s("preview") }.take(200))
            "subagent.complete" -> HermesEvent.Helper(seq, true, s("summary").ifEmpty { s("status") }.take(300))
            "run.completed", "run.failed", "run.cancelled", "run.interrupted" -> { val u = o["usage"] as? JsonObject
                HermesEvent.End(seq, name.removePrefix("run."), s("output"), o["error"].let { (it as? JsonObject)?.get("message").text() ?: it.text() }, u?.get("input_tokens").number()?.toInt() ?: 0, u?.get("output_tokens").number()?.toInt() ?: 0) }
            else -> HermesEvent.Other(seq, name)
        }
    }

    fun approval(o: JsonObject): Approval? {
        val id = (o["prompt_id"] ?: o["request_id"]).text()?.takeIf { it.isNotBlank() } ?: return null
        return Approval(id, o["execution_generation"].number()?.toLong() ?: return null, o["command"].text().orEmpty().take(4_000), o["description"].text().orEmpty().take(500),
            (o["choices"] as? JsonArray).orEmpty().mapNotNull { it.text() }, ((o["deadline_at"].number() ?: 0.0) * 1_000).toLong())
    }

    fun status(o: JsonObject): RunStatus = RunStatus(o["run_id"].text().orEmpty(), o["status"].text().orEmpty(), o["session_id"].text(), o["output"].text().orEmpty(), o["error"].let { (it as? JsonObject)?.get("message").text() ?: it.text() },
        (o["pending_controls"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.takeIf { c -> c["kind"].text().let { k -> k == null || k == "approval" } }?.let(::approval) }, o["admission_id"].text(), o["execution_generation"].number()?.toLong())
}

/**
 * Cliente del servidor oficial de Hermes Agent. Solo habla con este mismo teléfono: la dirección se comprueba, para que la clave local no pueda
 * acabar en otro sitio.
 */
class HermesClient(private val base: () -> String, private val key: () -> String) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun version(): String? = try { (call("GET", "/health", timeout = 3_000) as? JsonObject)?.takeIf { it["status"].text() == "ok" }?.get("version").text() } catch (e: CancellationException) { throw e } catch (_: IOException) { null }
    suspend fun features(): Set<String> = ((call("GET", "/v1/capabilities") as JsonObject)["features"] as? JsonObject).orEmpty().filter { it.value.text() == "true" || it.value is JsonObject }.keys

    /** Empieza una tarea. [once] evita que un reintento la haga dos veces. */
    suspend fun start(input: String, session: String, instructions: String?, once: String): String =
        (call("POST", "/v1/runs", buildJsonObject { put("input", input); put("session_id", session); if (!instructions.isNullOrBlank()) put("instructions", instructions) }, mapOf("Idempotency-Key" to once)) as JsonObject)["run_id"].text() ?: throw HermesException(0, "no_run", "El motor no aceptó la tarea")
    suspend fun status(run: String): RunStatus = HermesEvents.status(call("GET", "/v1/runs/${seg(run)}") as JsonObject)
    suspend fun stop(run: String) { call("POST", "/v1/runs/${seg(run)}/stop", JsonObject(emptyMap())) }
    suspend fun answer(run: String, a: Approval, choice: String) { require(choice in a.choices) { "Esa respuesta no está disponible" }; call("POST", "/v1/runs/${seg(run)}/approval", buildJsonObject { put("request_id", a.promptId); put("execution_generation", a.generation); put("choice", choice) }) }
    suspend fun steer(run: String, text: String) { call("POST", "/v1/runs/${seg(run)}/steer", buildJsonObject { put("text", text) }) }
    /** El motor se reinició a mitad: se le confirma que aquello no va a terminar. No lo repite. */
    suspend fun forget(s: RunStatus) { call("POST", "/v1/runs/${seg(s.id)}/resolve-unknown", buildJsonObject { put("admission_id", s.admission ?: return); put("execution_generation", s.generation ?: return) }) }

    /** Sucesos de una tarea, en vivo. Termina con el último; si se corta, lanza [IOException] y se puede volver a llamar. */
    suspend fun follow(run: String, after: Int = -1, onEvent: suspend (HermesEvent) -> Unit) = io("GET", "/v1/runs/${seg(run)}/events", null, mapOf("Accept" to "text/event-stream") + (if (after >= 0) mapOf("Last-Event-ID" to "$after") else emptyMap()), 45_000) { c ->
        check(c)
        c.inputStream.bufferedReader().use { r -> while (true) { currentCoroutineContext().ensureActive(); val l = r.readLine() ?: throw IOException("El motor cortó la conexión")
            if (!l.startsWith("data:")) continue; val e = HermesEvents.parse(l.substring(5).trim()) ?: continue; if (e.seq in 0..after && e !is HermesEvent.End) continue; onEvent(e); if (e is HermesEvent.End) return@io } }
    }

    suspend fun sessions(): List<HermesSession> = list("/api/sessions?limit=50").map { o -> HermesSession(o["id"].text().orEmpty(), (o["title"].text() ?: o["preview"].text()).orEmpty().ifBlank { "Sin título" }, o["message_count"].number()?.toInt() ?: 0, o["tool_call_count"].number()?.toInt() ?: 0, ((o["last_active"].number() ?: o["started_at"].number() ?: 0.0) * 1_000).toLong()) }
    suspend fun messages(session: String): List<HermesMessage> = list("/api/sessions/${seg(session)}/messages?inline_images=false").map { o -> HermesMessage(o["role"].text().orEmpty(), o["content"].let { c -> c.text() ?: (c as? JsonArray)?.mapNotNull { (it as? JsonObject)?.get("text").text() }?.joinToString("\n") }.orEmpty(), o["tool_name"].text()) }
    suspend fun deleteSession(id: String) { call("DELETE", "/api/sessions/${seg(id)}") }

    suspend fun skills(): List<HermesSkill> = list("/v1/skills").map { o -> HermesSkill(o["name"].text().orEmpty(), o["description"].text().orEmpty(), o["category"].text().orEmpty()) }
    suspend fun toolsets(): Map<String, Boolean> = list("/v1/toolsets").associate { it["name"].text().orEmpty() to (it["enabled"].text() == "true") }

    suspend fun jobs(): List<HermesJob> = list("/api/jobs?include_disabled=true").map(::job)
    suspend fun addJob(name: String, prompt: String, schedule: String): HermesJob = job((call("POST", "/api/jobs", buildJsonObject { put("name", name); put("prompt", prompt); put("schedule", schedule) }) as JsonObject).let { it["job"] as? JsonObject ?: it })
    suspend fun jobAction(id: String, action: String) { require(action in setOf("pause", "resume", "run")); call("POST", "/api/jobs/${seg(id)}/$action", JsonObject(emptyMap())) }
    suspend fun deleteJob(id: String) { call("DELETE", "/api/jobs/${seg(id)}") }
    private fun job(o: JsonObject) = HermesJob(o["id"].text().orEmpty(), o["name"].text().orEmpty(), o["prompt"].text().orEmpty(), (o["schedule_display"].text() ?: o["schedule"].let { (it as? JsonObject)?.get("display").text() ?: it.text() }).orEmpty(), o["enabled"].text() != "false" && o["state"].text() != "paused", o["next_run_at"].text(), o["last_status"].text())

    private suspend fun list(path: String): List<JsonObject> = when (val r = call("GET", path)) { is JsonArray -> r; is JsonObject -> (r["data"] ?: r["items"] ?: r["sessions"] ?: r["messages"] ?: r["jobs"] ?: r["skills"]) as? JsonArray; else -> null }.orEmpty().mapNotNull { it as? JsonObject }

    private suspend fun call(method: String, path: String, body: JsonElement? = null, headers: Map<String, String> = emptyMap(), timeout: Int = 30_000): JsonElement? =
        io(method, path, body, headers, timeout) { c -> check(c); c.inputStream.bufferedReader().readText().takeIf { it.isNotBlank() }?.let { json.parseToJsonElement(it) } }

    /** Se puede cancelar al instante: leer de la red no se interrumpe, así que la conexión se cierra aparte. */
    private suspend fun <T> io(method: String, path: String, body: JsonElement?, headers: Map<String, String>, timeout: Int, block: suspend (HttpURLConnection) -> T): T {
        val root = base(); if (!LOCAL.matches(root)) throw HermesException(0, "not_local", "El motor solo puede estar en este teléfono")
        val c = (URL(root + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            requestMethod = method; instanceFollowRedirects = false; connectTimeout = 4_000; readTimeout = timeout; setRequestProperty("Authorization", "Bearer ${key()}"); headers.forEach { (k, v) -> setRequestProperty(k, v) } }
        val work = CoroutineScope(Dispatchers.IO).async { try { if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }; block(c) } finally { runCatching { c.disconnect() } } }
        try { return work.await() } catch (e: CancellationException) { work.cancel(); Thread { runCatching { c.disconnect() } }.apply { isDaemon = true }.start(); throw e }
    }

    private fun check(c: HttpURLConnection) { val s = c.responseCode; if (s in 200..299) return
        val e = runCatching { (json.parseToJsonElement(c.errorStream!!.bufferedReader().readText()) as JsonObject).let { it["error"] as? JsonObject ?: it } }.getOrNull(); val code = e?.get("code").text()
        throw HermesException(s, code, when { s == 401 || s == 403 -> "El motor no reconoce la clave local. Reinícialo"; code == "runtime_draining" -> "El motor se está apagando"; s == 404 -> "El motor ya no tiene esa tarea"; s == 409 -> "Esa respuesta llegó tarde o la tarea ya cambió"; s == 429 -> "El motor está ocupado. Espera a que termine lo anterior"; else -> "El motor respondió $s" + (e?.get("message").text()?.let { ": ${it.take(160)}" } ?: "") }) }
    private fun seg(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object { private val LOCAL = Regex("http://127\\.0\\.0\\.1:\\d{2,5}") }
}
