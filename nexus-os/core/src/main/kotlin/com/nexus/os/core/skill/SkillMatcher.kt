package com.nexus.os.core.skill

import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.util.fold

/** Reconoce «ejecuta buscar producto con producto zapatillas» o, más corto, «buscar producto zapatillas». Sin IA. */
object SkillMatcher {
    data class Request(val index: Int, val values: Map<String, String>)

    private val RUN = Regex("^(?:ejecuta|ejecutar|inicia|haz|corre|usa|reproduce|lanza|repite)\\s+(?:(?:la|mi|el)\\s+)?(?:habilidad|rutina)\\s+(?:de\\s+)?")
    private val JOIN = Regex("^(?:con|para|donde|usando|:|,)\\s*")

    fun match(input: String, skills: List<Skill>): Request? {
        val clean = LocalCommandParser.clean(input)
        val explicit = RUN.find(clean)
        val rest = if (explicit != null) clean.substring(explicit.range.last + 1) else clean
        val i = skills.indices.filter { k -> skills[k].name.fold().let { n -> n.isNotEmpty() && (rest == n || rest.startsWith("$n ") || rest.startsWith("$n:") || rest.startsWith("$n,")) } }.maxByOrNull { skills[it].name.length } ?: return null
        val s = skills[i]
        val name = s.name.fold()
        // Un nombre de una sola palabra podría ser una orden normal: hace falta decir «habilidad».
        if (explicit == null && ' ' !in name && rest != name) return null
        val tail = rest.removePrefix(name).trim().replace(JOIN, "").trim()
        return Request(i, if (tail.isEmpty()) emptyMap() else assign(input, tail, s.variables))
    }

    private fun assign(input: String, tail: String, variables: List<Variable>): Map<String, String> {
        if (variables.isEmpty()) return emptyMap()
        // «producto zapatillas y ciudad Lima»: cada valor llega hasta la siguiente variable.
        val marks = variables.mapNotNull { v ->
            Regex("(?:^|[\\s,])(?:y |e |con |el |la )*" + Regex.escape(v.name.replace('_', ' ')) + "\\s*(?:=|:|es |igual a )?\\s*").find(tail)?.let { Triple(v.name, it.range.first, it.range.last + 1) }
        }.sortedBy { it.second }
        if (marks.isEmpty()) return if (variables.size == 1) mapOf(variables[0].name to LocalCommandParser.original(input, tail)) else emptyMap()
        val before = tail.substring(0, marks[0].second).trim().trimEnd(',')
        return marks.mapIndexedNotNull { k, (name, _, from) ->
            val value = tail.substring(from, marks.getOrNull(k + 1)?.second ?: tail.length).trim().trim(',').removeSuffix(" y").trim()
            if (value.isEmpty()) null else name to LocalCommandParser.original(input, value)
        }.toMap().let { m -> val free = variables.filter { it.name !in m }; if (before.isNotEmpty() && free.size == 1) m + (free[0].name to LocalCommandParser.original(input, before)) else m }
    }
}
