package com.nexus.os.core.radar

import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.util.fold

/** Una búsqueda escrita con palabras normales, convertida en filtros. [notes] explica cómo se entendió. */
data class Ask(
    val raw: String, val words: List<String> = emptyList(), val android: Boolean = false, val noRoot: Boolean = false, val apk: Boolean = false, val offline: Boolean = false, val models: Boolean = false, val gguf: Boolean = false, val ramGb: Int? = null, val maxAge: Long? = null, val free: Boolean = false, val alternative: Boolean = false,
) {
    val empty get() = words.isEmpty() && !android && !noRoot && !apk && !offline && !models && !gguf && maxAge == null && !free && !alternative
    val notes: List<String> get() = listOfNotNull(
        words.takeIf { it.isNotEmpty() }?.joinToString(", ") { "«$it»" }, "modelos de IA".takeIf { models }, "GGUF".takeIf { gguf }, "para Android".takeIf { android }, "sin root".takeIf { noRoot }, "con APK comprobada".takeIf { apk }, "sin conexión".takeIf { offline }, ramGb?.let { "que quepan en $it GB de RAM" },
        maxAge?.let { "creados hace menos de ${Ago.text(it)}" }, "de código abierto".takeIf { free }, "alternativas".takeIf { alternative },
    )

    /** ¿Encaja un proyecto ya guardado? Lo que no se sabe no se da por cumplido. */
    fun ok(p: Project, spanish: String, hasApk: Boolean?, fit: Light?, model: ModelInfo?, now: Long): Boolean {
        val cats = Classifier.of(p)
        val t = p.text; val s by lazy { spanish.fold() }
        return words.all { w -> Words.matches(t, w) || SAME[w]?.let { it in cats } == true || s.isNotEmpty() && Words.matches(s, w) || w in p.fullName.lowercase() } &&
            (!models || model != null || p.source == SourceId.HUGGING_FACE || Category.MODEL in cats) && (!gguf || "gguf" in t || model?.formats?.contains("GGUF") == true) &&
            (!android || Category.ANDROID in cats || Category.KEYBOARD in cats || p.source == SourceId.FDROID || hasApk == true) && (!noRoot || !AppFit.needsRoot(t)) && (!apk || hasApk == true || p.source == SourceId.FDROID) &&
            (!offline || OFFLINE.containsMatchIn(t)) && (ramGb == null || fit == Light.GREEN || fit == Light.YELLOW) && (maxAge == null || p.createdAt != null && now - p.createdAt <= maxAge) && (!free || Relevance.free(p.license) || p.source == SourceId.FDROID) && (!alternative || ALT.containsMatchIn(t))
    }

    /** La misma búsqueda para GitHub. */
    fun github(now: Long): String {
        val w = words.filter { it != "ai" || words.size == 1 } + listOfNotNull("ai".takeIf { "ai" in words && words.size in 2..3 }, "android".takeIf { android && "android" !in words }, "alternative".takeIf { alternative }, "gguf".takeIf { gguf }, "llm".takeIf { models && !gguf && words.none { it in setOf("llm", "local llm") } }, "offline".takeIf { offline })
        val text = w.distinct().take(5).joinToString(" ") { if (' ' in it) "\"$it\"" else it }
        val date = maxAge?.let { " created:>=" + java.time.Instant.ofEpochMilli(now - it).truncatedTo(java.time.temporal.ChronoUnit.SECONDS) }.orEmpty()
        return (text + date + " fork:false archived:false").trim()
    }
    fun plain(): String = (words + listOfNotNull("alternative".takeIf { alternative })).ifEmpty { listOf(if (models || gguf) "" else if (android) "android" else "") }.joinToString(" ").trim()

    companion object {
        private val SAME = mapOf("ai" to Category.AI, "keyboard" to Category.KEYBOARD, "agent" to Category.AGENT, "voice" to Category.VOICE, "automation" to Category.AUTOMATION, "game" to Category.GAMES, "coding" to Category.DEV, "database" to Category.DATA, "productivity" to Category.PRODUCTIVITY, "terminal" to Category.TERMINAL)
        private val OFFLINE = Regex("(?<![a-z0-9])(?:offline|on device|fully local|runs? locally|no internet)(?![a-z0-9])")
        private val ALT = Regex("(?<![a-z0-9])(?:alternatives?|replacement for|clone of|open source version)(?![a-z0-9])")
        private val UNIT = mapOf("minuto" to 60_000L, "hora" to Growth.HOUR, "dia" to Growth.DAY, "semana" to 7 * Growth.DAY, "mes" to 30 * Growth.DAY)
        private val WITHIN = Regex("(?:hace )?(?:menos de|en (?:la|las|los|el)? ?ultim[oa]s?|(?:de )?(?:la|las|los|el)? ?ultim[oa]s?) (un[oa]?|media|\\d{1,3})? ?(minuto|hora|dia|semana|mes)e?s?\\b")

        fun parse(input: String): Ask {
            var s = " " + LocalCommandParser.clean(input).replace(Regex("^(?:busca|buscar|buscame|encuentra|muestra|muestrame|quiero|dame)(?:me)? "), "") + " "
            fun has(p: String): Boolean = Regex("(?<![a-z0-9])(?:$p)(?![a-z0-9])").let { r -> r.containsMatchIn(s).also { if (it) s = r.replace(s, " ") } }
            val age = WITHIN.find(s)?.let { m -> val n = when (m.groupValues[1]) { "", "un", "una", "uno" -> 1.0; "media" -> 0.5; else -> m.groupValues[1].toDouble() }; s = s.replace(m.value, " "); (n * UNIT.getValue(m.groupValues[2])).toLong() }
                ?: if (has("de hoy|hoy")) Growth.DAY else if (has("de ayer|ayer")) 2 * Growth.DAY else if (has("(?:de )?esta semana|recientes?")) 7 * Growth.DAY else if (has("(?:de )?este mes")) 30 * Growth.DAY else null
            val ram = Regex("(?:de |para |con |en )?(\\d{1,2}) ?gb(?: de)?(?: ram| memoria(?: ram)?)?").find(s)?.let { s = s.replace(it.value, " "); it.groupValues[1].toInt() }
            val noRoot = has("(?:que )?(?:no (?:necesiten?|requieran?|pidan?) |sin (?:necesidad de )?)root|no root|rootless")
            val apk = has("(?:con )?apks?(?: disponibles?| descargables?)?")
            val offline = has("sin (?:conexion|internet)(?: a internet)?|offline")
            val alternative = has("alternativas?(?: a)?")
            val paid = has("(?:aplicaciones|apps?|programas|herramientas) de pago|de pago")
            val free = has("gratuit[oa]s?|gratis|libres?|codigo abierto|open source") || paid
            val gguf = has("gguf")
            val models = has("modelos?(?: de (?:ia|inteligencia artificial|lenguaje))?(?: locales?)?|llms?") || gguf
            val android = has("(?:para |de |en )?(?:android|celulares|celular|telefonos?|moviles|movil|mi samsung)") || apk || noRoot
            s = Regex("(?<![a-z0-9])(?:publicad[oa]s?|cread[oa]s?|hace|menos|funcion\\w+|control(?:an|ar|en)|dentro|pued[ae]n?|ahorr\\w+|gastar|haya|hay|tenga[n]?|quepan?|mejores|mejor)(?![a-z0-9])").replace(s, " ")
            return Ask(input.trim(), RadarCommands.words(s.trim()).filter { it != "android" && it != "open source" }, android, noRoot, apk, offline, models, gguf, ram, age, free, alternative)
        }
    }
}
