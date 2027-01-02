package com.nexus.os.core.hermes

import com.nexus.os.core.ai.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Adelgaza cada consulta sin tocar Hermes. Sus instrucciones y la descripción de sus herramientas viajan enteras en todas: aquí se quitan las
 * herramientas que NEXUS iba a negar, los datos opcionales que en un teléfono no se usan y las explicaciones largas. Lo que no reconoce pasa igual.
 * El resultado es siempre el mismo para la misma entrada, para que el proveedor pueda reutilizar su caché.
 */
object Diet {
    private val SHORT = mapOf(
        "memory" to "Save durable facts that apply to every session. target 'user': who the user is and what they prefer. target 'memory': environment and project notes, lessons. Send all changes to one target in ONE call; the character limit is checked on the final result, so if it is full, remove or shorten old entries in the same call. Short declarative facts only: no task progress, no procedures (those are skills), never passwords or keys.",
        "terminal" to "Run shell commands. The cwd and env persist between calls. Long output is truncated and saved to a file. Foreground by default; use background=true only for commands that must keep running, then process_manage. Use read_file, search_files, patch and write_file for text files instead of cat, grep, sed or heredocs.",
        "process_manage" to "Manage terminal(background=true) processes. poll: status and new output. log: full output. wait: block until exit or timeout. submit: send a line with Enter; write: raw input. close: EOF. kill: stop.",
        "session_search" to "Search or read past conversations. query: find sessions. session_id + around_message_id: read around a message. session_id alone: read it whole. No arguments: list recent ones. Use only when the user refers to something from before.",
        "skill_manage" to "Create, update or delete skills: reusable procedures for recurring tasks. Operations are atomic. create: full SKILL.md, with YAML frontmatter (name, description) and the steps. patch: replace text (preferred). write_file/remove_file: supporting files. delete: only operation. Description: max 60 characters, says when to use it. Write lessons, not logs.",
        "read_file" to "Read a text file with line numbers, or list a directory. Use offset to continue long files. Also extracts text from PDF, Office, EPUB, notebooks and SQLite.",
        "write_file" to "Write a whole file, creating folders. For an EXISTING file call read_file first, or it refuses; prefer patch for edits. Checks syntax. verified:true means it was saved: do not read it back.",
        "patch" to "Find and replace text in a file. Tolerates small whitespace differences, checks syntax and returns a diff.",
    )
    private val DROP = mapOf("session_search" to setOf("role_filter", "profile", "exclude_session_ids", "window", "detail", "sort"), "process_manage" to setOf("acknowledge"), "terminal" to setOf("heartbeat", "persist_on_release", "pty"), "search_files" to setOf("order", "offset"))
    /** Párrafos de Hermes por su comienzo. Vacío: sobra, porque habla de ajustes que solo cambia NEXUS. Si una versión nueva los cambia, pasan enteros. */
    private val TEXTS = listOf("When the user wants to change how you or this app work" to "", "Active Hermes profile:" to "",
        "You're responding through an API server." to "Answer in plain text, without Markdown. To share a file, give its plain path.",
        "You have persistent memory, carried across sessions" to "You have persistent memory (memory tool): only facts that apply to every session. Procedures, pitfalls and how the user likes a kind of work go in skills (skill_manage). If the user refers to an earlier conversation, use session_search before asking.",
        "## Skills\nBefore replying, scan the skills below." to "## Skills\nIf a skill below matches the task, load it first with skill_view(name) and follow it. If it was wrong or incomplete, fix it with skill_manage. After a difficult task that worked, save the procedure as a skill.")
    private val HELP = Regex("(?m)^ *- ${HermesSetup.HELP_SKILL}:.*\\n?"); private val EMPTY = Regex("<available_skills>\\s*</available_skills>")

    fun apply(o: JsonObject, off: Set<ToolGroup>): JsonObject { val out = o.toMutableMap()
        (o["tools"] as? JsonArray)?.let { l -> val kept = l.filter { ToolGroup.of(name(it)) !in off || ToolGroup.of(name(it)) == null }.map(::tool); if (kept.isEmpty()) { out -= "tools"; out -= "tool_choice"; out -= "parallel_tool_calls" } else out["tools"] = JsonArray(kept) }
        (o["messages"] as? JsonArray)?.let { l -> out["messages"] = JsonArray(l.map { m -> val x = m as? JsonObject; val t = (x?.get("content") as? JsonPrimitive)?.takeIf { it.isString }?.content; if (x == null || t == null || x["role"].text() != "system") m else JsonObject(x + ("content" to JsonPrimitive(system(t)))) }) }
        return JsonObject(out) }

    private fun system(t: String): String { val l = t.split("\n\n").map { p -> TEXTS.firstOrNull { p.startsWith(it.first) }?.second ?: if (p.startsWith("<available_skills>")) p.replace(HELP, "") else p }
        val none = l.any(EMPTY::matches); return l.filterNot { it.isEmpty() || none && (EMPTY.matches(it) || it.startsWith("## Skills\n") || it.startsWith("Only proceed without loading a skill")) }.joinToString("\n\n") }
    private fun name(e: JsonElement) = ((e as? JsonObject)?.get("function") as? JsonObject)?.get("name").text().orEmpty()
    private fun tool(e: JsonElement): JsonElement { val o = e as? JsonObject ?: return e; val f = o["function"] as? JsonObject ?: return e; val n = name(e); val g = f.toMutableMap(); SHORT[n]?.let { g["description"] = JsonPrimitive(it) }
        (f["parameters"] as? JsonObject)?.let { p -> val props = p["properties"] as? JsonObject; val need = (p["required"] as? JsonArray).orEmpty().mapNotNull { it.text() }.toSet(); val gone = DROP[n].orEmpty() - need
            g["parameters"] = trim(if (props == null || gone.isEmpty()) p else JsonObject(p + ("properties" to JsonObject(props - gone)))) }
        return JsonObject(o + ("function" to JsonObject(g))) }

    /** Recorta las descripciones por el final de una frase. Los nombres, tipos y valores admitidos no se tocan. */
    private fun trim(e: JsonElement, describing: Boolean = false): JsonElement = when {
        e is JsonObject -> JsonObject(e.mapValues { (k, v) -> trim(v, k == "description" && v is JsonPrimitive) }); e is JsonArray -> JsonArray(e.map { trim(it) })
        describing && e is JsonPrimitive && e.isString && e.content.length > LONG -> JsonPrimitive(e.content.take(LONG).let { c -> val at = maxOf(c.lastIndexOf(". "), c.lastIndexOf("; ")); if (at > 30) c.take(at + 1) else c.substringBeforeLast(' ') + "…" })
        else -> e }
    private const val LONG = 110
}
