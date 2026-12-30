package com.nexus.os.core.radar

import com.nexus.os.core.util.clip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

private val json = Json { ignoreUnknownKeys = true }
private fun parse(t: String) = runCatching { json.parseToJsonElement(t) }.getOrNull() as? JsonObject
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.b(k: String, d: Boolean) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: d
private fun JsonObject.l(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
private fun JsonObject.o(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun JsonObjectBuilder.list(k: String, l: Collection<String>) = putJsonArray(k) { l.forEach { add(JsonPrimitive(it)) } }

object FilterCodec {
    fun encode(f: RadarFilter): String = buildJsonObject {
        put("name", f.name); put("icon", f.icon); list("keywords", f.keywords); list("excluded", f.excluded); put("language", f.language); list("categories", f.categories.map { it.name })
        f.minStars?.let { put("minStars", it) }; f.maxStars?.let { put("maxStars", it) }
        put("maxAgeDays", f.maxAgeDays); put("author", f.author); put("license", f.license); put("androidOnly", f.androidOnly); put("apkOnly", f.apkOnly); put("everyMinutes", f.everyMinutes); put("alert", f.alert.name)
    }.toString()

    /** Un dato raro no invalida el radar: se queda con el valor por defecto. */
    fun decode(t: String, id: Long, enabled: Boolean, builtIn: String): RadarFilter? = parse(t)?.let { o ->
        RadarFilter(
            id, o.s("name").clip(40), o.s("icon").ifEmpty { "radar" }, o.l("keywords").map { it.clip(60) }.take(60), o.l("excluded").map { it.clip(60) }.take(60), o.s("language").clip(40), o.l("categories").mapNotNull { n -> Category.entries.firstOrNull { it.name == n } }.toSet(),
            o.i("minStars"), o.i("maxStars"), (o.i("maxAgeDays") ?: 0).coerceAtLeast(0), o.s("author").clip(60), o.s("license").clip(40), o.b("androidOnly", false), o.b("apkOnly", false), o.i("everyMinutes") ?: 0, Alert.entries.firstOrNull { it.name == o.s("alert") } ?: Alert.NORMAL, enabled, builtIn,
        )
    }
}

/** La ficha y la revisión de riesgos, para no volver a pedirlas a internet. */
object ReviewCodec {
    data class Saved(val facts: List<Fact>, val risk: RiskReport, val readme: String, val changes: String, val brief: Brief.Proposal?, val references: List<String> = emptyList(), val minSdk: Int? = null)

    fun encode(s: Saved): String = buildJsonObject {
        putJsonArray("facts") { s.facts.forEach { f -> addJsonObject { put("l", f.label); put("v", f.value); put("o", f.origin.name); put("s", f.source) } } }
        put("risk", s.risk.level.name); list("signals", s.risk.signals); list("reviewed", s.risk.reviewed); list("pending", s.risk.pending); put("readme", s.readme); put("changes", s.changes)
        s.brief?.let { list("brief", listOf(it.gives, it.improves, it.requirements, it.license, it.difficulty, it.resources, it.risks, it.savings, it.advice, it.problem, it.reusable, it.dependencies, it.benefit)) }; list("refs", s.references); s.minSdk?.let { put("minSdk", it) }
    }.toString()

    fun decode(t: String): Saved? = parse(t)?.let { o ->
        val b = o.l("brief")
        Saved(o.o("facts").map { Fact(it.s("l"), it.s("v"), Origin.entries.firstOrNull { x -> x.name == it.s("o") } ?: Origin.MISSING, it.s("s")) },
            RiskReport(RiskLevel.entries.firstOrNull { it.name == o.s("risk") } ?: RiskLevel.INSUFFICIENT, o.l("signals"), o.l("reviewed"), o.l("pending")), o.s("readme"), o.s("changes"),
            // Las fichas de versiones anteriores tenían nueve apartados.
            if (b.size >= 9) Brief.Proposal(b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7], b[8], b.getOrElse(9) { "" }, b.getOrElse(10) { "" }, b.getOrElse(11) { "" }, b.getOrElse(12) { "" }) else null, o.l("refs"), o.i("minSdk"))
    }
}

object InterestCodec {
    fun encode(l: List<Interest>) = l.joinToString("\n") { "${it.tier.name}:${it.phrase.replace('\n', ' ')}" }
    fun decode(t: String): List<Interest> = t.lines().mapNotNull { x -> Tier.entries.firstOrNull { it.name == x.substringBefore(':') }?.let { tier -> x.substringAfter(':').trim().takeIf { it.isNotEmpty() }?.let { Interest(it.clip(60), tier) } } }
}

/** Frase corta en español a partir de lo que ya se sabe. No traduce ni inventa: solo dice qué clase de proyecto es. */
object Blurb {
    fun of(p: Project, apk: Boolean): String {
        val c = Classifier.of(p)
        val noun = when {
            Category.KEYBOARD in c -> if (Category.AI in c) "Teclado con IA" else "Teclado"
            p.source == SourceId.HUGGING_FACE || c.first() == Category.MODEL -> "Modelo de IA"
            Category.AGENT in c -> "Agente de IA"
            c.first() == Category.VISION -> "Visión u OCR"; c.first() == Category.VOICE -> "Herramienta de voz"
            Category.ANDROID in c && Category.AI in c -> "Aplicación Android con IA"; Category.AI in c -> "Herramienta de IA"
            Category.ANDROID in c -> "Aplicación para Android"
            else -> when (c.first()) { Category.TERMINAL -> "Herramienta de terminal"; Category.AUTOMATION -> "Automatización"; Category.GAMES -> "Juegos"; Category.MEDIA -> "3D o multimedia"; Category.DATA -> "Bases de datos"; Category.PRODUCTIVITY -> "Productividad"; Category.DEV -> "Herramienta para programar"; else -> "Proyecto" }
        }
        val t = p.text
        val extra = listOfNotNull(
            "para Android".takeIf { Category.ANDROID in c && "Android" !in noun }, "funciona sin conexión".takeIf { Regex("(?<![a-z])(?:offline|on device)(?![a-z])").containsMatchIn(t) }, "sin root".takeIf { Regex("no root|without root|rootless").containsMatchIn(t) },
            "con APK".takeIf { apk }, p.language.takeIf { it.isNotEmpty() }?.let { "en $it" },
        )
        return noun + (if (extra.isEmpty()) "" else if (extra[0] == "para Android") " " + extra.joinToString(", ") else ", " + extra.joinToString(", "))
    }
}
