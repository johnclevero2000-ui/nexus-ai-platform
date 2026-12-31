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
    /** Puntuación de inteligencia que publica OpenUncensored, de 0 a 100. Null si no la publica. */
    val quality: Double? = null,
) {
    val priced: Boolean get() = inputPerMTok != null && outputPerMTok != null

    /** Las variantes "-thinking" gastan tokens de razonamiento: nunca se eligen automáticamente. */
    val thinking: Boolean get() = id.endsWith("-thinking")
    /** Según la documentación del proveedor, estas familias razonan siempre, aunque se les pida que no: gastan sin avisar y pueden no llegar a responder. */
    val alwaysThinks: Boolean get() = thinking || id.startsWith("muse-glimmer") || id.startsWith("nemochonk") || id.startsWith("deepseek-r1")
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

    /** Interpreta la clasificación pública de OpenUncensored. Solo se usa «intelligence»: la nota global también premia que el modelo no se niegue a nada, y eso no es calidad. */
    fun quality(body: String): Map<String, Double> = (json.parseToJsonElement(body).jsonObject["models"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        .mapNotNull { o -> val id = o["id"].text() ?: return@mapNotNull null; o["intelligence"].number()?.takeIf { it > 0 && it <= 100 }?.let { id to it } }.toMap()
    fun rated(models: List<ModelInfo>, scores: Map<String, Double>) = models.map { it.copy(quality = scores[it.id]) }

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
                .filter { it > 0 }.maxOrNull()?.let { Math.round(it * 1e6) / 1e6 }?.takeIf { it > 0 }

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
