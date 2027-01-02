package com.nexus.os.core.hermes

import com.nexus.os.core.ai.text
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Una función de NEXUS que el motor puede pedir. Todos sus datos son textos: [fields] nombre → para qué sirve. */
class PhoneTool(val name: String, val about: String, val fields: Map<String, String>, val run: suspend (Map<String, String>) -> Result<String>)

/** Servidor MCP mínimo por HTTP: presenta las funciones del teléfono al motor con el protocolo que ya entiende. */
class McpServer(private val version: String, private val list: () -> List<PhoneTool>) {
    private val tools get() = list(); private val json = Json { ignoreUnknownKeys = true }

    suspend fun handle(r: LocalRequest): LocalReply {
        if (r.method == "DELETE") return LocalReply(200, "{}"); if (r.method != "POST") return LocalReply(405, "{}")
        val o = runCatching { json.parseToJsonElement(r.body) as? JsonObject }.getOrNull() ?: return LocalReply(400, "{}")
        val id = o["id"] ?: return LocalReply(202); val p = o["params"] as? JsonObject
        fun ok(result: JsonObject) = LocalReply(200, buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("result", result) }.toString())
        fun bad(code: Int, m: String) = LocalReply(200, buildJsonObject { put("jsonrpc", "2.0"); put("id", if (id is JsonNull) JsonNull else id); putJsonObject("error") { put("code", code); put("message", m) } }.toString())
        return when (o["method"].text()) {
            "initialize" -> ok(buildJsonObject { put("protocolVersion", p?.get("protocolVersion").text() ?: "2025-06-18"); putJsonObject("capabilities") { putJsonObject("tools") {} }; putJsonObject("serverInfo") { put("name", "nexus"); put("version", version) } })
            "ping" -> ok(JsonObject(emptyMap()))
            "tools/list" -> ok(buildJsonObject { put("tools", buildJsonArray { tools.forEach { t -> add(buildJsonObject { put("name", t.name); put("description", t.about)
                putJsonObject("inputSchema") { put("type", "object"); putJsonObject("properties") { t.fields.forEach { (k, d) -> putJsonObject(k) { put("type", "string"); put("description", d) } } }; putJsonArray("required") { t.fields.keys.forEach { add(it) } } } }) } }) })
            "tools/call" -> { val t = tools.firstOrNull { it.name == p?.get("name").text() } ?: return bad(-32602, "Función desconocida"); val a = p?.get("arguments") as? JsonObject
                val given = t.fields.keys.associateWith { k -> a?.get(k).text().orEmpty().take(4_000) }; given.entries.firstOrNull { it.value.isBlank() }?.let { return result(id, "Falta «${it.key}»", true) }
                val out = try { t.run(given) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
                result(id, out.getOrElse { it.message ?: "No se pudo" }.take(8_000).ifBlank { "(vacío)" }, out.isFailure) }
            else -> bad(-32601, "Método no admitido")
        }
    }
    companion object { /** Así llama Hermes a las funciones de este servidor. */ const val PREFIX = "mcp__nexus__" }
    private fun result(id: kotlinx.serialization.json.JsonElement, text: String, error: Boolean) = LocalReply(200, buildJsonObject { put("jsonrpc", "2.0"); put("id", id); putJsonObject("result") { put("content", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", text) }) }); put("isError", error) } }.toString())
}
