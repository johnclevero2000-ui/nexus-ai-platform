package com.nexus.os.core.agent

import com.nexus.os.core.ai.number
import com.nexus.os.core.ai.text
import com.nexus.os.core.util.clip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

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
        val o = runCatching { json.parseToJsonElement(raw.substring(start, end + 1)) as JsonObject }
            .getOrElse { throw InvalidPlan("la acción no es JSON válido") }

        fun str(key: String) = o[key].text()?.trim().orEmpty()
        fun need(key: String) = str(key).ifEmpty { throw InvalidPlan("falta «$key»") }
        fun id() = o["id"].number()?.toInt() ?: throw InvalidPlan("falta «id»")

        val action = when (val name = str("action").lowercase()) {
            "tap" -> AgentAction.Tap(id())
            "type" -> AgentAction.TypeText(id(), need("text").take(2_000), str("submit") == "true")
            "scroll" -> AgentAction.Scroll(str("direction") != "up")
            "open_app" -> AgentAction.OpenApp(need("text"))
            "search" -> AgentAction.WebSearch(need("text"))
            "open_url" -> AgentAction.OpenUrl(need("text"))
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "wait" -> AgentAction.Wait
            "done" -> AgentAction.Done(need("text"))
            "ask" -> AgentAction.Ask(need("text"))
            else -> throw InvalidPlan("acción desconocida «${name.clip(20)}»")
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
}
