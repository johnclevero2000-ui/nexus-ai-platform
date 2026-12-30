package com.nexus.os.core.radar

import com.nexus.os.core.util.fold

enum class SourceId(val label: String, val home: String) {
    GITHUB("GitHub", "https://github.com"), HUGGING_FACE("Hugging Face", "https://huggingface.co"), FDROID("F-Droid", "https://f-droid.org"),
    GITLAB("GitLab", "https://gitlab.com"), CODEBERG("Codeberg", "https://codeberg.org"), HACKER_NEWS("Hacker News", "https://news.ycombinator.com"), RSS("Fuentes RSS", ""),
}

enum class Category(val label: String) {
    AI("Inteligencia artificial"), MODEL("Modelos"), AGENT("Agentes"), ANDROID("Android"), KEYBOARD("Teclados"), VOICE("Voz"), VISION("Visión y OCR"),
    AUTOMATION("Automatización"), TERMINAL("Termux y Linux"), DEV("Desarrollo"), GAMES("Juegos"), MEDIA("3D y multimedia"), DATA("Bases de datos"), PRODUCTIVITY("Productividad"), OTHER("Otros"),
}

/** Un proyecto tal como lo describe su fuente. Lo que la fuente no dice queda en null: nunca se rellena con suposiciones. */
data class Project(
    val source: SourceId,
    /** Identificador estable en la fuente: no cambia aunque el proyecto se renombre. */
    val externalId: String,
    val fullName: String,
    val owner: String,
    val name: String,
    val description: String,
    val url: String,
    val homepage: String = "",
    val language: String = "",
    val license: String = "",
    val topics: List<String> = emptyList(),
    val stars: Int? = null,
    val forks: Int? = null,
    val createdAt: Long? = null,
    val pushedAt: Long? = null,
    val archived: Boolean = false,
    val fork: Boolean = false,
    val branch: String = "",
    /** Tamaño en KB según la fuente. */
    val sizeKb: Int? = null,
) {
    val text: String by lazy { (name.replace('-', ' ').replace('_', ' ') + " " + description + " " + topics.joinToString(" ") { it.replace('-', ' ') }).fold().replace('.', ' ') }
    /** Clasificar cuesta más que todo lo demás junto: se hace una vez por proyecto. */
    val categories: List<Category> by lazy { Classifier.classify(this) }
    /** Para reconocer el mismo proyecto cuando llega por dos fuentes. */
    val canonical: String get() = Canonical.of(url)
}

data class Asset(val id: String, val name: String, val size: Long, val digest: String = "", val url: String = "", val downloads: Int? = null, /** Cuándo se subió: puede ser después de publicar la versión. */ val createdAt: Long? = null) {
    val isApk get() = name.endsWith(".apk", true) || name.endsWith(".apks", true) || name.endsWith(".xapk", true)
    /** Un APK para otra arquitectura no sirve en un Samsung actual. */
    val fitsArm64 get() = isApk && !Regex("x86|armeabi|armv7|arm-v7|mips", RegexOption.IGNORE_CASE).containsMatchIn(name) || isApk && name.contains("arm64", true)
}

data class Release(
    val id: String, val tag: String, val name: String, val publishedAt: Long?, val prerelease: Boolean, val notes: String, val url: String, val assets: List<Asset> = emptyList(),
) { val apks get() = assets.filter { it.isApk } }

object Canonical {
    private val REPO = Regex("^https?://(?:www\\.)?(github\\.com|gitlab\\.com|codeberg\\.org)/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?(?:[/?#].*)?$", RegexOption.IGNORE_CASE)
    private val NOT_REPOS = setOf("topics", "features", "about", "orgs", "sponsors", "settings", "marketplace", "search", "login", "explore", "collections", "apps", "users", "help")

    fun of(url: String): String = REPO.find(url.trim())?.let { "${it.groupValues[1]}/${it.groupValues[2]}/${it.groupValues[3]}".lowercase() }
        ?: url.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

    /** «dueño/repositorio» de un enlace de GitHub, o de un texto con esa forma. */
    fun github(text: String): String? {
        val t = text.trim()
        REPO.find(t)?.let { m -> return if (m.groupValues[1].equals("github.com", true) && m.groupValues[2].lowercase() !in NOT_REPOS) "${m.groupValues[2]}/${m.groupValues[3]}" else null }
        return t.takeIf { Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})/[A-Za-z0-9_.-]{1,100}").matches(it) }
    }

    /** Usuario u organización a partir de «@nombre», «nombre» o su enlace. */
    fun githubUser(text: String): String? {
        val t = text.trim().removePrefix("@").replace(Regex("^https?://(?:www\\.)?github\\.com/", RegexOption.IGNORE_CASE), "").removePrefix("orgs/").trimEnd('/').substringBefore('?')
        return t.takeIf { Regex("[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}").matches(it) && it.lowercase() !in NOT_REPOS }
    }
}

/** Clasificación por reglas, sin IA. Un proyecto puede tener varias categorías; la primera es la principal. */
object Classifier {
    private fun r(p: String) = Regex("(?<![a-z0-9])(?:$p)(?![a-z0-9])")
    private val RULES = listOf(
        Category.KEYBOARD to r("keyboards?|gboard|ime|input method|teclados?"),
        Category.MODEL to r("gguf|ggml|safetensors|quantized|quantization|fine ?tun\\w+|lora|llama|qwen\\w*|gemma\\w*|mistral|mixtral|deepseek\\w*|phi 4|abliterated|heretic|uncensored|small language models?|slm|text generation|modelos? de lenguaje"),
        Category.AGENT to r("ai agents?|agentic|agents?|computer use|browser use|browser agent|mcp|model context protocol|autonomous|agentes?"),
        Category.VISION to r("ocr|computer vision|vision language|vlm|image recognition|object detection|screen understanding|multimodal"),
        Category.VOICE to r("speech|voice|asr|tts|whisper|text to speech|speech to text|voz"),
        Category.AI to r("ai|llms?|gpt|chatgpt|claude|gemini|openai|ollama|rag|embeddings?|machine learning|deep learning|neural|inference|generative|stable diffusion|copilot|inteligencia artificial|prompt\\w*"),
        Category.ANDROID to r("android|apk|jetpack compose|material you|f ?droid|shizuku|accessibility service|launcher|wear ?os"),
        Category.TERMINAL to r("termux|linux|kali|shell|terminal|cli|bash"),
        Category.AUTOMATION to r("automation|automate|workflow|tasker|scraper|scraping|bot|automatizacion"),
        Category.GAMES to r("godot|unity|unreal|game|games|gamedev|mmorpg|game engine|juegos?"),
        Category.MEDIA to r("blender|three ?js|3d|animation|video|webgl|image generation|text to image|text to video|render\\w*|music"),
        Category.DATA to r("supabase|postgres\\w*|sqlite|database|vector db|redis|mongodb"),
        Category.PRODUCTIVITY to r("productivity|notes|note taking|todo|calendar|reminder|pdf|office"),
        Category.DEV to r("kotlin|python|javascript|typescript|sdk|api|framework|library|developer|ide|android studio|plugin"),
    )

    fun of(p: Project): List<Category> = p.categories

    internal fun classify(p: Project): List<Category> {
        val found = RULES.filter { it.second.containsMatchIn(p.text) }.map { it.first }.toMutableList()
        if (p.source == SourceId.HUGGING_FACE && Category.MODEL !in found) found.add(0, Category.MODEL)
        if (p.source == SourceId.FDROID && Category.ANDROID !in found) found += Category.ANDROID
        // Un modelo o un agente es IA aunque no lo diga con esas palabras.
        if (Category.AI !in found && (Category.MODEL in found || Category.AGENT in found && Regex("ai|llm|mcp|computer use|browser use|agentic").containsMatchIn(p.text))) found += Category.AI
        return found.ifEmpty { listOf(Category.OTHER) }
    }
}
