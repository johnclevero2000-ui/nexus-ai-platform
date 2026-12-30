package com.nexus.os.core.radar

/** Canales de aviso. Android deja cambiar el sonido y la vibración de cada uno. */
enum class Channel(val id: String, val label: String) {
    CRITICAL("radar_critica", "Radar: críticos"), PRIORITY("radar_prioridad", "Radar: prioritarios"), AI("radar_ia", "Radar: inteligencia artificial"), ANDROID("radar_android", "Radar: Android"), APK("radar_apk", "Radar: nuevas APK"),
    UPDATE("radar_versiones", "Radar: actualizaciones"), TREND("radar_tendencias", "Radar: tendencias"), FOLLOWED("radar_seguidos", "Radar: desarrolladores seguidos"), DIGEST("radar_resumenes", "Radar: resúmenes"),
}

enum class NewsType(val label: String) {
    NEW_REPO("Repositorio nuevo"), DISCOVERED("Recién descubierto"), NEW_RELEASE("Nueva versión"), PRERELEASE("Versión preliminar"), NEW_APK("Nueva APK"), FOUND_APK("APK ya publicada, recién detectada"), NEW_MODEL("Modelo de IA nuevo"), NEW_QUANT("Nueva cuantización"), COMMIT("Cambios en el código"), RENAMED("Cambió de nombre"), TRENDING("Creciendo rápido"),
    AUTHOR_REPO("Nuevo repositorio de alguien que sigues"), DOCS("Documentación publicada"),
}

/** Cuánto urge un aviso. */
enum class Level(val label: String, val detail: String) {
    CRITICAL("Crítica", "Coincide con algo que marcaste expresamente"), HIGH("Alta", "Puntuación muy alta"), MEDIUM("Media", "Puntuación alta"), LOW("Baja", "Se guarda para el resumen");
}

/** Situaciones que merecen un aviso propio. Se detectan con los datos del proyecto, sin IA. */
enum class Special(val label: String, val detail: String) {
    ANDROID_AGENT("Agente para Android", "Aparece un agente nuevo que maneja Android"), SMALL_MODEL("Modelo pequeño", "Se publica un modelo de menos de 4.500 millones de parámetros, y no es una simple conversión"), FREE_ALTERNATIVE("Alternativa gratuita", "Aparece una alternativa abierta a algo de pago"),
    FOLLOWED_APK("APK de lo que sigues", "Un proyecto que sigues publica una APK"), FAST_GROWTH("Crecimiento rápido", "Un proyecto empieza a crecer deprisa, comprobado"), KEYBOARD("Similar a PixelBoard", "Un teclado con IA o basado en Gboard"), NEXUS("Mejora para NEXUS", "Encaja en una parte de esta aplicación y puntúa alto");

    companion object {
        private fun r(p: String) = Regex("(?<![a-z0-9])(?:$p)(?![a-z0-9])")
        private val AGENT = r("agents?|agentic|computer use|phone use"); private val ANDROID = r("android|phone|mobile"); private val DRIVES = r("control\\w*|automat\\w*|operat\\w*|gui|accessibility|phone use|computer use|tap|autonomous\\w*|drives?")
        private val ALT = r("(?:open source|free|foss|self hosted|privacy friendly) (?:\\w+ ){0,2}(?:alternative|replacement|clone)|alternative to"); private val BOARD = r("pixelboard|gboard"); private val SMART = r("ai|voice typing|dictation|llm|gemini|gpt|glide|material (?:3|you)")

        fun of(p: Project, type: NewsType, score: Int, model: ModelInfo?, followed: Boolean): Special? {
            val fresh = type in setOf(NewsType.NEW_REPO, NewsType.AUTHOR_REPO, NewsType.NEW_MODEL, NewsType.DISCOVERED)
            val t = p.text; val cats = Classifier.of(p)
            return when {
                type == NewsType.NEW_APK && followed -> FOLLOWED_APK
                type == NewsType.TRENDING -> FAST_GROWTH
                !fresh -> null
                Category.KEYBOARD in cats && (BOARD.containsMatchIn(t) || Category.ANDROID in cats && SMART.containsMatchIn(t)) -> KEYBOARD
                model == null && AGENT.containsMatchIn(t) && ANDROID.containsMatchIn(t) && DRIVES.containsMatchIn(t) && Category.ANDROID in cats -> ANDROID_AGENT
                model != null && model.small && (model.lineage == Lineage.OFFICIAL || model.lineage == Lineage.FINETUNE && score >= 70) -> SMALL_MODEL
                ALT.containsMatchIn(t) && Relevance.free(p.license) && score >= 60 -> FREE_ALTERNATIVE
                score >= 75 && Lab.areas(p).isNotEmpty() && model == null -> NEXUS
                else -> null
            }
        }
    }
}

data class News(
    /** Clave estable: la misma novedad no se avisa dos veces, aunque llegue por dos radares. */
    val key: String, val type: NewsType, val projectId: Long, val title: String, val score: Int, val alert: Alert, val category: Category, val followed: Boolean = false, val at: Long? = null, val level: Level = Level.MEDIUM, val special: Special? = null,
)

data class AlertRules(
    val enabled: Boolean = true, /** Desde aquí, prioridad media. */ val minScore: Int = 70, val maxPerHour: Int = 6, val group: Boolean = true,
    /** Minutos desde medianoche. Iguales = sin horario silencioso. */
    val quietFrom: Int = 22 * 60, val quietTo: Int = 7 * 60,
    /** Desde aquí, prioridad alta. */ val high: Int = 85, /** El nivel más bajo que suena. */ val sound: Level = Level.MEDIUM, val specials: Set<Special> = Special.entries.toSet(),
) {
    fun problem(): String? = if (minScore in 0..<high && high <= 100) null else "La prioridad alta tiene que empezar por encima de la media"
    /** [critical]: coincide con un tema que marcaste como crítico o con un radar tuyo de prioridad máxima. */
    fun level(score: Int, critical: Boolean, special: Special?): Level = when { critical -> Level.CRITICAL; score > high -> Level.HIGH; score >= minScore -> Level.MEDIUM; special != null && special in specials && score >= 55 -> Level.MEDIUM; else -> Level.LOW }
}

data class Decision(val single: List<News>, /** Se cuentan juntas en un solo aviso. */ val grouped: List<News>, /** Quedan para el resumen, sin sonar. */ val silent: List<News>)

object Alerts {
    fun quiet(r: AlertRules, minute: Int): Boolean = if (r.quietFrom == r.quietTo) false else if (r.quietFrom < r.quietTo) minute in r.quietFrom until r.quietTo else minute >= r.quietFrom || minute < r.quietTo

    /**
     * Decide qué suena. En la primera sincronización, y en horario silencioso, no suena nada: todo queda en la pantalla y en el resumen. Lo que
     * el usuario sigue expresamente pasa sin puntuación mínima.
     */
    fun decide(news: List<News>, r: AlertRules, sentLastHour: Int, known: Set<String>, minute: Int, first: Boolean): Decision {
        val fresh = news.filter { it.key !in known }.distinctBy { it.key }.groupBy { it.projectId }.flatMap { (id, l) -> if (id == 0L) l else listOf(l.maxBy { rank(it) }) }
        if (!r.enabled || first || quiet(r, minute)) return Decision(emptyList(), emptyList(), fresh)
        val (worthy, rest) = fresh.partition { it.alert != Alert.OFF && (it.followed || it.level.ordinal <= r.sound.ordinal && it.level != Level.LOW && (it.alert != Alert.LOW || it.level == Level.CRITICAL || it.special in r.specials)) }
        val order = worthy.sortedByDescending { rank(it) }
        val room = (r.maxPerHour - sentLastHour).coerceAtLeast(0)
        if (room == 0) return Decision(emptyList(), emptyList(), fresh)
        // Con más novedades que sitio, el último hueco es para el aviso agrupado.
        val singles = if (order.size <= minOf(room, 3) || !r.group) order.take(room) else order.take(minOf(room, 3) - 1)
        val left = order - singles.toSet()
        return if (r.group && left.isNotEmpty()) Decision(singles, left, rest) else Decision(singles, emptyList(), rest + left)
    }

    private fun rank(n: News) = n.score + (if (n.level == Level.CRITICAL) 80 else 0) + (if (n.special != null) 8 else 0) + (if (n.followed) 60 else 0) + (if (n.alert == Alert.HIGH) 25 else 0) + (if (n.type == NewsType.NEW_APK) 10 else 0)

    fun channel(n: News, top: Int): Channel = when {
        n.level == Level.CRITICAL -> Channel.CRITICAL
        n.type == NewsType.NEW_APK -> Channel.APK
        n.type == NewsType.NEW_RELEASE || n.type == NewsType.PRERELEASE || n.type == NewsType.COMMIT || n.type == NewsType.RENAMED -> Channel.UPDATE
        n.followed || n.type == NewsType.AUTHOR_REPO || n.type == NewsType.DOCS -> Channel.FOLLOWED
        n.score >= top || n.alert == Alert.HIGH || n.level == Level.HIGH -> Channel.PRIORITY
        n.type == NewsType.TRENDING -> Channel.TREND
        n.category in setOf(Category.ANDROID, Category.KEYBOARD) -> Channel.ANDROID
        else -> Channel.AI
    }
}
