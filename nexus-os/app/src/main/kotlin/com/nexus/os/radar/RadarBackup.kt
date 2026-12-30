package com.nexus.os.radar

import com.nexus.os.core.radar.Canonical
import com.nexus.os.core.radar.FilterCodec
import com.nexus.os.core.radar.InterestCodec
import com.nexus.os.core.radar.Project
import com.nexus.os.core.radar.SourceId
import com.nexus.os.core.util.clip
import com.nexus.os.data.RadarDao
import com.nexus.os.data.RadarFavorite
import com.nexus.os.data.RadarFilterRow
import com.nexus.os.data.RadarSubscription
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** La parte del radar en la copia de seguridad: temas, radares, seguimientos y marcas. El permiso de GitHub no se incluye nunca. */
class RadarBackup(private val dao: RadarDao, private val settings: RadarSettingsStore) {
    suspend fun export(): JsonObject {
        val marks = dao.allMarks(); val subs = dao.allSubscriptions(); val filters = dao.allFilters(); val learned = dao.preferences()
        val repos = dao.repos((marks.map { it.repoId } + subs.mapNotNull { it.repoId }).distinct().take(900)).associateBy { it.id }
        return buildJsonObject {
            put("interests", InterestCodec.encode(settings.value.interests)); put("critical", settings.value.critical.joinToString("\n"))
            putJsonArray("learned") { learned.take(400).forEach { p -> addJsonObject { put("trait", p.trait); put("weight", p.weight.toString()) } } }
            putJsonArray("filters") { filters.forEach { f -> addJsonObject { put("builtIn", f.builtIn); put("json", f.json); put("enabled", f.enabled) } } }
            putJsonArray("projects") { repos.values.forEach { r -> val m = marks.firstOrNull { it.repoId == r.id }; addJsonObject {
                put("source", r.source); put("id", r.externalId); put("name", r.fullName); put("about", r.description); put("language", r.language); put("license", r.license); put("url", r.url)
                put("favorite", m?.favorite == true); put("later", m?.later == true); put("nexus", m?.nexus == true); put("muted", m?.muted == true); put("interest", "${m?.interest ?: 0}"); put("followed", subs.any { it.repoId == r.id })
            } } }
            putJsonArray("people") { subs.filter { it.type == RadarEngine.USER }.forEach { s -> addJsonObject { put("login", s.target); put("organization", s.organization) } } }
        }
    }

    /** El perfil de intereses en un texto que se puede guardar o llevar a otro sitio. No incluye claves. */
    suspend fun profile(): String {
        val marks = dao.allMarks(); val repos = dao.repos(marks.map { it.repoId }.take(900)).associateBy { it.id }
        val learned = dao.preferences(); val people = dao.allSubscriptions().filter { it.type == RadarEngine.USER }.map { it.target }
        val json = kotlinx.serialization.json.Json { prettyPrint = true }
        fun kotlinx.serialization.json.JsonObjectBuilder.names(k: String, f: (RadarFavorite) -> Boolean) = putJsonArray(k) { marks.filter(f).mapNotNull { repos[it.repoId]?.fullName }.forEach { add(JsonPrimitive(it)) } }
        return json.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("aplicacion", "NEXUS Radar"); put("aprender", settings.value.learning)
            putJsonArray("temas") { settings.value.interests.forEach { i -> addJsonObject { put("tema", i.phrase); put("prioridad", i.tier.label); put("critico", i.phrase in settings.value.critical) } } }
            putJsonArray("aprendido") { learned.forEach { p -> addJsonObject { put("rasgo", p.trait); put("peso", p.weight) } } }
            names("favoritos") { it.favorite }; names("me_interesan") { it.interest == 1 }; names("descartados") { it.interest == -1 || it.muted }; names("para_nexus") { it.nexus }; names("analizar_despues") { it.later }
            putJsonArray("desarrolladores") { people.forEach { add(JsonPrimitive(it)) } }
        })
    }

    /** Solo añade. Todo se vuelve a validar: el archivo pudo cambiarse fuera. */
    suspend fun import(o: JsonObject): String {
        val now = System.currentTimeMillis()
        o.str("interests").let(InterestCodec::decode).takeIf { it.isNotEmpty() }?.let { l -> settings.update { it.copy(interests = l.take(120)) } }
        o.str("critical").split('\n').map { it.trim().clip(60) }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { l -> settings.update { it.copy(critical = it.critical + l.take(60)) } }
        val known = dao.preferences().map { it.trait }.toSet()
        o.list("learned").take(400).forEach { x -> val t = x.str("trait").clip(80); val w = x.str("weight").toDoubleOrNull(); if (w != null && t !in known && Regex("(?:cat|lang|owner|topic):.+").matches(t)) dao.save(com.nexus.os.data.RadarPreference(t, w.coerceIn(-1.0, 1.0), now)) }
        val have = dao.allFilters()
        val filters = o.list("filters").filter { it.str("builtIn").isEmpty() }.mapNotNull { f -> FilterCodec.decode(f.str("json"), 0, f.flag("enabled"), "")?.takeIf { it.problem() == null } }.filter { f -> have.none { it.filter()?.name == f.name } }
        filters.forEach { dao.insert(RadarFilterRow(json = FilterCodec.encode(it), enabled = it.enabled, position = 100)) }
        var projects = 0
        for (p in o.list("projects").take(900)) {
            val source = SourceId.entries.firstOrNull { it.name == p.str("source") } ?: continue
            val name = p.str("name").clip(140); val id = p.str("id").clip(140); val url = p.str("url")
            if (name.isEmpty() || id.isEmpty() || !url.startsWith("https://") || source == SourceId.GITHUB && Canonical.github(url) != name) continue
            val old = dao.repo(source.name, id)
            val repo = old?.id ?: dao.insert(Project(source, id, name, name.substringBefore('/'), name.substringAfter('/'), p.str("about").clip(350), url, language = p.str("language").clip(40), license = p.str("license").clip(40)).row(null, now))
            if (dao.mark(repo) == null && (listOf("favorite", "later", "nexus", "muted").any { p.flag(it) } || p.str("interest") in setOf("1", "-1"))) dao.save(RadarFavorite(repo, p.flag("favorite"), p.flag("later"), p.str("interest").toIntOrNull()?.coerceIn(-1, 1) ?: 0, p.flag("muted"), p.flag("nexus"), now))
            if (p.flag("followed")) dao.insert(RadarSubscription(type = RadarEngine.REPO, target = "${source.name}:$id", repoId = repo, createdAt = now))
            if (old == null) projects++
        }
        val people = o.list("people").mapNotNull { p -> Canonical.githubUser(p.str("login"))?.let { RadarSubscription(type = RadarEngine.USER, target = it, organization = p.flag("organization"), createdAt = now) } }.count { dao.insert(it) != -1L }
        return " Radar: ${filters.size} radares propios, $projects proyectos y $people desarrolladores."
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonObject.list(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}
