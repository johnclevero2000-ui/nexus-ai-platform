package com.nexus.os.core.radar

import kotlin.math.ln

/** Medición real de un proyecto en un momento. */
data class Snapshot(val at: Long, val stars: Int, val forks: Int)

/** Lo ganado en un periodo y cuánto duró de verdad. */
data class Gain(val stars: Int, val ms: Long)

/**
 * Todo lo que se sabe del crecimiento de un proyecto. Cada cifra dice qué mide; null significa que no hay datos, nunca cero.
 * [created] no es una medición sino un hecho: al crearse tenía cero estrellas. Por eso va aparte y no rellena las demás.
 */
data class GrowthReport(
    val total: Int?, val observed: Gain?, val h1: Int?, val h6: Int?, val h24: Int?, val d7: Int?, val created: Gain?,
    /** Estrellas por día. [speedFrom] dice con qué se calculó. */
    val speed: Double?, val speedFrom: String, /** Crecimiento sobre lo que tenía hace un día. Null si partía de menos de [Growth.MIN_BASE] estrellas: sería engañoso. */ val percent: Double?,
    /** Estrellas por día ganadas o perdidas de velocidad entre las dos mitades de lo medido. */
    val acceleration: Double?, /** Subió en varias mediciones separadas durante al menos un día. */ val sustained: Boolean, val points: Int,
) {
    fun window(ms: Long) = when (ms) { Growth.HOUR -> h1; 6 * Growth.HOUR -> h6; 24 * Growth.HOUR -> h24; else -> d7 }
    val measured get() = listOf(h1, h6, h24, d7).any { it != null }
    /** Una línea para la tarjeta: lo más representativo que se midió, diciendo siempre a qué periodo corresponde. */
    fun short(): String {
        fun n(v: Int) = if (v >= 0) "+$v" else "$v"
        return if (h24 != null) "${n(h24)} ★ en 24 horas" + (percent?.let { " (${if (it >= 0) "+" else ""}${"%.0f".format(it)} %)" } ?: "") else if (h6 != null) "${n(h6)} ★ en 6 horas" else if (h1 != null && h1 != 0) "${n(h1)} ★ en 1 hora" else if (created != null && created.ms < 30 * Growth.DAY && created.stars > 0) "+${created.stars} ★ desde que se creó"
        else if (observed != null && observed.stars != 0) "${n(observed.stars)} ★ desde que lo observo" else "Crecimiento: datos insuficientes"
    }
    /** Todo lo que se sabe, con su periodo. El segundo valor es null si no hay datos. */
    fun rows(): List<Pair<String, String?>> {
        fun n(v: Int?) = v?.let { (if (it >= 0) "+" else "") + "$it ★" }
        fun d(v: Double) = "%.1f".format(java.util.Locale.US, v).removeSuffix(".0").replace('.', ',')
        return listOf("Estrellas totales" to total?.let { "$it ★" }, "Desde que lo observo" to observed?.let { "${n(it.stars)} en ${Ago.text(it.ms)}" }, "Última hora" to n(h1), "Últimas 6 horas" to n(h6), "Últimas 24 horas" to n(h24), "Últimos 7 días" to n(d7), "Desde su creación" to created?.let { "${n(it.stars)} en ${Ago.text(it.ms)}" },
            "Velocidad" to speed?.let { "${d(it)} ★ al día ($speedFrom)" }, "Porcentaje en 24 horas" to percent?.let { (if (it >= 0) "+" else "") + "${d(it)} %" }, "Aceleración" to acceleration?.let { if (it > 0.5) "Crece más deprisa que antes" else if (it < -0.5) "Crece más despacio que antes" else "Estable" }) }
}

object Growth {
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
    const val MIN_BASE = 10
    val WINDOWS = listOf("1 hora" to HOUR, "6 horas" to 6 * HOUR, "24 horas" to DAY, "7 días" to 7 * DAY)

    /**
     * Estrellas ganadas en [window] según dos mediciones propias, o null. Hace falta una medición de hace al menos ese tiempo y no mucho más
     * antigua. Un proyecto creado hace 31 horas no tiene cifra de 7 días: lo que ganó desde que nació es otra cosa, y está en [GrowthReport.created].
     */
    fun stars(points: List<Snapshot>, window: Long, now: Long): Int? = pair(points, window, now)?.let { (a, b) -> b.stars - a.stars }
    fun forks(points: List<Snapshot>, window: Long, now: Long): Int? = pair(points, window, now)?.let { (a, b) -> b.forks - a.forks }

    private fun pair(points: List<Snapshot>, window: Long, now: Long): Pair<Snapshot, Snapshot>? {
        val sorted = points.sortedBy { it.at }
        val last = sorted.lastOrNull() ?: return null
        // Una medición vieja no dice nada de la ventana actual.
        if (now - last.at > maxOf(window / 2, HOUR)) return null
        val from = last.at - window
        return sorted.lastOrNull { it.at <= from + window / 10 && it.at >= from - window / 2 }?.let { it to last }
    }

    fun report(points: List<Snapshot>, createdAt: Long?, now: Long): GrowthReport {
        val sorted = points.sortedBy { it.at }
        val first = sorted.firstOrNull(); val last = sorted.lastOrNull()
        val observed = if (first != null && last != null && last.at - first.at >= 10 * 60_000L) Gain(last.stars - first.stars, last.at - first.at) else null
        val created = if (createdAt != null && last != null && last.at > createdAt) Gain(last.stars, last.at - createdAt) else null
        val w = WINDOWS.map { stars(sorted, it.second, now) }
        // Primero lo medido, de la ventana más representativa a la menos. Lo de «desde que nació» solo vale para proyectos jóvenes.
        val (speed, from) = when {
            w[2] != null -> w[2]!!.toDouble() to "medido en 24 horas"
            w[1] != null -> w[1]!! * 4.0 to "medido en 6 horas"
            w[3] != null -> w[3]!! / 7.0 to "medido en 7 días"
            created != null && created.ms in HOUR..30 * DAY -> created.stars * DAY.toDouble() / created.ms to "media desde su creación"
            w[0] != null -> w[0]!! * 24.0 to "medido en 1 hora"
            else -> null to ""
        }
        val base = pair(sorted, DAY, now)?.first?.stars
        val percent = if (base != null && base >= MIN_BASE) 100.0 * w[2]!! / base else null
        val acceleration = if (observed == null || observed.ms < 2 * HOUR || sorted.size < 3) null else {
            val middle = sorted.minBy { kotlin.math.abs(it.at - (first!!.at + observed.ms / 2)) }
            if (middle == first || middle == last || middle.at - first!!.at < HOUR || last!!.at - middle.at < HOUR) null
            else (last.stars - middle.stars) * DAY.toDouble() / (last.at - middle.at) - (middle.stars - first.stars) * DAY.toDouble() / (middle.at - first.at)
        }
        return GrowthReport(last?.stars, observed, w[0], w[1], w[2], w[3], created, speed, from, percent, acceleration, sustained(sorted), sorted.size)
    }

    /** Sube en al menos tres tramos distintos, durante un día o más, y casi nunca baja. */
    private fun sustained(p: List<Snapshot>): Boolean {
        if (p.size < 4 || p.last().at - p.first().at < DAY) return false
        // Se resume en tramos de seis horas: muchas mediciones seguidas de una misma subida cuentan una vez.
        val steps = p.groupBy { it.at / (6 * HOUR) }.toSortedMap().values.map { it.last().stars }.zipWithNext { a, b -> b - a }
        return steps.count { it > 0 } >= 3 && steps.count { it > 0 } >= steps.size * 0.6 && steps.sum() >= 5
    }

    /**
     * Impulso de 0 a 1 para descubrir lo que empieza a crecer, aunque tenga pocas estrellas. Compara la velocidad con el tamaño y premia la
     * juventud. Null si no hay datos.
     */
    fun momentum(points: List<Snapshot>, createdAt: Long?, pushedAt: Long?, now: Long): Double? {
        val r = report(points, createdAt, now)
        val perDay = r.speed ?: return null
        val speed = (ln(1 + maxOf(0.0, perDay)) / ln(1 + 200.0)).coerceIn(0.0, 1.0)
        val relative = (perDay / ((r.total ?: 0) + 10)).coerceIn(0.0, 1.0)
        val young = if (createdAt == null) 0.0 else (1 - (now - createdAt) / (60.0 * DAY)).coerceIn(0.0, 1.0)
        val alive = if (pushedAt != null && now - pushedAt < 7 * DAY) 1.0 else 0.0
        return (0.55 * speed + 0.25 * relative + 0.12 * young + 0.08 * alive).coerceIn(0.0, 1.0)
    }
}

/** Ordenar por crecimiento. */
enum class GrowthSort(val label: String) {
    ABSOLUTE("Más estrellas ganadas"), PERCENT("Mayor porcentaje"), SPEED("Mayor velocidad"), ACCELERATION("Mayor aceleración");
    fun value(r: GrowthReport): Double? = when (this) { ABSOLUTE -> (r.h24 ?: r.h6 ?: r.observed?.stars)?.toDouble(); PERCENT -> r.percent; SPEED -> r.speed; ACCELERATION -> r.acceleration }
}

/** Fase de un proyecto joven. Sale de datos comprobados y cada una dice por qué. */
enum class Stage(val label: String, val detail: String) {
    TREND("Tendencia", "Creció de forma sostenida, según varias mediciones"), FAST("Crecimiento rápido", "Ganó muchas estrellas en poco tiempo, comprobado"), PROMISING("Potencial alto", "Encaja mucho con tus intereses"),
    NEWBORN("Recién nacido", "Creado hace menos de un día"), WATCHING("En observación", "Nuevo y con características interesantes");

    companion object {
        /** Edades por las que se puede filtrar. */
        val AGES = listOf("5 min" to 5L, "15 min" to 15L, "30 min" to 30L, "1 hora" to 60L, "6 horas" to 360L, "24 horas" to 1_440L, "3 días" to 4_320L, "7 días" to 10_080L).map { it.first to it.second * 60_000 }

        fun of(score: Int, high: Int, createdAt: Long?, r: GrowthReport, now: Long): Stage = when {
            r.sustained -> TREND
            fast(r) -> FAST
            score >= high -> PROMISING
            createdAt != null && now - createdAt < Growth.DAY -> NEWBORN
            else -> WATCHING
        }
        /** Al menos diez estrellas en seis horas o veinte en un día, medidas; o veinte al día desde que nació. */
        fun fast(r: GrowthReport) = (r.h6 ?: 0) >= 10 || (r.h24 ?: 0) >= 20 || r.created != null && r.created.ms < 7 * Growth.DAY && r.created.stars >= 20 && (r.speed ?: 0.0) >= 20
    }
}
