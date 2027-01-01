package com.nexus.os.core.code

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

enum class ToolKind(val label: String, val detail: String) {
    READ("Leer", "Ver archivos y buscar dentro del proyecto"), WRITE("Escribir", "Crear, cambiar, renombrar o borrar archivos del proyecto"),
    RUN("Ejecutar", "Órdenes en Termux y compilaciones en GitHub"), PUBLISH("Publicar", "Ramas, commits y pull requests en GitHub")
}
enum class ArgKind { TEXT, PATH, NUMBER, EDITS }
class Arg(val name: String, val kind: ArgKind, val required: Boolean = true, val max: Int = 400)

/** Todo lo que el agente puede pedir. Lo que no está aquí no existe para él. */
enum class Tool(val kind: ToolKind, val about: String, vararg val args: Arg) {
    list_files(ToolKind.READ, "archivos de una carpeta", Arg("path", ArgKind.PATH, false)),
    read_file(ToolKind.READ, "archivo entero", Arg("path", ArgKind.PATH)),
    read_file_range(ToolKind.READ, "líneas de un archivo", Arg("path", ArgKind.PATH), Arg("from", ArgKind.NUMBER), Arg("to", ArgKind.NUMBER)),
    search_files(ToolKind.READ, "archivos por nombre", Arg("name", ArgKind.TEXT)),
    search_text(ToolKind.READ, "texto literal en el proyecto", Arg("text", ArgKind.TEXT), Arg("path", ArgKind.PATH, false)),
    find_symbol(ToolKind.READ, "dónde se define", Arg("name", ArgKind.TEXT)),
    find_references(ToolKind.READ, "dónde se usa", Arg("name", ArgKind.TEXT)),
    inspect_project(ToolKind.READ, "mapa del proyecto"),
    get_dependencies(ToolKind.READ, "dependencias declaradas"),
    get_diff(ToolKind.READ, "cambios hechos desde el inicio o la última sincronización"),
    validate_syntax(ToolKind.READ, "comprobación local de sintaxis", Arg("path", ArgKind.PATH)),
    git_status(ToolKind.READ, "rama y archivos cambiados"),
    git_log(ToolKind.READ, "últimos commits"),
    get_workflow_status(ToolKind.READ, "últimas compilaciones en GitHub"),
    read_build_logs(ToolKind.READ, "errores de la última compilación o prueba"),
    fetch_documentation(ToolKind.READ, "busca documentación técnica en internet", Arg("query", ArgKind.TEXT)),
    propose_patch(ToolKind.WRITE, "cambia trozos: edits=[{\"find\":\"texto exacto y único\",\"replace\":\"texto nuevo\"}]", Arg("path", ArgKind.PATH), Arg("edits", ArgKind.EDITS)),
    create_file(ToolKind.WRITE, "archivo nuevo", Arg("path", ArgKind.PATH), Arg("content", ArgKind.TEXT, max = 200_000)),
    create_directory(ToolKind.WRITE, "carpeta nueva", Arg("path", ArgKind.PATH)),
    rename_file(ToolKind.WRITE, "mueve o renombra", Arg("path", ArgKind.PATH), Arg("to", ArgKind.PATH)),
    delete_file(ToolKind.WRITE, "borra un archivo", Arg("path", ArgKind.PATH)),
    run_command(ToolKind.RUN, "una orden en Termux, sin tuberías ni ;", Arg("command", ArgKind.TEXT, max = 500)),
    run_tests(ToolKind.RUN, "pruebas del proyecto"),
    run_build(ToolKind.RUN, "compila en GitHub Actions"),
    create_branch(ToolKind.PUBLISH, "rama nueva", Arg("name", ArgKind.TEXT)),
    create_commit(ToolKind.PUBLISH, "publica los cambios en la rama de trabajo", Arg("message", ArgKind.TEXT, max = 1_000)),
    create_pull_request(ToolKind.PUBLISH, "pull request", Arg("title", ArgKind.TEXT), Arg("body", ArgKind.TEXT, false, 4_000));

    val usage get() = "$name(${args.joinToString(", ") { it.name + if (it.required) "" else "?" }}): $about"
}

/** Una petición ya comprobada: la herramienta existe y sus datos tienen el tipo y el tamaño correctos. */
data class Call(val tool: Tool, val text: Map<String, String> = emptyMap(), val number: Map<String, Int> = emptyMap(), val edits: List<Edit> = emptyList()) {
    val path get() = text["path"].orEmpty()
    val summary: String get() = tool.name + when (tool) { Tool.propose_patch -> " $path (${edits.size} ${if (edits.size == 1) "cambio" else "cambios"})"; Tool.create_file -> " $path (${text["content"].orEmpty().count { it == '\n' } + 1} líneas)"; Tool.read_file_range -> " $path ${number["from"]}-${number["to"]}"
        else -> text.values.joinToString("") { " ${it.take(120)}" } }
}

class Turn(val note: String, val plan: List<String>, val calls: List<Call>, /** Peticiones que no se entendieron, con el motivo. */ val bad: List<String>, val done: Boolean, val summary: String, val pending: List<String>)

/** La respuesta del modelo es solo un texto: aquí se convierte en peticiones o se rechaza. Nada de lo que diga se ejecuta sin pasar por [ToolPolicy]. */
object Protocol {
    const val MAX_CALLS = 8
    private val json = Json { isLenient = true }

    fun parse(answer: String): Turn {
        val o = objectIn(answer) ?: fail("La respuesta no es un objeto JSON válido")
        fun list(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.take(300) }.filter { it.isNotEmpty() }
        fun str(k: String, x: JsonObject = o) = (x[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        // Una acción suelta, sin la lista que la envuelve, se entiende igual.
        val actions = (o["actions"] ?: o["acciones"] ?: o["tool_calls"] ?: o["action"] ?: o.takeIf { "tool" in it })?.let { it as? JsonArray ?: if (it is JsonObject) JsonArray(listOf(it)) else null }.orEmpty()
        val calls = ArrayList<Call>(); val bad = ArrayList<String>()
        actions.take(MAX_CALLS).forEachIndexed { i, a -> try { calls += call(a as? JsonObject ?: fail("no es un objeto")) } catch (e: CodeException) { bad += "Acción ${i + 1}: ${e.message}" } }
        if (actions.size > MAX_CALLS) bad += "Solo se admiten $MAX_CALLS acciones por respuesta; se ignoraron ${actions.size - MAX_CALLS}"
        val end = o["done"]; val done = end is JsonObject || (end as? JsonPrimitive)?.contentOrNull == "true"
        val pending = ((end as? JsonObject)?.get("pending") as? JsonArray ?: o["pending"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.take(300) }
        return Turn(str("note").take(600), list("plan").take(12), calls, bad, done, ((end as? JsonObject)?.let { str("summary", it) } ?: str("summary")).take(1_500), pending)
    }

    /** Otros nombres que usan los modelos para lo mismo. Solo cambian cómo se lee la petición: lo que pide se revisa igual en [ToolPolicy]. */
    private val ALIAS = mapOf("path" to listOf("file", "filename", "file_path", "filepath", "filePath", "archivo", "ruta"), "content" to listOf("contents", "code", "contenido", "text"), "edits" to listOf("changes", "patches", "edit"),
        "from" to listOf("start", "start_line"), "to" to listOf("end", "end_line", "new_path"), "name" to listOf("query", "pattern"), "text" to listOf("query", "pattern"), "query" to listOf("q", "text"), "command" to listOf("cmd"))
    private val FIND = listOf("find", "search", "old", "old_text", "old_string", "original"); private val REPLACE = listOf("replace", "new", "new_text", "new_string", "replacement")
    /** Explicaciones que el modelo añade a una acción. No cambian lo que hace. */
    private val CHAT = setOf("note", "reason", "description", "explanation", "why", "comment", "thought", "id", "type", "motivo", "nota", "descripcion")

    /** La misma acción escrita como la esperamos: {"tool":"…","path":"…"}. */
    private fun flat(o: JsonObject): JsonObject {
        val f = o["function"] as? JsonObject; val b = f ?: o
        if ("tool" !in b) b.entries.singleOrNull { (k, v) -> v is JsonObject && Tool.entries.any { it.name == k } }?.let { (k, v) -> return JsonObject(v as JsonObject + ("tool" to JsonPrimitive(k))) }
        val id = b["tool"] ?: b["action"] ?: b["name"] ?: return b
        val key = listOf("args", "arguments", "parameters", "params", "input").firstOrNull { it in b }
        val inner = key?.let { k -> b[k] as? JsonObject ?: (b[k] as? JsonPrimitive)?.contentOrNull?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() } }
        return JsonObject((if (inner != null) inner + b.filterKeys { it in CHAT } else if ("tool" in b) b else b - (if ("action" in b) "action" else "name")) + ("tool" to id))
    }

    private fun call(raw: JsonObject): Call {
        var o = flat(raw)
        val id = (o["tool"] as? JsonPrimitive)?.contentOrNull ?: fail("falta «tool»")
        val t = Tool.entries.firstOrNull { it.name == id } ?: fail("la herramienta «${id.take(40)}» no existe")
        val known = t.args.map { it.name }.toSet()
        for (a in t.args) if (a.name !in o) ALIAS[a.name]?.firstOrNull { it in o && it !in known }?.let { k -> o = JsonObject(o - k + (a.name to o.getValue(k))) }
        // Un solo cambio, sin la lista.
        if (t == Tool.propose_patch && "edits" !in o) { val a = FIND.firstOrNull { it in o }; val b = REPLACE.firstOrNull { it in o }; if (a != null && b != null) o = JsonObject(o - a - b + ("edits" to JsonArray(listOf(JsonObject(mapOf("find" to o.getValue(a), "replace" to o.getValue(b))))))) }
        // Al leer, un dato de más da igual. Al cambiar o ejecutar podría querer decir algo que no se va a hacer: se rechaza y se explica.
        val extra = o.keys - "tool" - known - CHAT; if (extra.isNotEmpty() && t.kind != ToolKind.READ) fail("«$id» no admite ${extra.joinToString { "«${it.take(30)}»" }}. Se escribe así: ${t.usage}")
        val text = LinkedHashMap<String, String>(); val number = LinkedHashMap<String, Int>(); var edits = emptyList<Edit>()
        for (a in t.args) {
            val v = o[a.name]; if (v == null || v is JsonPrimitive && v.contentOrNull == null) { if (a.required) fail("a «$id» le falta «${a.name}». Se escribe así: ${t.usage}"); continue }
            when (a.kind) {
                ArgKind.NUMBER -> number[a.name] = (v as? JsonPrimitive)?.intOrNull ?: (v as? JsonPrimitive)?.longOrNull?.toInt() ?: fail("«${a.name}» debe ser un número")
                ArgKind.EDITS -> edits = (v as? JsonArray ?: (v as? JsonObject)?.let { JsonArray(listOf(it)) } ?: fail("«edits» debe ser una lista")).map { e -> val x = e as? JsonObject ?: fail("cada cambio lleva «find» y «replace»"); Edit(prim(x, FIND), prim(x, REPLACE)) }.also { if (it.isEmpty() || it.size > 40) fail("«edits» lleva entre 1 y 40 cambios") }
                else -> { val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("«${a.name}» debe ser un texto"); if (s.length > a.max) fail("«${a.name}» es demasiado largo"); if (a.required && s.isBlank() && a.name != "content") fail("«${a.name}» está vacío")
                    if (s.isNotBlank() || a.name == "content") text[a.name] = if (a.kind == ArgKind.PATH) (if (s.trim() in setOf(".", "/", "./")) if (a.required) fail("falta la ruta") else continue else Paths.clean(s)) else s }
            }
        }
        return Call(t, text, number, edits)
    }
    private fun prim(o: JsonObject, names: List<String>) = (names.firstOrNull { it in o }?.let { o[it] } as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("cada cambio lleva «find» y «replace» como texto")

    private val TOP = setOf("actions", "acciones", "tool_calls", "action", "done", "plan", "note", "summary", "pending")

    /**
     * El primer objeto completo que tenga la forma acordada: algunos modelos lo rodean de explicaciones, de ```json o de código con llaves. Un trozo de dentro
     * de una respuesta cortada no vale: haría solo una parte de lo pedido.
     */
    fun objectIn(s: String): JsonObject? {
        /** Hubo antes un objeto sin cerrar: lo que siga puede ser su interior. */
        var from = s.indexOf('{'); var before = false
        while (from >= 0) {
            var depth = 0; var quoted = false; var i = from
            while (i < s.length) { val c = s[i]; if (quoted) { if (c == '\\') i++ else if (c == '"') quoted = false } else when (c) { '"' -> quoted = true; '{' -> depth++; '}' -> if (--depth == 0) break }; i++ }
            if (i < s.length) runCatching { json.parseToJsonElement(controls(s.substring(from, i + 1))) as? JsonObject }.getOrNull()?.let { o -> if (o.keys.any { it in TOP } || o.keys.any { it == "tool" || it == "function" } && !before) return o }
            if (i >= s.length) before = true
            from = s.indexOf('{', from + 1)
        }
        return null
    }
    /** El primer objeto completo, sea cual sea su forma. */
    internal fun loose(s: String): JsonObject? { var from = s.indexOf('{'); while (from >= 0) { var depth = 0; var quoted = false; var i = from
            while (i < s.length) { val c = s[i]; if (quoted) { if (c == '\\') i++ else if (c == '"') quoted = false } else when (c) { '"' -> quoted = true; '{' -> depth++; '}' -> if (--depth == 0) break }; i++ }
            if (i < s.length) runCatching { json.parseToJsonElement(controls(s.substring(from, i + 1))) as? JsonObject }.getOrNull()?.let { return it }; from = s.indexOf('{', from + 1) }; return null }
    /** Un salto de línea real dentro de una cadena no es JSON válido, pero se entiende sin ambigüedad. */
    private fun controls(s: String): String { val b = StringBuilder(s.length); var q = false; var i = 0; while (i < s.length) { val c = s[i]; if (q && c == '\\' && i + 1 < s.length) { b.append(c).append(s[++i]) } else { if (c == '"') q = !q; if (q && c == '\n') b.append("\\n") else if (q && c == '\t') b.append("\\t") else if (q && c == '\r') Unit else b.append(c) }; i++ }; return b.toString() }
}

enum class CodeMode(val label: String, val detail: String, val kinds: Set<ToolKind>, internal val rules: String) {
    CHAT("Chat", "Responde sin tocar archivos", emptySet(), "Responde la pregunta en «summary» y termina. No propongas acciones."),
    PLAN("Plan", "Analiza y propone un plan, sin cambiar nada", setOf(ToolKind.READ), "Entrega en «plan» los pasos concretos, con los archivos que tocarías y cómo se comprobaría. No modifiques nada."),
    EDIT("Edit", "Cambia solo los archivos que elijas", setOf(ToolKind.READ, ToolKind.WRITE), "Solo puedes modificar los archivos elegidos por el usuario."),
    AGENT("Agent", "Resuelve la tarea completa en varios pasos", ToolKind.entries.toSet(), "Resuelve la tarea completa. Añade o ajusta pruebas si el proyecto las tiene."),
    DEBUG("Debug", "Interpreta un error y lo corrige", ToolKind.entries.toSet(), "Encuentra la causa del error antes de cambiar nada. Haz el cambio más pequeño que la corrija."),
    REVIEW("Review", "Revisa calidad, rendimiento y seguridad", setOf(ToolKind.READ), "Señala problemas reales con archivo y línea, de más a menos grave. No modifiques nada. Si algo no lo has comprobado, dilo."),
    BUILD("Build", "Compila y explica el resultado", setOf(ToolKind.READ, ToolKind.RUN), "Compila o prueba el proyecto y explica el resultado con la evidencia que recibas."),
    LEARN("Learn", "Explica el código en español sencillo", setOf(ToolKind.READ), "Explica en español sencillo, para alguien que está aprendiendo. No modifiques nada."),
    REFACTOR("Refactor", "Mejora el código sin cambiar lo que hace", ToolKind.entries.toSet() - ToolKind.PUBLISH, "Mejora el código sin cambiar su comportamiento ni sus nombres públicos. Compruébalo con pruebas si existen."),
    RESEARCH("Research", "Consulta documentación y responde", setOf(ToolKind.READ), "Usa fetch_documentation, prefiere fuentes oficiales y cita las direcciones que hayas leído. No inventes enlaces.");
    val changes get() = ToolKind.WRITE in kinds
}

enum class Permission(val label: String) { ASK("Preguntar"), AUTO("Permitir"), NEVER("Nunca") }

sealed interface Verdict { data object Allow : Verdict; data class Ask(val reason: String) : Verdict; data class Deny(val reason: String) : Verdict }

/**
 * Lo que de verdad manda. Las reglas viven en el código de la aplicación: ni la respuesta de un modelo ni un archivo del proyecto pueden cambiarlas.
 * [tainted]: el contexto traía texto ajeno que intentaba dar órdenes; desde entonces todo se pregunta.
 */
class ToolPolicy(private val mode: CodeMode, private val permissions: Map<ToolKind, Permission>, private val selected: Set<String> = emptySet(), private val external: Boolean = false, private val self: Boolean = false, /** Archivos o carpetas que protegiste de la IA. */ private val locked: Set<String> = emptySet()) {
    fun decide(c: Call, tainted: Boolean): Verdict {
        val kind = c.tool.kind
        if (kind !in mode.kinds) return Verdict.Deny("el modo ${mode.label} no permite ${kind.label.lowercase()}")
        val paths = listOfNotNull(c.text["path"], c.text["to"])
        paths.firstOrNull(Exclusions::secret)?.let { return Verdict.Deny("«$it» guarda claves o credenciales: el agente no lo lee ni lo cambia") }
        if (kind == ToolKind.READ) return if (permissions[kind] == Permission.NEVER) Verdict.Deny("no autorizaste leer") else Verdict.Allow
        if (permissions[kind] == Permission.NEVER) return Verdict.Deny("en este proyecto no autorizaste ${kind.label.lowercase()}")
        if (kind == ToolKind.WRITE && paths.any { it.equals(Permits.FILE, true) }) return Verdict.Deny("los permisos de internet y las claves los da la persona, en Construir → Permisos")
        if (kind == ToolKind.WRITE) paths.firstOrNull { p -> locked(p, locked) }?.let { return Verdict.Deny("protegiste «$it» de los cambios de la IA") }
        if (mode == CodeMode.EDIT && paths.any { it !in selected }) return Verdict.Deny("en el modo Edit solo se tocan los archivos elegidos (${selected.joinToString().ifEmpty { "ninguno" }})")
        if (tainted) return Verdict.Ask("el proyecto trae texto que intenta dar órdenes a la IA")
        if (kind == ToolKind.PUBLISH) return Verdict.Ask("se publica en GitHub")
        if (kind == ToolKind.RUN) return if (external) Verdict.Ask("el proyecto es de otra persona") else if (c.tool == Tool.run_build) Verdict.Ask("usa GitHub Actions") else if (permissions[kind] == Permission.AUTO && (CodeCommands.review(c.text["command"].orEmpty()) as? com.nexus.os.core.terminal.Review.Accepted)?.risk == com.nexus.os.core.terminal.Risk.LOW) Verdict.Allow else Verdict.Ask("se ejecuta en tu teléfono")
        sensitive(paths, self)?.let { return Verdict.Ask(it) }
        if (c.tool == Tool.delete_file) return Verdict.Ask("borra un archivo")
        return if (permissions[kind] == Permission.AUTO) Verdict.Allow else Verdict.Ask("cambia archivos")
    }

    companion object {
        fun locked(path: String, all: Set<String>) = all.any { path == it || path.startsWith("$it/") || it.startsWith("$path/") }
        val DEFAULT = mapOf(ToolKind.READ to Permission.AUTO, ToolKind.WRITE to Permission.ASK, ToolKind.RUN to Permission.ASK, ToolKind.PUBLISH to Permission.ASK)

        /** Archivos cuyo cambio merece mirarse aunque autorizaras escribir. */
        fun sensitive(paths: List<String>, self: Boolean = false): String? {
            for (p in paths) {
                val l = p.lowercase(); val n = Paths.name(l)
                if (l.startsWith(".github/") || n == ".gitlab-ci.yml" || n == "jenkinsfile") return "«$p» decide qué se ejecuta en GitHub"
                if (n in setOf("androidmanifest.xml", "proguard-rules.pro", "network_security_config.xml")) return "«$p» cambia permisos o protecciones de la aplicación"
                if (n in setOf("package.json", "build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle", "libs.versions.toml", "requirements.txt", "pyproject.toml", "pubspec.yaml", "cargo.toml", "go.mod", "makefile", "dockerfile", "gradle-wrapper.properties")) return "«$p» añade dependencias u órdenes de compilación"
                if (self && (l.contains("/safety/") || l.contains("/terminal/") || l.contains("secretstore") || l.contains("/code/tools.kt") || l.contains("/code/commands.kt") || l.contains("/code/publishing.kt") || l.contains("/scripts/") || l.contains("actionpolicy"))) return "«$p» es parte de la seguridad de NEXUS"
            }
            return null
        }
    }
}

/** Órdenes de desarrollo: las de siempre más los compiladores. Nunca pasan por un intérprete. */
object CodeCommands {
    private val VERSION = setOf("--version", "-version", "-v", "-V", "version")
    fun review(line: String): com.nexus.os.core.terminal.Review {
        val base = com.nexus.os.core.terminal.CommandReviewer.review(line)
        if (base is com.nexus.os.core.terminal.Review.Accepted) return base
        val argv = com.nexus.os.core.terminal.CommandReviewer.split(line.trim()) ?: return base
        val p = argv.firstOrNull() ?: return base; val a = argv.drop(1)
        if (a.any { it.startsWith("/") && !it.startsWith(com.nexus.os.core.terminal.CommandReviewer.HOME) || ".." in it.split('/') || Exclusions.secret(it.trimStart('-')) }) return com.nexus.os.core.terminal.Review.Rejected("Toca rutas fuera del proyecto o archivos con claves")
        fun ok(risk: com.nexus.os.core.terminal.Risk, why: String) = com.nexus.os.core.terminal.Review.Accepted(p, a, risk, why)
        val high = com.nexus.os.core.terminal.Risk.HIGH; val mid = com.nexus.os.core.terminal.Risk.MEDIUM
        if (p in setOf("java", "javac", "kotlinc", "gradle", "go", "cargo", "rustc", "clang", "gcc", "g++", "clang++", "tsc", "dart", "gh", "make", "cmake") && a.size == 1 && a[0] in VERSION) return ok(com.nexus.os.core.terminal.Risk.LOW, "Muestra la versión de $p")
        return when {
            p == "javac" || p == "kotlinc" || p in setOf("clang", "gcc", "g++", "clang++", "rustc") -> ok(mid, "Compila en tu teléfono con $p")
            p == "tsc" -> ok(mid, "Comprueba o convierte TypeScript")
            p == "java" && a.firstOrNull()?.let { !it.startsWith("-") || it == "-cp" || it == "-jar" } == true -> ok(high, "Ejecuta un programa Java. Revisa su contenido antes")
            p == "gradle" && a.isNotEmpty() && a.all { Regex("^(:?[\\w:-]+|--(offline|console=plain|stacktrace|info))$").matches(it) } && a.none { "publish" in it.lowercase() || "upload" in it.lowercase() } -> ok(high, "Ejecuta el proyecto con Gradle. Puede descargar dependencias y tardar mucho")
            p == "go" && a.firstOrNull() in setOf("build", "vet", "fmt") || p == "cargo" && a.firstOrNull() in setOf("build", "check", "fmt") -> ok(mid, "Compila en tu teléfono con $p")
            p == "go" && a.firstOrNull() in setOf("run", "test") || p == "cargo" && a.firstOrNull() in setOf("run", "test") -> ok(high, "Compila y ejecuta el proyecto")
            p == "bash" && a.size >= 1 && a[0].endsWith(".sh") -> ok(high, "Ejecuta el script ${a[0]}. Revisa su contenido antes")
            p == "bash" && a.size == 2 && a[0] == "-n" && a[1].endsWith(".sh") -> ok(com.nexus.os.core.terminal.Risk.LOW, "Comprueba la sintaxis del script sin ejecutarlo")
            p == "node" && a.size == 2 && a[0] == "--check" -> ok(com.nexus.os.core.terminal.Risk.LOW, "Comprueba la sintaxis sin ejecutar")
            p == "node" && a.firstOrNull() == "--test" -> ok(high, "Ejecuta las pruebas de Node")
            p == "pytest" -> ok(high, "Ejecuta las pruebas de Python")
            else -> base
        }
    }

    /** Con qué se prueba un proyecto, según lo que trae. Null: no hay pruebas que se puedan lanzar desde el teléfono. */
    fun tests(files: List<String>, packageJson: String?): String? {
        val py = files.any { Regex("(^|/)test_[^/]+\\.py$|_test\\.py$").containsMatchIn(it) }
        return when {
            packageJson != null && Regex("\"test\"\\s*:\\s*\"(?!echo)").containsMatchIn(packageJson) -> "npm test"
            py -> if (files.any { it.startsWith("tests/") } && "tests/__init__.py" !in files) "python -m unittest discover -s tests" else "python -m unittest discover"
            files.any { Regex("\\.test\\.m?js$").containsMatchIn(it) } -> "node --test"
            "go.mod" in files -> "go test ./..."
            "Cargo.toml" in files -> "cargo test"
            else -> null
        }
    }

    /** Qué se ejecuta al pulsar «Ejecutar» sobre un archivo. */
    fun run(path: String): String? = when (Lang.of(path)) { Lang.PYTHON -> "python ${quote(path)}"; Lang.JAVASCRIPT -> "node ${quote(path)}"; Lang.BASH -> "bash ${quote(path)}"; Lang.JAVA -> "java ${quote(path)}"; Lang.GO -> "go run ${quote(path)}"; else -> null }
    private fun quote(p: String) = if (' ' in p) "\"$p\"" else p
}
