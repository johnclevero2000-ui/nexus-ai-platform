package com.nexus.os.core.memory

import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.util.fold

/** Reconoce datos duraderos que el usuario cuenta de sí mismo, sin gastar tokens. Prudente: solo frases inequívocas. */
object MemoryExtractor {
    data class Fact(val key: String, val text: String)

    private val RULES = listOf(
        "nombre" to Regex("\\b(?:me llamo|mi nombre es) ([a-z]+(?: [a-z]+){0,2}?)(?=$|[.,;]| y )"),
        "residencia" to Regex("\\b(?:vivo en) ([^.,;?]{3,40}?)(?=$|[.,;]| y )"),
        "trabajo" to Regex("\\b(?:trabajo (?:en|como|de)|estudio en) ([^.,;?]{3,40}?)(?=$|[.,;]| y )"),
        "cumpleanos" to Regex("\\b(?:mi cumpleanos es|cumplo anos) (?:el )?([^.,;?]{3,30}?)(?=$|[.,;]| y )"),
        "alergia" to Regex("\\bsoy alergic[oa] (?:a|al) ([^.,;?]{3,40}?)(?=$|[.,;])"),
        "preferencia" to Regex("\\b(?:prefiero|me gusta mas|siempre quiero) ([^.,;?]{3,60}?)(?=$|[.,;])"),
    )

    /** Con estas claves un dato nuevo sustituye al anterior; alergias y preferencias se acumulan. */
    private val UNIQUE = setOf("nombre", "residencia", "trabajo", "cumpleanos")

    fun extract(message: String): List<Fact> {
        if ('?' in message || Redactor.hasSecret(message)) return emptyList()
        val folded = message.fold()
        return RULES.mapNotNull { (key, rule) ->
            rule.findAll(folded).firstOrNull { said(folded, it, key) }?.let { Fact(key, LocalCommandParser.original(message, it.value.trim())) }
        }
    }

    /** «Ya no vivo en Lima» dice lo contrario, y en «tengo un trabajo en grupo» la palabra no es un verbo. */
    private fun said(text: String, m: MatchResult, key: String): Boolean {
        val last = text.take(m.range.first).split(Regex("[^a-z]+")).lastOrNull { it.isNotEmpty() } ?: return true
        return last !in NOT && (key != "trabajo" || last !in NOUN)
    }
    private val NOT = setOf("no", "nunca", "tampoco", "si", "cuando")
    private val NOUN = setOf("el", "un", "mi", "tu", "su", "este", "ese", "del", "al", "de", "otro", "buen", "mucho", "nuevo", "hay", "busco", "necesito", "quiero", "sin", "con", "por", "para", "tengo")

    fun key(text: String): String? = RULES.firstOrNull { it.second.containsMatchIn(text.fold()) }?.first

    /** Índices de los recuerdos que el nuevo deja obsoletos: los que dicen lo mismo o los que responden a la misma pregunta. */
    fun replaced(new: String, existing: List<String>): List<Int> {
        val terms = MemoryRanker.terms(new).toSet()
        val key = key(new)?.takeIf { it in UNIQUE }
        return existing.indices.filter { i ->
            val other = MemoryRanker.terms(existing[i]).toSet()
            val union = (terms + other).size
            key != null && key(existing[i]) == key || union > 0 && terms.intersect(other).size.toDouble() / union >= 0.8
        }
    }
}
