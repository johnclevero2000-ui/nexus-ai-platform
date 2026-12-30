package com.nexus.os.core.radar

import com.nexus.os.core.util.lower
import com.nexus.os.core.util.fold
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Qué relación tiene un modelo con otro que ya existía. Lo dice su autor en Hugging Face; si no lo dice, se queda en [UNKNOWN]. */
enum class Lineage(val label: String) {
    OFFICIAL("Lanzamiento oficial"), OFFICIAL_QUANT("Cuantización oficial"), QUANT("Nueva cuantización de un modelo existente"), FINETUNE("Variante de otro modelo"), MERGE("Mezcla de modelos"), ADAPTER("Adaptador (LoRA) de otro modelo"), CONVERSION("Conversión de otro modelo"),
    UNKNOWN("Publicación de la comunidad: no indica de qué modelo sale");
    val derived get() = this != OFFICIAL && this != UNKNOWN
}

/** Un archivo que se puede descargar. Los que vienen partidos se cuentan como uno, con el tamaño sumado. */
data class ModelFile(val name: String, /** Bytes, o null si todavía no se consultó. */ val size: Long?, val format: String, val quant: String, val sha256: String = "", val parts: Int = 1, /** Pieza auxiliar para ver imágenes: no es el modelo. */ val projector: Boolean = false)

data class ModelInfo(
    val id: String, val family: String, val lineage: Lineage, val base: String, /** Número de parámetros. */ val params: Long?, /** Verdadero si lo dicen los propios archivos; falso si solo se deduce del nombre. */ val paramsMeasured: Boolean,
    val architecture: String, val context: Int?, val modality: String, val formats: List<String>, val downloads: Int?, val gated: Boolean, val files: List<ModelFile>,
) {
    val small get() = params != null && params <= 4_500_000_000L
    val quants get() = files.map { it.quant }.filter { it.isNotEmpty() }.distinct()
    val paramsText get() = params?.let(::count)
    companion object {
        fun count(n: Long) = if (n >= 1_000_000_000) "%.1f".format(java.util.Locale.US, n / 1e9).removeSuffix(".0").replace('.', ',') + " mil millones" else "${n / 1_000_000} millones"
    }
}

/** Una consulta a Hugging Face: [params] ya va codificado. */
data class ModelTopic(val label: String, val params: String)

object Models {
    private val json = Json { ignoreUnknownKeys = true }
    /** Organizaciones que publican sus propios modelos, con la familia por la que se las conoce. */
    val OFFICIAL = mapOf("deepseek-ai" to "DeepSeek", "qwen" to "Qwen", "google" to "Gemma", "meta-llama" to "Llama", "mistralai" to "Mistral", "microsoft" to "Phi", "huggingfacetb" to "SmolLM", "ibm-granite" to "Granite", "liquidai" to "LFM", "openai" to "OpenAI", "nvidia" to "Nemotron",
        "apple" to "Apple", "tiiuae" to "Falcon", "allenai" to "OLMo", "stabilityai" to "Stability", "coherelabs" to "Command", "zai-org" to "GLM", "moonshotai" to "Kimi", "minimaxai" to "MiniMax", "openbmb" to "MiniCPM", "internlm" to "InternLM", "baidu" to "ERNIE", "tencent" to "Hunyuan", "bytedance-seed" to "Seed", "xiaomimimo" to "MiMo", "litert-community" to "LiteRT")
    /** Convierten y reempaquetan modelos ajenos: lo suyo nunca es un lanzamiento. */
    private val PACKERS = setOf("litert-community", "unsloth", "bartowski", "mradermacher", "thebloke", "lmstudio-community", "ggml-org", "onnx-community", "mlx-community", "quantfactory", "maziyarpanahi")
    private val FAMILIES = listOf("DeepSeek" to "deepseek", "Qwen" to "qwen|qwq", "Gemma" to "gemma", "Llama" to "llama", "Mistral" to "mistral|mixtral|ministral|magistral|devstral", "Phi" to "phi", "SmolLM" to "smollm|smolvlm", "Granite" to "granite", "LFM" to "lfm", "GLM" to "glm", "Falcon" to "falcon", "MiniCPM" to "minicpm", "Whisper" to "whisper", "Kimi" to "kimi")
        .map { it.first to Regex("(?<![a-z])(?:${it.second})") }
    private val TASKS = mapOf("text-generation" to "Generar texto", "image-text-to-text" to "Texto e imágenes", "any-to-any" to "Multimodal", "automatic-speech-recognition" to "Voz a texto", "text-to-speech" to "Texto a voz", "text-to-audio" to "Texto a audio", "feature-extraction" to "Embeddings", "sentence-similarity" to "Embeddings", "text-to-image" to "Texto a imagen",
        "image-to-text" to "Imagen a texto", "text-to-video" to "Texto a vídeo", "image-to-image" to "Imagen a imagen", "translation" to "Traducción", "summarization" to "Resumen", "text-classification" to "Clasificación de texto", "token-classification" to "Etiquetado de texto", "image-classification" to "Clasificación de imágenes", "object-detection" to "Detección de objetos", "audio-text-to-text" to "Texto y audio", "video-text-to-text" to "Texto y vídeo",
        "reinforcement-learning" to "Aprendizaje por refuerzo", "text-ranking" to "Ordenar textos", "audio-classification" to "Clasificación de audio", "image-segmentation" to "Segmentación de imágenes", "question-answering" to "Preguntas y respuestas", "robotics" to "Robótica", "time-series-forecasting" to "Series temporales")
    fun task(pipeline: String) = TASKS[pipeline] ?: pipeline.replace('-', ' ')

    private const val EXPAND = "&expand%5B%5D=author&expand%5B%5D=createdAt&expand%5B%5D=lastModified&expand%5B%5D=downloads&expand%5B%5D=likes&expand%5B%5D=tags&expand%5B%5D=pipeline_tag&expand%5B%5D=library_name&expand%5B%5D=gated&expand%5B%5D=private&expand%5B%5D=siblings&expand%5B%5D=safetensors&expand%5B%5D=gguf"
    private fun newest(p: String) = "$p&sort=createdAt&direction=-1&limit=30$EXPAND"
    /** Lo que se vigila. Se turnan: cada sincronización consulta unos pocos. */
    val TOPICS: List<ModelTopic> = listOf("deepseek-ai", "Qwen", "google", "meta-llama", "mistralai", "microsoft").map { ModelTopic(OFFICIAL.getValue(it.lowercase()), newest("author=$it")) } +
        listOf("Heretic" to "search=heretic", "Abliterated" to "search=abliterated", "Uncensored" to "search=uncensored", "Android" to "search=android", "Móvil" to "search=mobile", "LiteRT" to "search=litert", "Agentes" to "search=agent", "Pequeños" to "search=1b", "Mini" to "search=tiny",
            "Multimodales" to "pipeline_tag=image-text-to-text", "ONNX" to "filter=onnx", "Voz a texto" to "pipeline_tag=automatic-speech-recognition", "Texto a voz" to "pipeline_tag=text-to-speech", "Embeddings" to "pipeline_tag=feature-extraction").map { ModelTopic(it.first, newest(it.second)) } +
        // Los GGUF nuevos son miles al día: aquí interesan los que la gente ya está usando y los que se actualizan.
        listOf(ModelTopic("GGUF en tendencia", "filter=gguf&sort=trendingScore&direction=-1&limit=30$EXPAND"), ModelTopic("Tendencias", "sort=trendingScore&direction=-1&limit=30$EXPAND"), ModelTopic("GGUF actualizados", "filter=gguf&sort=lastModified&direction=-1&limit=30$EXPAND"))
    fun search(words: String, sort: String = "trendingScore", limit: Int = 40) = "search=${java.net.URLEncoder.encode(words, "UTF-8").replace("+", "%20")}&sort=$sort&direction=-1&limit=$limit$EXPAND"

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
    private fun JsonObject.list(k: String) = (this[k] as? JsonArray).orEmpty()

    fun parse(body: String): List<ModelInfo> = (runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonArray ?: throw BadResponse("la respuesta no se entiende")).mapNotNull { (it as? JsonObject)?.let(::info) }
    fun one(body: String): ModelInfo = (runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.let(::info) ?: throw BadResponse("la respuesta no se entiende")

    private fun info(o: JsonObject): ModelInfo? {
        val id = o.s("id").ifEmpty { o.s("modelId") }
        if ('/' !in id || (o["private"] as? JsonPrimitive)?.booleanOrNull == true) return null
        val tags = o.list("tags").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val files = files(o.list("siblings").mapNotNull { it as? JsonObject }.map { f -> Triple(f.s("rfilename"), f.n("size"), (f["lfs"] as? JsonObject)?.s("sha256").orEmpty()) })
        val formats = (files.map { it.format } + listOfNotNull("GGUF".takeIf { "gguf" in tags }, "ONNX".takeIf { "onnx" in tags }, "MLX".takeIf { "mlx" in tags }, "Safetensors".takeIf { "safetensors" in tags })).filter { it.isNotEmpty() }.distinct()
        val gguf = o["gguf"] as? JsonObject
        val measured = (gguf?.n("total") ?: (o["safetensors"] as? JsonObject)?.n("total"))?.takeIf { it > 100_000 }
        val (lineage, base) = lineage(id, tags, formats)
        val name = id.substringAfter('/')
        return ModelInfo(id, family(id), lineage, base, measured ?: named(name), measured != null, gguf?.s("architecture").orEmpty().ifEmpty { ((o["config"] as? JsonObject)?.s("model_type")).orEmpty() }, gguf?.n("context_length")?.toInt()?.takeIf { it in 256..20_000_000 },
            o.s("pipeline_tag"), formats, o.n("downloads")?.toInt(), o.s("gated").let { it.isNotEmpty() && it != "false" }, files)
    }

    fun family(id: String): String = id.substringAfter('/').lowercase().let { n -> FAMILIES.firstOrNull { it.second.containsMatchIn(n) }?.first } ?: OFFICIAL[id.substringBefore('/').lowercase()].orEmpty()

    /** «Qwen3-1.7B» → 1.700 millones. Es lo que dice el nombre, no una medida. */
    fun named(name: String): Long? = Regex("(?<![A-Za-z0-9.])(?:(\\d{1,2})x)?(\\d{1,4}(?:\\.\\d{1,2})?)([bBmM])(?![A-Za-z0-9])").find(name.replace('_', '-'))?.let { m ->
        val n = m.groupValues[2].toDouble() * (if (m.groupValues[3].equals("b", true)) 1e9 else 1e6) * (m.groupValues[1].toIntOrNull() ?: 1)
        n.toLong().takeIf { it in 1_000_000L..3_000_000_000_000L }
    }

    fun lineage(id: String, tags: List<String>, formats: List<String>): Pair<Lineage, String> {
        val owner = id.substringBefore('/').lowercase()
        val official = owner in OFFICIAL && owner !in PACKERS
        val relations = tags.filter { it.startsWith("base_model:") }.map { it.removePrefix("base_model:") }
        val named = relations.firstOrNull { it.startsWith("quantized:") || it.startsWith("finetune:") || it.startsWith("adapter:") || it.startsWith("merge:") }
        val base = named?.substringAfter(':') ?: relations.firstOrNull { ':' !in it && '/' in it }.orEmpty()
        // Una organización puede publicar una variante de su propio modelo: sigue siendo oficial si parte de lo suyo.
        val own = base.isEmpty() || base.substringBefore('/').lowercase() == owner
        return when {
            named?.startsWith("quantized:") == true -> if (official && own) Lineage.OFFICIAL_QUANT else if (formats.any { it == "GGUF" } || QUANT.containsMatchIn(id) || Regex("(?i)gguf|gptq|awq|exl\\d|bnb|\\dbit|nf4|fp8").containsMatchIn(id)) Lineage.QUANT else Lineage.CONVERSION
            official && own -> if (Regex("(?i)-(?:gguf|awq|gptq|fp8|int4|int8|onnx|mlx|qat)").containsMatchIn(id)) Lineage.OFFICIAL_QUANT else Lineage.OFFICIAL
            named?.startsWith("adapter:") == true -> Lineage.ADAPTER
            named?.startsWith("merge:") == true -> Lineage.MERGE
            named?.startsWith("finetune:") == true -> Lineage.FINETUNE
            owner in PACKERS || Regex("(?i)gguf|gptq|awq|-exl\\d|bnb-4bit").containsMatchIn(id) -> Lineage.QUANT
            Regex("(?i)-(?:mlx|onnx|litert|coreml|openvino)").containsMatchIn(id) -> Lineage.CONVERSION
            base.isNotEmpty() -> Lineage.FINETUNE
            else -> Lineage.UNKNOWN
        } to base
    }

    private val QUANT = Regex("(?i)(?<![A-Za-z0-9])((?:IQ\\d(?:_(?:XXS|XS|S|M|NL|K))*)|(?:Q\\d_K(?:_(?:XXL|XL|XS|S|M|L))?)|(?:Q\\d_[01](?:_\\d_\\d)?)|(?:TQ\\d_0)|BF16|F16|F32|FP16|MXFP4)(?![A-Za-z0-9])")
    fun quant(file: String): String = QUANT.findAll(file).lastOrNull()?.value?.uppercase().orEmpty()
    /** Bits por parámetro, aproximados. Solo para explicar, nunca para inventar un tamaño. */
    private val SPLIT = Regex("(?i)-(\\d{5})-of-(\\d{5})(?=\\.[a-z]+$)")

    fun format(name: String): String = name.lowercase().let { n -> when { n.endsWith(".gguf") -> "GGUF"; n.endsWith(".onnx") -> "ONNX"; n.endsWith(".litertlm") || n.endsWith(".task") || n.endsWith(".tflite") -> "LiteRT"; n.endsWith(".safetensors") -> "Safetensors"; n.endsWith(".bin") && "pytorch" in n -> "PyTorch"; n.endsWith(".pte") -> "ExecuTorch"; else -> "" } }

    fun files(raw: List<Triple<String, Long?, String>>): List<ModelFile> = raw.filter { format(it.first).isNotEmpty() }.groupBy { SPLIT.replace(it.first, "") }.map { (name, l) ->
        ModelFile(name, if (l.any { it.second == null }) null else l.sumOf { it.second!! }, format(name), quant(name.substringAfterLast('/')).ifEmpty { quant(name) }, if (l.size == 1) l[0].third else "", l.size, Regex("(?i)mmproj|projector").containsMatchIn(name))
    }.sortedWith(compareBy({ it.projector }, { it.size ?: Long.MAX_VALUE }, { it.name })).take(80)

    /** Frase en español con lo comprobado. */
    fun describe(m: ModelInfo): String = listOfNotNull(
        if (m.modality.isEmpty()) "Modelo de IA" else "Modelo de IA: ${task(m.modality).lower()}", m.family.takeIf { it.isNotEmpty() }?.let { "familia $it" }, m.paramsText?.let { "$it de parámetros" + if (m.paramsMeasured) "" else " según su nombre" },
        when { m.lineage == Lineage.QUANT || m.lineage == Lineage.OFFICIAL_QUANT -> "cuantización" + (if (m.base.isEmpty()) "" else " de ${m.base}"); m.lineage == Lineage.CONVERSION -> "conversión" + (if (m.base.isEmpty()) "" else " de ${m.base}"); m.lineage == Lineage.ADAPTER -> "adaptador" + (if (m.base.isEmpty()) "" else " para ${m.base}"); m.lineage.derived -> "variante" + (if (m.base.isEmpty()) "" else " de ${m.base}"); m.lineage == Lineage.OFFICIAL -> "lanzamiento oficial"; else -> null },
        m.formats.filter { it != "Safetensors" }.takeIf { it.isNotEmpty() }?.joinToString(", "),
    ).joinToString(" · ")

    /** El mismo modelo como proyecto del radar. */
    fun projects(body: String): List<Pair<Project, ModelInfo>> {
        val infos = parse(body).associateBy { it.id }
        return Parsers.huggingFace(body).mapNotNull { p -> infos[p.fullName]?.let { m -> p.copy(description = describe(m)) to m } }
    }
}

object ModelCodec {
    /** Los archivos, una línea cada uno, para guardarlos en una sola columna. */
    fun encode(l: List<ModelFile>) = l.joinToString("\n") { listOf(it.name.replace('\t', ' '), it.size ?: "", it.format, it.quant, it.sha256, it.parts, if (it.projector) 1 else 0).joinToString("\t") }
    fun decode(t: String): List<ModelFile> = t.lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 7 }?.let { ModelFile(it[0], it[1].toLongOrNull(), it[2], it[3], it[4], it[5].toIntOrNull() ?: 1, it[6] == "1") } }
}

/** Filtros de la pestaña de modelos. Los campos vacíos no filtran. */
data class ModelPick(
    val family: String = "", val official: Boolean = false, val maxParams: Long? = null, val maxFile: Long? = null, val architecture: String = "", val quant: String = "", val license: String = "", val minDownloads: Int = 0, val minLikes: Int = 0, val modality: String = "", val format: String = "",
    val light: Light? = null, val open: Boolean = false, val style: String = "", val maxAgeDays: Int = 0, val maxUpdatedDays: Int = 0,
) {
    val active get() = listOf(family.isNotEmpty(), official, maxParams != null, maxFile != null, architecture.isNotEmpty(), quant.isNotEmpty(), license.isNotEmpty(), minDownloads > 0, minLikes > 0, modality.isNotEmpty(), format.isNotEmpty(), light != null, open, style.isNotEmpty(), maxAgeDays > 0, maxUpdatedDays > 0).count { it }

    fun ok(m: ModelInfo, p: Project, fit: Light?, now: Long): Boolean = (family.isEmpty() || m.family == family) && (!official || m.lineage == Lineage.OFFICIAL || m.lineage == Lineage.OFFICIAL_QUANT) && (maxParams == null || m.params != null && m.params <= maxParams) &&
        (maxFile == null || m.files.any { !it.projector && it.size != null && it.size <= maxFile }) && (architecture.isEmpty() || m.architecture == architecture) && (quant.isEmpty() || quant in m.quants) && (license.isEmpty() || p.license.contains(license, true)) && (m.downloads ?: 0) >= minDownloads && (p.stars ?: 0) >= minLikes &&
        (modality.isEmpty() || m.modality == modality) && (format.isEmpty() || format in m.formats) && (light == null || fit == light) && (!open || !m.gated) && (style.isEmpty() || Regex("(?<![a-z])$style").containsMatchIn(p.fullName.fold().replace('-', ' '))) &&
        (maxAgeDays == 0 || p.createdAt != null && now - p.createdAt < maxAgeDays * RadarFilter.DAY) && (maxUpdatedDays == 0 || p.pushedAt != null && now - p.pushedAt < maxUpdatedDays * RadarFilter.DAY)
}
