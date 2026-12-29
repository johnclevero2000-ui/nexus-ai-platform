package com.nexus.os.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Precios en USD por millón de tokens. Null cuando el proveedor no los publica. */
data class ModelInfo(
    val id: String,
    val available: Boolean,
    val contextLength: Int?,
    val inputPerMTok: Double?,
    val outputPerMTok: Double?,
    val vision: Boolean,
) {
    val priced: Boolean get() = inputPerMTok != null && outputPerMTok != null

    /** Las variantes "-thinking" gastan tokens de razonamiento: nunca se eligen automáticamente. */
    val thinking: Boolean get() = id.endsWith("-thinking")
}

object ModelCatalog {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Interpreta `GET /v1/models`. Descarta los modelos que solo se sirven por OpenRouter y toma el precio más
     * caro entre las rutas utilizables, para que el presupuesto nunca se quede corto si el router cambia de ruta.
     */
    fun parse(body: String): List<ModelInfo> {
        val data = json.parseToJsonElement(body).jsonObject["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.let(::model) }
    }

    private fun model(o: JsonObject): ModelInfo? {
        val id = o["id"].text()?.takeIf { it.isNotBlank() } ?: return null
        val modality = o["modality"].text()
        if (modality != null && modality != "text") return null
        val all = (o["providers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val usable = all.filter {
            it["configured"].text() != "false" && !it["name"].text().orEmpty().contains("openrouter", ignoreCase = true)
        }
        if (all.isNotEmpty() && usable.isEmpty()) return null

        val base = o["pricing"] as? JsonObject
        val routes = usable.mapNotNull { it["pricing"] as? JsonObject }
        fun price(route: String, top: String): Double? =
            (routes.mapNotNull { it[route].number() } + listOfNotNull(base?.get(top).number()?.times(1_000_000)))
                .filter { it > 0 }.maxOrNull()

        val inputs = (o["input_modalities"] as? JsonArray).orEmpty().mapNotNull { it.text() }
        return ModelInfo(
            id = id,
            available = o["available"].text() == "true",
            contextLength = o["context_length"].number()?.toInt(),
            inputPerMTok = price("input_per_mtok", "prompt"),
            outputPerMTok = price("output_per_mtok", "completion"),
            vision = "image" in inputs,
        )
    }
}

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
internal fun JsonElement?.number(): Double? = text()?.toDoubleOrNull()?.takeIf { it.isFinite() }
