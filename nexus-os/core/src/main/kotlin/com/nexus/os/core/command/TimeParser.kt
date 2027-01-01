package com.nexus.os.core.command

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Momento encontrado en una frase y el resto del texto sin él. [days] no es cero si se repite: bit 0 = lunes … bit 6 = domingo. */
data class FoundTime(val at: LocalDateTime, val rest: String, val days: Int = 0)

/** Entiende horas en español ya normalizado (sin tildes): «en 10 minutos», «mañana a las 7 y media», «el lunes a las 8 de la noche», «cada martes a las 6». */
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
            "(?:\\s*(am|pm|a\\.m\\.|p\\.m\\.|(?:de|por|en) la (?:manana|tarde|noche|madrugada)|del mediodia))?" +
            "(?:\\s+(?:de |del? dia )?(hoy|pasado manana|manana)\\b)?",
    )

    private const val WEEKDAY = "lunes|martes|miercoles|jueves|viernes|sabados?|domingos?"
    private val WEEK = listOf("lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo")
    private val MONTHS = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "setiembre", "octubre", "noviembre", "diciembre")
    private val DAILY = Regex("\\b(?:todos los dias|cada dia|diariamente|a diario)\\b")
    private val WORKDAYS = Regex("\\b(?:(?:todos los dias )?de lunes a viernes|entre semana|cada dia de semana)\\b")
    private val WEEKENDS = Regex("\\b(?:(?:todos )?los fines de semana|cada fin de semana)\\b")
    private val EVERY = Regex("\\b(?:todos los|cada|los) ((?:$WEEKDAY)(?:(?:,| y|, y) (?:los )?(?:$WEEKDAY))*)\\b")
    private val ON_DAY = Regex("\\b(?:el|este|para el)(?: proximo)? ($WEEKDAY)(?: que viene| proximo)?\\b")
    private val ON_DATE = Regex("\\b(?:el|para el)(?: dia)? (\\d{1,2})(?: de (${MONTHS.joinToString("|")}|septiembre)(?: (?:de|del) (\\d{4}))?)?\\b(?! ?(?:%|por ciento))")
    private val NEAR = Regex("\\b(?:para )?(hoy|pasado manana|(?<!la )manana)\\b")

    private fun weekday(s: String) = WEEK.indexOf(s.removeSuffix("s").let { if (it == "lune" || it == "marte" || it == "miercole" || it == "jueve" || it == "vierne") it + "s" else it })

    /** Días en que se repite y el trozo de frase que lo dice. */
    private fun repeats(s: String): Pair<Int, MatchResult>? = WORKDAYS.find(s)?.let { 31 to it } ?: WEEKENDS.find(s)?.let { 96 to it } ?: DAILY.find(s)?.let { 127 to it }
        ?: EVERY.find(s)?.let { m -> Regex(WEEKDAY).findAll(m.groupValues[1]).fold(0) { a, d -> a or (1 shl weekday(d.value)) } to m }

    /** Una fecha concreta. Si ya pasó, la siguiente. Null si no existe, como el 31 de febrero. */
    private fun date(m: MatchResult, now: LocalDateTime): LocalDate? {
        val day = m.groupValues[1].toInt(); val month = m.groupValues[2].let { if (it == "septiembre") 9 else MONTHS.indexOf(it) + 1 }; val year = m.groupValues[3].toIntOrNull(); val today = now.toLocalDate()
        fun at(y: Int, mo: Int) = runCatching { LocalDate.of(y, mo, day) }.getOrNull()
        if (month == 0) return (0L..11L).firstNotNullOfOrNull { n -> today.withDayOfMonth(1).plusMonths(n).let { at(it.year, it.monthValue) }?.takeIf { !it.isBefore(today) } }
        return if (year != null) at(year, month)?.takeIf { !it.isBefore(today) } else (0..4).firstNotNullOfOrNull { n -> at(today.year + n, month)?.takeIf { !it.isBefore(today) } }
    }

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
        // El día puede ir lejos de la hora: «mañana ir al banco a las 7». Si se ignorara, el aviso quedaría para otro día.
        var rest = folded.without(m); var day = m.groupValues[1].ifEmpty { m.groupValues[6] }; val every = repeats(rest); var exact: LocalDate? = null; var week = -1
        if (every != null) rest = rest.without(every.second)
        else if (day.isEmpty()) {
            val near = NEAR.find(rest); val on = ON_DAY.find(rest); val date = ON_DATE.find(rest)
            if (on != null) { week = weekday(on.groupValues[1]); rest = rest.without(on) }
            else if (date != null) { exact = date(date, now) ?: return null; rest = rest.without(date) }
            else if (near != null) { day = near.groupValues[1]; rest = rest.without(near) }
        }
        val base = when (day) {
            "manana" -> now.toLocalDate().plusDays(1)
            "pasado manana" -> now.toLocalDate().plusDays(2)
            else -> now.toLocalDate()
        }
        val night = period.endsWith("la noche")
        val pm = night || period in setOf("pm", "p.m.", "del mediodia") || period.endsWith("la tarde")
        val am = period in setOf("am", "a.m.") || period.endsWith("la manana") || period.endsWith("la madrugada")
        val h24 = when {
            pm && hour < 12 -> hour + 12
            am && hour == 12 -> 0
            // «12 de la noche» es medianoche, no mediodía.
            night && hour == 12 -> 0
            // Para otro día y sin decir mañana o tarde, nadie pide que le avisen a las 3 de la madrugada.
            !am && !pm && hour in 1..5 && (every != null || exact != null || week >= 0 || day.endsWith("manana")) -> hour + 12
            else -> hour
        }
        val time = LocalTime.of(h24, minute)
        if (every != null) return FoundTime(Schedule.next(time, DayOfWeek.entries.filter { every.first shr (it.value - 1) and 1 == 1 }.toSet(), now)!!, rest, every.first)
        if (week >= 0) return FoundTime(Schedule.next(time, setOf(DayOfWeek.of(week + 1)), now)!!, rest)
        if (exact != null) return LocalDateTime.of(exact, time).let { if (night && hour == 12) it.plusDays(1) else it }.takeIf { it.isAfter(now) }?.let { FoundTime(it, rest) }
        var at = LocalDateTime.of(base, time)
        if (night && hour == 12) at = at.plusDays(1)
        if (day.isEmpty() || day == "hoy") {
            // Sin «mañana/tarde» se toma la próxima vez que el reloj marque esa hora.
            if (!at.isAfter(now) && !pm && !am && hour in 1..11 && at.plusHours(12).isAfter(now)) at = at.plusHours(12)
            if (!at.isAfter(now)) { if (day == "hoy") return null; at = at.plusDays(1) }
        }
        return FoundTime(at, rest)
    }

    private fun String.without(m: MatchResult) = removeRange(m.range).replace(Regex("\\s+"), " ").trim()
}

object Schedule {
    /** Próxima ejecución estrictamente posterior a [now]. Sin días marcados no hay ninguna. */
    fun next(time: LocalTime, days: Set<DayOfWeek>, now: LocalDateTime): LocalDateTime? =
        (0L..7L).map { LocalDateTime.of(now.toLocalDate().plusDays(it), time) }
            .firstOrNull { it.isAfter(now) && it.dayOfWeek in days }
}
