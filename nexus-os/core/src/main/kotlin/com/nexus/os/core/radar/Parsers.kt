package com.nexus.os.core.radar

import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.util.clip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class BadResponse(message: String) : Exception(message)

data class SearchPage(val total: Int, val incomplete: Boolean, val projects: List<Project>)

/** Algo que hizo un desarrollador seguido. */
data class UserEvent(val id: String, val type: Type, val repo: String, val at: Long?, val detail: String = "", val release: Release? = null) {
    enum class Type { NEW_REPO, MADE_PUBLIC, RELEASE, PUSH, WIKI }
}

data class FdroidEntry(val timestamp: Long, val diffs: Map<Long, Pair<String, Long>>)

/** Convierte las respuestas de cada servicio en datos propios. Todo lo que llega es ajeno: se limpia, se recorta y nada se ejecuta. */
object Parsers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun obj(body: String) = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: throw BadResponse("la respuesta no se entiende")
    private fun arr(body: String) = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonArray ?: throw BadResponse("la respuesta no se entiende")
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonObject.o(k: String) = this[k] as? JsonObject
    private fun JsonObject.a(k: String): List<JsonElement> = (this[k] as? JsonArray).orEmpty()
    private fun List<JsonElement>.strings() = mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    private fun clean(t: String, max: Int) = InjectionGuard.clean(t.replace(Regex("\\s+"), " ").trim()).text.clip(max)

    /** Solo enlaces web normales: una fuente no puede colar «javascript:» o una dirección interna de otra aplicación. */
    fun link(raw: String): String = raw.trim().takeIf { it.startsWith("https://") || it.startsWith("http://") }?.clip(500).orEmpty()
    fun time(t: String): Long? = if (t.isBlank()) null else runCatching { Instant.parse(t).toEpochMilli() }.recoverCatching { OffsetDateTime.parse(t).toInstant().toEpochMilli() }
        .recoverCatching { ZonedDateTime.parse(t.trim(), DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.US)).toInstant().toEpochMilli() }.getOrNull()

    // --- GitHub ---

    fun githubSearch(body: String): SearchPage { val o = obj(body); if ("items" !in o) throw BadResponse(o.s("message").ifEmpty { "la búsqueda no devolvió resultados" }); return SearchPage(o.n("total_count")?.toInt() ?: 0, o.b("incomplete_results"), o.a("items").mapNotNull { (it as? JsonObject)?.let(::repo) }) }
    fun githubRepo(body: String): Project = repo(obj(body)) ?: throw BadResponse("el repositorio no se entiende")
    fun githubRepos(body: String): List<Project> = arr(body).mapNotNull { (it as? JsonObject)?.let(::repo) }

    private fun repo(o: JsonObject): Project? {
        val full = o.s("full_name"); val id = o.s("id")
        if ('/' !in full || id.isEmpty()) return null
        return Project(
            SourceId.GITHUB, id, full, full.substringBefore('/'), full.substringAfter('/'), clean(o.s("description"), 350), "https://github.com/$full", link(o.s("homepage")), o.s("language"),
            // NOASSERTION: hay un archivo de licencia, pero GitHub no reconoce cuál es.
            o.o("license")?.s("spdx_id").orEmpty(), o.a("topics").strings().take(20), o.n("stargazers_count")?.toInt(), o.n("forks_count")?.toInt(), time(o.s("created_at")), time(o.s("pushed_at")),
            o.b("archived"), o.b("fork"), o.s("default_branch"), o.n("size")?.toInt(),
        )
    }

    fun githubReleases(body: String): List<Release> = arr(body).mapNotNull { (it as? JsonObject)?.let(::release) }
    private fun release(o: JsonObject): Release? = if (o.b("draft") || o.s("id").isEmpty()) null else Release(
        o.s("id"), o.s("tag_name").clip(60), clean(o.s("name"), 120), time(o.s("published_at")), o.b("prerelease"), InjectionGuard.clean(o.s("body")).text.clip(4_000), link(o.s("html_url")),
        o.a("assets").mapNotNull { it as? JsonObject }.take(40).map { a -> Asset(a.s("id"), a.s("name").clip(120), a.n("size")?.toLong() ?: 0, a.s("digest").clip(80), link(a.s("browser_download_url")), a.n("download_count")?.toInt(), time(a.s("created_at"))) },
    )

    fun githubEvents(body: String): List<UserEvent> = arr(body).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val payload = o.o("payload") ?: JsonObject(emptyMap())
        val repo = o.o("repo")?.s("name").orEmpty()
        val type = when (o.s("type")) {
            "CreateEvent" -> if (payload.s("ref_type") == "repository") UserEvent.Type.NEW_REPO else return@mapNotNull null
            "PublicEvent" -> UserEvent.Type.MADE_PUBLIC
            "ReleaseEvent" -> UserEvent.Type.RELEASE
            "PushEvent" -> UserEvent.Type.PUSH
            "GollumEvent" -> UserEvent.Type.WIKI
            else -> return@mapNotNull null
        }
        val detail = if (type == UserEvent.Type.WIKI) payload.a("pages").mapNotNull { (it as? JsonObject)?.s("title") }.joinToString(", ") else payload.s("description")
        UserEvent(o.s("id"), type, repo, time(o.s("created_at")), clean(detail, 200), payload.o("release")?.let(::release))
    }

    data class Account(val login: String, val organization: Boolean, val name: String, val repos: Int, val url: String)
    fun githubUser(body: String): Account = obj(body).let { Account(it.s("login").ifEmpty { throw BadResponse("ese usuario no existe") }, it.s("type") == "Organization", clean(it.s("name"), 80), it.n("public_repos")?.toInt() ?: 0, "https://github.com/${it.s("login")}") }

    /** Rutas de los archivos de un repositorio, sin descargar su contenido. */
    fun githubTree(body: String): List<String> = obj(body).a("tree").mapNotNull { (it as? JsonObject)?.takeIf { f -> f.s("type") == "blob" }?.s("path") }

    // --- Otras fuentes ---

    fun huggingFace(body: String): List<Project> = arr(body).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val id = o.s("id").ifEmpty { o.s("modelId") }
        if ('/' !in id || o.b("private")) return@mapNotNull null
        val tags = o.a("tags").strings()
        val task = o.s("pipeline_tag").replace('-', ' ')
        Project(
            SourceId.HUGGING_FACE, o.s("_id").ifEmpty { id }, id, id.substringBefore('/'), id.substringAfter('/'),
            clean(listOf(if (task.isEmpty()) "Modelo" else "Modelo para $task", o.s("library_name")).filter { it.isNotEmpty() }.joinToString(" · "), 200), "https://huggingface.co/$id",
            license = tags.firstOrNull { it.startsWith("license:") }?.removePrefix("license:").orEmpty(), topics = tags.filter { ':' !in it }.take(20), stars = o.n("likes")?.toInt(),
            createdAt = time(o.s("createdAt")), pushedAt = time(o.s("lastModified")),
        )
    }

    fun gitlab(body: String): List<Project> = arr(body).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val path = o.s("path_with_namespace")
        if ('/' !in path || o.s("id").isEmpty()) return@mapNotNull null
        Project(SourceId.GITLAB, o.s("id"), path, path.substringBeforeLast('/'), path.substringAfterLast('/'), clean(o.s("description"), 350), link(o.s("web_url")), topics = o.a("topics").strings().take(20),
            stars = o.n("star_count")?.toInt(), forks = o.n("forks_count")?.toInt(), createdAt = time(o.s("created_at")), pushedAt = time(o.s("last_activity_at")), branch = o.s("default_branch"))
    }

    fun codeberg(body: String): List<Project> = obj(body).a("data").mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val full = o.s("full_name")
        if ('/' !in full || o.b("private")) return@mapNotNull null
        Project(SourceId.CODEBERG, o.s("id"), full, full.substringBefore('/'), full.substringAfter('/'), clean(o.s("description"), 350), link(o.s("html_url")), link(o.s("website")), o.s("language"), topics = o.a("topics").strings().take(20),
            stars = o.n("stars_count")?.toInt(), forks = o.n("forks_count")?.toInt(), createdAt = time(o.s("created_at")), pushedAt = time(o.s("updated_at")), archived = o.b("archived"), fork = o.b("fork"), branch = o.s("default_branch"), sizeKb = o.n("size")?.toInt())
    }

    fun hackerNews(body: String): List<Project> = obj(body).a("hits").mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val title = clean(o.s("title").removePrefix("Show HN:").trim(), 200)
        val url = link(o.s("url")).ifEmpty { "https://news.ycombinator.com/item?id=${o.s("objectID")}" }
        if (title.isEmpty() || o.s("objectID").isEmpty()) return@mapNotNull null
        val name = title.split(Regex("\\s[–—:-]\\s|: ")).first().clip(70)
        Project(SourceId.HACKER_NEWS, o.s("objectID"), name, o.s("author"), name, title, url, homepage = "https://news.ycombinator.com/item?id=${o.s("objectID")}", createdAt = o.n("created_at_i")?.toLong()?.times(1000) ?: time(o.s("created_at")))
    }

    fun fdroidEntry(body: String): FdroidEntry = obj(body).let { o ->
        FdroidEntry(o.n("timestamp")?.toLong() ?: throw BadResponse("F-Droid no indica la fecha de su índice"), o.o("diffs").orEmpty().mapNotNull { (k, v) -> k.toLongOrNull()?.let { t -> (v as? JsonObject)?.let { t to (it.s("name") to (it.n("size")?.toLong() ?: Long.MAX_VALUE)) } } }.toMap())
    }

    /** Cambios del catálogo desde la última vez. Cada uno trae la aplicación y si trae una versión nueva. */
    fun fdroidDiff(body: String): List<Pair<Project, Release?>> = obj(body).o("packages").orEmpty().mapNotNull { (id, v) ->
        val o = v as? JsonObject ?: return@mapNotNull null
        val meta = o.o("metadata")
        val name = meta?.o("name")?.let { it.s("es").ifEmpty { it.s("en-US") }.ifEmpty { it.values.firstNotNullOfOrNull { x -> (x as? JsonPrimitive)?.contentOrNull }.orEmpty() } }.orEmpty()
        val about = meta?.o("summary")?.let { it.s("es").ifEmpty { it.s("en-US") } }.orEmpty()
        val version = o.o("versions")?.values?.mapNotNull { it as? JsonObject }?.maxByOrNull { it.n("added") ?: 0.0 }
        val release = version?.let { x -> x.o("manifest")?.s("versionName")?.takeIf { it.isNotEmpty() }?.let { tag -> Release("$id/$tag", tag, "", x.n("added")?.toLong(), false, "", "https://f-droid.org/packages/$id/", listOf(Asset("$id/$tag", x.o("file")?.s("name").orEmpty().removePrefix("/").ifEmpty { "$id.apk" }, x.o("file")?.n("size")?.toLong() ?: 0, x.o("file")?.s("sha256")?.takeIf { it.isNotEmpty() }?.let { "sha256:$it" }.orEmpty()))) } }
        // Sin nombre es un cambio parcial de una aplicación que ya estaba: solo interesa si trae versión.
        if (name.isEmpty() && release == null) null
        else fdroid(id, name, about, meta?.s("license").orEmpty(), meta?.a("categories")?.strings().orEmpty(), meta?.n("added")?.toLong(), link(meta?.s("sourceCode").orEmpty())) to release
    }

    fun fdroidSearch(body: String): List<Project> = obj(body).a("apps").mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val id = o.s("url").trimEnd('/').substringAfterLast('/')
        if (!Regex("[A-Za-z][\\w]*(?:\\.[\\w]+)+").matches(id)) null else fdroid(id, o.s("name"), o.s("summary"), "", emptyList(), null, "")
    }

    private fun fdroid(id: String, name: String, about: String, license: String, categories: List<String>, added: Long?, source: String) =
        Project(SourceId.FDROID, id, id, id.substringBeforeLast('.'), clean(name.ifEmpty { id }, 80), clean(about, 300), "https://f-droid.org/packages/$id/", source, license = license, topics = categories + "android", createdAt = added)

    /** RSS o Atom. Se rechaza cualquier documento con definiciones propias: es la vía clásica para leer archivos ajenos con un XML. */
    fun feed(body: String, feedUrl: String): List<Project> {
        if (Regex("<!DOCTYPE|<!ENTITY", RegexOption.IGNORE_CASE).containsMatchIn(body)) throw BadResponse("la fuente contiene definiciones no permitidas")
        val doc = runCatching { DocumentBuilderFactory.newInstance().apply { isExpandEntityReferences = false }.newDocumentBuilder().parse(ByteArrayInputStream(body.trim().toByteArray())) }.getOrNull() ?: throw BadResponse("no es una fuente RSS")
        fun Element.child(vararg names: String): Element? = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.firstOrNull { it.tagName.substringAfter(':') in names }
        val items = (0 until doc.getElementsByTagName("item").length).map { doc.getElementsByTagName("item").item(it) as Element } + (0 until doc.getElementsByTagName("entry").length).map { doc.getElementsByTagName("entry").item(it) as Element }
        val site = feedUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        return items.take(60).mapNotNull { i ->
            val title = clean(i.child("title")?.textContent.orEmpty(), 200)
            val url = link(i.child("link")?.let { it.getAttribute("href").ifEmpty { it.textContent } }.orEmpty())
            if (title.isEmpty() || url.isEmpty()) return@mapNotNull null
            val about = clean((i.child("description", "summary", "content")?.textContent.orEmpty()).replace(Regex("<[^>]+>"), " "), 300)
            Project(SourceId.RSS, i.child("guid", "id")?.textContent?.trim()?.ifEmpty { null } ?: url, title.clip(70), site, title.clip(70), about, url, createdAt = i.child("pubDate", "published", "updated", "date")?.textContent?.let { time(it.trim()) })
        }
    }
}
