package com.nexus.os.core.radar

import com.nexus.os.core.util.fold
import kotlin.math.roundToInt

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

/** Cuánto cuenta cada puntuación en el total. Se reparten siempre sobre 100. */
data class Weights(val interest: Int = 30, val novelty: Int = 15, val growth: Int = 10, val compatibility: Int = 15, val docs: Int = 5, val utility: Int = 15, val maturity: Int = 5, val nexus: Int = 5) {
    val list get() = listOf(interest, novelty, growth, compatibility, docs, utility, maturity, nexus)
    val total get() = list.sum()
}

data class Bands(val top: Int = 90, val high: Int = 75, val mid: Int = 60, val low: Int = 40) {
    fun label(score: Int) = when { score >= top -> "Prioridad máxima"; score >= high -> "Muy interesante"; score >= mid -> "Interesante"; score >= low -> "Revisión opcional"; else -> "Baja prioridad" }
    fun problem(): String? = if (top in 1..100 && high in 1..<top && mid in 1..<high && low in 0..<mid) null else "Los umbrales tienen que ir de mayor a menor, entre 0 y 100"
}

/** Una puntuación independiente. [value] va de 0 a 100 y es null si no hay datos: entonces no cuenta, ni a favor ni en contra. */
data class Part(val name: String, val points: Int, val max: Int, val why: String, val value: Int?) { val known get() = value != null }
/** Resta con motivo comprobado. */
data class Penalty(val points: Int, val why: String)
data class Score(val total: Int, val parts: List<Part>, val penalties: List<Penalty> = emptyList()) {
    val missing get() = parts.filter { !it.known }.map { it.name }
    /** «+30 Coincide con…». Suman exactamente el total y solo aparece lo comprobado. */
    val lines: List<Pair<Int, String>> get() = parts.filter { it.known && it.points > 0 }.sortedByDescending { it.points }.map { it.points to "${it.name}: ${it.why}" } + penalties.map { -it.points to it.why }
}

/** Lo que se sabe de un proyecto además de sus datos públicos. */
data class Evidence(
    val points: List<Snapshot> = emptyList(), /** Null = todavía no se miraron. */ val releases: List<Release>? = null, /** Cuántos proyectos de otros dueños tienen la misma descripción. */ val twins: Int = 0,
    /** Resultado del motor de compatibilidad, si se pudo comprobar algo concreto. */ val light: Light? = null, val lightWhy: String = "", val model: ModelInfo? = null,
)

/** Puntuación local de 0 a 100. No gasta tokens, no mide seguridad y explica cada punto. */
object Relevance {
    private fun r(p: String) = Regex("(?<![a-z0-9])(?:$p)(?![a-z0-9])")
    private val OFFLINE = r("offline|on device|fully local|runs? locally|self hosted|sin conexion")
    private val LIST = r("awesome|curated list|cheat ?sheet|interview questions|my portfolio|portfolio website|homework|assignment|course ?work|class project|college project|final year project|practice repo|test repo|hello world|learning project|tutorial|dotfiles|profile readme")
    private val SPAM = r("casino|betting|slots?|viagra|airdrops?|giveaway|free robux|v ?bucks|gift ?cards?|seo services|onlyfans|followers? bot|account generator|token grabber|cracked?|keygen|premium unlocked|mod apk")
    private val BAIT = r("bit ly|tinyurl com|cutt ly|adf ly|linkvertise com|mediafire com|mega nz|t me/joinchat|discord gg")
    private val OPEN = Regex("^(?:mit|apache|bsd|gpl|lgpl|agpl|mpl|isc|unlicense|cc0|0bsd|bsl-1|epl|zlib|gemma|llama)", RegexOption.IGNORE_CASE)
    fun free(license: String) = OPEN.containsMatchIn(license)

    fun score(p: Project, interests: List<Interest>, e: Evidence, taste: Map<String, Double>, w: Weights, now: Long): Score {
        val releases = e.releases
        val hits = interests.mapNotNull { i -> if (Words.contains(p.text, i.phrase)) i to 1.0 else if (Words.matches(p.text, i.phrase)) i to 0.8 else if (i.phrase.equals(p.language, true)) i to 0.7 else null }
            .sortedByDescending { it.first.tier.weight * it.second }
        val best = hits.firstOrNull()?.let { it.first.tier.weight * it.second } ?: 0.0
        val learned = Taste.of(p, taste)
        val interest = ((best + 0.08 * (hits.size - 1).coerceIn(0, 3)).coerceAtMost(1.0) + learned * 0.5).coerceIn(0.0, 1.0)
        val interestWhy = (if (hits.isEmpty()) "No coincide con tus temas" else "Coincide con ${hits.take(3).joinToString(", ") { "«${it.first.phrase}»" }}") +
            (if (learned > 0.1) ". Se parece a lo que te interesa" else if (learned < -0.1) ". Se parece a lo que descartas" else "")

        val age = p.createdAt?.let { (now - it).coerceAtLeast(0) }
        val recentRelease = releases?.mapNotNull { it.publishedAt }?.maxOrNull()?.let { now - it }
        val novelty = if (age == null && recentRelease == null) null else maxOf(
            when { age == null -> 0.0; age < 1 * RadarFilter.DAY -> 1.0; age < 3 * RadarFilter.DAY -> 0.9; age < 7 * RadarFilter.DAY -> 0.75; age < 30 * RadarFilter.DAY -> 0.45; age < 120 * RadarFilter.DAY -> 0.2; else -> 0.05 },
            if (recentRelease != null && recentRelease < 3 * RadarFilter.DAY) 0.7 else if (recentRelease != null && recentRelease < 14 * RadarFilter.DAY) 0.45 else 0.0,
        )
        val noveltyWhy = when { novelty == null -> "La fuente no dice cuándo se creó"; recentRelease != null && recentRelease < 14 * RadarFilter.DAY && (age == null || age > 14 * RadarFilter.DAY) -> "Publicó una versión hace ${Ago.text(recentRelease)}"; else -> "Creado hace ${Ago.text(age!!)}" }

        val g = Growth.report(e.points, p.createdAt, now)
        // Las estrellas desde que nació solo dicen algo si ya pasaron unas horas y alguien lo vio.
        val measured = g.measured || g.created != null && g.created.ms < 14 * Growth.DAY && g.created.stars > 0
        val growth = if (measured) Growth.momentum(e.points, p.createdAt, p.pushedAt, now) else null
        val growthWhy = when {
            growth == null -> "Datos insuficientes: hace falta medirlo más tiempo"
            g.measured -> Growth.WINDOWS.mapNotNull { (n, ms) -> g.window(ms)?.let { "${if (it >= 0) "+" else ""}$it en $n" } }.joinToString(", ")
            else -> "+${g.created!!.stars} desde su creación, hace ${Ago.text(g.created.ms)}"
        }

        val fit = Compatibility.of(p, releases.orEmpty())
        val fitValue = when (e.light) { Light.GREEN -> 1.0; Light.YELLOW -> if (fit.level == Compatibility.Level.YES) 0.85 else 0.6; Light.RED -> 0.0; else -> when (fit.level) { Compatibility.Level.YES -> 0.85; Compatibility.Level.PARTIAL -> 0.55; Compatibility.Level.NO -> 0.0; Compatibility.Level.UNKNOWN -> null } }
        val fitWhy = e.lightWhy.takeIf { it.isNotEmpty() && e.light != null && e.light != Light.GRAY } ?: fit.why

        val docs = (if (p.description.length > 25) 0.45 else if (p.description.isNotEmpty()) 0.2 else 0.0) + (if (p.topics.isNotEmpty()) 0.2 else 0.0) + (if (p.license.isNotEmpty() && p.license != "NOASSERTION") 0.2 else 0.0) + (if (p.homepage.isNotEmpty()) 0.15 else 0.0)
        val docsWhy = listOf("descripción" to p.description.isNotEmpty(), "temas" to p.topics.isNotEmpty(), "licencia" to p.license.isNotEmpty(), "página propia" to p.homepage.isNotEmpty()).let { l ->
            "Tiene " + l.filter { it.second }.joinToString(", ") { it.first }.ifEmpty { "nada" } + l.filter { !it.second }.let { m -> if (m.isEmpty()) "" else ". Falta " + m.joinToString(", ") { it.first } } }

        val useful = mutableListOf<Pair<Double, String>>()
        when {
            p.source == SourceId.FDROID -> useful += 0.7 to "se instala desde F-Droid"
            releases?.any { r -> r.assets.any { it.fitsArm64 } } == true -> useful += 0.7 to "publica una APK"
            releases?.any { it.apks.isNotEmpty() } == true -> useful += 0.4 to "publica una APK, para otra arquitectura"
            e.model?.formats?.any { it == "GGUF" || it == "LiteRT" } == true -> useful += 0.6 to "trae archivos listos para usar en local"
            releases?.isNotEmpty() == true -> useful += 0.5 to "publica versiones"
        }
        if (OFFLINE.containsMatchIn(p.text)) useful += 0.2 to "dice funcionar sin conexión"
        if (free(p.license)) useful += 0.15 to "es de código abierto"
        if (Classifier.of(p).any { it in setOf(Category.AGENT, Category.AUTOMATION, Category.KEYBOARD, Category.DEV, Category.PRODUCTIVITY) }) useful += 0.15 to "es una herramienta"
        val listing = LIST.containsMatchIn(p.text)
        val utility = if (listing) 0.05 else useful.sumOf { it.first }.coerceAtMost(1.0)
        val utilityWhy = if (listing) "Parece una lista, un curso o una práctica, no una herramienta" else useful.joinToString(", ") { it.second }.replaceFirstChar(Char::uppercase).ifEmpty { "Nada comprobado que se pueda usar ya" } + (if (releases == null && p.source == SourceId.GITHUB) ". Todavía no miré sus publicaciones" else "")

        val solid = mutableListOf<Pair<Double, String>>()
        releases?.filter { !it.prerelease }?.size?.let { if (it > 1) solid += 0.4 to "$it versiones estables o más" else if (it == 1) solid += 0.25 to "una versión estable" }
        if (age != null && age > 30 * RadarFilter.DAY && p.pushedAt != null && now - p.pushedAt < 60 * RadarFilter.DAY) solid += 0.25 to "se mantiene desde hace ${Ago.text(age)}"
        p.stars?.let { if (it >= 500) solid += 0.25 to "$it estrellas" else if (it >= 50) solid += 0.15 to "$it estrellas" }
        p.forks?.let { if (it >= 10) solid += 0.1 to "$it copias" }
        val maturity = solid.sumOf { it.first }.coerceAtMost(1.0)
        val maturityWhy = solid.joinToString(", ") { it.second }.replaceFirstChar(Char::uppercase).ifEmpty { "Es demasiado reciente para saberlo" }

        val area = Lab.areas(p).firstOrNull()
        val nexus = if (area == null) 0.0 else 0.5 + (if (p.language in setOf("Kotlin", "Java")) 0.25 else 0.0) + (if (free(p.license) && !License.of(p.license).copyleft) 0.25 else 0.0)
        val nexusWhy = area?.let { "Podría servir para ${it.label.lowercase()}" + if (p.language in setOf("Kotlin", "Java")) ", y está en ${p.language}" else "" } ?: "No encaja en ninguna parte de NEXUS"

        val raw = listOf(
            Triple("Relevancia personal", interest, interestWhy) to w.interest, Triple("Novedad", novelty, noveltyWhy) to w.novelty, Triple("Utilidad práctica", utility, utilityWhy) to w.utility, Triple("Compatibilidad", fitValue, fitWhy) to w.compatibility,
            Triple("Crecimiento", growth, growthWhy) to w.growth, Triple("Madurez técnica", maturity.takeIf { age != null || releases != null || p.stars != null }, maturityWhy) to w.maturity, Triple("Documentación", docs.coerceAtMost(1.0), docsWhy) to w.docs, Triple("Potencial para NEXUS", nexus, nexusWhy) to w.nexus,
        )
        // Lo que no se sabe no suma ni resta: los 100 puntos se reparten entre lo que sí se pudo comprobar.
        val f = 100.0 / raw.filter { it.first.second != null }.sumOf { it.second }.coerceAtLeast(1)
        val parts = raw.map { (x, max) -> Part(x.first, ((x.second ?: 0.0) * max * f).roundToInt(), if (x.second == null) 0 else (max * f).roundToInt(), x.third, x.second?.let { (it * 100).roundToInt() }) }
        val penalties = penalties(p, e, listing, now).toMutableList()
        val sum = parts.sumOf { it.points } - penalties.sumOf { it.points }
        // Lo que no tiene nada que ver con los intereses no puede colarse arriba solo por ser nuevo y tener APK.
        if (hits.isEmpty() && learned <= 0.1 && sum > OFF_TOPIC) penalties += Penalty(sum - OFF_TOPIC, "No tiene que ver con tus temas")
        val total = parts.sumOf { it.points } - penalties.sumOf { it.points }
        // Redondear ocho sumandos puede dar 101: se quita del mayor para que las cuentas cuadren.
        val fixed = if (total > 100) parts.toMutableList().also { l -> val i = l.indices.maxBy { l[it].points }; l[i] = l[i].copy(points = l[i].points - (total - 100)) } else parts
        return Score(total.coerceIn(0, 100), fixed, penalties)
    }
    const val OFF_TOPIC = 58

    fun penalties(p: Project, e: Evidence, listing: Boolean, now: Long): List<Penalty> = buildList {
        // GitHub calcula el tamaño con retraso, a veces de días: cero solo significa vacío si además nadie subió nada, o si ya pasó tiempo de sobra.
        val untouched = p.createdAt != null && p.pushedAt != null && p.pushedAt - p.createdAt < 5_000 && now - p.createdAt > 6 * Growth.HOUR
        if (p.source == SourceId.GITHUB && p.sizeKb == 0 && (untouched || p.createdAt == null || now - p.createdAt > 4 * Growth.DAY)) add(Penalty(20, "El repositorio está vacío"))
        if (p.description.isEmpty() && p.source != SourceId.HUGGING_FACE) add(Penalty(6, "No explica qué es"))
        if (e.twins > 0 && p.description.length > 20) add(Penalty(if (e.twins > 2) 20 else 10, "Su descripción es idéntica a la de ${if (e.twins == 1) "otro proyecto" else "otros ${e.twins} proyectos"}"))
        if (SPAM.containsMatchIn(p.text)) add(Penalty(40, "Usa términos propios de spam o programas pirateados"))
        else if (BAIT.containsMatchIn((p.description + " " + p.homepage).fold().replace('.', ' '))) add(Penalty(15, "Lleva a un enlace acortado o a una descarga fuera de la fuente"))
        if (p.archived) add(Penalty(15, "Está archivado: ya no se mantiene")) else if (p.pushedAt != null && now - p.pushedAt > 365 * RadarFilter.DAY) add(Penalty(12, "Lleva más de un año sin cambios"))
        if (p.fork) add(Penalty(if ((p.stars ?: 0) < 3) 20 else 8, "Es una copia (fork) de otro proyecto"))
        if (listing) add(Penalty(8, "Parece una lista, un curso o una práctica"))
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
    /** Para la vista compacta: «5 min», «3 h», «2 d». */
    fun brief(ms: Long): String = (ms / 60_000).coerceAtLeast(0).let { m -> when { m < 60 -> "$m min"; m < 48 * 60 -> "${m / 60} h"; m < 60 * 1440 -> "${m / 1440} d"; m < 730 * 1440 -> "${m / 43_200} meses"; else -> "${m / 525_600} años" } }
    fun text(ms: Long): String {
        val m = (ms / 60_000).coerceAtLeast(0)
        fun n(v: Long, one: String, many: String) = "$v ${if (v == 1L) one else many}"
        return when { m < 1 -> "menos de un minuto"; m < 60 -> n(m, "minuto", "minutos"); m < 48 * 60 -> n(m / 60, "hora", "horas"); m < 60 * 24 * 60 -> n(m / 1440, "día", "días"); m < 730 * 24 * 60 -> n(m / 43_200, "mes", "meses"); else -> n(m / 525_600, "año", "años") }
    }
}
