package com.nexus.os.core.hermes

import com.nexus.os.core.safety.Redactor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import com.nexus.os.core.ai.text

enum class Autonomy(val label: String, val detail: String) {
    ASSISTED("Asistido", "Propone cada acción y espera tu sí"),
    AUTONOMOUS("Autónomo", "Hace solo lo rutinario. Pregunta antes de borrar, instalar, publicar o tocar el teléfono"),
    EXPERT("Experto", "Tú decides herramienta por herramienta"),
}
enum class Permit(val label: String) { ALLOW("Permitir"), ASK("Preguntar"), DENY("No usar") }

/** Grupos de herramientas de Hermes que se pueden autorizar por separado. */
enum class ToolGroup(val label: String, val detail: String, val tools: Set<String>, val auto: Permit, val risky: Boolean) {
    READ("Leer archivos", "Solo dentro de su carpeta de trabajo", setOf("read_file", "search_files"), Permit.ALLOW, false),
    WRITE("Crear y cambiar archivos", "Solo dentro de su carpeta de trabajo", setOf("write_file", "patch"), Permit.ALLOW, true),
    SHELL("Terminal", "Órdenes de Linux en su propio espacio", setOf("terminal", "process_manage", "execute_code"), Permit.ALLOW, true),
    MEMORY("Recordar", "Guardar lo que aprende de ti y de tus proyectos", setOf("memory", "session_search"), Permit.ALLOW, false),
    SKILLS("Aprender habilidades", "Guardar y mejorar procedimientos que funcionaron", setOf("skill_manage", "skill_view", "skills_list"), Permit.ALLOW, false),
    HELPERS("Agentes ayudantes", "Repartir el trabajo. Gasta más", setOf("delegate_task"), Permit.ASK, true),
    JOBS("Programar tareas", "Dejar tareas para después", setOf("cronjob_manage"), Permit.ASK, true),
    WEB("Buscar en internet", "Con el buscador de NEXUS", setOf("mcp__nexus__web_search", "mcp__nexus__web_read"), Permit.ALLOW, false),
    OWN("Tus herramientas", "Las que tú revisaste y encendiste. Las que salen a internet o escriben archivos preguntan", emptySet(), Permit.ALLOW, true),
    PHONE("Usar el teléfono", "Abrir aplicaciones y actuar en pantalla, con las protecciones de NEXUS", setOf("mcp__nexus__phone_task", "mcp__nexus__phone_open", "mcp__nexus__phone_order"), Permit.ASK, true),
    SCREEN("Ver la pantalla", "Leer el texto de la aplicación abierta", setOf("mcp__nexus__phone_screen"), Permit.ASK, true);

    companion object { fun of(tool: String) = if (tool.startsWith(McpServer.PREFIX + OwnTool.PREFIX)) OWN else entries.firstOrNull { tool in it.tools } }
}

sealed interface GateResult {
    data object Allow : GateResult
    data class Ask(val reason: String, /** Lo que puede cubrir un «en esta conversación». Vacío: nada, se pregunta siempre. */ val rule: String) : GateResult
    data class Deny(val reason: String) : GateResult
}

/**
 * Decide si el motor puede usar una herramienta. Lo consulta Hermes antes de cada una, y vive aquí, fuera de su alcance: nada de lo que escriba el
 * modelo, ni de lo que lea en una página, puede cambiarlo.
 */
class Gate(private val mode: Autonomy, private val permits: Map<ToolGroup, Permit> = emptyMap(), /** Lo que el especialista no usa. Solo resta. */ private val off: Set<ToolGroup> = emptySet(), /** Herramientas propias que preguntan siempre. */ private val careful: Set<String> = emptySet()) {
    fun judge(tool: String, args: JsonObject): GateResult {
        val group = ToolGroup.of(tool) ?: return GateResult.Deny("NEXUS no reconoce la herramienta «${tool.take(40)}»")
        val words = flat(args)
        // Estas reglas no dependen del modo ni de lo que elijas.
        if (group != ToolGroup.MEMORY && words.any(OWN::containsMatchIn)) return GateResult.Deny("son los archivos de configuración y permisos del propio motor")
        if (words.any(SECRETS::containsMatchIn)) return GateResult.Deny("toca archivos con claves o contraseñas")
        if (group in setOf(ToolGroup.MEMORY, ToolGroup.SKILLS, ToolGroup.JOBS) && words.any(Redactor::hasSecret)) return GateResult.Deny("guardaría una clave o un dato sensible")
        val permit = when (mode) { Autonomy.EXPERT -> permits[group] ?: group.auto; Autonomy.ASSISTED -> if (group.risky) Permit.ASK else group.auto; Autonomy.AUTONOMOUS -> if (permits[group] == Permit.DENY) Permit.DENY else group.auto }
        if (permit == Permit.DENY || permits[group] == Permit.DENY) return GateResult.Deny("desactivaste «${group.label}»")
        if (group in off) return GateResult.Deny("este agente no usa «${group.label}»")
        if (tool in careful) return GateResult.Ask(group.label, tool)
        val order = (args["command"] ?: args["code"]).text().orEmpty()
        if (group == ToolGroup.SHELL) danger(order)?.let { return GateResult.Ask("${group.label}: $it", "") }
        if (permit == Permit.ASK) return GateResult.Ask(group.label, if (group == ToolGroup.PHONE) "" else group.name)
        return GateResult.Allow
    }

    private fun flat(e: JsonElement): List<String> = when (e) { is JsonObject -> e.values.flatMap(::flat); is JsonArray -> e.flatMap(::flat); else -> listOfNotNull(e.text()) }

    companion object {
        private val OWN = Regex("(?:\\.hermes|/opt/nexus-hermes|\\\$HERMES_HOME|\\\$\\{HERMES_HOME)[^\\s'\"]*/?(?:config\\.yaml|\\.env|plugins|auth|hooks|nexus|tools|installs)|nexus-guard|nexus-core|approvals\\.|hermes\\s+(?:config|plugins|mcp|gateway|auth|update|pm)\\b|HERMES_YOLO|NEXUS_(?:TOKEN|PUERTO)|API_SERVER_KEY|/proc/\\S*environ", RegexOption.IGNORE_CASE)
        private val SECRETS = Regex("(^|[/\\s'\"=])(\\.ssh|\\.gnupg|\\.netrc|\\.git-credentials|\\.aws|\\.npmrc|\\.pypirc|id_rsa|id_ed25519|\\.termux)([/\\s'\"]|$)|\\.(?:jks|keystore|p12|pem)\\b", RegexOption.IGNORE_CASE)
        private val DANGERS = listOf(
            Regex("\\b(rm|rmdir|shred|unlink|truncate|wipefs|mkfs\\S*|dd)\\b|find\\b[^|;&]*-delete|\\bxargs\\s+(?:\\S+\\s+)*rm\\b") to "borra archivos",
            Regex("\\bgit\\s+(?:-\\S+\\s+)*(push|reset\\s+--hard|clean|filter-branch|filter-repo)|\\bgh\\s+(?:release|repo|pr|issue|workflow|secret|api)\\b") to "publica o deshace trabajo en un repositorio",
            Regex("\\b(npm|pnpm|yarn)\\s+publish|\\btwine\\b|\\bdocker\\s+push|\\b(?:vercel|netlify|firebase|surge|wrangler)\\b") to "publica en internet",
            Regex("\\b(?:apt|apt-get|dpkg|pip3?|uv|npm|pnpm|yarn|cargo|gem|go)\\s+(?:-\\S+\\s+)*(?:install|add|remove|purge|uninstall|i|ci|get|upgrade|pip)\\b") to "instala o quita programas",
            Regex("\\b(?:curl|wget)\\b[^|;&]*(?:-d\\b|--data\\S*|-F\\b|--form\\S*|-T\\b|--upload-file|-X\\s*(?:POST|PUT|PATCH|DELETE)|--post-\\S+)|\\b(?:scp|sftp|rsync|ssh|ftp|nc|ncat|telnet)\\b") to "envía datos a otro equipo",
            Regex("\\b(?:curl|wget)\\b[^;&]*\\|\\s*(?:sudo\\s+)?(?:ba|z|da)?sh\\b|\\beval\\b|base64\\s+(?:-d|--decode)[^;&]*\\|") to "ejecuta código descargado",
            Regex("\\b(?:kill|pkill|killall|reboot|shutdown|crontab|chown|chmod\\s+-R|mount|umount|sudo|su)\\b") to "cambia el sistema o detiene programas",
        )
        /** Lo que no se admite ni dentro de una herramienta propia. */
        fun forbidden(text: String): String? = if (OWN.containsMatchIn(text)) "toca la configuración del motor" else if (SECRETS.containsMatchIn(text)) "toca archivos con claves" else null
        /** Por qué una orden siempre pide permiso, o null. Es una ayuda contra accidentes, no un muro: el muro es preguntar y el espacio aparte. */
        fun danger(order: String): String? { val clean = order.replace("\\\n", " ").replace(Regex("[\"'\\\\]"), ""); return DANGERS.firstOrNull { (r, _) -> r.containsMatchIn(clean) }?.second }
    }
}
