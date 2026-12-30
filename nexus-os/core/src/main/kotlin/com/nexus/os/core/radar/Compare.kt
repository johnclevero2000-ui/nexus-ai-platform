package com.nexus.os.core.radar

import com.nexus.os.core.util.lower
import com.nexus.os.core.util.clip

/** Todo lo comprobado de un proyecto que se compara. */
data class Contender(val project: Project, val score: Score, val facts: List<Fact>, val risk: RiskReport, val fit: Fit, val growth: GrowthReport, val hasApk: Boolean?, val brief: Brief.Proposal? = null, val model: ModelInfo? = null)
data class Cell(val text: String, val light: Light? = null)
data class CompareRow(val label: String, val cells: List<Cell>)
data class Verdict(/** Posición del elegido, o null si ninguno convence. */ val winner: Int?, val title: String, val reasons: List<String>, val cautions: List<String>)

/** Comparación sin IA: los mismos datos, lado a lado. */
object Comparison {
    const val MAX = 5
    private fun Contender.fact(label: String) = facts.firstOrNull { it.label == label }
    private fun Contender.said(label: String, max: Int = 90) = fact(label)?.let { if (it.origin == Origin.MISSING) "No disponible" else it.value.clip(max) } ?: "No disponible"

    fun pros(c: Contender): List<String> = buildList {
        if (c.fit.light == Light.GREEN) add("compatible con tu teléfono")
        if (c.hasApk == true) add("tiene APK"); if (Relevance.free(c.project.license)) add("código abierto"); if (c.fact("Funciona sin conexión")?.origin == Origin.DECLARED) add("dice funcionar sin internet")
        if (c.growth.sustained) add("crece de forma sostenida"); if ((c.score.parts.firstOrNull { it.name == "Madurez técnica" }?.value ?: 0) >= 50) add("proyecto maduro"); if ((c.score.parts.firstOrNull { it.name == "Relevancia personal" }?.value ?: 0) >= 75) add("encaja mucho con tus temas")
        if (c.model?.small == true) add("modelo pequeño")
    }
    fun cons(c: Contender): List<String> = buildList {
        if (c.fit.light == Light.RED) add("incompatible: ${c.fit.why.lower()}")
        if (c.risk.level == RiskLevel.HIGH) add("riesgo elevado"); if (c.hasApk == false && c.model == null) add("sin APK"); if (c.project.license.isEmpty()) add("sin licencia")
        if (c.fact("Servicios externos")?.origin == Origin.DECLARED) add("menciona servicios externos"); if (c.fact("Suscripción o pagos")?.origin == Origin.DECLARED) add("menciona pagos")
        c.score.penalties.forEach { add(it.why.lower()) }
        if (c.model?.gated == true) add("pide aceptar condiciones")
    }

    fun table(l: List<Contender>, now: Long): List<CompareRow> {
        fun row(label: String, f: (Contender) -> Cell) = CompareRow(label, l.map(f))
        fun text(label: String, f: (Contender) -> String) = row(label) { Cell(f(it)) }
        return listOf(
            row("Compatible con tu teléfono") { Cell("${it.fit.light.label}. ${it.fit.why}", it.fit.light) },
            text("Puntuación") { "${it.score.total}/100" }, text("Qué hace") { it.said("Qué es", 160) }, text("Estrellas") { it.project.stars?.toString() ?: "Sin datos" }, text("Antigüedad") { c -> c.project.createdAt?.let { Ago.text(now - it) } ?: "No disponible" },
            text("Crecimiento") { c -> c.growth.let { g -> if (g.h24 != null) "${if (g.h24 >= 0) "+" else ""}${g.h24} en 24 horas" else if (g.created != null && g.created.ms < 30 * Growth.DAY) "+${g.created.stars} desde su creación" else "Datos insuficientes" } },
            text("Licencia") { it.project.license.ifEmpty { "No declara" } }, text("Android mínimo") { it.said("Android mínimo") }, text("Memoria RAM") { c -> c.model?.let { m -> c.fit.checks.firstOrNull { it.label == "Total" }?.value ?: m.paramsText?.plus(" de parámetros") } ?: c.said("Memoria RAM") },
            text("Tamaño") { c -> c.fit.checks.firstOrNull { it.label == "Espacio" || it.label == "Pesos del modelo" }?.value ?: "No disponible" }, row("APK") { c -> Cell(when (c.hasApk) { true -> c.said("APK oficial").let { if (it == "No disponible") "Sí" else it }; false -> "No publica"; null -> "Sin comprobar" }, when (c.hasApk) { true -> Light.GREEN; else -> null }) },
            text("Sin conexión") { it.said("Funciona sin conexión") }, text("Servicios externos") { it.said("Servicios externos") }, text("Tecnologías") { it.said("Tecnologías") }, text("Permisos") { it.said("Permisos", 160) },
            text("Ventajas") { pros(it).joinToString(", ").replaceFirstChar(Char::uppercase).ifEmpty { "Ninguna comprobada" } }, text("Desventajas") { cons(it).joinToString(", ").replaceFirstChar(Char::uppercase).ifEmpty { "Ninguna comprobada" } },
            row("Riesgos") { c -> Cell(c.risk.level.label + c.risk.signals.take(2).joinToString("") { ". $it" }, when (c.risk.level) { RiskLevel.HIGH -> Light.RED; RiskLevel.REVIEW -> Light.YELLOW; RiskLevel.NONE -> Light.GREEN; RiskLevel.INSUFFICIENT -> Light.GRAY }) },
            text("Para NEXUS") { c -> Lab.areas(c.project).take(2).joinToString(", ") { it.label }.ifEmpty { "No encaja" } },
        )
    }

    private fun value(c: Contender) = c.score.total * 0.6 + when (c.fit.light) { Light.GREEN -> 25; Light.YELLOW -> 12; Light.GRAY -> 4; Light.RED -> -40 } + when (c.risk.level) { RiskLevel.HIGH -> -50; RiskLevel.REVIEW -> -4; RiskLevel.INSUFFICIENT -> -3; RiskLevel.NONE -> 3 } +
        (if (c.hasApk == true) 10 else 0) + (if (Relevance.free(c.project.license)) 4 else 0) + (if (c.growth.sustained) 4 else 0) + (c.score.parts.firstOrNull { it.name == "Madurez técnica" }?.value ?: 0) * 0.06

    /** «¿Cuál me conviene?», con reglas a la vista. */
    fun advise(l: List<Contender>): Verdict {
        val order = l.indices.sortedByDescending { value(l[it]) }
        val best = l[order[0]]
        val cautions = l.flatMap { c -> listOfNotNull(if (c.risk.level == RiskLevel.HIGH) "${c.project.name}: riesgo elevado. ${c.risk.signals.firstOrNull().orEmpty()}".trim() else null, if (c.fit.light == Light.RED) "${c.project.name}: ${c.fit.why.lower()}" else null) }
        if (best.fit.light == Light.RED || best.risk.level == RiskLevel.HIGH) return Verdict(null, "Ninguno me convence para tu teléfono", listOf("El que mejor sale, ${best.project.name}, ${if (best.fit.light == Light.RED) "es incompatible" else "tiene un riesgo elevado"}"), cautions)
        val second = order.getOrNull(1)?.let { l[it] }
        val close = second != null && value(best) - value(second) < 5
        val reasons = pros(best).map { p -> p.replaceFirstChar(Char::uppercase) + if (l.count { p in pros(it) } == 1 && l.size > 1) ": es el único" else "" }.take(5).ifEmpty { listOf("Tiene la mejor puntuación: ${best.score.total}/100") }
        val against = cons(best).take(3).map { "En contra: $it" }
        return Verdict(order[0], if (close) "${best.project.name}, por poco: ${second!!.project.name} está muy igualado" else "Te conviene ${best.project.name}", reasons + against, cautions.filter { !it.startsWith("${best.project.name}:") })
    }

    fun text(l: List<Contender>, now: Long): String = buildString {
        val v = advise(l)
        append(v.title).append(". ").append(v.reasons.joinToString(". ")).append(".\n\n")
        l.sortedByDescending { it.score.total }.forEachIndexed { i, c ->
            append("${i + 1}. ${c.project.fullName} · ${c.score.total}/100 · ${c.fit.light.label}\n")
            append("   ${c.project.stars?.let { "$it ★" } ?: "sin datos de estrellas"} · ${c.project.language.ifEmpty { "lenguaje sin indicar" }} · ${c.project.license.ifEmpty { "sin licencia" }} · ${c.project.pushedAt?.let { "actualizado hace ${Ago.text(now - it)}" } ?: "sin fecha"}\n")
            c.facts.filter { it.label in setOf("Compatible con Android", "APK oficial", "Android mínimo") && it.origin != Origin.MISSING }.forEach { append("   ${it.label}: ${it.value.clip(90)}\n") }
        }
        if (v.cautions.isNotEmpty()) append("Cuidado con ${v.cautions.joinToString("; ")}.\n")
        append("La puntuación mide lo que encaja contigo, no si es seguro.")
    }
}
