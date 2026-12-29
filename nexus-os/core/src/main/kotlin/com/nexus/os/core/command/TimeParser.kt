package com.nexus.os.core.command

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/** Momento encontrado en una frase y el resto del texto sin él. */
data class FoundTime(val at: LocalDateTime, val rest: String)

/** Entiende horas en español ya normalizado (sin tildes): «en 10 minutos», «mañana a las 7 y media», «a las 8 de la noche». */
object TimeParser {
    private val NUM = mapOf(
        "un" to 1, "una" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8,
        "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "quince" to 15, "veinte" to 20, "treinta" to 30,
    )
    private val N = "(\\d{1,3}|${NUM.keys.joinToString("|")})"
    private val HALF_HOUR = Regex("\\b(?:en|dentro de) media hora\\b")
    private val RELATIVE = Regex("\\b(?:en|dentro de) $N (minutos?|min|horas?|h|dias?)( y media)?\\b")
    private val CLOCK = Regex(
        "(?:\\b(hoy|pasado manana|manana)\\s+)?\\ba las? $N(?:[:.](\\d{2}))?(?: (y media|y cuarto|en punto))?" +
            "(?:\\s*(am|pm|a\\.m\\.|p\\.m\\.|de la manana|de la tarde|de la noche|de la madrugada|del mediodia))?" +
            "(?:\\s+(?:de |del? dia )?(hoy|pasado manana|manana)\\b)?",
    )

    private fun number(s: String) = s.toIntOrNull() ?: NUM.getValue(s)

    fun find(folded: String, now: LocalDateTime): FoundTime? {
        HALF_HOUR.find(folded)?.let { return FoundTime(now.plusMinutes(30), folded.without(it)) }
        RELATIVE.find(folded)?.let { m ->
            val n = number(m.groupValues[1]).toLong()
            if (n == 0L) return null
            val half = m.groupValues[3].isNotEmpty()
            val at = when (m.groupValues[2].first()) {
                'm' -> now.plusMinutes(n)
                'h' -> now.plusHours(n).plusMinutes(if (half) 30 else 0)
                else -> now.plusDays(n)
            }
            return FoundTime(at, folded.without(m))
        }
        val m = CLOCK.find(folded) ?: return null
        val hour = number(m.groupValues[2])
        val minute = when (m.groupValues[4]) {
            "y media" -> 30
            "y cuarto" -> 15
            else -> m.groupValues[3].ifEmpty { "0" }.toInt()
        }
        if (hour > 23 || minute > 59) return null
        val period = m.groupValues[5]
        val day = m.groupValues[1].ifEmpty { m.groupValues[6] }
        val base = when (day) {
            "manana" -> now.toLocalDate().plusDays(1)
            "pasado manana" -> now.toLocalDate().plusDays(2)
            else -> now.toLocalDate()
        }
        val pm = period in setOf("pm", "p.m.", "de la tarde", "de la noche", "del mediodia")
        val am = period in setOf("am", "a.m.", "de la manana", "de la madrugada")
        val h24 = when {
            pm && hour < 12 -> hour + 12
            am && hour == 12 -> 0
            // «12 de la noche» es medianoche, no mediodía.
            period == "de la noche" && hour == 12 -> 0
            else -> hour
        }
        var at = LocalDateTime.of(base, LocalTime.of(h24, minute))
        if (period == "de la noche" && hour == 12) at = at.plusDays(1)
        if (day.isEmpty() || day == "hoy") {
            // Sin «mañana/tarde» se toma la próxima vez que el reloj marque esa hora.
            if (!at.isAfter(now) && !pm && !am && hour in 1..11 && at.plusHours(12).isAfter(now)) at = at.plusHours(12)
            if (!at.isAfter(now)) { if (day == "hoy") return null; at = at.plusDays(1) }
        }
        return FoundTime(at, folded.without(m))
    }

    private fun String.without(m: MatchResult) = removeRange(m.range).replace(Regex("\\s+"), " ").trim()
}

object Schedule {
    /** Próxima ejecución estrictamente posterior a [now]. Sin días marcados no hay ninguna. */
    fun next(time: LocalTime, days: Set<DayOfWeek>, now: LocalDateTime): LocalDateTime? =
        (0L..7L).map { LocalDateTime.of(now.toLocalDate().plusDays(it), time) }
            .firstOrNull { it.isAfter(now) && it.dayOfWeek in days }
}
