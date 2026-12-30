package com.nexus.os.core.agent

import com.nexus.os.core.command.AppMatcher
import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.util.fold
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Resuelve sin IA las tareas que se entienden por completo: «abre YouTube y busca huaynos», «abre Ajustes, baja y pulsa Pantalla».
 * Pasa por la misma revisión de seguridad que el modelo. En cuanto algo no encaja cede el control a [fallback], si lo hay.
 */
class LocalPlanner private constructor(private val steps: List<Step>, private val fallback: Planner?) : Planner {
    sealed interface Step {
        data class Open(val app: String) : Step
        data class Search(val query: String) : Step
        data class Press(val label: String) : Step
        data class Write(val text: String) : Step
        data class Scroll(val down: Boolean) : Step
        data object Back : Step
        data object Home : Step
    }

    private var index = 0
    private var waiting = false
    private var surrendered = false
    private var searchOpened = false
    private val maxPatience = if (fallback == null) PATIENCE_ALONE else PATIENCE
    private var patience = maxPatience

    /** Cuántos pasos se decidieron sin gastar. */
    var free = 0
        private set

    override suspend fun next(task: String, screen: ScreenSnapshot, history: List<String>): String {
        if (!surrendered) {
            if (waiting) {
                val last = history.lastOrNull().orEmpty()
                if (FAILED.any { it in last }) surrendered = true else advance()
            }
            if (!surrendered) {
                decide(screen)?.let { free++; patience = maxPatience; return it }
                waiting = false
                // Quizá la pantalla todavía está cargando: se espera un poco antes de pedir ayuda.
                if (patience-- > 0) return reply("wait")
            }
            surrendered = true
        }
        return fallback?.next(task, screen, history)
            ?: reply("ask", text = "Me quedé en «${describe(steps.getOrNull(index))}»: no encuentro cómo seguir sin usar la IA. Añade tu clave o dime el paso exacto.")
    }

    private fun advance() {
        waiting = false
        // Buscar son dos acciones: abrir el buscador y escribir.
        if (steps.getOrNull(index) is Step.Search && searchOpened) { searchOpened = false; return }
        index++
    }

    private fun decide(s: ScreenSnapshot): String? {
        val step = steps.getOrNull(index) ?: return reply("done", text = "Hecho: ${steps.joinToString(", ") { describe(it) }}.", expect = evidence())
        waiting = true
        return when (step) {
            is Step.Open -> if (AppMatcher.best(step.app, listOf(s.appLabel)) != null) { waiting = false; index++; decide(s) } else reply("open_app", text = step.app, expect = "")
            is Step.Search -> {
                val field = s.nodes.filter { it.editable }.let { f -> f.firstOrNull { SEARCH.containsMatchIn((it.label + " " + it.hint).fold()) } ?: f.singleOrNull() }
                if (field != null) reply("type", field.id, step.query, submit = true, expect = step.query)
                else {
                    val button = s.nodes.filter { it.clickable && SEARCH.containsMatchIn(it.label.fold()) }.minByOrNull { it.label.length } ?: return null
                    searchOpened = true
                    reply("tap", button.id)
                }
            }
            is Step.Press -> {
                val wanted = step.label.fold()
                val exact = s.nodes.filter { it.clickable && it.label.fold().let { l -> l == wanted || l.startsWith("$wanted ·") } }
                val target = exact.singleOrNull() ?: s.nodes.filter { it.clickable && " ${it.label.fold()} ".contains(" $wanted ") }.singleOrNull() ?: return null
                reply("tap", target.id)
            }
            is Step.Write -> s.nodes.singleOrNull { it.editable }?.let { reply("type", it.id, step.text, expect = step.text) }
            is Step.Scroll -> reply("scroll", direction = if (step.down) "down" else "up")
            Step.Back -> reply("back")
            Step.Home -> reply("home")
        }
    }

    private fun evidence() = when (val last = steps.last()) {
        is Step.Open -> last.app
        is Step.Search -> last.query
        is Step.Write -> last.text
        else -> ""
    }

    private fun reply(action: String, id: Int? = null, text: String = "", submit: Boolean = false, direction: String = "down", expect: String = "") = buildJsonObject {
        put("action", action); id?.let { put("id", it) }; put("text", text); put("submit", submit); put("direction", direction)
        put("expect", expect); put("confidence", 1.0); put("stage", (index + 1).coerceAtMost(steps.size))
    }.toString()

    companion object {
        private const val PATIENCE = 2

        /** Sin IA a la que recurrir, esperar unos segundos más es mejor que rendirse en un teléfono lento. */
        private const val PATIENCE_ALONE = 5
        private val FAILED = listOf("FALLÓ", "SIN EFECTO", "NO se", "ERROR", "Dijiste que terminaste", "cambia de estrategia")
        private val SEARCH = Regex("\\b(buscar?|busqueda|search|find)\\b")
        private val SPLIT = Regex("\\s*,\\s*(?:y |luego |despues |entonces )?|\\s+(?:y luego|y despues|y entonces|luego|despues|entonces|y|e)\\s+(?=(?:abr|entr|ve |busc|puls|toc|presion|escrib|baj|sub|desplaz|vuelv|regres|atras|dale))")
        private val OPEN = Regex("^(?:abre|abrir|entra (?:en|a)|ve a|abreme) (?:la app(?:licacion)? (?:de )?|la aplicacion (?:de )?|el |la |los )?(.+)$")
        private val SEARCH_IN = Regex("^(?:busca|buscar|buscame) (.+) en (?:la app (?:de )?)?(youtube(?: music)?|whatsapp|spotify|facebook|instagram|tiktok|google maps|maps|play store|gmail|chrome|netflix|telegram|ajustes|configuracion|mis archivos)$")
        private val SEARCH_FOR = Regex("^(?:busca|buscar|buscame) (.+)$")
        private val PRESS = Regex("^(?:pulsa|toca|presiona|dale a|dale en) (?:en |el boton (?:de )?|el |la |los |las )?(.+)$")
        /** «escribe hola y envíalo»: lo que sigue a la «y» es otra orden, no parte del texto. Ante la duda no se decide aquí. */
        private val MORE_ORDERS = Regex("(?:,|\\b(?:y|e|luego|despues|entonces))\\s+(?:\\w{3,}(?:lo|la|los|las|le|les|me|se|selo|sela)\\b|envi|mand|public|compart|guard|borr|elimin|confirm|acept|compr|pag|llam|respond|contest|copi|pega|dile|dime|cierr|activ|desactiv|reproduc|pon\\b|haz\\b|crea|descarg|instal)")
        private val WRITE = Regex("^escribe (.+)$")

        /** Null si alguna parte de la tarea no se entiende del todo: entonces decide la IA desde el principio. */
        fun forTask(task: String, fallback: Planner?): LocalPlanner? {
            val clean = LocalCommandParser.clean(task)
            val steps = clean.split(SPLIT).filter { it.isNotBlank() }.flatMap { part ->
                fun original(s: String) = LocalCommandParser.original(task, s)
                SEARCH_IN.find(part)?.takeIf { !MORE_ORDERS.containsMatchIn(part) }?.let { return@flatMap listOf(Step.Open(it.groupValues[2]), Step.Search(original(it.groupValues[1]))) }
                val step = when {
                    Regex("^(?:baja|desplazate(?: hacia)? abajo|desplaza(?: hacia)? abajo)$").matches(part) -> Step.Scroll(true)
                    Regex("^(?:sube|desplazate(?: hacia)? arriba|desplaza(?: hacia)? arriba)$").matches(part) -> Step.Scroll(false)
                    Regex("^(?:vuelve(?: atras)?|regresa|atras)$").matches(part) -> Step.Back
                    Regex("^ve al inicio$").matches(part) -> Step.Home
                    else -> OPEN.find(part)?.let { m -> m.groupValues[1].takeIf { it.split(' ').size <= 3 }?.let { Step.Open(original(it)) } }
                        ?: SEARCH_FOR.find(part)?.let { Step.Search(original(it.groupValues[1])) }
                        ?: PRESS.find(part)?.let { m -> m.groupValues[1].takeIf { it.split(' ').size <= 5 }?.let { Step.Press(original(it)) } }
                        ?: WRITE.find(part)?.let { Step.Write(original(it.groupValues[1])) }
                } ?: return null
                val free = when (step) { is Step.Write -> part; is Step.Search -> part; is Step.Press -> part; else -> "" }
                if (MORE_ORDERS.containsMatchIn(free)) return null
                listOf(step)
            }
            // Una búsqueda sin aplicación delante es una orden local; no hace falta agente.
            return if (steps.isEmpty()) null else LocalPlanner(steps, fallback)
        }

        fun describe(s: Step?): String = when (s) {
            is Step.Open -> "abrir ${s.app}"
            is Step.Search -> "buscar «${s.query}»"
            is Step.Press -> "pulsar «${s.label}»"
            is Step.Write -> "escribir «${s.text}»"
            is Step.Scroll -> if (s.down) "bajar" else "subir"
            Step.Back -> "volver atrás"
            Step.Home -> "ir al inicio"
            null -> "el final"
        }
    }

    val route: List<Step> get() = steps
    val plan: List<String> get() = steps.map { describe(it).replaceFirstChar(Char::uppercase) }
}
