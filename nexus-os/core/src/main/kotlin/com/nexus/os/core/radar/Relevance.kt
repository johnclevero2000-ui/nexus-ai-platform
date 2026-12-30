package com.nexus.os.core.radar

import com.nexus.os.core.util.fold
import kotlin.math.ln
import kotlin.math.roundToInt

/** Medición real de un proyecto en un momento. */
data class Snapshot(val at: Long, val stars: Int, val forks: Int)

object Growth {
    const val HOUR = 3_600_000L
    val WINDOWS = listOf("1 hora" to HOUR, "6 horas" to 6 * HOUR, "24 horas" to 24 * HOUR, "7 días" to 168 * HOUR)

    /**
     * Estrellas ganadas en [window], o null si no hay mediciones suficientes. Nunca se extrapola: hace falta una medición de hace al menos ese
     * tiempo y no mucho más antigua. La única excepción es un hecho, no una estimación: un proyecto recién creado empezó con cero.
     */
    fun stars(points: List<Snapshot>, window: Long, createdAt: Long?, now: Long): Int? = delta(points, window, createdAt, now) { it.stars }
    fun forks(points: List<Snapshot>, window: Long, createdAt: Long?, now: Long): Int? = delta(points, window, createdAt, now) { it.forks }

    private fun delta(points: List<Snapshot>, window: Long, createdAt: Long?, now: Long, value: (Snapshot) -> Int): Int? {
        val sorted = points.sortedBy { it.at }
        val last = sorted.lastOrNull() ?: return null
        // Una medición vieja no dice nada de la ventana actual.
        if (now - last.at > maxOf(window / 2, HOUR)) return null
        if (createdAt != null && last.at - createdAt <= window) return value(last)
        val from = last.at - window
        val base = sorted.lastOrNull { it.at <= from + window / 10 && it.at >= from - window / 2 } ?: return null
        return value(last) - value(base)
    }

    /**
     * Impulso de 0 a 1 para descubrir lo que empieza a crecer, aunque tenga pocas estrellas. Compara lo ganado con el tamaño y premia la juventud.
     * Null si no hay datos.
     */
    fun momentum(points: List<Snapshot>, createdAt: Long?, pushedAt: Long?, now: Long): Double? {
        val last = points.maxByOrNull { it.at } ?: return null
        val rates = WINDOWS.mapNotNull { (_, w) -> stars(points, w, createdAt, now)?.let { gained -> gained to (if (createdAt != null && last.at - createdAt < w) maxOf(last.at - createdAt, HOUR) else w) } }
        if (rates.isEmpty()) return null
        val perDay = rates.maxOf { (g, w) -> g.toDouble() * 24 * HOUR / w }
        val speed = (ln(1 + maxOf(0.0, perDay)) / ln(1 + 200.0)).coerceIn(0.0, 1.0)
        val relative = (perDay / (last.stars + 10)).coerceIn(0.0, 1.0)
        val young = if (createdAt == null) 0.0 else (1 - (now - createdAt) / (60.0 * RadarFilter.DAY)).coerceIn(0.0, 1.0)
        val alive = if (pushedAt != null && now - pushedAt < 7 * RadarFilter.DAY) 1.0 else 0.0
        return (0.55 * speed + 0.25 * relative + 0.12 * young + 0.08 * alive).coerceIn(0.0, 1.0)
    }
}

/** ¿Sirve en un Android sin root con 8 GB? Se decide con lo que hay a la vista y se dice en qué se basa. */
data class Compatibility(val level: Level, val why: String) {
    enum class Level(val label: String) { YES("Pensado para Android"), PARTIAL("Se puede usar desde Android"), NO("Pensado para otro sistema"), UNKNOWN("Sin datos") }

    companion object {
        private val ANDROID = Regex("(?<![a-z0-9])(?:android|apk|jetpack compose|f droid|shizuku|gboard|material you|termux)(?![a-z0-9])")
        private val CROSS = Regex("(?<![a-z0-9])(?:flutter|react native|expo|kotlin multiplatform|kmp|capacitor|pwa|web app|webapp)(?![a-z0-9])")
        private val DESKTOP = Regex("(?<![a-z0-9])(?:macos|windows|ios|iphone|ipados|swiftui|electron|raspberry|arduino|esp32|cuda|kubernetes|homebrew)(?![a-z0-9])")
        private val ROOT = Regex("(?<![a-z0-9])(?:magisk|kernelsu|xposed|lsposed|requires root|root required|rooted|root only)(?![a-z0-9])")
        private val NO_ROOT = Regex("no root|without root|rootless|non root|sin root")

        fun of(p: Project, releases: List<Release> = emptyList()): Compatibility {
            val t = p.text
            return when {
                releases.any { r -> r.assets.any { it.fitsArm64 } } -> Compatibility(Level.YES, "Publica una APK")
                ROOT.containsMatchIn(t) && !NO_ROOT.containsMatchIn(t) -> Compatibility(Level.NO, "Su descripción menciona root")
                p.source == SourceId.FDROID -> Compatibility(Level.YES, "Está en F-Droid")
                ANDROID.containsMatchIn(t) -> Compatibility(Level.YES, "Menciona Android en su nombre, descripción o temas")
                CROSS.containsMatchIn(t) -> Compatibility(Level.PARTIAL, "Usa una tecnología multiplataforma")
                p.source == SourceId.HUGGING_FACE -> Regex("gguf|litert|onnx|mobile|tflite|\\b(?:0 ?5|0 ?6|0 ?8|1|1 ?5|1 ?7|2|3|4)b\\b").containsMatchIn(t).let { if (it) Compatibility(Level.PARTIAL, "Por formato o tamaño podría ejecutarse en el teléfono") else Compatibility(Level.UNKNOWN, "No indica tamaño ni formato") }
                DESKTOP.containsMatchIn(t) -> Compatibility(Level.NO, "Menciona otro sistema y no Android")
                p.language in setOf("Python", "Shell", "JavaScript", "Go") && Classifier.of(p).any { it == Category.TERMINAL || it == Category.AI || it == Category.AGENT } -> Compatibility(Level.PARTIAL, "Está en ${p.language}: podría funcionar en Termux")
                else -> Compatibility(Level.UNKNOWN, "No dice en qué sistemas funciona")
            }
        }
    }
}

data class Weights(val interest: Int = 30, val novelty: Int = 20, val growth: Int = 15, val compatibility: Int = 15, val docs: Int = 10, val releases: Int = 10) { val total get() = interest + novelty + growth + compatibility + docs + releases }

data class Bands(val top: Int = 90, val high: Int = 75, val mid: Int = 60, val low: Int = 40) {
    fun label(score: Int) = when { score >= top -> "Prioridad máxima"; score >= high -> "Muy interesante"; score >= mid -> "Interesante"; score >= low -> "Revisión opcional"; else -> "Baja prioridad" }
    fun problem(): String? = if (top in 1..100 && high in 1..<top && mid in 1..<high && low in 0..<mid) null else "Los umbrales tienen que ir de mayor a menor, entre 0 y 100"
}

data class Part(val name: String, val points: Int, val max: Int, val why: String, /** Falso si no había datos y se puso un valor neutro. */ val known: Boolean = true)
data class Score(val total: Int, val parts: List<Part>) { val missing get() = parts.filter { !it.known }.map { it.name } }

/** Puntuación local de 0 a 100. No gasta tokens, no mide seguridad y explica cada punto. */
object Relevance {
    fun score(p: Project, interests: List<Interest>, points: List<Snapshot>, releases: List<Release>?, taste: Map<String, Double>, w: Weights, now: Long): Score {
        val hits = interests.mapNotNull { i -> if (Words.contains(p.text, i.phrase)) i to 1.0 else if (Words.matches(p.text, i.phrase)) i to 0.8 else if (i.phrase.equals(p.language, true)) i to 0.7 else null }
            .sortedByDescending { it.first.tier.weight * it.second }
        val best = hits.firstOrNull()?.let { it.first.tier.weight * it.second } ?: 0.0
        val learned = Taste.of(p, taste)
        val interest = ((best + 0.08 * (hits.size - 1).coerceIn(0, 3)).coerceAtMost(1.0) + learned * 0.5).coerceIn(0.0, 1.0)
        val interestWhy = (if (hits.isEmpty()) "No coincide con tus temas" else "Coincide con ${hits.take(3).joinToString(", ") { "«${it.first.phrase}»" }}") +
            (if (learned > 0.1) ". Se parece a lo que te interesa" else if (learned < -0.1) ". Se parece a lo que descartas" else "")

        val age = p.createdAt?.let { now - it }
        val recentRelease = releases?.mapNotNull { it.publishedAt }?.maxOrNull()?.let { now - it }
        val novelty = maxOf(
            when { age == null -> 0.5; age < 1 * RadarFilter.DAY -> 1.0; age < 3 * RadarFilter.DAY -> 0.9; age < 7 * RadarFilter.DAY -> 0.75; age < 30 * RadarFilter.DAY -> 0.45; age < 120 * RadarFilter.DAY -> 0.2; else -> 0.05 },
            if (recentRelease != null && recentRelease < 3 * RadarFilter.DAY) 0.7 else if (recentRelease != null && recentRelease < 14 * RadarFilter.DAY) 0.45 else 0.0,
        )
        val noveltyWhy = when { age == null -> "La fuente no dice cuándo se creó"; recentRelease != null && recentRelease < 14 * RadarFilter.DAY && age > 14 * RadarFilter.DAY -> "Publicó una versión hace ${Ago.text(recentRelease)}"; else -> "Creado hace ${Ago.text(age)}" }

        val momentum = Growth.momentum(points, p.createdAt, p.pushedAt, now)
        // Sin historial se da la mitad: un proyecto nuevo no tiene la culpa de no haber sido medido.
        val growth = momentum?.let { maxOf(it, if (age != null && age < 2 * RadarFilter.DAY) 0.4 else 0.0) } ?: 0.5
        val growthWhy = if (momentum == null) "Datos insuficientes: hace falta medirlo más tiempo" else Growth.WINDOWS.mapNotNull { (n, ms) -> Growth.stars(points, ms, p.createdAt, now)?.let { "+$it en $n" } }.joinToString(", ").ifEmpty { "Sin cambios medidos" }

        val fit = Compatibility.of(p, releases.orEmpty())
        val fitValue = when (fit.level) { Compatibility.Level.YES -> 1.0; Compatibility.Level.PARTIAL -> 0.65; Compatibility.Level.UNKNOWN -> 0.4; Compatibility.Level.NO -> 0.0 }

        val docs = (if (p.description.length > 25) 0.45 else if (p.description.isNotEmpty()) 0.2 else 0.0) + (if (p.topics.isNotEmpty()) 0.2 else 0.0) + (if (p.license.isNotEmpty() && p.license != "NOASSERTION") 0.2 else 0.0) + (if (p.homepage.isNotEmpty()) 0.15 else 0.0)
        val docsWhy = listOf("descripción" to p.description.isNotEmpty(), "temas" to p.topics.isNotEmpty(), "licencia" to p.license.isNotEmpty(), "página propia" to p.homepage.isNotEmpty()).let { l ->
            "Tiene " + l.filter { it.second }.joinToString(", ") { it.first }.ifEmpty { "nada" } + l.filter { !it.second }.let { m -> if (m.isEmpty()) "" else ". Falta " + m.joinToString(", ") { it.first } } }

        val usable = when { releases == null -> if (p.source == SourceId.FDROID) 1.0 else 0.4; releases.any { r -> r.assets.any { it.fitsArm64 } } -> 1.0; releases.any { it.apks.isNotEmpty() } -> 0.8; releases.isNotEmpty() -> 0.7; else -> 0.15 }
        val usableWhy = when { releases == null && p.source == SourceId.FDROID -> "Se instala desde F-Droid"; releases == null -> "Todavía no miré sus publicaciones"; releases.any { it.apks.isNotEmpty() } -> "Publica APK"; releases.isNotEmpty() -> "Publica versiones, sin APK"; else -> "No publica versiones" }

        val f = 100.0 / w.total.coerceAtLeast(1)
        fun part(name: String, v: Double, max: Int, why: String, known: Boolean = true) = Part(name, (v * max * f).roundToInt(), (max * f).roundToInt(), why, known)
        val parts = listOf(
            part("Tus intereses", interest, w.interest, interestWhy), part("Novedad", novelty, w.novelty, noveltyWhy, age != null), part("Crecimiento", growth, w.growth, growthWhy, momentum != null),
            part("Compatibilidad", fitValue, w.compatibility, fit.why, fit.level != Compatibility.Level.UNKNOWN), part("Documentación", docs.coerceAtMost(1.0), w.docs, docsWhy), part("Versiones", usable, w.releases, usableWhy, releases != null || p.source == SourceId.FDROID),
        )
        // Lo que no tiene nada que ver con los intereses no puede colarse arriba solo por ser nuevo y tener APK.
        val cap = if (hits.isEmpty() && learned <= 0.1) 58 else 100
        return Score(parts.sumOf { it.points }.coerceIn(0, cap), parts)
    }
}

/** Lo que el usuario enseñó con sus marcas: rasgo → peso, entre -1 y 1. */
object Taste {
    /** Rasgos de un proyecto sobre los que se aprende. */
    fun traits(p: Project): List<String> = (Classifier.of(p).map { "cat:${it.name}" } + listOfNotNull(p.language.takeIf { it.isNotEmpty() }?.let { "lang:${it.fold()}" }, "owner:${p.owner.lowercase()}") + p.topics.take(8).map { "topic:${it.fold()}" }).distinct()

    fun of(p: Project, taste: Map<String, Double>): Double = traits(p).mapNotNull { taste[it] }.let { v -> if (v.isEmpty()) 0.0 else (v.sum() / maxOf(2, v.size)).coerceIn(-1.0, 1.0) }

    /** Cambio que produce una marca. El dueño pesa más que un lenguaje, que comparten miles de proyectos. */
    fun learn(p: Project, amount: Double): Map<String, Double> = traits(p).associateWith { t -> amount * when (t.substringBefore(':')) { "owner" -> 0.6; "topic" -> 0.3; "cat" -> 0.15; else -> 0.08 } }
}

object Ago {
    fun text(ms: Long): String {
        val m = (ms / 60_000).coerceAtLeast(0)
        fun n(v: Long, one: String, many: String) = "$v ${if (v == 1L) one else many}"
        return when { m < 1 -> "menos de un minuto"; m < 60 -> n(m, "minuto", "minutos"); m < 48 * 60 -> n(m / 60, "hora", "horas"); m < 60 * 24 * 60 -> n(m / 1440, "día", "días"); m < 730 * 24 * 60 -> n(m / 43_200, "mes", "meses"); else -> n(m / 525_600, "año", "años") }
    }
}
