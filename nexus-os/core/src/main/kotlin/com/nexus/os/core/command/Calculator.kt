package com.nexus.os.core.command

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Cuentas sencillas dichas en español, sin red ni tokens: «cuánto es 25 por 4», «15% de 230», «(3 + 2) * 8». */
object Calculator {
    private val ASK = Regex("^(?:(?:cuanto|cuantos) (?:es|son|da|seria|sale)|calcula(?:me)?|resuelve|suma|cuanto)\\s+(?:el |la )?")
    private val PERCENT = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:%|por ciento)\\s+de\\s+(\\d+(?:\\.\\d+)?)")
    private val WORDS = listOf(" dividido entre " to "/", " dividido por " to "/", " multiplicado por " to "*", " entre " to "/", " mas " to "+", " menos " to "-", " por " to "*", " x " to "*", "×" to "*", "÷" to "/")

    /** La respuesta, o null si no es una cuenta. */
    fun answer(folded: String): String? {
        val asked = ASK.find(folded); var s = if (asked != null) folded.substring(asked.range.last + 1) else folded
        if (s.none(Char::isDigit)) return null
        // En Perú la coma separa miles; con otra cantidad de cifras detrás es un decimal.
        s = s.replace(Regex("(?<=\\d),(?=\\d{3}(?!\\d))"), "").replace(Regex("(?<=\\d),(?=\\d)"), ".")
        s = s.replace(PERCENT, "($1/100*$2)")
        WORDS.forEach { (a, b) -> s = s.replace(a, " $b ") }
        s = s.trim()
        if (!Regex("[0-9.+\\-*/() ]+").matches(s) || !Regex("\\d\\)*\\s*[+\\-*/]\\s*[(\\d-]").containsMatchIn(s)) return null
        // Sin que lo pidan, «01-05-2027» o «999-888» no son restas.
        if (asked == null && !Regex("[+*(]| [-/] ").containsMatchIn(s)) return null
        return try { val p = Parser(s.replace(" ", "")); val v = p.sum(); if (!p.end) null else "${shown(folded.substring(asked?.let { it.range.last + 1 } ?: 0))} = ${format(v)}" }
        catch (e: ArithmeticException) { "No se puede dividir entre cero." } catch (e: NumberFormatException) { null }
    }

    private fun shown(s: String) = s.trim()
    private fun format(v: BigDecimal): String {
        val r = v.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); val whole = r.substringBefore('.'); val minus = whole.startsWith("-")
        return (if (minus) "-" else "") + whole.removePrefix("-").reversed().chunked(3).joinToString(",").reversed() + if ('.' in r) "." + r.substringAfter('.') else ""
    }

    private class Parser(private val s: String) {
        private var i = 0
        val end get() = i == s.length
        private fun eat(c: Char) = (i < s.length && s[i] == c).also { if (it) i++ }
        fun sum(): BigDecimal { var a = product(); while (true) a = if (eat('+')) a + product() else if (eat('-')) a - product() else return a }
        private fun product(): BigDecimal { var a = one(); while (true) a = if (eat('*')) a.multiply(one()) else if (eat('/')) a.divide(one(), MathContext.DECIMAL64) else return a }
        private fun one(): BigDecimal {
            if (eat('-')) return one().negate()
            if (eat('(')) return sum().also { if (!eat(')')) throw NumberFormatException() }
            val from = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(from, i).also { if (it.length > 18) throw NumberFormatException() }.toBigDecimal()
        }
    }
}
