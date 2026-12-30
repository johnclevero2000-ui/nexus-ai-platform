package com.nexus.os.core.radar

/** Canales de aviso. Android deja cambiar el sonido y la vibración de cada uno. */
enum class Channel(val id: String, val label: String) {
    PRIORITY("radar_prioridad", "Radar: prioritarios"), AI("radar_ia", "Radar: inteligencia artificial"), ANDROID("radar_android", "Radar: Android"), APK("radar_apk", "Radar: nuevas APK"),
    UPDATE("radar_versiones", "Radar: actualizaciones"), TREND("radar_tendencias", "Radar: tendencias"), FOLLOWED("radar_seguidos", "Radar: desarrolladores seguidos"), DIGEST("radar_resumenes", "Radar: resúmenes"),
}

enum class NewsType(val label: String) {
    NEW_REPO("Repositorio nuevo"), DISCOVERED("Recién descubierto"), NEW_RELEASE("Nueva versión"), PRERELEASE("Versión preliminar"), NEW_APK("Nueva APK"), COMMIT("Cambios en el código"), RENAMED("Cambió de nombre"), TRENDING("Creciendo rápido"),
    AUTHOR_REPO("Nuevo repositorio de alguien que sigues"), DOCS("Documentación publicada"),
}

data class News(
    /** Clave estable: la misma novedad no se avisa dos veces, aunque llegue por dos radares. */
    val key: String, val type: NewsType, val projectId: Long, val title: String, val score: Int, val alert: Alert, val category: Category, val followed: Boolean = false, val at: Long? = null,
)

data class AlertRules(
    val enabled: Boolean = true, val minScore: Int = 75, val maxPerHour: Int = 6, val group: Boolean = true,
    /** Minutos desde medianoche. Iguales = sin horario silencioso. */
    val quietFrom: Int = 22 * 60, val quietTo: Int = 7 * 60,
)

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
        val (worthy, rest) = fresh.partition { it.alert != Alert.OFF && it.alert != Alert.LOW && (it.followed || it.score >= r.minScore) }
        val order = worthy.sortedByDescending { rank(it) }
        val room = (r.maxPerHour - sentLastHour).coerceAtLeast(0)
        if (room == 0) return Decision(emptyList(), emptyList(), fresh)
        // Con más novedades que sitio, el último hueco es para el aviso agrupado.
        val singles = if (order.size <= minOf(room, 3) || !r.group) order.take(room) else order.take(minOf(room, 3) - 1)
        val left = order - singles.toSet()
        return if (r.group && left.isNotEmpty()) Decision(singles, left, rest) else Decision(singles, emptyList(), rest + left)
    }

    private fun rank(n: News) = n.score + (if (n.followed) 60 else 0) + (if (n.alert == Alert.HIGH) 25 else 0) + (if (n.type == NewsType.NEW_APK) 10 else 0)

    fun channel(n: News, top: Int): Channel = when {
        n.type == NewsType.NEW_APK -> Channel.APK
        n.type == NewsType.NEW_RELEASE || n.type == NewsType.PRERELEASE || n.type == NewsType.COMMIT || n.type == NewsType.RENAMED -> Channel.UPDATE
        n.followed || n.type == NewsType.AUTHOR_REPO || n.type == NewsType.DOCS -> Channel.FOLLOWED
        n.score >= top || n.alert == Alert.HIGH -> Channel.PRIORITY
        n.type == NewsType.TRENDING -> Channel.TREND
        n.category in setOf(Category.ANDROID, Category.KEYBOARD) -> Channel.ANDROID
        else -> Channel.AI
    }
}
