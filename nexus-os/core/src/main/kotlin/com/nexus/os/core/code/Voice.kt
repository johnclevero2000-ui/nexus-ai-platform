package com.nexus.os.core.code

import com.nexus.os.core.util.fold

/** Órdenes habladas o escritas para NEXUS CODE. Reconocerlas no gasta. */
sealed interface CodeOrder {
    data object Open : CodeOrder
    data class OpenProject(val name: String) : CodeOrder
    data class Find(val what: String) : CodeOrder
    data class Task(val mode: CodeMode, val goal: String) : CodeOrder
    data class Create(val kind: ProjectKind, val idea: String) : CodeOrder
    data class Import(val repo: String) : CodeOrder
    data object Changes : CodeOrder
    data object See : CodeOrder
    data object Design : CodeOrder
    data object Simulate : CodeOrder
    data object Tests : CodeOrder
    data object Build : CodeOrder
    data object Status : CodeOrder
    data object FixBuild : CodeOrder
    data object Opportunities : CodeOrder
    data object Undo : CodeOrder
    data class Improve(val goal: String) : CodeOrder
}

object CodeOrders {
    private val START = Regex("^(?:oye |hey )?(?:nexus,? )?(?:por favor,? )?(?:quiero que |puedes |podrias |necesito que )?")
    private val REPO = Regex("(?:https?://)?(?:www\\.)?github\\.com/([\\w.-]+/[\\w.-]+)|\\b([\\w-]+/[\\w.-]+)\\b")

    fun parse(raw: String): CodeOrder? {
        val f = raw.trim().trimEnd('.', '?', '!').trimStart('¿', '¡').fold(); val t = f.replace(START, "").trim(); val code = Regex("\\b(codigo|proyecto|repositorio|repo|archivo|funcion|clase|compilacion|compila\\w*|programa|script|apk|commit|rama|pruebas|bug|modulo|nexus code)\\b").containsMatchIn(t)
        fun all(r: String) = Regex("^$r$").containsMatchIn(t)
        if (all("(?:abre |ve a |ir a )?(?:nexus )?code")) return CodeOrder.Open
        if (all("(?:muestrame|ensename|ver|revisa|que) (?:los |mis )?(?:ultimos )?cambios(?: del (?:codigo|proyecto))?")) return CodeOrder.Changes
        if (all("(?:abre|muestra|muestrame|ensename|ver|quiero ver|dejame ver|visualiza) (?:(?:la |mi )?vista previa|(?:la |mi )?pagina(?: web)?)(?: (?:de mi|del|de este) (?:proyecto|codigo))?") || all("(?:muestrame |ensename |quiero ver |ver )?como (?:quedo|se ve) (?:la |mi )pagina(?: web)?")) return CodeOrder.See
        if (all("(?:disena|edita|personaliza) (?:la |mi )pagina(?: web)?") || all("(?:abre|ve a) (?:el )?(?:diseno|editor visual)(?: de (?:la |mi )pagina(?: web)?)?") || all("cambia (?:los colores|las fotos|los textos) de (?:la |mi )pagina(?: web)?")) return CodeOrder.Design
        if (all("(?:simula|prueba|conversa con|habla con|abre el simulador de) (?:mi |el )?bot")) return CodeOrder.Simulate
        if (all("(?:ejecuta|corre|lanza|pasa) (?:todas )?(?:las )?pruebas(?: del (?:codigo|proyecto))?")) return CodeOrder.Tests
        if (all("(?:genera|crea|compila|hazme|prepara) (?:una |la |mi )?(?:nueva )?apk(?: de prueba)?(?: del proyecto)?") || all("compila(?: (?:el|la|mi) (?:proyecto|codigo|app|aplicacion|programa))?")) return CodeOrder.Build
        if (all("(?:corrige|arregla|soluciona|repara) (?:el |los )?errore?s? de (?:la )?compilacion")) return CodeOrder.FixBuild
        if (all("(?:como va|estado de|en que va) (?:la |mi )?(?:compilacion|tarea de codigo|nexus code)")) return CodeOrder.Status
        if (all("(?:deshaz|revierte|restaura) (?:el |los )?(?:ultimos? )?cambios?(?: del codigo)?")) return CodeOrder.Undo
        if (Regex("^(?:revisa |dime |muestrame )?que (?:oportunidades de mejora|mejoras) (?:encontro|tiene|hay en) (?:mi |el )?radar").containsMatchIn(t)) return CodeOrder.Opportunities
        Regex("^abre (?:mi |el )?(?:proyecto|codigo) (?:de |llamado |del? )?(.{2,60})$").find(t)?.let { return CodeOrder.OpenProject(it.groupValues[1]) }
        Regex("^(?:busca|encuentra|localiza|donde esta) (?:el |la |en que )?(?:archivo|funcion|clase|codigo)(?: (?:donde esta|que tiene|de|donde se|del?|llamad[oa]))? ?(?:el |la )?(.{2,120})$").find(t)?.let { m ->
            // «Busca el archivo contrato» son tus documentos, no un proyecto.
            if (!t.contains(Regex("^\\w+ (?:el |la |en que |esta )*archivo")) || Regex("\\b(error|fallo|proyecto|codigo|clase|funcion|define)\\b").containsMatchIn(t)) return CodeOrder.Find(m.groupValues[1]) }
        if (Regex("^(?:analiza|importa|abre|descarga|explora) (?:mi |el )?(?:repositorio|repo)\\b").containsMatchIn(t)) { REPO.find(raw)?.let { m -> return CodeOrder.Import(m.groupValues[1].ifEmpty { m.groupValues[2] }) }; return if (t.startsWith("analiza")) CodeOrder.Task(CodeMode.REVIEW, "Analiza la arquitectura del proyecto, sus puntos débiles y qué mejorarías primero") else CodeOrder.Open }
        Regex("^(?:crea|crear|haz|hazme|programa|desarrolla|construye) (?:un |una )?(?:nuev[oa] )?(aplicacion web|app web|pagina web|pagina|web|aplicacion|app|tienda(?: web| online| virtual)?(?= |$)|catalogo(?= web| de productos| online)|portafolio(?= web|$)|juego|programa(?= que | para | en | python| de python)|script|api|servidor|bot|herramienta|automatizacion|proyecto)\\b(.*)$").find(t)?.let { m ->
            // «Crea una aplicación de…» es programar; «haz una página de notas» también. «Crea una nota» no llega aquí.
            return CodeOrder.Create(kind(m.groupValues[1], m.groupValues[2]), raw.trim()) }
        Regex("^(?:agregale|agrega|anade|implementa|mejora|corrige|arregla|cambia) .*\\b(?:a |de |en |del )(?:nexus(?: os)?|mi radar|agente visual|tu codigo|tu propi[oa] \\w+)\\b").find(t)?.let { return CodeOrder.Improve(raw.trim()) }
        // «Este repositorio», «estos proyectos» o «me conviene» hablan de lo que se ve en el Radar.
        if (!code || Regex("\\b(?:este|ese|estos|esos) (?:\\w+ )?(?:repositorios?|repos?|proyectos?)\\b|\\bconviene\\b").containsMatchIn(t)) return null
        return when {
            Regex("^(?:explica|explicame|que hace|ensename como funciona)\\b").containsMatchIn(t) -> CodeOrder.Task(CodeMode.LEARN, raw.trim())
            Regex("^(?:corrige|arregla|soluciona|repara|depura)\\b").containsMatchIn(t) -> CodeOrder.Task(CodeMode.DEBUG, raw.trim())
            Regex("^(?:refactoriza|limpia|simplifica|ordena)\\b").containsMatchIn(t) -> CodeOrder.Task(CodeMode.REFACTOR, raw.trim())
            Regex("^(?:revisa|audita|analiza)\\b").containsMatchIn(t) -> CodeOrder.Task(CodeMode.REVIEW, raw.trim())
            Regex("^(?:planifica|planea|haz un plan)\\b").containsMatchIn(t) -> CodeOrder.Task(CodeMode.PLAN, raw.trim())
            Regex("^(?:agrega|agregale|anade|implementa|modifica|cambia|mejora|optimiza)\\b").containsMatchIn(t) -> CodeOrder.Task(CodeMode.AGENT, raw.trim())
            else -> null
        }
    }

    fun kind(noun: String, rest: String): ProjectKind = when {
        "web" in noun && noun.startsWith("a") -> ProjectKind.WEBAPP
        noun.startsWith("tienda") || noun == "catalogo" || (noun.startsWith("pagina") || noun == "web") && Regex("\\b(?:tienda|catalogo|productos?|vender|ventas)\\b").containsMatchIn(rest) -> ProjectKind.CATALOG
        noun == "portafolio" || (noun.startsWith("pagina") || noun == "web") && Regex("\\b(?:portafolio|trabajos|fotografo|disenador)\\b").containsMatchIn(rest) -> ProjectKind.PORTFOLIO
        // Con una descripción propia se parte de la idea, no de una plantilla de negocio.
        noun.startsWith("pagina") || noun == "web" -> if (rest.split(' ').count { it.length > 2 } >= 3) ProjectKind.IDEA else ProjectKind.WEB
        noun == "juego" -> ProjectKind.GAME
        noun == "api" || noun == "servidor" -> ProjectKind.API
        noun == "bot" -> ProjectKind.BOT
        noun == "herramienta" || noun == "automatizacion" -> ProjectKind.AUTOMATION
        noun == "programa" || noun == "script" -> if ("node" in rest || "javascript" in rest) ProjectKind.NODE else ProjectKind.PYTHON
        noun == "aplicacion" || noun == "app" -> if (Regex("\\bweb\\b|navegador").containsMatchIn(rest)) ProjectKind.WEBAPP else ProjectKind.ANDROID
        else -> ProjectKind.CUSTOM
    }
}

/** Perfiles de modelo. El catálogo no dice qué modelos programan bien ni si admiten JSON: solo contexto, precio y visión. El resto es una pista del nombre. */
enum class ModelProfile(val label: String, val detail: String) {
    AUTO("Automático", "Elige según la tarea, la capacidad y el precio"), ECO("Eco", "El más barato que sirva"), CODE("Code", "El más barato cuyo nombre indica programación o familia fuerte en código"),
    REASONING("Reasoning", "Más capaz, para tareas complejas"), REVIEW("Review", "Distinto del que programa, para revisar"), VISION("Vision", "Lee capturas, solo si lo pides")
}

object ModelProfiles {
    private val CODER = Regex("(?i)cod(e|er|ing)|deepseek|qwen|glm|kimi|devstral|codestral|minimax|starcoder")
    private val SMALL = Regex("(?i)(?<![\\d.])([1-9]|1[0-3])b\\b|mini|nano|tiny|lunaris|[-_]rp\\b|roleplay|euryale|cydonia|magnum")

    /** [verified]: modelos que respondieron bien a la prueba de formato en este teléfono; [failed]: los que no. */
    fun pick(models: List<com.nexus.os.core.ai.ModelInfo>, p: ModelProfile, need: Int, verified: Set<String> = emptySet(), failed: Set<String> = emptySet(), other: String? = null): com.nexus.os.core.ai.ModelInfo? {
        val ok = models.filter { it.available && it.priced && !it.alwaysThinks && (it.contextLength ?: 0).let { c -> c == 0 || c >= need } && it.id !in failed }.let { com.nexus.os.core.ai.ModelSelector.decent(it).ifEmpty { it } }
        val price = compareBy<com.nexus.os.core.ai.ModelInfo> { com.nexus.os.core.ai.ModelSelector.blended(it) }.thenBy { it.id }
        val strong = ok.filter { CODER.containsMatchIn(it.id) && !SMALL.containsMatchIn(it.id) && (it.contextLength ?: 0) >= 32_000 }
        return when (p) {
            ModelProfile.ECO -> ok.minWithOrNull(price)
            ModelProfile.VISION -> ok.filter { it.vision }.minWithOrNull(price)
            ModelProfile.AUTO, ModelProfile.CODE -> strong.filter { it.id in verified }.minWithOrNull(price) ?: strong.minWithOrNull(price) ?: ok.minWithOrNull(price)
            // Con puntuaciones, el más barato de los mejores. Sin ellas se toma el precio como pista, con un techo.
            ModelProfile.REASONING -> com.nexus.os.core.ai.ModelSelector.strong(strong) ?: strong.filter { com.nexus.os.core.ai.ModelSelector.blended(it) <= 1.0 }.maxWithOrNull(price) ?: strong.minWithOrNull(price) ?: ok.minWithOrNull(price)
            ModelProfile.REVIEW -> strong.filter { it.id != other }.minWithOrNull(price) ?: ok.filter { it.id != other }.minWithOrNull(price) ?: ok.minWithOrNull(price)
        }
    }
    fun hint(id: String) = if (CODER.containsMatchIn(id) && !SMALL.containsMatchIn(id)) "por su nombre, apto para programar" else "sin indicios de que programe bien"
}
