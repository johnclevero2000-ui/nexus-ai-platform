package com.nexus.os.core.code

import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

enum class BotChannel(val label: String, val id: String, val detail: String, val risk: String, val needs: List<String>) {
    TELEGRAM("Telegram", "telegram", "La forma más sencilla. Oficial y gratuita; no necesita servidor público.", "", listOf("Crear el bot con @BotFather en Telegram y copiar su token", "Node.js en Termux, con el teléfono encendido y conectado mientras atiende")),
    WHATSAPP_CLOUD("WhatsApp oficial", "whatsapp-oficial", "La API de Meta para negocios. Meta puede cobrar por algunos mensajes.", "No atiende grupos y solo permite escribir libremente en las 24 horas siguientes al último mensaje de la persona.", listOf("Cuenta de Meta para negocios con WhatsApp y un número", "Un servidor con dirección https: Termux por sí solo no basta")),
    WHATSAPP_BAILEYS("WhatsApp con Baileys", "whatsapp-baileys", "Funciona como un dispositivo vinculado, también en grupos.", "No es oficial: WhatsApp puede bloquear el número. Usa uno que no sea el tuyo principal y nunca envíes mensajes masivos.", listOf("Un número de WhatsApp solo para el bot", "Node.js 20 o superior en Termux y descargar unos 30 MB de dependencias"));
}

/** Para qué sirve cada función, en el orden en que se enseñan. */
enum class BotUse(val label: String) { ANY("Para cualquier bot"), FUN("Juegos y participación"), GROUP("Grupos"), BUSINESS("Negocio") }

/** Funciones ya hechas: no gastan. Lo que no esté aquí lo programa la IA por partes. */
enum class BotFeature(val label: String, val detail: String, internal val commands: List<String> = emptyList(), val use: BotUse = BotUse.ANY, /** Sitios de internet que necesita. */ internal val hosts: List<String> = emptyList()) {
    LIST("Lista compartida", "Compras o pendientes, con botones para marcar", listOf("lista")),
    WEATHER("El clima", "De cualquier ciudad, con open-meteo.com: gratis para uso no comercial y sin clave", listOf("clima"), hosts = listOf("geocoding-api.open-meteo.com", "api.open-meteo.com")),
    DAILY("Mensaje de cada día", "A una hora fija, solo a quien lo active"),
    EXPENSE("Gastos", "Apuntarlos y ver el total del mes", listOf("gasto")),
    GAME("Juego: adivina el número", "Por turnos, con la mejor marca", listOf("juego"), BotUse.FUN),
    TRIVIA("Trivia", "Preguntas con opciones y puntos. Las cambias por las tuyas", listOf("trivia"), BotUse.FUN),
    POLL("Encuestas", "Con las encuestas propias del chat", listOf("encuesta"), BotUse.FUN),
    RAFFLE("Sorteos", "Apuntarse y sacar un ganador al azar", listOf("sorteo"), BotUse.FUN),
    CATALOG("Catálogo", "Productos con precio y búsqueda, con o sin tildes", listOf("catalogo"), BotUse.BUSINESS),
    ANSWERS("Respuestas fijas", "Contesta cuando el mensaje lleva una palabra que tú elijas", use = BotUse.BUSINESS),
    HOURS("Horario de atención", "Fuera de hora avisa de que está cerrado", use = BotUse.BUSINESS),
    REMINDERS("Recordatorios", "«/recordar 30 m comprar pan», solo en el chat de quien lo pide", listOf("recordar", "olvidar")),
    NOTES("Notas por chat", "Cada conversación guarda las suyas", listOf("nota")),
    FILES("Enviar archivos", "Solo los que pongas en la carpeta «archivos»", listOf("archivo")),
    WELCOME("Bienvenida en grupos", "Saluda a quien entra", use = BotUse.GROUP),
    MODERATION("Moderación de grupos", "Borra enlaces y palabras prohibidas y avisa. No expulsa a nadie", use = BotUse.GROUP),
    AI("Respuestas con IA", "Para preguntas abiertas. Gasta de una clave propia del bot, no la de NEXUS");

    /** Por qué no sirve en ese canal. Null: sí sirve. */
    fun blocked(c: BotChannel): String? = if (c == BotChannel.WHATSAPP_CLOUD && this in setOf(WELCOME, MODERATION)) "La API oficial de WhatsApp no atiende grupos" else if (c == BotChannel.WHATSAPP_CLOUD && this == POLL) "La API oficial de WhatsApp no tiene encuestas" else if (c == BotChannel.WHATSAPP_CLOUD && this == DAILY) "Meta no deja escribir pasadas 24 horas desde el último mensaje de la persona" else null
    fun note(c: BotChannel): String? = when { this == REMINDERS && c == BotChannel.WHATSAPP_CLOUD -> "Hasta 23 horas: Meta no deja escribir después"; this == AI -> "Necesita IA_URL, IA_CLAVE e IA_MODELO en el archivo .env"; this == MODERATION -> "El bot tiene que ser administrador del grupo"; else -> null }
}

data class BotAnswer(val words: List<String>, val reply: String)
data class BotProduct(val name: String, val price: Double, val about: String = "", val kind: String = "")

/** Lo que elegiste. Se guarda en el proyecto, sin claves, para poder volver a configurarlo. */
data class BotSpec(
    val name: String = "", val channel: BotChannel = BotChannel.TELEGRAM, val prefix: String = "/", val money: String = "S/",
    val welcome: String = "Hola {nombre}, soy {bot}. ¿En qué te ayudo?", val unknown: String = "No te entendí. Escribe {prefijo}ayuda para ver lo que sé hacer.", val features: Set<BotFeature> = emptySet(),
    /** Solo atiende a quien pongas en PERMITIDOS. */
    val private: Boolean = false,
    val answers: List<BotAnswer> = listOf(BotAnswer(listOf("horario", "hora", "abren"), "Atendemos de lunes a sábado, de 9:00 a 18:00.")), val products: List<BotProduct> = listOf(BotProduct("Producto de ejemplo", 10.0, "Cámbialo por el tuyo")),
    val days: Set<Int> = setOf(1, 2, 3, 4, 5, 6), val from: String = "09:00", val to: String = "18:00", val zone: String = "America/Lima", val closed: String = "Ahora estamos cerrados. Te respondemos en cuanto abramos.",
    val group: String = "Bienvenido, {nombre}.", val banned: List<String> = emptyList(), val links: Boolean = true,
    val ai: String = "Eres el asistente de atención de un negocio. Responde en español, en pocas frases. Si no sabes un dato, dilo y no lo inventes.", val aiDaily: Int = 50, val aiMemory: Boolean = true,
    /** Una función tuya: qué debe hacer, y un ejemplo que se convierte en prueba. */
    val custom: String = "", val sample: String = "", val expected: String = "",
    /** El mensaje de cada día: a qué hora y qué textos, uno distinto cada vez. */
    val dailyAt: String = "08:00", val daily: List<String> = listOf("Buenos días. Que tengas un gran día."),
    /** Lo que aprobaste tú: a qué sitios puede ir su código y qué claves puede usar. */
    val hosts: Set<String> = emptySet(), val keys: Set<String> = emptySet(),
) {
    val active get() = features.filter { it.blocked(channel) == null }.toSet()
}

object Bots {
    const val MANIFEST = "nexus-bot.json"; private const val VERSION = 1
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private fun asset(path: String) = (Bots::class.java.getResourceAsStream("/nexus-bot/$path") ?: fail("Falta la plantilla $path")).use { it.readBytes().decodeToString() }
    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun source(path: String) = cache.getOrPut(path) { asset(path) }

    /** Lo que impide crearlo. Vacío: se puede. */
    fun problems(s: BotSpec): List<String> = buildList {
        if (s.name.isBlank()) add("Ponle un nombre al bot"); if (s.prefix.isBlank() || s.prefix.length > 3 || s.prefix.any { it.isLetterOrDigit() || it.isWhitespace() }) add("El prefijo es un signo, como / o !")
        if (s.channel == BotChannel.TELEGRAM && s.prefix != "/") add("En Telegram los comandos empiezan por /")
        s.features.forEach { f -> f.blocked(s.channel)?.let { add("${f.label}: $it") } }
        val a = s.active; if (BotFeature.HOURS in a) { val t = Regex("([01]\\d|2[0-3]):[0-5]\\d"); if (!t.matches(s.from) || !t.matches(s.to)) add("El horario se escribe así: 09:00") else if (s.from >= s.to) add("La hora de cierre va después de la de apertura"); if (s.days.isEmpty()) add("Elige al menos un día de atención"); if (runCatching { java.time.ZoneId.of(s.zone) }.isFailure) add("La zona horaria no existe") }
        if (BotFeature.DAILY in a) { if (!Regex("([01]\\d|2[0-3]):[0-5]\\d").matches(s.dailyAt)) add("La hora del mensaje diario se escribe así: 08:00"); if (s.daily.all(String::isBlank)) add("Escribe al menos un mensaje diario"); if (runCatching { java.time.ZoneId.of(s.zone) }.isFailure) add("La zona horaria no existe") }
        if (BotFeature.ANSWERS in a && s.answers.any { it.words.none(String::isNotBlank) || it.reply.isBlank() }) add("Cada respuesta fija necesita al menos una palabra y un texto"); if (BotFeature.CATALOG in a && s.products.any { it.name.isBlank() || it.price < 0 || it.price.isNaN() }) add("Cada producto necesita nombre y precio")
        if (listOf(s.name, s.welcome, s.unknown, s.closed, s.group, s.ai, s.custom, s.sample, s.expected).plus(s.answers.map { it.reply }).plus(s.daily).any { CodeRedactor.redact(it) != it }) add("Hay algo que parece una clave. Las claves van solo en el archivo .env del bot")
    }

    /** Los sitios que puede usar: los aprobados y los de las funciones elegidas. */
    fun hosts(s: BotSpec): Set<String> = s.active.flatMap { it.hosts }.toSet() + s.hosts
    const val EXAMPLES = "ejemplos/internet.json"

    private fun commands(s: BotSpec) = listOf("inicio", "ayuda") + BotFeature.entries.filter { it in s.active }.flatMap { it.commands } + "estado"

    /** Todos los archivos del bot. No gasta: sale de plantillas probadas. */
    fun files(s: BotSpec): Map<String, String> {
        problems(s).let { if (it.isNotEmpty()) fail(it.joinToString(". ")) }; val f = s.active; val out = LinkedHashMap<String, String>()
        for (p in listOf("index.js", "src/nucleo.js", "src/respuestas.js", "src/web.js", "src/comandos/avisos.js", "src/tareas/propias.js", "src/entorno.js", "src/memoria.js", "src/almacen.js", "src/texto.js", "src/personalizada.js", "src/comandos/propios.js", "src/canales/enviar.js", "src/canales/${s.channel.id}.js")) out[p] = source(p)
        commands(s).forEach { out["src/comandos/$it.js"] = source("src/comandos/$it.js") }; if (BotFeature.AI in f) out["src/ia.js"] = source("src/ia.js")
        out["src/comandos/index.js"] = "'use strict';\n// Comandos elegidos en NEXUS. Los tuyos van en propios.js.\nmodule.exports = [\n" + commands(s).joinToString("") { "  require('./$it.js'),\n" } + "];\n"
        val tasks = if (BotFeature.DAILY in f) listOf("diario") else emptyList(); tasks.forEach { out["src/tareas/$it.js"] = source("src/tareas/$it.js") }
        out["src/tareas/index.js"] = "'use strict';\n// Tareas elegidas en NEXUS. Las tuyas van en propias.js.\nmodule.exports = [${tasks.joinToString { "require('./$it.js')" }}];\n"
        out[Permits.FILE] = Permits.text(hosts(s), s.keys); out[EXAMPLES] = if (BotFeature.WEATHER in f) source(EXAMPLES) else "{}\n"; out["pruebas/ayuda.js"] = source("pruebas/ayuda.js")
        if (BotFeature.DAILY in f) out["datos/diario.json"] = text(JsonArray(s.daily.filter(String::isNotBlank).map { JsonPrimitive(it.trim()) })); if (BotFeature.TRIVIA in f) out["datos/trivia.json"] = source("datos/trivia.json")
        out["configuracion.json"] = text(config(s)); if (BotFeature.CATALOG in f) out["datos/catalogo.json"] = text(JsonArray(s.products.map { p -> obj("nombre" to p.name.trim(), "precio" to p.price, "descripcion" to p.about.trim(), "categoria" to p.kind.trim()) }))
        if (BotFeature.FILES in f) out["archivos/ejemplo.txt"] = "Este es un archivo de ejemplo. Cámbialo por los tuyos y apúntalos en configuracion.json, en «archivos».\n"
        out["package.json"] = text(JsonObject(LinkedHashMap<String, kotlinx.serialization.json.JsonElement>().apply { put("name", JsonPrimitive(Templates.slug(s.name))); put("version", JsonPrimitive("1.0.0")); put("private", JsonPrimitive(true)); put("main", JsonPrimitive("index.js")); put("engines", obj("node" to ">=20.3")); put("scripts", obj("start" to "node index.js", "test" to "node --test")); if (s.channel == BotChannel.WHATSAPP_BAILEYS) put("dependencies", obj("@whiskeysockets/baileys" to "7.4.0")) }))
        out["pruebas/nucleo.test.js"] = tests(s); if (s.sample.isNotBlank() && s.expected.isNotBlank()) out["pruebas/personalizada.test.js"] = customTest(s)
        out[".env.example"] = env(s); out[".gitignore"] = "node_modules/\n.env\nmemoria/\nsesion/\n"; out["README.md"] = readme(s); out[Cloud.NODE.path] = Cloud.NODE.content
        return out
    }

    /** La ficha del bot con la huella de cada archivo generado: así se sabe cuáles cambiaste tú. */
    fun manifest(s: BotSpec, files: Map<String, String>): String = text(JsonObject(linkedMapOf("version" to JsonPrimitive(VERSION), "bot" to encode(s), "archivos" to JsonObject(files.entries.associate { it.key to JsonPrimitive(Hash.of(it.value).take(16)) }))))
    fun create(s: BotSpec): Map<String, String> = files(s).let { it + (MANIFEST to manifest(s, it)) }
    fun read(manifest: String): BotSpec? = runCatching { json.parseToJsonElement(manifest).jsonObject["bot"]?.jsonObject?.let(::decode) }.getOrNull()

    class Update(val changes: List<FileChange>, /** Los que editaste: se quedan como están. */ val kept: List<String>)
    /** Qué habría que cambiar para pasar a [s]. Lo que editaste a mano o con la IA no se toca. */
    fun update(s: BotSpec, current: (String) -> String?): Update {
        val old = current(MANIFEST)?.let { runCatching { json.parseToJsonElement(it).jsonObject["archivos"]?.jsonObject }.getOrNull() }.orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }
        val want = files(s); val out = ArrayList<FileChange>(); val kept = ArrayList<String>(); val marks = LinkedHashMap<String, String>()
        for ((p, t) in want) { val now = current(p); val mine = now != null && old[p] != Hash.of(now).take(16)
            if (now == t) { marks[p] = Hash.of(t).take(16); continue }; if (now == null && p in old) { kept += p; marks[p] = old.getValue(p); continue }
            if (mine) { kept += p; old[p]?.let { marks[p] = it } } else { out += FileChange(p, now, t); marks[p] = Hash.of(t).take(16) } }
        // Lo que ya no hace falta se quita solo si nadie lo cambió.
        for ((p, h) in old) if (p !in want) { val now = current(p) ?: continue; if (Hash.of(now).take(16) == h) out += FileChange(p, now, null) else kept += p }
        val m = text(JsonObject(linkedMapOf("version" to JsonPrimitive(VERSION), "bot" to encode(s), "archivos" to JsonObject(marks.mapValues { JsonPrimitive(it.value) })))); val before = current(MANIFEST); if (before != m) out += FileChange(MANIFEST, before, m)
        return Update(out, kept)
    }

    // --- Piezas ---

    private fun text(e: kotlinx.serialization.json.JsonElement) = json.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), e) + "\n"
    private fun value(v: Any?): kotlinx.serialization.json.JsonElement = when (v) { null -> kotlinx.serialization.json.JsonNull; is kotlinx.serialization.json.JsonElement -> v; is Double -> if (v == Math.rint(v) && Math.abs(v) < 1e12) JsonPrimitive(v.toLong()) else JsonPrimitive(v); is Number -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); is Collection<*> -> JsonArray(v.map(::value)); else -> JsonPrimitive(v.toString()) }
    private fun obj(vararg p: Pair<String, Any?>) = JsonObject(LinkedHashMap<String, kotlinx.serialization.json.JsonElement>().apply { p.forEach { put(it.first, value(it.second)) } })

    private fun config(s: BotSpec): JsonObject { val f = s.active; return obj("nombre" to s.name.trim(), "canal" to s.channel.id, "prefijo" to s.prefix, "moneda" to s.money, "bienvenida" to s.welcome.trim(), "noEntiendo" to s.unknown.trim(), "bienvenidaGrupo" to if (BotFeature.WELCOME in f) s.group.trim() else "", "soloAutorizados" to s.private,
        "respuestas" to if (BotFeature.ANSWERS in f) s.answers.map { obj("palabras" to it.words.map(String::trim).filter(String::isNotEmpty), "respuesta" to it.reply.trim()) } else emptyList<Any>(),
        "horario" to obj("activo" to (BotFeature.HOURS in f), "zona" to s.zone, "dias" to s.days.sorted(), "desde" to s.from, "hasta" to s.to, "mensaje" to s.closed.trim()),
        "moderacion" to obj("activa" to (BotFeature.MODERATION in f), "palabras" to s.banned, "enlaces" to s.links, "avisos" to 3), "recordatorioMaximoHoras" to if (s.channel == BotChannel.WHATSAPP_CLOUD) 23 else 720,
        "tareas" to if (BotFeature.DAILY in f) obj("diario" to s.dailyAt) else JsonObject(emptyMap()),
        "archivos" to if (BotFeature.FILES in f) listOf(obj("nombre" to "ejemplo", "ruta" to "archivos/ejemplo.txt")) else emptyList<Any>(),
        "ia" to obj("activa" to (BotFeature.AI in f), "instrucciones" to s.ai.trim(), "maximoDiario" to s.aiDaily, "memoria" to s.aiMemory)) }

    private fun js(t: String) = JsonPrimitive(t).toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    private fun tests(s: BotSpec): String { val f = s.active; val b = StringBuilder("'use strict';\n// Pruebas sin conexión: no usan tu cuenta ni envían nada.\nconst test = require('node:test');\nconst assert = require('node:assert');\nconst { bot, decir, AHORA, config } = require('./ayuda.js');\n")
        fun t(name: String, body: String) { b.append("\ntest('$name', async () => {\n$body});\n") }; val p = s.prefix
        t("inicio saluda y ayuda enumera los comandos", "  const b = bot();\n  assert.ok((await decir(b, ${js(p + "inicio")})).includes('ayuda'));\n  const ayuda = await decir(b, ${js(p + "ayuda")});\n" + commands(s).filter { it != "estado" }.joinToString("") { "  assert.ok(ayuda.includes(${js(p + it)}));\n" })
        t("un comando desconocido no se queda en silencio", "  assert.ok((await decir(bot(), ${js(p + "inventado")})).includes('No conozco'));\n")
        t("el resumen es solo para quien administra", "  assert.ok((await decir(bot(), ${js(p + "estado")})).includes('solo para'));\n  assert.ok((await decir(bot(), ${js(p + "estado")}, { autor: '1' })).includes('Mensajes'));\n")
        t("solo atiende a quien autorizaste, si lo activas", "  const b = bot({ soloAutorizados: true });\n  assert.strictEqual(await decir(b, ${js(p + "ayuda")}, { chat: '8', autor: '8' }), '');\n  assert.ok((await decir(b, ${js(p + "ayuda")})).length > 0);\n")
        if (BotFeature.ANSWERS in f && s.answers.isNotEmpty()) t("respuestas fijas", "  for (const r of config.respuestas) {\n    const dicho = await decir(bot(), r.palabras[0]);\n    assert.ok(dicho.length > 0);\n  }\n")
        if (BotFeature.CATALOG in f) t("busca en el catálogo con y sin tilde", "  const productos = require('../datos/catalogo.json');\n  if (!productos.length) return;\n  const nombre = productos[0].nombre;\n  const sinTilde = nombre.normalize('NFD').replace(/[\\u0300-\\u036f]/g, '').toUpperCase();\n  assert.ok((await decir(bot(), ${js(p + "catalogo ")} + nombre)).includes(nombre));\n  assert.ok((await decir(bot(), ${js(p + "catalogo ")} + sinTilde)).includes(nombre));\n")
        if (BotFeature.HOURS in f) t("fuera de horario avisa una sola vez por hora", "  const b = bot({ horario: Object.assign({}, config.horario, { dias: [] }) });\n  assert.ok((await decir(b, 'consulta')).includes(config.horario.mensaje.split('{')[0]));\n  assert.ok(!(await decir(b, 'consulta')).includes(config.horario.mensaje.split('{')[0]));\n")
        if (BotFeature.REMINDERS in f) t("un recordatorio llega una sola vez y a su chat", "  const b = bot();\n  assert.ok((await decir(b, ${js(p + "recordar 10 m comprar pan")})).includes('10 min'));\n  assert.strictEqual(b.pendientes(AHORA).length, 0);\n  const listos = b.pendientes(AHORA + 10 * 60000);\n  assert.strictEqual(listos[0].chat, '7');\n  assert.ok(listos[0].respuestas[0].texto.includes('comprar pan'));\n  assert.strictEqual(b.pendientes(AHORA + 10 * 60000).length, 0);\n")
        if (BotFeature.NOTES in f) t("cada chat ve solo sus notas", "  const b = bot();\n  await decir(b, ${js(p + "nota leche")});\n  assert.ok((await decir(b, ${js(p + "nota")})).includes('leche'));\n  assert.ok(!(await decir(b, ${js(p + "nota")}, { chat: '9' })).includes('leche'));\n")
        if (BotFeature.FILES in f) t("envía el archivo, no un enlace", "  const a = config.archivos[0];\n  const r = await bot().recibir({ chat: '7', autor: '7', texto: ${js(p + "archivo ")} + a.nombre, ahora: AHORA });\n  assert.strictEqual(r[0].tipo, 'archivo');\n  assert.strictEqual(r[0].ruta, a.ruta);\n")
        if (BotFeature.MODERATION in f) t("en grupos borra enlaces, salvo a los administradores", "  const r = await decir(bot({ moderacion: Object.assign({}, config.moderacion, { enlaces: true }) }), 'mira www.ejemplo.com', { grupo: true });\n  assert.ok(r.startsWith('borrar'));\n  assert.strictEqual(await decir(bot(), 'mira www.ejemplo.com', { grupo: true, admin: true }), '');\n")
        if (BotFeature.WELCOME in f) t("saluda a quien entra al grupo", "  assert.ok((await decir(bot(), '', { grupo: true, nuevos: ['Luis'] })).length > 0);\n")
        if (BotFeature.LIST in f) t("la lista añade, marca y vacía", "  const b = bot();\n  assert.ok((await decir(b, ${js(p + "lista pan, leche")})).includes('⬜ leche'));\n  assert.ok((await decir(b, ${js(p + "lista hecho pan")})).includes('✅ pan'));\n  await decir(b, ${js(p + "lista vaciar")});\n  assert.ok((await decir(b, ${js(p + "lista")})).includes('vacía'));\n")
        if (BotFeature.EXPENSE in f) t("suma los gastos del mes", "  const b = bot();\n  await decir(b, ${js(p + "gasto 12.50 almuerzo")});\n  assert.ok((await decir(b, ${js(p + "gasto 7,50 taxi")})).includes('20.00'));\n  assert.ok(!(await decir(b, ${js(p + "gasto")}, { chat: '9' })).includes('taxi'));\n")
        if (BotFeature.GAME in f) t("el juego sigue hasta acertar", "  const b = bot();\n  await decir(b, ${js(p + "juego")});\n  let desde = 1;\n  let hasta = 100;\n  for (let i = 0; i < 8; i += 1) {\n    const n = Math.floor((desde + hasta) / 2);\n    const r = await decir(b, String(n));\n    if (r.includes('🎉')) return;\n    if (r.includes('alto')) desde = n + 1;\n    else hasta = n - 1;\n  }\n  assert.ok(false, 'no acertó');\n")
        if (BotFeature.TRIVIA in f) t("la trivia pregunta y cuenta puntos", "  const b = bot();\n  const preguntas = require('../datos/trivia.json');\n  const r = (await b.recibir({ chat: '7', autor: '7', nombre: 'Ana', texto: ${js(p + "trivia")}, ahora: AHORA }))[0];\n  const q = preguntas.find((x) => r.texto.includes(x.pregunta));\n  assert.ok((await decir(b, r.botones[q.correcta].valor)).includes('Correcto'));\n  assert.ok((await decir(b, ${js(p + "trivia puntos")})).includes('Ana: 1'));\n")
        if (BotFeature.POLL in f) t("crea una encuesta", "  const r = (await bot().recibir({ chat: '7', autor: '7', texto: ${js(p + "encuesta ¿Cuándo? | Sábado | Domingo")}, ahora: AHORA }))[0];\n  assert.strictEqual(r.tipo, 'encuesta');\n  assert.strictEqual(r.opciones.length, 2);\n")
        if (BotFeature.RAFFLE in f) t("el sorteo elige entre quienes entran", "  const b = bot();\n  await decir(b, ${js(p + "sorteo")});\n  await decir(b, ${js(p + "sorteo entrar")}, { autor: '8', nombre: 'Luis' });\n  assert.ok((await decir(b, ${js(p + "sorteo sacar")})).includes('Luis'));\n")
        if (BotFeature.WEATHER in f) t("da el clima con datos de ejemplo", "  assert.ok((await decir(bot(), ${js(p + "clima Arequipa")})).includes('°'));\n")
        if (BotFeature.DAILY in f) t("el mensaje diario llega una vez y solo a quien lo activó", "  const b = bot({ tareas: { diario: '12:00' } });\n  await b.programadas(AHORA - 86400000);\n  await decir(b, ${js(p + "avisos diario")});\n  const r = await b.programadas(AHORA);\n  assert.strictEqual(r.length, 1);\n  assert.strictEqual(r[0].chat, '7');\n  assert.strictEqual((await b.programadas(AHORA + 60000)).length, 0);\n")
        return b.toString() }
    private fun customTest(s: BotSpec) = "'use strict';\n// La prueba de tu función, con el ejemplo que escribiste.\nconst test = require('node:test');\nconst assert = require('node:assert');\nconst { bot, AHORA } = require('./ayuda.js');\nconst { limpio } = require('../src/texto.js');\n\ntest('tu función responde como en el ejemplo', async () => {\n  const r = await bot({ horario: { activo: false } }).recibir({ chat: '7', autor: '7', nombre: 'Ana', texto: ${js(s.sample.trim())}, ahora: AHORA });\n  const dicho = limpio(r.map((x) => x.texto || '').join(' '));\n  assert.ok(dicho.includes(limpio(${js(s.expected.trim())})), 'Respondió: ' + dicho);\n});\n"

    private fun env(s: BotSpec) = buildString {
        append("# Copia este archivo como .env y complétalo ahí. El archivo .env no se sube ni se comparte.\n")
        when (s.channel) { BotChannel.TELEGRAM -> append("# Te lo da @BotFather en Telegram\nTELEGRAM_TOKEN=\n"); BotChannel.WHATSAPP_CLOUD -> append("# Panel de Meta: WhatsApp, configuración de la API\nWHATSAPP_TOKEN=\nWHATSAPP_NUMERO_ID=\n# Panel de Meta: configuración básica, clave secreta de la aplicación\nWHATSAPP_CLAVE_APP=\n# Una palabra que tú inventas y repites en la configuración del webhook\nWHATSAPP_VERIFICACION=\nWHATSAPP_VERSION=v27.0\nPUERTO=3000\n"); BotChannel.WHATSAPP_BAILEYS -> append("# El número del bot con código de país, solo cifras. Ejemplo: 51 y los nueve dígitos\nNUMERO_DEL_BOT=\n") }
        append("# Quién puede usar los comandos de administración, separados por comas\nADMINISTRADORES=\n"); if (s.private) append("# A quién atiende el bot, separados por comas\nPERMITIDOS=\n"); if (BotFeature.AI in s.active) append("# Servicio de IA compatible con /chat/completions, con una clave solo para este bot y su propio límite de gasto\nIA_URL=\nIA_CLAVE=\nIA_MODELO=\n"); if (s.keys.isNotEmpty()) append("# Claves de los servicios que usan tus funciones. Te las da cada servicio\n" + s.keys.sorted().joinToString("") { "$it=\n" }) }

    private fun readme(s: BotSpec) = buildString {
        append("# ${s.name.trim()}\n\nBot de ${s.channel.label} hecho con NEXUS. ${s.channel.detail}\n"); if (s.channel.risk.isNotEmpty()) append("\n**Ten en cuenta:** ${s.channel.risk}\n"); append("\n## Antes de empezar\n\n"); s.channel.needs.forEach { append("- $it\n") }
        append("\n## Ponerlo en marcha en Termux\n\n1. `pkg upgrade -y` y `pkg install -y nodejs-lts`\n2. Entra en la carpeta del bot\n3. `cp .env.example .env` y `nano .env` para escribir tus datos\n"); var n = 4; if (s.channel == BotChannel.WHATSAPP_BAILEYS) append("${n++}. `npm install`\n"); append("${n++}. `node index.js`\n"); if (s.channel == BotChannel.WHATSAPP_BAILEYS) append("${n++}. Escribe en el WhatsApp del bot el código que aparece\n")
        append("\nPara detenerlo: **Ctrl + C**. Android puede cerrar Termux: escribe `termux-wake-lock` antes de arrancarlo.\n")
        if (s.channel == BotChannel.WHATSAPP_CLOUD) append("\nMeta tiene que poder llegar a `https://tu-direccion/webhook`. En el panel de Meta, configura ahí el webhook con tu palabra de WHATSAPP_VERIFICACION y suscríbete a `messages`.\n")
        if (s.channel == BotChannel.TELEGRAM) append("\nEn los grupos, Telegram solo le pasa los comandos. Para que lea todos los mensajes, escribe `/setprivacy` a @BotFather y elige Disable, o hazlo administrador.\n")
        append("\n## Comandos\n\n"); commands(s).forEach { append("- `${s.prefix}$it`\n") }; append("- `${s.prefix}avisos`, si hay mensajes automáticos\n"); append("\n## Cambiarlo\n\n- `configuracion.json`: textos, horario y respuestas\n"); if (BotFeature.CATALOG in s.active) append("- `datos/catalogo.json`: productos y precios\n")
        append("- `src/comandos/propios.js`: tus comandos\n- `src/personalizada.js`: lo que responde a los mensajes que no son comandos\n- `src/tareas/propias.js`: lo que hace solo, a una hora o cada cierto tiempo\n- `${Permits.FILE}`: sitios de internet y claves que puede usar tu código. Se cambia en NEXUS, en Construir\n- `src/nucleo.js`: el orden en que decide qué responder\n\n## Probarlo sin cuenta\n\n`npm test`, o el simulador de NEXUS CODE.\n\nNo subas ni compartas `.env`, `memoria/` ni `sesion/`.\n") }

    private fun encode(s: BotSpec) = obj("nombre" to s.name, "canal" to s.channel.name, "prefijo" to s.prefix, "moneda" to s.money, "bienvenida" to s.welcome, "noEntiendo" to s.unknown, "funciones" to s.features.map { it.name }, "privado" to s.private,
        "respuestas" to s.answers.map { obj("palabras" to it.words, "respuesta" to it.reply) }, "productos" to s.products.map { obj("nombre" to it.name, "precio" to it.price, "descripcion" to it.about, "categoria" to it.kind) }, "dias" to s.days.sorted(), "desde" to s.from, "hasta" to s.to, "zona" to s.zone, "cerrado" to s.closed,
        "grupo" to s.group, "prohibidas" to s.banned, "enlaces" to s.links, "ia" to s.ai, "iaDiario" to s.aiDaily, "iaMemoria" to s.aiMemory, "propia" to s.custom, "ejemplo" to s.sample, "esperado" to s.expected, "diarioHora" to s.dailyAt, "diario" to s.daily, "internet" to s.hosts.sorted(), "claves" to s.keys.sorted())
    private fun decode(o: JsonObject): BotSpec { val d = BotSpec()
        fun p(k: String, x: JsonObject = o) = x[k] as? JsonPrimitive
        fun str(k: String, or: String, x: JsonObject = o) = p(k, x)?.contentOrNull ?: or
        fun list(k: String, x: JsonObject = o) = (x[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        fun objects(k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject }
        return BotSpec(str("nombre", ""), BotChannel.entries.firstOrNull { it.name == str("canal", "") } ?: d.channel, str("prefijo", d.prefix), str("moneda", d.money), str("bienvenida", d.welcome), str("noEntiendo", d.unknown), list("funciones")?.mapNotNull { n -> BotFeature.entries.firstOrNull { it.name == n } }?.toSet() ?: d.features, p("privado")?.booleanOrNull ?: false,
            objects("respuestas")?.map { BotAnswer(list("palabras", it).orEmpty(), str("respuesta", "", it)) } ?: d.answers, objects("productos")?.map { BotProduct(str("nombre", "", it), p("precio", it)?.doubleOrNull ?: 0.0, str("descripcion", "", it), str("categoria", "", it)) } ?: d.products,
            (o["dias"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull?.takeIf { n -> n in 0..6 } }?.toSet() ?: d.days, str("desde", d.from), str("hasta", d.to), str("zona", d.zone), str("cerrado", d.closed), str("grupo", d.group), list("prohibidas") ?: d.banned, p("enlaces")?.booleanOrNull ?: true, str("ia", d.ai), p("iaDiario")?.intOrNull?.coerceIn(1, 1_000) ?: d.aiDaily, p("iaMemoria")?.booleanOrNull ?: true, str("propia", ""), str("ejemplo", ""), str("esperado", ""),
            str("diarioHora", d.dailyAt), list("diario") ?: d.daily, list("internet")?.mapNotNull(Permits::host)?.toSet().orEmpty(), list("claves")?.mapNotNull(Permits::key)?.toSet().orEmpty()) }
    /** El borrador del asistente, para no perderlo al girar o cerrar. */
    fun draft(s: BotSpec): String = encode(s).toString()
    fun draft(t: String): BotSpec? = runCatching { decode(json.parseToJsonElement(t).jsonObject) }.getOrNull()

    /** El ejemplo que escribiste, como prueba que tiene que pasar. */
    fun goal(s: BotSpec): String = "Programa lo que pide este bot: ${s.custom.trim()}" + (if (s.sample.isBlank()) "" else "\nEjemplo. Mensaje: «${s.sample.trim()}». La respuesta debe incluir: «${s.expected.trim()}». Ya hay una prueba en pruebas/personalizada.test.js: no la cambies, haz que pase.")

    /** Lo que puede usar quien programa el bot. Corto: viaja en cada consulta. */
    const val GUIDE = "Es un bot de mensajería en Node.js. Cada comando nuevo va en su archivo, src/comandos/NOMBRE.js, y se añade a la lista de src/comandos/propios.js: module.exports = { nombre, alias: [], uso: '', descripcion, async ejecutar(m, c) {}, continuar(m, c) {} }. " +
        "Lo que responde a mensajes que no son comandos va en src/personalizada.js (o en escuchar(m, c) de un comando; enGrupos: true para leer los grupos). Lo que hace solo va en src/tareas/NOMBRE.js y en la lista de src/tareas/propias.js: { nombre, descripcion, hora: '08:00' o cada: minutos, dias: [1], async ejecutar(c, chat) {} }; lo recibe quien lo activa con /avisos. " +
        "m: { chat, autor, nombre, texto, grupo, admin, ahora, tipo, adjunto: { tipo, nombre, mime, bajar() }, ubicacion: { lat, lon }, citado }. " +
        "c: args; almacen.leer(clave, porDefecto) y almacen.guardar(clave, valor); await web.json/texto/datos(url, { metodo, cabeceras, cuerpo }); clave('NOMBRE_CLAVE'); await ia(pregunta, instrucciones); esperar() para que el próximo mensaje de esa persona vaya a continuar(), dejar(); reloj() da { hora, fecha, dia }; config. " +
        "Se responde con un texto, una lista, o { tipo: 'texto', texto, botones: [{ texto, valor: '/comando x' }] }, { tipo: 'foto'|'video'|'audio'|'voz'|'sticker'|'archivo', url | ruta: 'archivos/x' | datos, nombre, pie }, { tipo: 'encuesta', pregunta, opciones }, { tipo: 'ubicacion', lat, lon }. Pulsar un botón equivale a escribir su valor. " +
        "Internet solo con c.web y solo en los sitios de permisos.json; no uses fetch. En src no uses módulos de Node salvo que la tarea lo exija. Por cada dirección que uses añade una respuesta realista en ejemplos/internet.json (dirección sin parámetros: respuesta): las pruebas y el simulador la usan. Si falta un permiso, termina lo demás y escribe en «pending» exactamente «Necesita internet: sitio.com» o «Necesita clave: NOMBRE_CLAVE». " +
        "No cambies permisos.json, $MANIFEST, src/nucleo.js, src/canales ni .env; no escribas claves. El bot no escribe a quien no le habló o no activó un aviso. Añade pruebas en pruebas/NOMBRE.test.js con const test = require('node:test'), assert = require('node:assert') y { bot, decir, AHORA } = require('./ayuda.js'): await decir(bot(), '/comando x') devuelve el texto. Se ejecutan solas al terminar."
    /** Para los bots hechos antes de la 0.9.130, mientras no se actualicen. */
    const val OLD_GUIDE = "Es un bot de mensajería en Node.js sin dependencias en su núcleo. Lo nuevo va en src/personalizada.js, o como comando en src/comandos con la forma { nombre, alias, uso, descripcion, ejecutar(m, c) } y añadido a src/comandos/propios.js. Para recordar datos usa c.almacen.leer y c.almacen.guardar. No uses módulos de Node ni internet. No toques $MANIFEST, .env ni sesion/, no escribas claves. Añade pruebas en pruebas/ con node:test."
    fun guide(files: Collection<String>) = if ("src/web.js" in files) GUIDE else OLD_GUIDE

    /** ¿Se puede simular? Hace falta nuestro núcleo, o uno que se use igual. */
    fun simulable(files: Collection<String>) = "src/nucleo.js" in files && "configuracion.json" in files && "src/memoria.js" in files
    /** Lo que se puede dejar hecho sin gastar, según la idea. El resto lo hace la IA por partes. */
    fun named(idea: String): BotSpec { val t = idea.fold(); val f = linkedSetOf<BotFeature>()
        fun has(r: String) = Regex("\\b(?:$r)").containsMatchIn(t)
        if (has("catalogo|producto|tienda|vend")) { f += BotFeature.CATALOG; f += BotFeature.ANSWERS }; if (has("recordatorio|recorda|recuerd")) f += BotFeature.REMINDERS; if (has("notas?\\b|apunt")) f += BotFeature.NOTES; if (has("horario de atencion|atencion al cliente")) { f += BotFeature.HOURS; f += BotFeature.ANSWERS }; if (has("moder[ae]|administr\\w+ (?:un |mi |el )?grupo")) { f += BotFeature.MODERATION; f += BotFeature.WELCOME }
        if (has("clima|pronostico|va a llover")) f += BotFeature.WEATHER; if (has("trivia|quiz|preguntas y respuestas")) f += BotFeature.TRIVIA; if (has("encuesta|votacion")) f += BotFeature.POLL; if (has("sorteo|rifa")) f += BotFeature.RAFFLE; if (has("gastos?\\b|presupuesto")) f += BotFeature.EXPENSE; if (has("lista de (?:compras|tareas|pendientes)")) f += BotFeature.LIST; if (has("ia\\b|inteligen|conversa")) f += BotFeature.AI
        return BotSpec(channel = if (has("whatsapp|wasap")) BotChannel.WHATSAPP_BAILEYS else BotChannel.TELEGRAM, features = f) }
}
