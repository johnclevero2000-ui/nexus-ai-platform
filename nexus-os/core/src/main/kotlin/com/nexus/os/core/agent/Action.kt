package com.nexus.os.core.agent

import com.nexus.os.core.ai.number
import com.nexus.os.core.ai.text
import com.nexus.os.core.code.Protocol
import com.nexus.os.core.util.clip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Lista cerrada de acciones. Lo que el modelo pida fuera de ella no se puede ni representar. */
sealed interface AgentAction {
    data class Tap(val id: Int) : AgentAction
    data class TypeText(val id: Int, val text: String, val submit: Boolean) : AgentAction
    data class Scroll(val down: Boolean) : AgentAction
    data class OpenApp(val name: String) : AgentAction
    data class WebSearch(val query: String) : AgentAction
    data class OpenUrl(val url: String) : AgentAction
    data object Back : AgentAction
    data object Home : AgentAction
    data object Wait : AgentAction
    data class Done(val message: String) : AgentAction
    data class Ask(val question: String) : AgentAction
}

data class PlannedStep(
    val action: AgentAction,
    val thought: String,
    val confidence: Double,
    /** Texto que debería verse si la acción salió bien. Se comprueba en la pantalla real. */
    val expect: String,
    /** Etapas de la tarea, solo cuando el modelo las propone o las cambia. */
    val plan: List<String> = emptyList(),
    /** Etapa en curso, empezando en 1. Cero si no se indicó. */
    val stage: Int = 0,
)

class InvalidPlan(message: String) : Exception(message)

object ActionParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String): PlannedStep {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) throw InvalidPlan("la respuesta no contiene una acción")
        val read = runCatching { json.parseToJsonElement(raw.substring(start, end + 1)) as JsonObject }.getOrNull()
            // Varias respuestas seguidas: vale la primera. Después se vuelve a mirar la pantalla y se pide otra.
            ?: Protocol.loose(raw)?.takeIf { "action" in it } ?: throw InvalidPlan("la acción no es JSON válido")
        val o = named(plain(read))

        fun str(key: String) = o[key].text()?.trim().orEmpty()
        fun need(key: String) = str(key).ifEmpty { throw InvalidPlan("falta «$key»") }
        fun id() = o["id"].number()?.toInt() ?: throw InvalidPlan("falta «id»")

        val action = when (val name = str("action").lowercase()) {
            "tap" -> AgentAction.Tap(id())
            "type" -> AgentAction.TypeText(id(), need("text").take(2_000), str("submit") == "true")
            "scroll" -> AgentAction.Scroll(str("direction") != "up")
            "open_app" -> AgentAction.OpenApp(need("text"))
            "search" -> AgentAction.WebSearch(need("text"))
            "open_url" -> AgentAction.OpenUrl(WebAddress.of(need("text")))
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "wait" -> AgentAction.Wait
            "done" -> AgentAction.Done(need("text"))
            "ask" -> AgentAction.Ask(need("text"))
            else -> throw InvalidPlan("acción desconocida «${name.clip(20)}». Ejemplo: {\"action\":\"tap\",\"id\":4}")
        }
        return PlannedStep(
            action = action,
            thought = str("thought").clip(200),
            // Los modelos económicos a veces la omiten. Eso no significa que duden, y lo sensible pide permiso de todas formas.
            confidence = o["confidence"].number()?.coerceIn(0.0, 1.0) ?: 0.5,
            expect = str("expect").take(80),
            plan = (o["plan"] as? JsonArray).orEmpty().mapNotNull { it.text()?.trim()?.clip(80)?.takeIf(String::isNotEmpty) }.take(8),
            stage = o["stage"].number()?.toInt()?.coerceIn(0, 8) ?: 0,
        )
    }

    /** El dato en un campo con otro nombre: {"action":"open_url","url":"…"}. Solo si «text» no dice nada. */
    private val OTHER = mapOf("open_url" to listOf("url", "link", "address"), "open_app" to listOf("app", "name", "package"), "search" to listOf("query", "q"), "type" to listOf("value", "input"), "done" to listOf("message", "result", "answer"), "ask" to listOf("question", "message"))
    private fun named(o: JsonObject): JsonObject {
        val other = OTHER[o["action"].text()?.trim()?.lowercase()] ?: return o
        if (!o["text"].text().isNullOrBlank()) return o
        val said = other.firstNotNullOfOrNull { k -> o[k].text()?.takeIf { it.isNotBlank() } } ?: return o
        return JsonObject(o + ("text" to JsonPrimitive(said)))
    }

    private val CALL = Regex("""^([a-z_]+)\s*(?:\((.*)\)|[: ]\s*(.+))$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    /** Qué va entre los paréntesis de cada acción. Las que no están aquí no llevan nada. */
    private val INSIDE = mapOf("tap" to listOf("id"), "type" to listOf("id", "text", "submit"), "scroll" to listOf("direction"), "open_app" to listOf("text"), "search" to listOf("text"), "open_url" to listOf("text"), "done" to listOf("text"), "ask" to listOf("text"))

    /**
     * Algunos modelos escriben «tap(13)» o {"action":{"name":"tap","id":13}} en vez de la acción y sus datos por separado. Se entiende lo mismo.
     * No añade acciones: la lista sigue cerrada, y si los datos se contradicen no se adivina cuál vale.
     */
    private fun plain(o: JsonObject): JsonObject {
        (o["action"] as? JsonObject)?.let { a ->
            val one = a.entries.singleOrNull()?.takeIf { it.key in INSIDE }
            val name = listOf("name", "type", "action").firstNotNullOfOrNull { k -> a[k].text()?.takeIf { it.isNotBlank() } }
            return when {
                one != null && one.value is JsonObject -> JsonObject(o + (one.value as JsonObject) + ("action" to JsonPrimitive(one.key)))
                one != null -> JsonObject(o + (INSIDE.getValue(one.key)[0] to one.value) + ("action" to JsonPrimitive(one.key)))
                name != null -> plain(JsonObject(o + (a - setOf("name", "type", "action")) + ("action" to JsonPrimitive(name))))
                else -> o
            }
        }
        val m = CALL.matchEntire(o["action"].text()?.trim().orEmpty()) ?: return o
        val name = m.groupValues[1].lowercase()
        val keys = INSIDE[name] ?: return if (m.groupValues[2].isBlank() && m.groupValues[3].isBlank()) JsonObject(o + ("action" to JsonPrimitive(name))) else o
        val inside = (m.groupValues[2] + m.groupValues[3]).trim()
        if (inside.isEmpty()) return JsonObject(o + ("action" to JsonPrimitive(name)))
        // Solo «type» lleva varias cosas; en el resto una coma es parte del texto.
        val values = if (name != "type") listOf(inside) else inside.split(',', limit = 2).let { p -> if (p.size < 2) p else Regex("""^(.*?)\s*,\s*(?:submit\s*[=:]\s*)?(true|false)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matchEntire(p[1].trim())?.let { listOf(p[0], it.groupValues[1], it.groupValues[2].lowercase()) } ?: p }
        val out = o.toMutableMap()
        keys.zip(values).forEach { (k, v) ->
            val x = v.trim().replace(Regex("^$k\\s*[=:]\\s*", RegexOption.IGNORE_CASE), "").trim().let { if (it.length > 1 && it.first() == it.last() && it.first() in "\"'") it.drop(1).dropLast(1) else it }.let { if (k == "id") it.trim('[', ']', ' ') else it }
            val now = o[k].text()?.trim().orEmpty()
            // «0» y «down» son los valores del ejemplo que se le enseña: no dicen nada.
            val filler = now.isEmpty() || now == "null" || k == "id" && now == "0" || k == "direction" || k == "submit" && now == "false"
            if (!filler && now != x) throw InvalidPlan("la acción dice «${x.clip(30)}» y «$k» dice «${now.clip(30)}»")
            out[k] = JsonPrimitive(x)
        }
        out["action"] = JsonPrimitive(name)
        return JsonObject(out)
    }
}
