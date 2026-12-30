package com.nexus.os.core.radar

import com.nexus.os.core.util.lower
import com.nexus.os.core.util.fold

/** Las listas de «Lo mejor para ti». */
enum class TopKind(val label: String, val rule: String) {
    DAY("Hoy", "Publicado o actualizado hoy"), H24("24 horas", "Detectado en las últimas 24 horas"), WEEK("Semana", "De los últimos siete días"), AI("IA", "Inteligencia artificial, agentes y modelos"), ANDROID("Android", "Aplicaciones para Android"), LOCAL("Modelos locales", "Modelos que podrían funcionar en tu teléfono"),
    NO_ROOT("Sin root", "Ofrecen una APK o están en F-Droid y no piden root"), FREE("Gratis", "Herramientas con licencia abierta"), NEXUS("Para NEXUS", "Podrían mejorar esta aplicación"),
}

/** Lo que hace falta de cada proyecto para elegir. */
data class Candidate(val id: Long, val project: Project, val score: Int, val firstSeen: Long, val hasApk: Boolean?, val light: Light?, val momentum: Int?, val latestAt: Long?, val model: Boolean = false, val hidden: Boolean = false)
data class Pick(val id: Long, val value: Double, val why: String)

object TopTen {
    const val SIZE = 10
    private fun r(p: String) = Regex("(?<![a-z0-9])(?:$p)(?![a-z0-9])")
    /** Los temas que pediste poner por delante, en el orden en que los diste. */
    val PRIORITY = listOf(
        "Agente autónomo" to r("ai agents?|autonomous|agentic|gui agent|phone agent|android agent"), "Control de Android" to r("android (?:automation|control|agent)|accessibility service|computer use|shizuku"), "IA en el teléfono" to r("local llm|on device|offline (?:ai|llm)|local inference|local ai"),
        "Ahorro de tokens" to r("token (?:optimization|saving|reduction|compression)|context compression|prompt compression|save tokens|fewer tokens"), "Aplicación Android" to r("android app|jetpack compose|material you|material 3"), "Teclado inteligente" to r("ai keyboard|smart keyboard|gboard|keyboard"),
        "Automatización" to r("automation|automate|workflow"), "Modelo pequeño" to r("small language model|slm|tiny|gguf|(?:0 ?5|0 ?6|1|1 ?5|1 ?7|2|3|4)b"), "Alternativa gratuita" to r("open source alternative|free alternative|alternative to|foss"), "Herramienta para programar" to r("coding agent|developer tool|code editor|cli tool|ai coding"),
    )

    fun fits(k: TopKind, c: Candidate, now: Long, startOfDay: Long): Boolean {
        if (c.hidden) return false
        val p = c.project; val cats = Classifier.of(p)
        val android = Category.ANDROID in cats || Category.KEYBOARD in cats || p.source == SourceId.FDROID
        val born = p.createdAt ?: c.firstSeen
        return when (k) {
            TopKind.DAY -> born >= startOfDay || (c.latestAt ?: 0) >= startOfDay
            TopKind.H24 -> now - c.firstSeen < Growth.DAY
            TopKind.WEEK -> now - born < 7 * Growth.DAY || now - (c.latestAt ?: 0) < 7 * Growth.DAY
            TopKind.AI -> Category.AI in cats || Category.AGENT in cats
            TopKind.ANDROID -> android && !c.model && c.light != Light.RED
            TopKind.LOCAL -> c.model && c.light != Light.RED
            TopKind.NO_ROOT -> android && (c.hasApk == true || p.source == SourceId.FDROID) && !AppFit.needsRoot(p.text) && c.light != Light.RED
            TopKind.FREE -> Relevance.free(p.license) && !c.model && cats.any { it != Category.OTHER }
            TopKind.NEXUS -> Lab.areas(p).isNotEmpty()
        }
    }

    /**
     * Elige diez. [shown]: cuántos días anteriores salió ya cada proyecto en esta lista: cada vez pesa menos, para que no se repitan siempre los
     * mismos. Como mucho dos por autor y cuatro por categoría principal.
     */
    fun choose(k: TopKind, all: List<Candidate>, shown: Map<Long, Int>, now: Long, startOfDay: Long, taste: Map<String, Double> = emptyMap()): List<Pick> {
        val ranked = all.asSequence().filter { fits(k, it, now, startOfDay) }.map { c ->
            val t = c.project.text
            val topics = PRIORITY.filter { it.second.containsMatchIn(t) }
            val first = topics.firstOrNull()?.let { 10.0 - PRIORITY.indexOf(it) * 0.5 } ?: 0.0
            val value = c.score + first + minOf(topics.size - 1, 3).coerceAtLeast(0) * 1.5 + (c.momentum ?: 0) / 100.0 + Taste.of(c.project, taste) * 8 + (if (c.light == Light.GREEN) 4 else 0) - (shown[c.id] ?: 0) * 14
            val age = c.project.createdAt?.let { now - it }
            c to Pick(c.id, value, listOfNotNull("${c.score} puntos", topics.take(2).joinToString(" y ") { it.first.lower() }.ifEmpty { null }, if (c.light == Light.GREEN) "compatible con tu teléfono" else null, if (c.hasApk == true) "con APK" else null, age?.takeIf { it < 7 * Growth.DAY }?.let { "creado hace ${Ago.text(it)}" }).joinToString(" · "))
        }.sortedWith(compareByDescending<kotlin.Pair<Candidate, Pick>> { it.second.value }.thenBy { it.first.id }).toList()
        val owners = mutableMapOf<String, Int>(); val cats = mutableMapOf<Category, Int>(); val names = mutableSetOf<String>()
        val out = mutableListOf<Pick>(); val spare = mutableListOf<Pick>()
        for ((c, pick) in ranked) {
            if (out.size == SIZE) break
            // El mismo proyecto con otro dueño, o la misma descripción copiada, no ocupa dos puestos.
            if (!names.add(c.project.name.fold()) || (owners[c.project.owner.lowercase()] ?: 0) >= 2) continue
            val cat = Classifier.of(c.project).first()
            owners.merge(c.project.owner.lowercase(), 1, Int::plus)
            if (k in setOf(TopKind.DAY, TopKind.H24, TopKind.WEEK, TopKind.FREE) && (cats[cat] ?: 0) >= 4) { spare += pick; continue }
            cats.merge(cat, 1, Int::plus)
            out += pick
        }
        return (out + spare.take(SIZE - out.size)).sortedByDescending { it.value }
    }
}
