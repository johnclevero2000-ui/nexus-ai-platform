package com.nexus.os.core.radar

import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.util.fold

/** Lo que se le puede pedir al radar hablando o escribiendo. Lista cerrada, con parámetros ya validados. */
sealed interface RadarCommand {
    data class Search(val words: List<String>, val days: Int?, val android: Boolean, val note: String = "") : RadarCommand
    data class Watch(val name: String, val words: List<String>, val android: Boolean, val apk: Boolean = false) : RadarCommand
    /** [ref] nulo = el proyecto que se está viendo. */
    data class FollowProject(val ref: String?) : RadarCommand
    data class FollowUser(val login: String) : RadarCommand
    data class Improvements(val topic: String) : RadarCommand
    data class Analyze(val ref: String?) : RadarCommand
    data class Compare(val refs: List<String>, val count: Int) : RadarCommand
    data class ClaudeBrief(val ref: String?) : RadarCommand
    data object WhileAway : RadarCommand
    /** «Los mejores proyectos de hoy». */
    data class Best(val kind: TopKind) : RadarCommand
    /** Modelos de Hugging Face. [fit]: solo los que podrían funcionar en este teléfono. */
    data class NewModels(val fit: Boolean, val words: List<String>, val online: Boolean) : RadarCommand
    /** APK encontradas hace poco. */
    data object NewApks : RadarCommand
    data object Summary : RadarCommand
    data object Status : RadarCommand
    data object SyncNow : RadarCommand
    data object Open : RadarCommand
}

object RadarCommands {
    private val THING = "proyectos?|repositorios?|repos?|aplicaci(?:on|ones) (?:para )?android|apps? (?:para )?android|aplicaciones|modelos?(?: de (?:ia|lenguaje))?|herramientas?|alternativas?|teclados?|agentes?|bibliotecas?|librerias?|apks?|lanzadores?|launchers?|navegadores? (?:con|de|para)"
    private val SEARCH = Regex("^(?:busca|buscar|buscame|encuentra|encuentrame|muestrame|muestra|ensename|dime|hay|que) (?:unas? |unos |algun\\w* |los |las |mas |nuev[oa]s |buen[oa]s )*($THING)\\b(.*)$")
    private val ELSEWHERE = Regex(" en (?:youtube|whatsapp|facebook|instagram|tiktok|play store|internet|google|la web|la red|mis archivos|ajustes|chrome)\\b")
    private val WATCH = Regex("^(?:avisa|avisame|notificame|alertame)(?:me)? (?:cuando|si) (?:aparezcan?|salgan?|haya|publiquen|se publiquen?|encuentres|lancen) (?:un[oa]?s? |algun\\w* |el |la )?(?:nuev[oa]s? )?(.+)$")
    private val BEST = Regex("(?:los |las |lo )?mejor(?:es)? (?:proyectos?|aplicaciones|apps|modelos?|herramientas?|repositorios?|para mi|de hoy|de la semana)|\\btop (?:10|diez)\\b")
    private val MODELS = Regex("^(?:busca|buscar|buscame|encuentra|muestra|muestrame|investiga|dime|que|hay)\\b.{0,20}\\bmodelos?\\b.{0,60}(?:hugging ?face|funcion\\w+ en|para (?:mi )?(?:celular|telefono|samsung|android)|nuevos|publicad)|\\bnuevos modelos\\b")
    private val HERE = Regex("\\b(?:este|esta|ese|esa) (?:proyecto|repositorio|repo|aplicacion|app|caracteristica|herramienta|funcion)\\b")
    private val NEW_VERSION = Regex("^(?:apk|version|actualizacion|publicacion|release)\\b")
    private val AWAY = Regex("(?:mientras|cuando) (?:estaba |yo )?(?:dorm|durm|no estaba|estuve)|\\banoche\\b|esta noche pasada|desde la ultima vez")
    private val IMPROVE = Regex("mejor(?:ar|en|as) (?:tu |tus |a |para )?(?:nexus(?: os)?)?\\s*(.*)$")
    private val ANALYZE = Regex("^(?:analiza|analizame|revisa|estudia) (?:el |la )?(?:(?:este|ese) (?:proyecto|repositorio|repo)|proyecto|repositorio|repo|https?://github|[\\w-]+/[\\w.-]+)")
    private val LINK = Regex("https?://(?:www\\.)?github\\.com/[\\w-]+/[\\w.-]+|(?<![\\w/:.])[\\w-]+/[\\w.-]+(?![\\w/])", RegexOption.IGNORE_CASE)

    /** Vocabulario para buscar en inglés, que es como se describen casi todos los proyectos. */
    private val WORDS = listOf(
        "inteligencia artificial" to "ai", "ia" to "ai", "teclados?" to "keyboard", "navegador(?:es)?" to "browser", "lanzador(?:es)?" to "launcher", "asistentes?" to "assistant", "agentes?" to "agent", "autonomos?" to "autonomous", "voz" to "voice", "memoria" to "memory",
        "automatizacion(?:es)?|automatizar" to "automation", "modelos? de lenguaje" to "llm", "modelos? (?:de ia|locales?|pequenos?)" to "local llm", "juegos?|videojuegos?" to "game", "notas" to "notes", "reconocimiento de voz" to "speech recognition", "traductor(?:es)?" to "translator",
        "camara" to "camera", "musica" to "music", "imagen(?:es)?" to "image", "video" to "video", "calendario" to "calendar", "contrasenas?" to "password manager", "archivos" to "file manager", "productividad" to "productivity", "terminal" to "terminal", "base de datos" to "database", "lector(?:es)?" to "reader",
        "sin conexion|offline" to "offline", "tokens?" to "token", "locales?" to "local", "gratuit[oa]s?|gratis|libres?|codigo abierto" to "open source", "privacidad" to "privacy", "chat" to "chat", "programacion|programar" to "coding", "animacion(?:es)?" to "animation",
    )
    private val STOP = setOf("de", "del", "la", "el", "los", "las", "un", "una", "que", "con", "para", "por", "en", "y", "o", "a", "se", "su", "sus", "mi", "mis", "me", "hoy", "ayer", "publicados", "publicadas", "publicado", "publicada", "recientes", "reciente", "nuevos", "nuevas", "nuevo", "nueva",
        "funcionen", "funcionan", "funcione", "funciona", "permitan", "permiten", "permita", "puedan", "pueda", "sirvan", "sirva", "celulares", "celular", "telefono", "telefonos", "movil", "moviles", "ram", "gb", "root", "sin", "esta", "este", "semana", "mes", "interesantes", "interesante", "aparecieron", "hay", "sean", "sea",
        "gastar", "menos", "ahorrar", "mejores", "mejor", "aplicacion", "aplicaciones", "app", "apps", "proyecto", "proyectos", "herramientas", "herramienta", "usar", "tengan", "tenga", "algo", "relacionados", "relacionadas", "sobre", "como", "similar", "similares", "ultimos", "ultimas", "dias", "github", "alternativa", "alternativas", "modelo", "modelos", "encuentra", "encuentrame", "busca", "buscar", "buscame", "muestra", "muestrame", "investiga", "dime", "nexus", "mi", "son", "face", "hugging", "hayan", "han", "salido")

    fun words(folded: String): List<String> {
        var rest = " $folded "
        val out = mutableListOf<String>()
        for ((es, en) in WORDS.sortedByDescending { it.first.length }) Regex("(?<![a-z0-9])(?:$es)(?![a-z0-9])").let { r -> if (r.containsMatchIn(rest)) { out += en; rest = r.replace(rest, " ") } }
        out += Regex("[a-z0-9][a-z0-9.+#-]*").findAll(rest).map { it.value.trim('.', '-') }.filter { it.length > 1 && it !in STOP && it.toIntOrNull() == null }
        return out.distinct().take(5)
    }

    fun parse(input: String): RadarCommand? {
        val s = LocalCommandParser.clean(input)
        val refs = LINK.findAll(input).mapNotNull { Canonical.github(it.value) }.distinct().toList()
        when {
            Regex("^(?:abre|muestra|muestrame|ve a|entra (?:en|a)) (?:el )?(?:nexus )?radar$").matches(s) || s == "radar" -> return RadarCommand.Open
            Regex("^(?:estado|como (?:esta|va)) (?:del |el )?radar$").matches(s) -> return RadarCommand.Status
            Regex("^(?:actualiza|sincroniza|busca (?:ahora )?(?:en|con)|lanza|activa) (?:el )?radar$").matches(s) -> return RadarCommand.SyncNow
            Regex("^(?:dame |hazme |quiero )?(?:un |el )?resumen (?:del|de) (?:el )?radar$").matches(s) -> return RadarCommand.Summary
        }
        if (WATCH.find(s)?.groupValues?.get(1)?.let { Regex("^(?:apks?|aplicacion(?:es)?(?: android)?)$").matches(it) } == true && refs.isEmpty()) return RadarCommand.Watch("APK nuevas para Android", listOf("android app", "android client", "apk", "jetpack compose"), true, apk = true)
        BEST.find(s)?.let { m -> return RadarCommand.Best(when { "modelo" in s -> TopKind.LOCAL; "root" in s -> TopKind.NO_ROOT; "nexus" in s -> TopKind.NEXUS; "android" in s || "celular" in s -> TopKind.ANDROID; Regex("\\bia\\b|inteligencia").containsMatchIn(s) -> TopKind.AI; "gratis" in s || "gratuit" in s -> TopKind.FREE; "semana" in s -> TopKind.WEEK; "24 horas" in s -> TopKind.H24; else -> TopKind.DAY }) }
        if (Regex("(?:muestra|muestrame|que|hay|ensename|dime|busca)(?: las| hay)?(?: nuevas)? apks?(?: nuevas| recientes)?(?: de hoy)?").matches(s)) return RadarCommand.NewApks
        if (MODELS.containsMatchIn(s) && !ELSEWHERE.containsMatchIn(s.replace("hugging face", ""))) return RadarCommand.NewModels(Regex("celular|telefono|samsung|movil|android|\\d+ ?gb|local").containsMatchIn(s), words(s.replace(Regex("hugging ?face|investiga\\w*|modelos?|publicad[oa]s"), " ")).filter { it !in setOf("ai", "android", "local llm", "llm", "local") && it.length > 2 }, "hugging" in s || "investiga" in s)
        if (Regex("herramientas?|proyectos?|ideas").containsMatchIn(s) && Regex("mejorar (?:tu (?:propio )?(?:funcionamiento|codigo)|te\\b)|mejorarte").containsMatchIn(s)) return RadarCommand.Improvements("")
        if (Regex("\\b(?:instruccion|prompt|texto) para claude\\b").containsMatchIn(s)) return RadarCommand.ClaudeBrief(refs.firstOrNull())
        if (AWAY.containsMatchIn(s) && Regex("proyectos?|novedades|repositorios?|radar|aparec").containsMatchIn(s)) return RadarCommand.WhileAway
        if (Regex("^(?:genera|crea|haz|prepara)(?:me)? (?:una |un )?(?:instruccion|prompt)(?: para claude(?: code)?)?$").matches(s)) return RadarCommand.ClaudeBrief(null)
        if (s.startsWith("compara") && (refs.size > 1 || Regex("proyectos?|repositorios?").containsMatchIn(s))) return RadarCommand.Compare(refs, Regex("\\b(\\d)\\b").find(s)?.value?.toInt() ?: if ("dos" in s.split(' ')) 2 else if ("cuatro" in s) 4 else 3)
        if (ANALYZE.containsMatchIn(s) || s.startsWith("analiza") && refs.isNotEmpty()) return RadarCommand.Analyze(refs.firstOrNull())
        Regex("^(?:sigue|seguir|empieza a seguir) (?:a |al (?:desarrollador|usuario) |el (?:proyecto|repositorio) )?(.+?)(?: en (?:github|el radar))?$").find(s)?.let { m ->
            if (refs.isNotEmpty()) return RadarCommand.FollowProject(refs[0])
            if (HERE.containsMatchIn(s)) return RadarCommand.FollowProject(null)
            if (s.contains("github") || s.contains("desarrollador") || s.contains("radar") || input.contains("@")) Canonical.githubUser(LocalCommandParser.original(input, m.groupValues[1]))?.let { return RadarCommand.FollowUser(it) }
        }
        WATCH.find(s)?.let { m ->
            val what = m.groupValues[1]
            if (NEW_VERSION.containsMatchIn(what) && (HERE.containsMatchIn(what) || refs.isNotEmpty())) return RadarCommand.FollowProject(refs.firstOrNull())
            val w = words(what)
            if (w.isEmpty()) return null
            val phrase = if ("ai" in w && w.size > 1) (listOf("ai") + (w - "ai")).joinToString(" ") else w.joinToString(" ")
            return RadarCommand.Watch(what.replaceFirstChar(Char::uppercase).replace(Regex("\\bia\\b"), "IA").replace(Regex("\\bapk\\b"), "APK").take(40), listOf(phrase), Regex("android|celular|telefono|apk|teclado|aplicacion|app").containsMatchIn(what))
        }
        if (Regex("proyectos?|herramientas?|repositorios?|ideas").containsMatchIn(s)) IMPROVE.find(s)?.takeIf { Regex("mejorar (?:tu|tus|a nexus|nexus)|mejoras para (?:ti|nexus)").containsMatchIn(s) }?.let { return RadarCommand.Improvements(words(it.groupValues[1]).joinToString(" ")) }
        if (ELSEWHERE.containsMatchIn(s)) return null
        SEARCH.find(s)?.let { m ->
            if (s.startsWith("que ") && !Regex("proyectos?|repositorios?").containsMatchIn(m.groupValues[1])) return null
            val all = m.groupValues[1] + m.groupValues[2]
            val days = when { Regex("\\bhoy\\b").containsMatchIn(s) -> 1; "ayer" in s -> 2; "esta semana" in s || "recient" in s || Regex("nuev[oa]s").containsMatchIn(s) -> 7; "este mes" in s -> 30; else -> null }
            val android = Regex("android|celular|telefono|movil|apk|root").containsMatchIn(s)
            var w = words(all)
            val note = when { HERE.containsMatchIn(s) && s.contains("alternativa") -> "alternativa"; Regex("\\d+ ?gb").containsMatchIn(s) -> "ram"; "sin root" in s -> "root"; else -> "" }
            if (note == "ram" && w.none { it == "local llm" || it == "gguf" }) w = (listOf("local llm") + w - "ai").distinct()
            if (android && "android" !in w) w = w + "android"
            if (note == "root") w = (w + "no root").distinct()
            if ("token" in w && ("gastar" in s || "ahorr" in s)) w = listOf("token optimization") + (w - "token" - "ai")
            if (w.isEmpty() && note != "alternativa") return null
            // «busca aplicaciones de cocina» también es una búsqueda normal: hace falta algo técnico o decir proyectos.
            val technical = Regex("proyecto|repositorio|repo|modelo|agente|biblioteca|libreria|apk|android").containsMatchIn(m.groupValues[1]) || android || "ai" in w || "open source" in w || "token optimization" in w || note.isNotEmpty() || days != null
            return if (technical) RadarCommand.Search(w, days, android, note) else null
        }
        return null
    }
}
