package com.nexus.os.core.radar

import com.nexus.os.core.util.fold
import java.time.Instant
import java.time.temporal.ChronoUnit

enum class Alert(val label: String) { HIGH("Prioritaria"), NORMAL("Normal"), LOW("Solo en resúmenes"), OFF("Sin avisos") }
enum class Tier(val label: String, val weight: Double) { MAX("Prioridad máxima", 1.0), HIGH("Prioridad alta", 0.75), LOW("Prioridad secundaria", 0.45) }

/** Un tema que interesa al usuario. Editable. */
data class Interest(val phrase: String, val tier: Tier)

/** Un radar: de fábrica o creado por el usuario. Los campos vacíos no filtran. */
data class RadarFilter(
    val id: Long = 0,
    val name: String,
    val icon: String = "radar",
    val keywords: List<String> = emptyList(),
    val excluded: List<String> = emptyList(),
    val language: String = "",
    val categories: Set<Category> = emptySet(),
    val minStars: Int? = null,
    val maxStars: Int? = null,
    /** Creado en los últimos N días. Cero = cualquier fecha. */
    val maxAgeDays: Int = 0,
    val author: String = "",
    val license: String = "",
    val androidOnly: Boolean = false,
    val apkOnly: Boolean = false,
    /** Cero = la frecuencia general del radar. */
    val everyMinutes: Int = 0,
    val alert: Alert = Alert.NORMAL,
    val enabled: Boolean = true,
    /** Radar de fábrica: AI, ANDROID, TRENDING, DEVELOPER, NEXUS. Vacío si lo creó el usuario. */
    val builtIn: String = "",
) {
    /** ¿Encaja el proyecto? [apk] es null si todavía no se miraron sus publicaciones. */
    fun matches(p: Project, now: Long, apk: Boolean? = null): Boolean {
        val text = p.text
        if (excluded.any { it.isNotBlank() && Words.contains(text, it) }) return false
        if (keywords.isNotEmpty() && keywords.none { Words.matches(text, it) }) return false
        if (language.isNotBlank() && p.language.isNotEmpty() && !p.language.equals(language, true)) return false
        if (language.isNotBlank() && p.language.isEmpty()) return false
        if (categories.isNotEmpty() && Classifier.of(p).none { it in categories }) return false
        if (minStars != null && (p.stars ?: 0) < minStars) return false
        if (maxStars != null && (p.stars ?: 0) > maxStars) return false
        if (maxAgeDays > 0 && (p.createdAt == null || now - p.createdAt > maxAgeDays * DAY)) return false
        if (author.isNotBlank() && !p.owner.equals(author.trim().removePrefix("@"), true)) return false
        if (license.isNotBlank() && !p.license.contains(license, true)) return false
        if (androidOnly && Compatibility.of(p).level == Compatibility.Level.NO) return false
        if (androidOnly && Compatibility.of(p).level == Compatibility.Level.UNKNOWN) return false
        // Sin haber mirado las publicaciones no se puede decir que no tenga APK: se decide más adelante.
        if (apkOnly && apk == false) return false
        return true
    }

    fun problem(): String? = when {
        name.isBlank() -> "Ponle un nombre"
        keywords.isEmpty() && author.isBlank() && language.isBlank() && categories.isEmpty() -> "Añade al menos una palabra clave, un autor, un lenguaje o una categoría"
        minStars != null && maxStars != null && minStars > maxStars -> "El mínimo de estrellas supera al máximo"
        everyMinutes != 0 && everyMinutes < 15 -> "Android no permite buscar en segundo plano con menos de 15 minutos"
        author.isNotBlank() && Canonical.githubUser(author) == null -> "Ese autor no es un usuario de GitHub válido"
        keywords.any { it.length > 60 } || keywords.size > 60 -> "Hay demasiadas palabras clave o son muy largas"
        else -> null
    }

    companion object { const val DAY = 86_400_000L }
}

object Words {
    private class Phrase(val text: String, val parts: List<String>)
    /** Las mismas frases se comparan con miles de proyectos: se preparan una vez. */
    private val ready = java.util.concurrent.ConcurrentHashMap<String, Phrase>()
    private fun prepare(phrase: String): Phrase = ready[phrase] ?: Phrase(normal(phrase), phrase.fold().split(' ', '-').filter { it.length > 1 && it !in STOP }.map(::normal)).also { if (ready.size > 2_000) ready.clear(); ready[phrase] = it }
    private fun normal(t: String) = t.fold().replace('-', ' ').replace('.', ' ').replace(Regex(" +"), " ").trim()

    /** La frase entera, con límites de palabra y plural en «s». Sin expresiones regulares: se llama cientos de veces por proyecto. */
    private fun find(text: String, p: String): Boolean {
        if (p.isEmpty()) return false
        var i = text.indexOf(p)
        while (i >= 0) {
            val end = i + p.length
            if ((i == 0 || !word(text[i - 1])) && (end == text.length || !word(text[end]) || text[end] == 's' && (end + 1 == text.length || !word(text[end + 1])))) return true
            i = text.indexOf(p, i + 1)
        }
        return false
    }
    private fun word(c: Char) = c in 'a'..'z' || c in '0'..'9'

    /** [folded]: texto de [Project.text]. */
    fun contains(folded: String, phrase: String): Boolean = find(folded, prepare(phrase).text)

    /** La frase entera o, si tiene varias palabras, todas ellas aunque estén separadas: «teclado con IA» y «teclado inteligente con IA». */
    fun matches(folded: String, phrase: String): Boolean = prepare(phrase).let { p -> find(folded, p.text) || p.parts.size > 1 && p.parts.all { find(folded, it) } }

    private val STOP = setOf("de", "con", "para", "the", "for", "and", "en", "la", "el", "los", "las", "un", "una", "of", "with")
}

/** Una consulta a GitHub. [key] identifica su marca de tiempo, para pedir solo lo nuevo la próxima vez. */
data class Query(val key: String, val text: String, val sort: String, val radar: Long)

/**
 * Reparte las consultas. GitHub admite cinco operadores y 256 caracteres por búsqueda, así que los temas se agrupan de seis en seis y cada
 * grupo tiene su propia ventana temporal. En cada pasada van los grupos que llevan más tiempo esperando: no se pierde nada, solo se turnan.
 */
object Planner {
    const val MAX_TERMS = 6
    private const val MAX_CHARS = 200
    /** Las ventanas se solapan: GitHub tarda en indexar y un repositorio puede aparecer con retraso. */
    const val OVERLAP = 45 * 60_000L
    const val FIRST_WINDOW = 3 * 86_400_000L

    fun terms(words: List<String>): List<String> = words.map { it.trim().replace("\"", "").replace(Regex("[(){}<>^~*\\\\]"), " ").replace(Regex("\\s+"), " ").trim() }.filter { it.length > 1 }
        .map { if (it.contains(Regex("[^A-Za-z0-9]"))) "\"$it\"" else it }.map { if (it.uppercase() in setOf("AND", "OR", "NOT")) "\"$it\"" else it }.distinctBy { it.lowercase() }

    fun groups(words: List<String>): List<List<String>> {
        val out = mutableListOf<MutableList<String>>()
        for (t in terms(words)) {
            val g = out.lastOrNull()
            if (g == null || g.size >= MAX_TERMS || g.sumOf { it.length + 4 } + t.length > MAX_CHARS) out += mutableListOf(t) else g += t
        }
        return out
    }

    private fun date(t: Long) = Instant.ofEpochMilli(t).truncatedTo(ChronoUnit.SECONDS).toString()

    fun plan(f: RadarFilter, watermark: (String) -> Long?, now: Long): List<Query> {
        val extra = buildString {
            if (f.language.isNotBlank()) append(" language:\"${f.language.replace("\"", "")}\"")
            Canonical.githubUser(f.author)?.takeIf { f.author.isNotBlank() }?.let { append(" user:$it") }
            if (f.license.isNotBlank() && Regex("[A-Za-z0-9.-]+").matches(f.license)) append(" license:${f.license.lowercase()}")
            when { f.minStars != null && f.maxStars != null -> append(" stars:${f.minStars}..${f.maxStars}"); f.minStars != null -> append(" stars:>=${f.minStars}"); f.maxStars != null -> append(" stars:<=${f.maxStars}") }
        }
        val groups = groups(f.keywords).map { it.joinToString(" OR ") }.ifEmpty { listOf("") }
        return groups.mapIndexed { i, g ->
            val key = "github:${f.id}:${f.builtIn}:$i:${g.hashCode()}"
            if (f.builtIn == TRENDING) return@mapIndexed Query(key, "$g created:>=${date(now - 45 * RadarFilter.DAY).take(10)} stars:>=8 fork:false archived:false$extra".trim(), "stars", f.id)
            val since = maxOf((watermark(key) ?: (now - FIRST_WINDOW)) - OVERLAP, now - 14 * RadarFilter.DAY)
            Query(key, "$g created:>=${date(since)} fork:false in:name,description,topics$extra".trim(), "updated", f.id)
        }
    }

    /** Proyectos con actividad que no son recién creados: sirve para encontrar lo que ya existía. Se usa en búsquedas del usuario. */
    fun manual(words: List<String>, now: Long, days: Int?, language: String = "", minStars: Int? = null): String =
        (words.joinToString(" ") { if (' ' in it) "\"$it\"" else it } + (if (days != null) " created:>=${date(now - days * RadarFilter.DAY)}" else "") + " fork:false archived:false" +
            (if (language.isNotBlank()) " language:$language" else "") + (if (minStars != null) " stars:>=$minStars" else "")).trim()

    /** Una sola búsqueda actualiza las estrellas de muchos proyectos: gasta una consulta en lugar de una por proyecto. */
    fun refresh(names: List<String>): List<String> = names.filter { Canonical.github(it) != null }.distinct().chunked(REFRESH).map { l -> l.joinToString(" ") { "repo:$it" } }
    const val REFRESH = 40

    /** Los que nunca se consultaron primero; después, los que llevan más tiempo esperando. */
    fun choose(all: List<Query>, watermark: (String) -> Long?, max: Int): List<Query> = all.sortedBy { watermark(it.key) ?: 0L }.take(max)

    const val AI = "AI"; const val ANDROID = "ANDROID"; const val TRENDING = "TRENDING"; const val DEVELOPER = "DEVELOPER"; const val NEXUS = "NEXUS"
}

/** Configuración inicial que pidió el usuario. Todo se puede cambiar en la aplicación. */
object Defaults {
    val interests: List<Interest> =
        listOf("Android AI Agent", "Computer Use Android", "AI Keyboard", "Android Automation", "Local LLM Android", "Offline AI", "Open Source AI", "Uncensored LLM", "Termux AI", "Browser Agent",
            "AI Assistant Android", "Multimodal Agent", "Token Optimization", "AI Memory", "Small Language Model", "GGUF Android", "MCP Android", "OpenUncensored").map { Interest(it, Tier.MAX) } +
        listOf("Kotlin", "Python", "Android productivity", "Open source APK", "F-Droid", "Voice assistant", "AI OCR", "Supabase", "Linux", "Android development", "AI programming", "Free AI tools").map { Interest(it, Tier.HIGH) } +
        listOf("Godot", "Blender", "Three.js", "MMORPG", "Game development", "AI 3D", "AI animation").map { Interest(it, Tier.LOW) }

    val radars: List<RadarFilter> = listOf(
        RadarFilter(name = "AI Radar", icon = "ai", builtIn = Planner.AI, keywords = listOf(
            "local llm", "offline llm", "uncensored", "abliterated", "heretic", "gguf", "deepseek", "qwen", "gemma", "llama.cpp", "mistral", "on-device ai", "autonomous agent", "computer use", "browser use", "browser agent",
            "android agent", "phone agent", "multimodal agent", "mcp server android", "agent memory", "ai memory", "token optimization", "context compression", "prompt compression", "local inference", "speech recognition", "voice assistant",
            "small language model", "rag chatbot", "openuncensored", "ollama", "image generation", "text to video")),
        RadarFilter(name = "Android Radar", icon = "android", builtIn = Planner.ANDROID, androidOnly = true, keywords = listOf(
            "android app", "android keyboard", "ai keyboard", "gboard", "android launcher", "android automation", "android assistant", "android browser", "shizuku", "accessibility service", "f-droid", "foss android", "open source apk", "apk",
            "android ai", "offline android", "no root", "material you", "jetpack compose", "android client", "tasker")),
        RadarFilter(name = "Trending Radar", icon = "trending", builtIn = Planner.TRENDING, alert = Alert.NORMAL, keywords = listOf("ai", "llm", "agent", "android", "mcp", "local", "termux", "keyboard", "ollama", "rag", "voice", "claude")),
        RadarFilter(name = "Developer Radar", icon = "code", builtIn = Planner.DEVELOPER, alert = Alert.LOW, keywords = listOf(
            "termux", "kali linux", "supabase", "ai coding", "coding agent", "agent framework", "free api", "android studio", "godot", "blender addon", "three.js", "kotlin multiplatform", "python automation", "mmorpg", "game development", "vector database", "linux tool", "javascript library")),
        RadarFilter(name = "Mejoras para NEXUS", icon = "nexus", builtIn = Planner.NEXUS, keywords = listOf(
            "gui agent", "screen understanding", "ui grounding", "android gui", "phone automation", "ocr android", "vision language model", "semantic memory", "context compression", "token saving", "whisper android", "text to speech android",
            "programming by demonstration", "deep research", "termux api", "llama.cpp android", "litert", "mlkit", "ime android")),
    )

    /** Temas para la sección «Mejoras para NEXUS» y la parte de la aplicación a la que ayudarían. */
    val nexusParts: List<Pair<Regex, String>> = listOf(
        Regex("gui agent|computer use|phone agent|android agent|ui grounding|screen understanding|accessibility") to "Agente y control de pantalla (AgentRunner, NexusAccessibilityService)",
        Regex("ocr|vision|vlm|multimodal|image") to "Lectura de pantalla y OCR (ScreenReader, Ocr)",
        Regex("memory|embedding|vector|semantic") to "Memoria (MemoryRanker, MemoryExtractor)",
        Regex("token|compression|context|prompt cach") to "Ahorro de tokens (ContextBuilder, Compressor, caché)",
        Regex("speech recognition|speech to text|asr|whisper|dictation") to "Dictado (Listener)",
        Regex("text to speech|tts|speech synthesis|voice") to "Voz de salida (Speaker)",
        Regex("demonstration|record and replay|macro|automation|workflow|tasker") to "Habilidades aprendidas y rutinas (SkillRunner, Routines)",
        Regex("deep research|web research|scrap|browser|crawler") to "Investigación web (ResearchEngine, WebReader)",
        Regex("termux|shell|terminal") to "Terminal (Termux, CommandReviewer)",
        Regex("gguf|llama cpp|litert|on device|local llm|small language model|offline") to "Modelos locales pequeños (hoy no existe: sería una pieza nueva)",
        Regex("keyboard|ime|input method") to "Teclado propio (hoy no existe: sería una pieza nueva)",
    )
}
