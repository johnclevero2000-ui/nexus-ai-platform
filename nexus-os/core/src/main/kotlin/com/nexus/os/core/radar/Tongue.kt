package com.nexus.os.core.radar

import com.nexus.os.core.util.fold

/** Idioma de una descripción, por su escritura y sus palabras más comunes. Códigos de dos letras; «» = no se sabe. */
object Tongue {
    private val COMMON = mapOf(
        "es" to setOf("de", "la", "el", "para", "con", "que", "los", "las", "una", "en", "y", "por", "del", "sin", "aplicacion", "tu", "es", "un", "se", "sobre"), "en" to setOf("the", "a", "an", "and", "for", "with", "of", "to", "in", "your", "on", "is", "from", "that", "by", "built", "using", "app", "based", "tool", "simple", "you", "it", "without", "open", "source"),
        "pt" to setOf("de", "para", "com", "uma", "um", "em", "do", "da", "e", "os", "as", "que", "por", "aplicativo", "nao", "seu", "sua", "no", "na", "ao"), "fr" to setOf("le", "la", "les", "des", "une", "un", "pour", "avec", "et", "du", "dans", "sur", "est", "votre", "de", "en", "par", "sans", "application"),
        "de" to setOf("der", "die", "das", "und", "fur", "mit", "ein", "eine", "von", "zu", "ist", "auf", "im", "den", "dem", "ohne", "nicht", "zur", "deine"), "it" to setOf("il", "la", "di", "per", "con", "una", "un", "e", "del", "della", "che", "le", "gli", "in", "da", "senza", "tua", "applicazione"),
    )
    val NAMES = mapOf("en" to "inglés", "zh" to "chino", "ja" to "japonés", "ko" to "coreano", "ru" to "ruso", "pt" to "portugués", "fr" to "francés", "de" to "alemán", "it" to "italiano", "ar" to "árabe", "hi" to "hindi", "uk" to "ucraniano", "vi" to "vietnamita", "id" to "indonesio", "tr" to "turco", "fa" to "persa", "th" to "tailandés", "el" to "griego", "he" to "hebreo", "pl" to "polaco", "nl" to "neerlandés")

    fun of(text: String): String {
        val letters = text.filter { it.isLetter() }
        if (letters.length < 3) return ""
        fun share(r: CharRange) = letters.count { it in r }.toDouble() / letters.length
        when {
            letters.any { it in '\u3040'..'\u30ff' } && share('\u3040'..'\u30ff') + share('\u4e00'..'\u9fff') > 0.2 -> return "ja"
            share('\uac00'..'\ud7a3') > 0.2 -> return "ko"
            share('\u4e00'..'\u9fff') > 0.15 -> return "zh"
            share('\u0400'..'\u04ff') > 0.3 -> return if (text.any { it in "іїєґ" }) "uk" else "ru"
            share('\u0600'..'\u06ff') > 0.3 -> return "ar"
            share('\u0900'..'\u097f') > 0.3 -> return "hi"
        }
        val words = Regex("[a-z]+").findAll(text.fold().replace(Regex("https?://\\S+|\\S+\\.(?:com|org|net|io|dev|ai)\\S*"), " ")).map { it.value }.toList()
        val score = COMMON.mapValues { (_, l) -> words.count { it in l } }
        val best = score.maxBy { it.value }
        val extra = if (Regex("[ñ¿¡]|ción\\b|ciones\\b").containsMatchIn(text)) "es" else if (Regex("[ãõ]|ção\\b|ções\\b").containsMatchIn(text)) "pt" else ""
        if (extra.isNotEmpty() && (score[extra] ?: 0) >= best.value - 1) return extra
        // El español comparte palabras con el portugués y el italiano: en empate manda el inglés, que es lo habitual, o el español.
        return if (best.value < 2 && best.key != "es") "en" else if (score["en"] == best.value) "en" else if (score["es"] == best.value) "es" else best.key
    }
}

/**
 * Arregla lo que un traductor automático suele estropear: los nombres propios. Traduce «Rust» por «Óxido» o «Flutter» por «Aleteo», y eso
 * cambia el significado.
 */
object Glossary {
    private val WRONG = mapOf(
        "Rust" to "óxido|herrumbre|oxidado", "Go" to "ir a|ir", "Flutter" to "aleteo|revoloteo|flutter", "Shell" to "cáscara|concha|caparazón", "Swift" to "rápido|veloz|vencejo", "Spring" to "primavera", "React" to "reaccionar|reacciona|reaccione", "Compose" to "componer|redactar|compón", "Docker" to "estibador", "Whisper" to "susurro|susurrar", "Ollama" to "llama",
        "Gemini" to "géminis", "Claude" to "claudio", "Cursor" to "", "Telegram" to "telegrama", "Discord" to "discordia|discordar", "Slack" to "holgura|flojo", "Signal" to "señal", "Python" to "pitón", "Ruby" to "rubí", "Blender" to "licuadora|batidora", "Unity" to "unidad", "Unreal" to "irreal", "Room" to "habitación|sala", "Shizuku" to "", "Obsidian" to "obsidiana", "Notion" to "noción", "Codex" to "códice", "Copilot" to "copiloto", "Termux" to "", "GitHub" to "", "Llama" to "",
    )
    /** Términos que se dicen igual en español técnico. */
    private val KEEP = listOf("API", "CLI", "SDK", "LLM", "MCP", "RAG", "OCR", "GGUF", "ONNX", "LoRA", "TUI", "GUI", "ADB", "APK", "Kotlin", "JavaScript", "TypeScript", "Android", "Linux", "Windows", "macOS", "iOS", "Shizuku", "Termux", "GitHub", "Jetpack", "Material You", "F-Droid", "WebAssembly", "Kubernetes", "OpenAI", "DeepSeek", "Qwen", "Gemma", "Mistral")

    fun repair(original: String, translated: String, name: String): String {
        var t = translated.trim()
        fun has(text: String, w: String) = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(w)}(?![\\p{L}\\p{N}])").containsMatchIn(text)
        val lost = mutableListOf<String>()
        for ((term, bad) in WRONG) if (has(original, term) && !has(t, term)) {
            val r = bad.takeIf { it.isNotEmpty() }?.let { Regex("(?<![\\p{L}])(?:$it)(?![\\p{L}])", RegexOption.IGNORE_CASE) }
            if (r != null && r.containsMatchIn(t)) t = r.replaceFirst(t, term) else lost += term
        }
        for (term in KEEP) if (has(original, term) && !has(t, term)) { val r = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(term)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE); if (r.containsMatchIn(t)) t = r.replace(t, term) else lost += term }
        t = Regex("(?<![\\p{L}\\p{N}-])AIs?(?![\\p{L}\\p{N}-])").replace(t, "IA")
        // Solo si es un nombre propio: un proyecto que se llama «notes» no necesita conservar esa palabra en la frase.
        val proper = name.any { it.isUpperCase() || it.isDigit() || it == '-' || it == '_' } || original.trimStart().startsWith(name)
        if (name.length > 2 && proper && has(original, name) && !has(t, name)) lost.add(0, name)
        // Si un nombre desapareció del todo, se añade: es mejor repetir que perder de qué se habla.
        return if (lost.isEmpty()) t else "$t (${lost.distinct().take(4).joinToString(", ")})"
    }

    /** Una traducción vacía, repetida en bucle o idéntica al original no sirve. */
    fun usable(original: String, translated: String): Boolean {
        val t = translated.trim()
        if (t.isEmpty() || t.length > original.length * 6 + 80) return false
        val w = t.fold().split(' ')
        return w.size < 8 || w.distinct().size > w.size / 4
    }
}
