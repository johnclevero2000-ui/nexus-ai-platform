package com.nexus.os.core.skill

import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Lista cerrada de lo que una habilidad puede hacer. */
enum class StepKind(val label: String) {
    OPEN_APP("Abrir aplicación"), TAP("Pulsar"), TYPE("Escribir"), SCROLL("Desplazar"), BACK("Volver atrás"), HOME("Ir al inicio"),
    /** Espera a que se vea un texto, sin tocar nada. */
    WAIT("Esperar a ver"),
    /** Una orden local de NEXUS: notas, archivos autorizados, volumen… */
    NEXUS("Orden de NEXUS"),
}

/** Qué hacer si un paso no sale. */
enum class OnFail(val label: String) { ASK("Pedirte ayuda"), SKIP("Saltarlo"), STOP("Detenerse") }

enum class Pick { ELEMENT, LIST_POSITION }

/** Cómo reconocer un control. Nunca depende solo de la posición si hay algo mejor. */
data class Target(
    val viewId: String = "",
    val role: String = "",
    val label: String = "",
    val hint: String = "",
    /** Centro del elemento en milésimas del ancho y del alto de la pantalla. */
    val x: Int = 0,
    val y: Int = 0,
    val pick: Pick = Pick.ELEMENT,
    /** Lugar en la lista, desde 1, cuando [pick] es [Pick.LIST_POSITION]. */
    val order: Int = 0,
) {
    /** Sin nombre ni identificador: solo queda la posición, y por eso siempre se pide permiso. */
    val onlyPosition get() = viewId.isEmpty() && label.isEmpty() && hint.isEmpty()

    fun name(): String = when {
        pick == Pick.LIST_POSITION -> "el $order.º de la lista"
        label.isNotEmpty() -> "«${label.clip(50)}»"
        // La pista incluye al final el identificador, que sirve para reconocer el campo pero no le dice nada a una persona.
        hint.isNotEmpty() -> "«${hint.removeSuffix(viewId.replace('_', ' ')).trim().ifEmpty { hint }.clip(40)}»"
        viewId.isNotEmpty() -> "«${viewId.replace('_', ' ').clip(40)}»"
        else -> "un punto de la pantalla"
    }
}

data class SkillStep(
    val kind: StepKind,
    /** Paquete de la aplicación donde ocurre. Vacío en las órdenes de NEXUS y al ir al inicio. */
    val app: String = "",
    val target: Target? = null,
    /** Texto a escribir, u orden de NEXUS. Admite variables. */
    val text: String = "",
    val submit: Boolean = false,
    val down: Boolean = true,
    val times: Int = 1,
    /** Texto que debe verse después. Admite variables. */
    val expect: String = "",
    /** El paso solo se hace si se ve este texto… */
    val onlyIf: String = "",
    /** …y se salta si se ve este otro. */
    val unless: String = "",
    /** Lo que tardó la pantalla en responder durante la demostración. */
    val waitMs: Int = 0,
    val onFail: OnFail = OnFail.ASK,
) {
    fun describe(): String = when (kind) {
        StepKind.OPEN_APP -> "Abrir la aplicación"
        StepKind.TAP -> "Pulsar ${target?.name() ?: ""}"
        StepKind.TYPE -> "Escribir «${text.clip(60)}» en ${target?.name() ?: "el campo"}" + if (submit) " y pulsar Intro" else ""
        StepKind.SCROLL -> "Desplazar hacia " + (if (down) "abajo" else "arriba") + if (times > 1) " ($times veces)" else ""
        StepKind.BACK -> "Volver atrás"
        StepKind.HOME -> "Ir al inicio"
        StepKind.WAIT -> "Esperar a ver «${expect.clip(60)}»"
        StepKind.NEXUS -> "NEXUS: ${text.clip(80)}"
    }.trim()
}

enum class VariableKind(val label: String) { TEXT("Texto"), NUMBER("Número"), DATE("Fecha") }

data class Variable(
    val name: String, val value: String = "", val kind: VariableKind = VariableKind.TEXT,
    /** Falso si puede ser privado: entonces ni se guarda ni se muestra en el historial. */
    val remember: Boolean = true,
)

data class AppRef(val packageName: String, val label: String)

data class Skill(
    val name: String,
    val description: String = "",
    val category: String = "",
    val apps: List<AppRef> = emptyList(),
    val steps: List<SkillStep> = emptyList(),
    val variables: List<Variable> = emptyList(),
    /** Texto que demuestra que la habilidad terminó bien. */
    val expect: String = "",
    val maxSeconds: Int = 180,
    /** Cero = sin límite. */
    val maxRunsPerDay: Int = 0,
) {
    fun label(pkg: String) = apps.firstOrNull { it.packageName == pkg }?.label ?: pkg
    fun texts(): List<String> = steps.flatMap { s -> listOf(s.text, s.expect, s.onlyIf, s.unless, s.target?.label.orEmpty()) } + expect
    fun used(): Set<String> = texts().flatMap(Template::names).toSet()
}

/** Variables entre llaves: «Buscar {producto} en {ciudad}». */
object Template {
    private val VAR = Regex("\\{([a-z0-9_]{1,30})\\}")
    private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    fun names(text: String): List<String> = VAR.findAll(text).map { it.groupValues[1] }.toList()
    fun fill(text: String, values: Map<String, String>): String = VAR.replace(text) { values[it.groupValues[1]] ?: it.value }

    /** Nombre válido para una variable a partir de lo que el usuario escriba. */
    fun slug(raw: String): String = raw.fold().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(30).trim('_')

    /** Sustituye [value] por {name}. Los valores muy cortos no se tocan: aparecerían por casualidad dentro de otras palabras. */
    fun generalize(text: String, name: String, value: String): String {
        if (value.trim().length < 3) return if (text.trim().equals(value.trim(), true) && value.isNotBlank()) "{$name}" else text
        return Regex("(?<![\\p{L}\\p{N}{])" + Regex.escape(value.trim()) + "(?![\\p{L}\\p{N}}])", RegexOption.IGNORE_CASE).replace(text) { "{$name}" }
    }

    fun resolve(v: Variable, value: String, today: LocalDate): String {
        val x = value.trim()
        if (v.kind != VariableKind.DATE) return x
        return when (x.fold()) { "hoy", "" -> today; "manana" -> today.plusDays(1); "ayer" -> today.minusDays(1); else -> return x }.format(DATE)
    }

    fun problem(v: Variable, value: String): String? = when {
        value.isBlank() && v.kind != VariableKind.DATE -> "Falta el valor de «${v.name}»"
        value.length > 500 -> "«${v.name}» es demasiado largo"
        v.kind == VariableKind.NUMBER && !Regex("[-+]?\\d+(?:[.,]\\d+)*").matches(value.trim()) -> "«${v.name}» tiene que ser un número"
        else -> null
    }
}

class InvalidSkill(message: String) : Exception(message)

/** Lee y escribe habilidades en JSON. Al leer solo acepta lo que conoce: nada de lo que venga en un archivo se ejecuta como código. */
object SkillCodec {
    private val json = Json { prettyPrint = false }
    private val pretty = Json { prettyPrint = true }
    const val MAX_BYTES = 256 * 1024

    fun encode(s: Skill): String = json.encodeToString(JsonObject.serializer(), toJson(s))

    private fun toJson(s: Skill) = buildJsonObject {
        put("name", s.name); put("description", s.description); put("category", s.category); put("expect", s.expect)
        put("maxSeconds", s.maxSeconds); put("maxRunsPerDay", s.maxRunsPerDay)
        putJsonArray("apps") { s.apps.forEach { addJsonObject { put("package", it.packageName); put("label", it.label) } } }
        putJsonArray("variables") { s.variables.forEach { addJsonObject { put("name", it.name); put("value", it.value); put("kind", it.kind.name); put("remember", it.remember) } } }
        putJsonArray("steps") {
            s.steps.forEach { p ->
                addJsonObject {
                    put("kind", p.kind.name)
                    if (p.app.isNotEmpty()) put("app", p.app)
                    if (p.text.isNotEmpty()) put("text", p.text)
                    if (p.submit) put("submit", true)
                    if (p.kind == StepKind.SCROLL) { put("down", p.down); put("times", p.times) }
                    if (p.expect.isNotEmpty()) put("expect", p.expect)
                    if (p.onlyIf.isNotEmpty()) put("onlyIf", p.onlyIf)
                    if (p.unless.isNotEmpty()) put("unless", p.unless)
                    if (p.waitMs > 0) put("waitMs", p.waitMs)
                    put("onFail", p.onFail.name)
                    p.target?.let { t ->
                        putJsonObject("target") {
                            put("viewId", t.viewId); put("role", t.role); put("label", t.label); put("hint", t.hint)
                            put("x", t.x); put("y", t.y); put("pick", t.pick.name); put("order", t.order)
                        }
                    }
                }
            }
        }
    }

    fun decode(text: String): Skill = fromJson(runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: throw InvalidSkill("el contenido no es una habilidad"))

    private fun fromJson(o: JsonObject): Skill = Skill(
        name = o.str("name").ifBlank { throw InvalidSkill("no tiene nombre") }, description = o.str("description"), category = o.str("category"), expect = o.str("expect"),
        maxSeconds = o.int("maxSeconds", 180), maxRunsPerDay = o.int("maxRunsPerDay", 0),
        apps = o.list("apps").map { AppRef(it.str("package"), it.str("label")) },
        variables = o.list("variables").map { Variable(it.str("name"), it.str("value"), pick(it.str("kind"), VariableKind.entries, "tipo de variable"), it.str("remember") != "false") },
        steps = o.list("steps").map { p ->
            SkillStep(
                kind = pick(p.str("kind"), StepKind.entries, "paso"), app = p.str("app"), text = p.str("text"), submit = p.str("submit") == "true", down = p.str("down") != "false",
                times = p.int("times", 1), expect = p.str("expect"), onlyIf = p.str("onlyIf"), unless = p.str("unless"), waitMs = p.int("waitMs", 0),
                onFail = pick(p.str("onFail").ifEmpty { "ASK" }, OnFail.entries, "tratamiento de errores"),
                target = (p["target"] as? JsonObject)?.let { t ->
                    Target(t.str("viewId"), t.str("role"), t.str("label"), t.str("hint"), t.int("x", 0), t.int("y", 0), pick(t.str("pick").ifEmpty { "ELEMENT" }, Pick.entries, "elección"), t.int("order", 0))
                },
            )
        },
    )

    /** Archivo para compartir. No lleva valores de variables, historial ni estadísticas: podrían ser datos personales. */
    fun export(s: Skill): String {
        val clean = toJson(s.copy(variables = s.variables.map { it.copy(value = "") }))
        return pretty.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("app", "NEXUS OS"); put("type", "habilidad"); put("version", 1); put("sha256", sum(clean)); put("skill", clean)
        })
    }

    /** La suma detecta archivos dañados o cambiados a medias. No demuestra quién lo hizo: por eso además se valida y se aprueba a mano. */
    fun import(text: String): Skill {
        if (text.length > MAX_BYTES) throw InvalidSkill("el archivo es demasiado grande")
        val o = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
        if (o == null || o.str("app") != "NEXUS OS" || o.str("type") != "habilidad") throw InvalidSkill("ese archivo no es una habilidad de NEXUS")
        if (o.int("version", 0) != 1) throw InvalidSkill("es de una versión de NEXUS que no conozco")
        val body = o["skill"] as? JsonObject ?: throw InvalidSkill("el archivo está incompleto")
        if (o.str("sha256") != sum(body)) throw InvalidSkill("el archivo está dañado o alguien lo modificó")
        return fromJson(body)
    }

    private fun sum(o: JsonObject) = MessageDigest.getInstance("SHA-256").digest(json.encodeToString(JsonObject.serializer(), o).toByteArray()).joinToString("") { "%02x".format(it) }
    private fun <T : Enum<T>> pick(name: String, all: List<T>, what: String): T = all.firstOrNull { it.name == name } ?: throw InvalidSkill("$what desconocido «${name.clip(20)}»")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.int(k: String, d: Int) = (this[k] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: d
    private fun JsonObject.list(k: String): List<JsonObject> = (this[k] as? JsonArray).orEmpty<JsonElement>().map { it as? JsonObject ?: throw InvalidSkill("lista «$k» mal formada") }
}
