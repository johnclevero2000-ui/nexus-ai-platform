package com.nexus.os.core.hermes

import com.nexus.os.core.ai.text
import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.safety.Redactor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Una herramienta que escribe el agente o el usuario: un archivo de Python con una función. NEXUS guarda su propia copia, así que el agente no puede
 * cambiar una que ya revisaste. [tested]: el código exacto que se probó; si cambia, hay que volver a probarlo.
 */
data class OwnTool(val name: String, val about: String, val fields: Map<String, String>, val needs: List<String>, val code: String, val on: Boolean = false, val tested: Boolean = false) {
    /** Lo delicado que hace, para enseñarlo antes de encenderla. Con algo aquí, cada uso pide permiso. */
    val alerts: List<String> get() = ALERTS.filter { (r, _) -> r.containsMatchIn(code) }.map { it.second }.distinct()
    /** Lo que se ejecuta: su código y una línea que le pasa los datos y escribe el resultado. */
    val program get() = "$code\n\nimport json as _j, sys as _s\n_r = herramienta(**_j.loads(_s.argv[1]))\nprint(_r if isinstance(_r, str) else _j.dumps(_r, ensure_ascii=False, default=str))\n"
    fun args(values: Map<String, String>): String = buildJsonObject { fields.keys.forEach { put(it, values[it].orEmpty()) } }.toString()

    companion object {
        const val FOLDER = "herramientas"; const val PREFIX = "tool_"; const val MAX = 12
        private val NAME = Regex("[a-z][a-z0-9_]{2,30}"); private val FIELD = Regex("[a-z][a-z0-9_]{0,30}"); private val PACKAGE = Regex("python3-[a-z0-9][a-z0-9.+-]{0,60}")
        private val DOC = Regex("^\\s*(?:#[^\\n]*\\n\\s*)*(\"\"\"|''')(.*?)\\1", RegexOption.DOT_MATCHES_ALL); private val DEF = Regex("^def herramienta\\(([^)]*)\\)", RegexOption.MULTILINE)
        private val ALERTS = listOf(Regex("\\b(?:requests|urllib|httpx|aiohttp|socket|http\\.client|ftplib|smtplib|telnetlib|paramiko)\\b") to "se conecta a internet", Regex("\\b(?:subprocess|os\\.system|os\\.popen|pty|os\\.exec\\w*|os\\.spawn\\w*)\\b") to "ejecuta otros programas",
            Regex("\\b(?:os\\.(?:remove|unlink|rmdir|rename|replace|truncate)|shutil\\.(?:rmtree|move)|\\.unlink\\()") to "borra o mueve archivos", Regex("\\b(?:eval|exec|compile|__import__|importlib|ctypes)\\b") to "ejecuta código que no está a la vista", Regex("\\bopen\\([^)]*['\"][wax]b?\\+?['\"]|write_text|write_bytes") to "escribe archivos")

        const val EMPTY = "\"\"\"Convierte soles a dólares.\n\nsoles: cantidad en soles\ncambio: cuántos soles vale un dólar\n\"\"\"\n\n\ndef herramienta(soles, cambio):\n    return f\"{float(soles) / float(cambio):.2f} dólares\"\n"

        /** Lo que se le pide al agente cuando el usuario describe una herramienta. */
        fun order(idea: String) = "Crea una herramienta reutilizable: $idea\n\nEscríbela en $FOLDER/<nombre>.py (nombre en minúsculas, números y guiones bajos). Formato exacto:\n" +
            "1. Empieza con un texto entre tres comillas dobles: la primera línea dice qué hace; luego, tras una línea vacía, una línea «dato: para qué sirve» por cada dato. Si necesita librerías, una línea «requiere: python3-…» con paquetes de Debian; mejor sin ellas.\n" +
            "2. Una sola función pública, def herramienta(dato1, dato2): con esos mismos datos, sin valores por defecto. Todos llegan como texto. Devuelve un texto o un valor sencillo.\n" +
            "3. Nada de claves dentro, ni de borrar archivos. Si los datos no valen, lanza ValueError con un mensaje claro.\nPruébala desde la terminal con dos casos, corrige lo que falle y termina diciendo su nombre y un ejemplo. El usuario la revisará y la encenderá."

        fun parse(name: String, code: String): OwnTool { fun no(why: String): Nothing = throw IllegalArgumentException(why)
            if (!NAME.matches(name)) no("El nombre va en minúsculas, con números o guiones bajos, de 3 a 31 letras"); if (code.length > 30_000) no("El código es demasiado largo")
            val doc = DOC.find(code)?.groupValues?.get(2)?.trim() ?: no("Falta el texto del principio, entre tres comillas, que dice qué hace"); val about = doc.lines().first().trim(); if (about.length !in 8..300) no("La primera línea tiene que decir qué hace, en menos de 300 letras")
            val def = DEF.findAll(code).toList(); if (def.size != 1) no("Tiene que haber una sola función «def herramienta(…)»"); val params = def[0].groupValues[1].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            params.firstOrNull { !FIELD.matches(it) }?.let { no("El dato «${it.take(30)}» no vale: solo nombres sencillos, sin valores por defecto") }; if (params.size > 8) no("Son demasiados datos: como mucho 8")
            val lines = doc.lines().drop(1).mapNotNull { l -> Regex("^([a-z][a-z0-9_]*)\\s*(?:\\([^)]*\\))?:\\s*(.+)$").matchEntire(l.trim())?.let { it.groupValues[1] to it.groupValues[2].trim().take(200) } }.toMap()
            params.firstOrNull { it !in lines }?.let { no("Falta explicar para qué sirve «$it» en el texto del principio") }
            val needs = lines["requiere"].orEmpty().takeIf { "requiere" !in params }.orEmpty().split(Regex("[,\\s]+")).filter { it.isNotEmpty() && it != "nada" && it != "ninguna" }; needs.firstOrNull { !PACKAGE.matches(it) }?.let { no("«${it.take(30)}» no es un paquete de Debian. Se escribe python3-nombre") }; if (needs.size > 6) no("Son demasiadas librerías")
            if (Redactor.hasSecret(code)) no("Parece llevar una clave o un dato sensible. Quítalo"); if (InjectionGuard.clean(doc).suspicious) no("El texto intenta dar órdenes a la IA"); Gate.forbidden(code)?.let { no("No se admite: $it") }
            return OwnTool(name, about, params.associateWith { lines.getValue(it) }, needs, code) }

        fun encode(l: List<OwnTool>) = buildJsonArray { l.forEach { t -> add(buildJsonObject { put("name", t.name); put("code", t.code); put("on", t.on); put("tested", t.tested) }) } }.toString()
        fun decode(s: String): List<OwnTool> = runCatching { (Json.parseToJsonElement(s) as JsonArray).mapNotNull { e -> val o = e as JsonObject; runCatching { parse(o["name"].text().orEmpty(), o["code"].text().orEmpty()) }.getOrNull()?.let { t -> val ok = o["tested"].text() == "true"; t.copy(tested = ok, on = ok && o["on"].text() == "true") } } }.getOrDefault(emptyList())
    }
}
