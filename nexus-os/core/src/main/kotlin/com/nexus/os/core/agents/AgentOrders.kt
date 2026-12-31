package com.nexus.os.core.agents

import com.nexus.os.core.util.fold
import pe.nexus.agents.Agents

/** Órdenes habladas o escritas para NEXUS AGENTS. Exigen nombrar a los agentes o especialistas, para no quitarle órdenes a nadie. */
sealed interface AgentOrder {
    data object Open : AgentOrder
    /** Solo elegir, sin IA. */
    data class Who(val question: String) : AgentOrder
    /** Deja la consulta preparada. Nunca la envía. */
    data class Ask(val question: String, val agent: String?, val mode: Agents.Mode, val unknown: String = "") : AgentOrder
}

object AgentOrders {
    private val I = RegexOption.IGNORE_CASE
    private val OPEN = Regex("^(?:abre|muestra|muestrame|ensename|ver)? ?(?:mis |los |el catalogo de |la lista de )?(?:nexus agents|nexus agentes|agentes|especialistas)(?: de nexus)?$")
    private val WHO = Regex("^[¿¡]?\\s*(?:qu[eé]|cu[aá]l) (?:especialista|agente|experto)s?(?: de nexus)? (?:necesito|me conviene|me sirve|sirve|uso|conviene|me ayuda|es (?:el )?mejor)(?: para| con)? (.{4,}?)[?.!]*$", I)
    private val TEAM = Regex("^(?:con |usa |re[uú]ne |consulta |pregunta )?(?:a |al )?(?:el |un |tu )?equipo de (?:agentes|especialistas)\\s*[:,]\\s*([\\s\\S]{4,})$", I)
    private val AUDIT = Regex("^(?:haz |con |usa )?(?:una |la )?auditor[ií]a (?:de|con)(?: los)? (?:agentes|especialistas)\\s*[:,]\\s*([\\s\\S]{4,})$", I)
    private val ASK = Regex("^(?:pregunta(?:le)?|consulta(?:le)?|p[ií]de(?:le)?|usa|con)\\s+(?:al?\\s+|con\\s+)?(?:el\\s+|la\\s+|un\\s+|una\\s+)?(?:especialista|agente|experto|experta)(?:\\s+(?:de|en|del)\\s+([^:,]{2,60}?))?\\s*[:,]\\s*([\\s\\S]{4,})$", I)

    fun parse(text: String): AgentOrder? {
        val t = text.trim(); if (t.length > 12_000) return null
        if (OPEN.matches(t.fold().trim('?', '¿', '.', '!', ' '))) return AgentOrder.Open
        WHO.find(t)?.let { return AgentOrder.Who(it.groupValues[1].trim()) }
        TEAM.find(t)?.let { return AgentOrder.Ask(it.groupValues[1].trim(), null, Agents.Mode.EQUIPO) }
        AUDIT.find(t)?.let { return AgentOrder.Ask(it.groupValues[1].trim(), null, Agents.Mode.AUDITORIA) }
        ASK.find(t)?.let { m -> val who = m.groupValues[1].trim(); val p = if (who.isEmpty()) null else AgentCatalog.named(who); return AgentOrder.Ask(m.groupValues[2].trim(), p?.id, Agents.Mode.ECO, if (who.isNotEmpty() && p == null) who else "") }
        return null
    }
}
