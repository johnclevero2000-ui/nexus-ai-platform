package com.nexus.os.data

import android.content.Context
import android.net.Uri
import com.nexus.os.automation.Reminders
import com.nexus.os.automation.Routines
import com.nexus.os.radar.RadarBackup
import com.nexus.os.core.skill.LearningPolicy
import com.nexus.os.core.skill.SkillCodec
import com.nexus.os.core.skill.SkillValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Copia en un archivo que elige el usuario. Nunca incluye la clave de OpenUncensored. */
class Backup(private val context: Context, private val dao: NexusDao, private val settings: SettingsStore, private val routines: Routines, private val reminders: Reminders, private val radar: () -> RadarBackup, private val agents: () -> AgentDao, private val policy: () -> LearningPolicy) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    suspend fun export(to: Uri): String = withContext(Dispatchers.IO) {
        val memories = dao.allMemories()
        val conversations = dao.allConversations()
        val messages = dao.allMessages().groupBy { it.conversationId }
        val routineList = dao.allRoutines()
        val pending = dao.pendingRemindersNow()
        val skills = dao.allSkills()
        val radarData = radar().export()
        val agentProjects = agents().allProjects()
        val agentMemories = agents().allMemories().groupBy { it.projectId }
        val s = settings.value
        val body = buildJsonObject {
            put("app", "NEXUS OS"); put("version", 1); put("createdAt", System.currentTimeMillis())
            putJsonObject("settings") {
                put("dailyUsd", s.dailyUsd); put("monthlyUsd", s.monthlyUsd); put("saver", s.saver); put("cacheEnabled", s.cacheEnabled); put("bubble", s.bubble)
                put("speakReplies", s.speakReplies); put("autoMemory", s.autoMemory); put("agentMaxSteps", s.agentMaxSteps); put("calm", s.calm); put("teachButton", s.teachButton)
                putJsonArray("askWords") { s.askWords.forEach { add(JsonPrimitive(it)) } }; putJsonArray("askApps") { s.askApps.forEach { add(JsonPrimitive(it)) } }
                putJsonArray("blockedPackages") { s.blockedPackages.forEach { add(JsonPrimitive(it)) } }
            }
            putJsonArray("memories") { memories.forEach { m -> addJsonObject { put("text", m.text); put("at", m.createdAt) } } }
            putJsonArray("routines") { routineList.forEach { r -> addJsonObject { put("name", r.name); put("minute", r.minuteOfDay); put("days", r.days); put("commands", r.commands); put("enabled", r.enabled) } } }
            putJsonArray("skills") { skills.forEach { s -> addJsonObject { put("name", s.name); put("json", s.json) } } }
            putJsonArray("reminders") { pending.forEach { r -> addJsonObject { put("text", r.text); put("at", r.at) } } }
            put("radar", radarData)
            // Lo compartido y los permisos no viajan: al recuperar, cada recuerdo vuelve a ser privado.
            putJsonArray("agents") { agentProjects.forEach { p -> addJsonObject { put("name", p.name); putJsonArray("memories") { agentMemories[p.id].orEmpty().forEach { m -> addJsonObject { put("agent", m.agent); put("text", m.text); put("pinned", m.pinned); put("at", m.at) } } } } } }
            putJsonArray("conversations") {
                conversations.forEach { c ->
                    addJsonObject {
                        put("title", c.title); put("at", c.updatedAt)
                        putJsonArray("messages") { messages[c.id].orEmpty().forEach { m -> addJsonObject { put("role", m.role); put("text", m.text); put("at", m.createdAt); put("source", m.source) } } }
                    }
                }
            }
        }
        (context.contentResolver.openOutputStream(to, "wt") ?: error("No se pudo escribir el archivo")).use { it.write(json.encodeToString(JsonObject.serializer(), body).toByteArray()) }
        "Guardado: ${memories.size} recuerdos, ${conversations.size} conversaciones, ${routineList.size} rutinas, ${skills.size} habilidades, ${pending.size} recordatorios y el radar."
    }

    /** Añade lo que falte sin borrar nada. Repetir la importación no duplica recuerdos, rutinas, recordatorios ni conversaciones. */
    suspend fun import(from: Uri): String = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(from)?.use { it.readBytes().decodeToString() } ?: error("No se pudo abrir el archivo")
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()?.takeIf { it.str("app") == "NEXUS OS" } ?: error("Ese archivo no es una copia de NEXUS OS")

        (root["settings"] as? JsonObject)?.let { o ->
            settings.update { s ->
                s.copy(
                    dailyUsd = o.str("dailyUsd")?.toDoubleOrNull()?.takeIf { it in 0.0..10_000.0 } ?: s.dailyUsd,
                    monthlyUsd = o.str("monthlyUsd")?.toDoubleOrNull()?.takeIf { it in 0.0..10_000.0 } ?: s.monthlyUsd,
                    saver = o.flag("saver") ?: s.saver, cacheEnabled = o.flag("cacheEnabled") ?: s.cacheEnabled, bubble = o.flag("bubble") ?: s.bubble,
                    speakReplies = o.flag("speakReplies") ?: s.speakReplies, autoMemory = o.flag("autoMemory") ?: s.autoMemory,
                    agentMaxSteps = o.num("agentMaxSteps")?.toInt()?.coerceIn(5, 30) ?: s.agentMaxSteps,
                    calm = o.flag("calm") ?: s.calm, teachButton = o.flag("teachButton") ?: s.teachButton,
                    askWords = s.askWords + o.texts("askWords"), askApps = s.askApps + o.texts("askApps"),
                    // Las protecciones solo se suman: un archivo no puede desproteger una aplicación ni permitir enviar capturas.
                    blockedPackages = s.blockedPackages + o.texts("blockedPackages"),
                )
            }
        }
        val known = dao.allMemories().map { it.text }.toSet()
        val memories = root.list("memories").mapNotNull { o -> o.str("text")?.takeIf { it !in known }?.let { Memory(text = it, createdAt = o.num("at") ?: 0) } }.onEach { dao.insert(it) }
        val names = dao.allRoutines().map { it.name to it.commands }.toSet()
        val added = root.list("routines").mapNotNull { o ->
            val r = Routine(name = o.str("name") ?: return@mapNotNull null, minuteOfDay = o.num("minute")?.toInt()?.coerceIn(0, 1439) ?: return@mapNotNull null,
                days = (o.num("days") ?: 0).toInt() and 127, commands = o.str("commands").orEmpty(), enabled = o.flag("enabled") ?: false)
            r.takeIf { (it.name to it.commands) !in names && Routines.invalidLine(it.commands) == null }
        }.onEach { routines.save(it) }
        // El archivo pudo cambiarse fuera: las habilidades vuelven sin aprobar y hay que revisarlas antes de usarlas.
        val have = dao.allSkills().map { it.name }.toSet()
        val now = System.currentTimeMillis()
        val learned = root.list("skills").mapNotNull { o -> runCatching { SkillCodec.decode(o.str("json").orEmpty()) }.getOrNull()?.takeIf { it.name !in have && SkillValidator.problems(it, policy()).isEmpty() } }
            .onEach { s ->
                val json = SkillCodec.encode(s)
                val id = dao.insert(SkillRecord(name = s.name, json = json, version = 1, approved = false, createdAt = now, updatedAt = now))
                dao.insert(SkillVersion(skillId = id, version = 1, json = json, at = now, note = "Recuperada de una copia"))
            }
        val pending = dao.pendingRemindersNow().map { it.text to it.at }.toSet()
        val alarms = root.list("reminders").mapNotNull { o -> o.str("text")?.let { t -> o.num("at")?.let { t to it } } }
            .filter { it !in pending && it.second > System.currentTimeMillis() }.onEach { reminders.add(it.first, it.second) }
        val chats = dao.allConversations().map { it.title to it.updatedAt }.toSet()
        val restored = root.list("conversations").filter { (it.str("title").orEmpty() to (it.num("at") ?: 0)) !in chats }.onEach { o ->
            val id = dao.insert(Conversation(title = o.str("title").orEmpty(), updatedAt = o.num("at") ?: 0))
            o.list("messages").forEach { m -> dao.insert(Message(conversationId = id, role = if (m.str("role") == "user") "user" else "assistant", text = m.str("text").orEmpty(), createdAt = m.num("at") ?: 0, source = linked(m.str("source").orEmpty()))) }
        }
        var experts = 0
        root.list("agents").forEach { o ->
            val name = o.str("name")?.trim()?.take(60)?.ifEmpty { null } ?: return@forEach; val list = o.list("memories")
            val project = agents().allProjects().firstOrNull { it.name == name }?.id ?: if (list.isEmpty()) return@forEach else agents().insert(AgentProject(name = name, createdAt = System.currentTimeMillis()))
            val have = agents().allMemories().filter { it.projectId == project }.map { it.agent to it.text }.toSet()
            list.forEach { m -> val a = m.str("agent").orEmpty(); val t = m.str("text").orEmpty().take(600); if (com.nexus.os.core.agents.AgentCatalog.find(a) != null && t.isNotBlank() && (a to t) !in have) { agents().insert(AgentMemory(projectId = project, agent = a, text = t, pinned = m.flag("pinned") ?: false, at = m.num("at") ?: 0)); experts++ } }
        }
        val found = (root["radar"] as? JsonObject)?.let { radar().import(it) } ?: ""
        "Recuperado: ${memories.size} recuerdos, ${restored.size} conversaciones, ${added.size} rutinas, ${learned.size} habilidades (revísalas para poder usarlas) y ${alarms.size} recordatorios.${if (experts > 0) " Y $experts recuerdos de especialistas." else ""}$found"
    }

    /** Un enlace a un informe o a un proyecto lleva su número en el otro teléfono: aquí abriría uno distinto. */
    private fun linked(source: String) = if (source.startsWith(com.nexus.os.assistant.AssistantEngine.REPORT) || source.startsWith(com.nexus.os.assistant.AssistantEngine.RADAR)) "local" else source
    private fun JsonObject.texts(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.list(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}
