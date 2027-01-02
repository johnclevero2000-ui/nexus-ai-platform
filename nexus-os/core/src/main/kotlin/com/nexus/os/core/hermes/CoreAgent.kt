package com.nexus.os.core.hermes

import com.nexus.os.core.ai.number
import com.nexus.os.core.ai.text
import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.util.fold
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Un especialista: el mismo motor con otras instrucciones, menos herramientas y su propio tope. Solo puede restringir: nunca da un permiso que el
 * usuario no haya dado. [guide] acompaña a cada consulta, así que es corta.
 */
data class CoreAgent(
    val id: String, val name: String, val about: String, val guide: String,
    val limits: Map<ToolGroup, Permit> = emptyMap(),
    /** null: lo que diga el motor. */
    val strong: Boolean? = null, /** null: el proveedor general. Vacío: OpenUncensored. */ val provider: String? = null,
    /** Topes propios. Cero: los del motor. */
    val taskTokens: Int = 0, val dailyUsd: Double = 0.0,
    val own: Boolean = false, val words: Regex? = null,
) {
    fun problem(): String? = when {
        !ID.matches(id) -> "Identificador no válido"; name.isBlank() || name.length > 40 -> "Ponle un nombre de hasta 40 letras"; about.length > 200 -> "La descripción es demasiado larga"
        guide.length !in 10..2_000 -> "Escribe qué debe hacer, entre 10 y 2000 letras: acompaña a cada consulta"; Redactor.hasSecret(guide) -> "Las instrucciones parecen llevar una clave. Quítala"
        InjectionGuard.clean(guide).suspicious -> "Las instrucciones intentan saltarse las reglas. Los permisos no se cambian desde aquí"
        taskTokens != 0 && taskTokens < 20_000 -> "Con menos de 20000 tokens no termina ni una tarea corta"; dailyUsd < 0 -> "El límite no puede ser negativo"; else -> null }
    companion object { val ID = Regex("[a-z0-9_]{1,40}") }
}

object CoreAgents {
    const val AUTO = "auto"
    private val NO_PHONE = mapOf(ToolGroup.PHONE to Permit.DENY, ToolGroup.SCREEN to Permit.DENY)
    val GENERAL = CoreAgent("general", "NEXUS", "Un poco de todo", "")

    private fun a(id: String, name: String, about: String, guide: String, words: String, limits: Map<ToolGroup, Permit> = NO_PHONE, tokens: Int = 0) = CoreAgent(id, name, about, guide, limits, taskTokens = tokens, words = Regex("\\b(?:$words)"))
    val BUILT_IN: List<CoreAgent> = listOf(GENERAL,
        a("debugger", "NEXUS Debugger", "Encuentra y corrige errores", "Eres un depurador. Reproduce el fallo antes de tocar nada, lee el error completo y busca la causa, no el síntoma. Haz el cambio más pequeño que lo arregle, vuelve a ejecutar y muestra la prueba de que ya funciona.", "depur|bug|traceback|excepcion|exception|stack ?trace|(?:arregl|corrig|repar)\\w* (?:el |este |mi |los |un )?(?:error|fallo|codigo|script|programa|bot)|no (?:compila|arranca)|por que falla"),
        a("security", "NEXUS Security", "Revisa la seguridad de tus propios proyectos", "Eres un auditor de seguridad de los proyectos del propio usuario. Lee el código y su configuración y busca claves expuestas, permisos de más, entradas sin validar y dependencias con fallos conocidos. Ordena lo encontrado por gravedad, con archivo y línea, y propón el arreglo. No ataques ni explores equipos, cuentas o sitios de otros.", "audit(?:a|ar|oria)\\b.*(?:segur|codigo|proyecto|app)|segur(?:idad|o) (?:de|en) (?:mi|el|este)|vulnerabilidad"),
        a("game", "NEXUS Game", "Crea videojuegos", "Creas videojuegos. Primero una versión mínima que se pueda jugar y luego mejoras. Para el teléfono usa HTML, CSS y JavaScript sin dependencias, en un index.html con controles táctiles, para que se abra en Code. Separa la lógica del dibujo y prueba la lógica con node.", "juego|videojuego|minijuego|game\\b"),
        a("bots", "NEXUS Bots", "Crea y mejora bots", "Creas bots de Telegram y WhatsApp. El token y las claves se leen de variables de entorno: nunca las pidas ni las escribas en un archivo. Separa la lógica de la conexión y prueba la lógica con mensajes simulados. No conectes cuentas ni envíes mensajes reales: explica cómo hacerlo.", "bots?\\b|chatbot"),
        a("analyst", "NEXUS Analyst", "Analiza datos y hace cuentas", "Eres analista de datos. Mira primero cómo es el archivo, calcula con Python en vez de a ojo y comprueba los totales de otra manera. Di de dónde sale cada cifra y qué datos faltan. Deja el resultado en un CSV o un informe.", "csv\\b|excel\\b|analiza\\w* (?:estos |los |mis |el )?(?:datos|gastos|ventas|archivo)|estadistic|grafic[oa]s? (?:de|con)|promedio"),
        a("radar", "NEXUS Radar", "Sigue proyectos y novedades técnicas", "Sigues proyectos tecnológicos. Busca en la fuente original (el repositorio, sus versiones, su documentación), anota fecha y enlace de cada dato y separa lo confirmado de lo que solo parece. Resume qué cambió y si le sirve al usuario.", "repositorio\\w* (?:nuevo|de github)|novedades (?:de|en)|nuevas? versiones?|lanzamientos?|tendencias? (?:de|en)"),
        a("research", "NEXUS Research", "Investiga en internet y cita fuentes", "Eres investigador. Busca en varias fuentes, abre las que importan y contrasta. Cada dato lleva su enlace; si las fuentes no coinciden, dilo. Distingue hechos de opiniones y no completes huecos con suposiciones.", "investig|averigua|busca (?:en internet|informacion|noticias)|informe (?:de|sobre)|compara(?:r|cion)? (?:precios|opciones)|noticias"),
        a("studio", "NEXUS Studio", "Páginas web, diseño y multimedia", "Diseñas páginas y material visual. Entrega HTML, CSS y SVG cuidados, legibles en un teléfono, con textos reales en español. Si es una página, deja todo en una carpeta con index.html para que se abra en Code.", "pagina web|sitio web|landing|diseñ|disen|logo\\b|cartel|svg\\b|tienda (?:web|online)|portafolio"),
        a("mobile", "NEXUS Mobile", "Usa las aplicaciones de tu teléfono", "Manejas el teléfono del usuario. Usa phone_order para lo sencillo, phone_open para abrir aplicaciones y phone_task solo si hay que tocar la pantalla. Comprueba el resultado antes de darlo por hecho. Nunca pidas ni escribas contraseñas, códigos o datos del banco.", "abre (?:la |el )?(?:app|aplicacion)|en mi (?:telefono|celular)|linterna|volumen|pantalla del", mapOf(ToolGroup.SHELL to Permit.DENY, ToolGroup.WRITE to Permit.DENY, ToolGroup.HELPERS to Permit.DENY)),
        a("architect", "NEXUS Architect", "Diseña antes de construir", "Eres arquitecto de software. No escribas el programa: escribe un documento corto con el objetivo, las piezas, los datos, las decisiones con su porqué, los riesgos y los pasos por fases. Pregunta solo lo que cambie el diseño.", "arquitectura|diseño tecnico|planific\\w* (?:un|una|el|la|mi) (?:app|aplicacion|sistema|proyecto)|esquema de (?:la )?base de datos", NO_PHONE + (ToolGroup.SHELL to Permit.DENY)),
        a("code", "NEXUS Code", "Programa y prueba", "Eres ingeniero de software. Mira lo que ya existe antes de cambiarlo, trabaja en una carpeta por proyecto, haz cambios pequeños y ejecuta pruebas. No digas que algo funciona sin haberlo ejecutado. Al final di qué archivos cambiaste y cómo usarlo.", "programa(?:r|me)?\\b|codigo|script|python|javascript|kotlin|funcion que|api\\b|app\\b|aplicacion (?:que|web|para)|git\\b"),
    )

    /** Elige por las palabras de la tarea, en el teléfono y sin gastar tokens. Ante la duda, el general. */
    fun pick(task: String, all: List<CoreAgent> = BUILT_IN): CoreAgent { val t = task.take(1_500).fold(); return all.firstOrNull { it.words?.containsMatchIn(t) == true } ?: GENERAL }

    /** Lo que de verdad puede hacer: gana siempre lo más estricto. */
    fun merge(user: Map<ToolGroup, Permit>, agent: CoreAgent): Set<ToolGroup> = ToolGroup.entries.filter { user[it] == Permit.DENY || agent.limits[it] == Permit.DENY }.toSet()

    fun encode(l: List<CoreAgent>): String = buildJsonArray { l.forEach { x -> add(buildJsonObject { put("id", x.id); put("name", x.name); put("about", x.about); put("guide", x.guide); put("tokens", x.taskTokens); put("usd", x.dailyUsd); x.strong?.let { put("strong", it) }; x.provider?.let { put("provider", it) }; putJsonObject("limits") { x.limits.forEach { (g, p) -> put(g.name, p.name) } } }) } }.toString()
    fun decode(t: String): List<CoreAgent> = runCatching { (Json.parseToJsonElement(t) as JsonArray).mapNotNull { e -> val o = e as JsonObject; fun s(k: String): String { return o[k].text().orEmpty() }
        CoreAgent(s("id"), s("name"), s("about"), s("guide"), (o["limits"] as? JsonObject).orEmpty().mapNotNull { (g, p) -> val x = ToolGroup.entries.firstOrNull { it.name == g }; val y = Permit.entries.firstOrNull { it.name == p.text() }; if (x == null || y == null) null else x to y }.toMap(), o["strong"].text()?.toBooleanStrictOrNull(), o["provider"].text(), o["tokens"].number()?.toInt() ?: 0, o["usd"].number() ?: 0.0, own = true).takeIf { it.problem() == null } } }.getOrDefault(emptyList())
}
