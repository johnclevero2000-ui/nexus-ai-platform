package com.nexus.os.core.radar

import com.nexus.os.core.research.WebSafety
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.URLEncoder

/** Cada servicio tiene su propia cuota. [pause] es la espera mínima entre dos consultas seguidas. */
enum class Service(val label: String, val source: SourceId, val host: String, val pause: Long, val maxBytes: Int = 4_000_000) {
    GITHUB_SEARCH("GitHub (búsquedas)", SourceId.GITHUB, "api.github.com", 700), GITHUB_CORE("GitHub (proyectos)", SourceId.GITHUB, "api.github.com", 300), GITHUB_FILES("GitHub (archivos)", SourceId.GITHUB, "raw.githubusercontent.com", 100, 1_000_000),
    HUGGING_FACE("Hugging Face", SourceId.HUGGING_FACE, "huggingface.co", 500), FDROID("F-Droid", SourceId.FDROID, "f-droid.org", 500, 6_000_000), FDROID_SEARCH("F-Droid (búsquedas)", SourceId.FDROID, "search.f-droid.org", 800),
    GITLAB("GitLab", SourceId.GITLAB, "gitlab.com", 800), CODEBERG("Codeberg", SourceId.CODEBERG, "codeberg.org", 1_000), HACKER_NEWS("Hacker News", SourceId.HACKER_NEWS, "hn.algolia.com", 500), RSS("Fuentes RSS", SourceId.RSS, "", 300, 3_000_000);
    val key get() = "quota:$name"
}

/** Una petición HTTPS de lectura. [maxBytes] corta las respuestas desmedidas. */
fun interface Http { suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Reply }

/** Dónde se guardan marcas, cuotas y el registro de consultas. */
interface RadarMemory {
    suspend fun load(key: String): String?
    suspend fun save(key: String, value: String)
    suspend fun used(service: Service, status: Int, ms: Long)
}

/** El servicio pidió esperar, o la cuota se reservó. No es un fallo. */
class RadarWait(val service: Service, val ms: Long, reason: String) : Exception("${service.label}: ${reason.ifEmpty { "cuota agotada" }}. Podré volver a consultar en ${Ago.text(ms).replace("menos de un minuto", "un minuto")}")
class NoConnection(val service: Service? = null, cause: Throwable? = null) : IOException("No hay conexión a internet", cause)

sealed interface Fetched {
    /** [confirm] recuerda la versión recibida: se llama después de guardar los datos, para no perderlos si algo falla antes. */
    class Fresh(val body: String, val headers: Map<String, String> = emptyMap(), val confirm: suspend () -> Unit) : Fetched
    /** Sin cambios desde la última vez (HTTP 304). */
    data object Same : Fetched
    data object Missing : Fetched
}

/**
 * Única salida a internet del radar. Las consultas van de una en una, solo a servidores conocidos, con su cuota, su espera y su caché por
 * ETag. Nunca reintenta en bucle: si hay que esperar, lo dice y se sigue en la próxima sincronización.
 */
class Gate(private val http: Http, private val memory: RadarMemory, private val token: () -> String?, private val now: () -> Long = System::currentTimeMillis) {
    private val turn = Mutex()
    private val last = mutableMapOf<Service, Long>()

    /** Consultas contestadas bien desde que se abrió la app. */
    @Volatile var answers = 0L; private set

    suspend fun quota(s: Service): Quota = QuotaCodec.decode(memory.load(s.key).orEmpty())

    /** [reserve]: consultas que se dejan libres para el usuario. [patience]: cuánto se acepta esperar aquí mismo. */
    suspend fun get(s: Service, url: String, reserve: Int = 0, etag: Boolean = false, accept: String = "", patience: Long = 0): Fetched = turn.withLock {
        require(url.startsWith("https://") && (s == Service.RSS || url.removePrefix("https://").substringBefore('/').substringBefore('?') == s.host)) { "Dirección no permitida" }
        // Con cuenta y sin ella son cuotas distintas: al añadir o quitar el permiso, lo que se sabía de la otra ya no vale.
        val key = if (s == Service.GITHUB_SEARCH || s == Service.GITHUB_CORE) token() else null
        var q = quota(s).let { if (it.auth == (key != null)) it else Quota(auth = key != null) }
        QuotaPolicy.wait(q, now(), reserve).let { if (it > patience) throw RadarWait(s, it, q.reason) else if (it > 0) delay(it) }
        last[s]?.let { delay((it + s.pause - now()).coerceIn(0, s.pause)) }
        val stamp = if (etag) memory.load("etag:$url") else null
        val headers = buildMap {
            put("User-Agent", "NEXUS-OS (asistente personal para Android)")
            put("Accept", accept.ifEmpty { if (s.source == SourceId.GITHUB && s != Service.GITHUB_FILES) "application/vnd.github+json" else "*/*" })
            if (s == Service.GITHUB_SEARCH || s == Service.GITHUB_CORE) { put("X-GitHub-Api-Version", "2022-11-28"); key?.let { put("Authorization", "Bearer $it") } }
            stamp?.let { put("If-None-Match", it) }
        }
        val start = now()
        /** Un fallo pasajero del servidor se reintenta una sola vez, tras una pausa. Un rechazo o un límite, nunca. */
        suspend fun ask() = http.get(url, headers, s.maxBytes).let { first -> if (first.status in setOf(500, 502, 503, 504) && first.header("retry-after") == null) { delay(1_500); http.get(url, headers, s.maxBytes) } else first }
        val r = try { ask() } catch (e: CancellationException) { throw e } catch (e: BadResponse) { throw e } catch (e: IOException) {
            memory.save(s.key, QuotaCodec.encode(QuotaPolicy.offline(q, now()))); memory.used(s, 0, now() - start)
            throw NoConnection(s, e)
        }
        last[s] = now()
        q = QuotaPolicy.after(q, r, now())
        memory.save(s.key, QuotaCodec.encode(q)); memory.used(s, r.status, now() - start)
        if (r.status in 200..299 || r.status == 304) answers++
        when (r.status) {
            in 200..299 -> Fetched.Fresh(r.body, r.headers) { if (etag) r.header("etag")?.let { memory.save("etag:$url", it) } }
            304 -> Fetched.Same
            404, 410, 451 -> Fetched.Missing
            401 -> throw BadResponse("GitHub no aceptó tu token. Revísalo o quítalo en la configuración del radar")
            403, 429 -> throw RadarWait(s, QuotaPolicy.wait(q, now()), q.reason)
            422 -> throw BadResponse("${s.label} no aceptó la búsqueda")
            else -> throw BadResponse("${s.label} respondió ${r.status}")
        }
    }

    /** Vuelve a permitir consultas después de recuperar la conexión, sin tocar las esperas que pidió cada servicio. */
    suspend fun online() = Service.entries.forEach { s -> quota(s).let { if (it.reason == "sin conexión") memory.save(s.key, QuotaCodec.encode(it.copy(blockedUntil = 0, reason = ""))) } }
}

object QuotaCodec {
    fun encode(q: Quota) = listOf(q.limit ?: "", q.remaining ?: "", q.resetAt ?: "", q.blockedUntil, q.failures, q.resource, if (q.auth) 1 else 0, q.reason).joinToString("|")
    fun decode(t: String): Quota = t.split('|', limit = 8).takeIf { it.size == 8 }?.let { Quota(it[0].toIntOrNull(), it[1].toIntOrNull(), it[2].toLongOrNull(), it[3].toLongOrNull() ?: 0, it[4].toIntOrNull() ?: 0, it[7], it[5], it[6] == "1") }
        // Formato de las versiones anteriores a la 0.6.
        ?: t.split('|', limit = 6).takeIf { it.size == 6 }?.let { Quota(it[0].toIntOrNull(), it[1].toIntOrNull(), it[2].toLongOrNull(), it[3].toLongOrNull() ?: 0, it[4].toIntOrNull() ?: 0, it[5]) } ?: Quota()
}

/** Un hallazgo: el proyecto y, si la fuente lo trae, la versión publicada. */
data class Found(val project: Project, val release: Release? = null, val model: ModelInfo? = null)

/** Consultas concretas a cada servicio. Sin estado: el estado vive en [RadarMemory]. */
class Sources(private val gate: Gate, private val memory: RadarMemory, private val now: () -> Long = System::currentTimeMillis) {
    private fun enc(t: String) = URLEncoder.encode(t, "UTF-8").replace("+", "%20")
    private fun Fetched.text(): String? = (this as? Fetched.Fresh)?.body

    // --- GitHub ---
    suspend fun search(q: String, sort: String, page: Int = 1, reserve: Int = 0, patience: Long = 0): SearchPage =
        Parsers.githubSearch(gate.get(Service.GITHUB_SEARCH, "https://api.github.com/search/repositories?q=${enc(q)}${if (sort.isEmpty()) "" else "&sort=$sort&order=desc"}&per_page=100&page=$page", reserve, patience = patience).text() ?: throw BadResponse("GitHub no devolvió resultados"))

    suspend fun repo(name: String): Project? = gate.get(Service.GITHUB_CORE, "https://api.github.com/repos/$name").text()?.let(Parsers::githubRepo)
    suspend fun user(login: String): Parsers.Account? = gate.get(Service.GITHUB_CORE, "https://api.github.com/users/$login").text()?.let(Parsers::githubUser)
    /** Alcances de un permiso clásico de GitHub. Los de grano fino no los informan. */
    suspend fun tokenScopes(): List<String> = (gate.get(Service.GITHUB_CORE, "https://api.github.com/rate_limit") as? Fetched.Fresh)?.headers?.get("x-oauth-scopes").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    /** Null = sin cambios. */
    suspend fun releases(name: String, reserve: Int = 0, etag: Boolean = false): Pair<List<Release>, suspend () -> Unit>? = when (val f = gate.get(Service.GITHUB_CORE, "https://api.github.com/repos/$name/releases?per_page=10", reserve, etag)) {
        is Fetched.Fresh -> Parsers.githubReleases(f.body) to f.confirm; Fetched.Same -> null; Fetched.Missing -> emptyList<Release>() to {}
    }
    suspend fun events(login: String, organization: Boolean, reserve: Int = 0): Pair<List<UserEvent>, suspend () -> Unit>? = when (val f = gate.get(Service.GITHUB_CORE, "https://api.github.com/${if (organization) "orgs" else "users"}/$login/events${if (organization) "" else "/public"}?per_page=50", reserve, etag = true)) {
        is Fetched.Fresh -> Parsers.githubEvents(f.body) to f.confirm; Fetched.Same -> null; Fetched.Missing -> emptyList<UserEvent>() to {}
    }
    suspend fun commit(name: String): String = gate.get(Service.GITHUB_CORE, "https://api.github.com/repos/$name/commits/HEAD", accept = "application/vnd.github.sha").text()?.trim()?.takeIf { Regex("[0-9a-f]{40}").matches(it) }.orEmpty()
    suspend fun tree(name: String): List<String>? = gate.get(Service.GITHUB_CORE, "https://api.github.com/repos/$name/git/trees/HEAD?recursive=1").text()?.let(Parsers::githubTree)
    suspend fun file(name: String, path: String): String? = gate.get(Service.GITHUB_FILES, "https://raw.githubusercontent.com/$name/HEAD/${path.split('/').joinToString("/") { enc(it) }}").text()

    // --- Otras fuentes: una o dos consultas por sincronización, turnando los temas ---
    private suspend fun rotate(source: SourceId, words: List<String>, n: Int): List<String> {
        val i = memory.load("turn:$source")?.toIntOrNull() ?: 0
        memory.save("turn:$source", "${(i + n) % words.size}")
        return (0 until minOf(n, words.size)).map { words[(i + it) % words.size] }
    }

    /** Modelos nuevos y actualizados. Los temas se turnan; [n] de ellos por sincronización. */
    suspend fun huggingFace(n: Int = 5): List<Found> {
        val i = memory.load("turn:HF")?.toIntOrNull() ?: 0
        val chosen = (0 until minOf(n, Models.TOPICS.size)).map { Models.TOPICS[(i + it) % Models.TOPICS.size] }
        return chosen.flatMap { t -> models(t.params) }.distinctBy { it.project.externalId }.also { memory.save("turn:HF", "${(i + n) % Models.TOPICS.size}") }
    }
    suspend fun models(params: String): List<Found> = Models.projects(gate.get(Service.HUGGING_FACE, "https://huggingface.co/api/models?$params").text() ?: "[]").map { (p, m) -> Found(p, model = m) }
    /** Los archivos de un modelo, con su tamaño real y su huella. */
    suspend fun model(id: String): ModelInfo? = gate.get(Service.HUGGING_FACE, "https://huggingface.co/api/models/$id?blobs=true").text()?.let(Models::one)
    suspend fun huggingFaceReadme(id: String): String? = gate.get(Service.HUGGING_FACE, "https://huggingface.co/$id/raw/main/README.md").text()

    suspend fun gitlab(words: List<String>? = null): List<Found> = (words ?: rotate(SourceId.GITLAB, listOf("android", "llm", "agent", "keyboard", "termux", "mcp"), 1))
        .flatMap { w -> Parsers.gitlab(gate.get(Service.GITLAB, "https://gitlab.com/api/v4/projects?order_by=created_at&sort=desc&visibility=public&simple=true&per_page=50&search=${enc(w)}").text() ?: "[]") }.map { Found(it) }
    suspend fun codeberg(words: List<String>? = null): List<Found> = (words ?: rotate(SourceId.CODEBERG, listOf("android", "llm", "ai", "keyboard", "termux", "launcher"), 1))
        .flatMap { w -> Parsers.codeberg(gate.get(Service.CODEBERG, "https://codeberg.org/api/v1/repos/search?q=${enc(w)}&sort=created&order=desc&limit=50").text() ?: """{"data":[]}""") }.map { Found(it) }
    suspend fun hackerNews(since: Long): List<Found> = Parsers.hackerNews(gate.get(Service.HACKER_NEWS, "https://hn.algolia.com/api/v1/search_by_date?tags=show_hn&hitsPerPage=100&numericFilters=created_at_i%3E${since / 1000}").text() ?: """{"hits":[]}""").map { Found(it) }

    suspend fun hackerNewsSearch(q: String): List<Found> = Parsers.hackerNews(gate.get(Service.HACKER_NEWS, "https://hn.algolia.com/api/v1/search?tags=show_hn&hitsPerPage=30&query=${enc(q)}").text() ?: """{"hits":[]}""").map { Found(it) }

    /** F-Droid publica qué cambió desde cada fecha. La primera vez solo se anota la fecha: bajar el catálogo entero serían decenas de MB. */
    suspend fun fdroid(): List<Found> {
        val fetched = gate.get(Service.FDROID, "https://f-droid.org/repo/entry.json", etag = true) as? Fetched.Fresh ?: return emptyList()
        val entry = Parsers.fdroidEntry(fetched.body)
        val seen = memory.load(FDROID_SEEN)?.toLongOrNull()
        var out = emptyList<Found>()
        if (seen != null && entry.timestamp > seen) {
            // Si nuestra fecha ya no está en la lista, se usa la más antigua disponible que no la supere en tamaño.
            val from = entry.diffs.keys.filter { it >= seen }.minOrNull() ?: entry.diffs.keys.maxOrNull()
            val (path, size) = from?.let { entry.diffs[it] } ?: ("" to Long.MAX_VALUE)
            if (path.startsWith("/diff/") && size < Service.FDROID.maxBytes) out = Parsers.fdroidDiff(gate.get(Service.FDROID, "https://f-droid.org/repo$path").text() ?: """{"packages":{}}""").map { (p, r) -> Found(p, r) }
        }
        memory.save(FDROID_SEEN, "${entry.timestamp}"); fetched.confirm()
        return out
    }
    suspend fun fdroidSearch(q: String): List<Project> = Parsers.fdroidSearch(gate.get(Service.FDROID_SEARCH, "https://search.f-droid.org/api/search_apps?q=${enc(q)}").text() ?: """{"apps":[]}""")

    suspend fun feed(url: String): Pair<List<Found>, suspend () -> Unit> = when (val f = gate.get(Service.RSS, url, etag = true)) { is Fetched.Fresh -> Parsers.feed(f.body, url).map { Found(it) } to f.confirm; else -> emptyList<Found>() to {} }

    companion object {
        const val FDROID_SEEN = "fdroid:timestamp"
        /** Dirección de una fuente RSS añadida por el usuario: pública y con HTTPS, o null. Las páginas .xml y .json aquí sí valen. */
        fun feedUrl(raw: String): String? {
            val t = raw.trim(); val path = t.substringBefore('?'); val ext = Regex("\\.(?:xml|json|rss|atom)$").find(path)?.value.orEmpty()
            val safe = WebSafety.clean(path.removeSuffix(ext)) ?: return null
            return safe + ext + (if ('?' in t) "?" + t.substringAfter('?') else "")
        }
    }
}

/** Reúne lo necesario para la ficha de un proyecto con pocas consultas. Los archivos sueltos no gastan cuota de GitHub. */
class Collector(private val sources: Sources) {
    suspend fun collect(p: Project, known: List<Release>?): Material = when (p.source) {
        SourceId.GITHUB -> github(p, p.fullName, known)
        SourceId.HUGGING_FACE -> Material(p, readme = soft { sources.huggingFaceReadme(p.fullName) })
        // La ficha de F-Droid sale del repositorio original, si está en GitHub.
        else -> (Canonical.github(p.homepage) ?: Canonical.github(p.url))?.let { github(p, it, known) } ?: Material(p, releases = known)
    }

    private suspend fun github(p: Project, name: String, known: List<Release>?): Material {
        val paths = soft { sources.tree(name) }
        fun pick(r: Regex) = paths?.filter { r.containsMatchIn(it) && !Regex("(?i)node_modules|third_party|/test|androidTest|example|sample").containsMatchIn(it) }?.minByOrNull { it.count { c -> c == '/' } * 200 + it.length }
        val readme = pick(Regex("(?i)^readme(?:\\.(?:md|rst|txt|markdown))?$")) ?: if (paths == null) "README.md" else null
        val manifest = paths?.filter { it.endsWith("src/main/AndroidManifest.xml") || it == "AndroidManifest.xml" }?.minByOrNull { if (it.contains("app/")) it.length else it.length + 500 }
        val gradle = manifest?.substringBefore("src/main")?.let { m -> paths.firstOrNull { it == "${m}build.gradle.kts" || it == "${m}build.gradle" } } ?: pick(Regex("(?:^|/)app/build\\.gradle(?:\\.kts)?$"))
        val catalog = pick(Regex("^gradle/libs\\.versions\\.toml$"))
        return Material(
            p, readme?.let { soft { sources.file(name, it) } }, if (p.license.isEmpty() || p.license == "NOASSERTION") pick(Regex("(?i)^(?:licen[cs]e|copying)(?:\\.\\w+)?$"))?.let { soft { sources.file(name, it) } } else null,
            manifest?.let { soft { sources.file(name, it) } }, listOfNotNull(gradle, catalog.takeIf { manifest != null || gradle != null }).mapNotNull { soft { sources.file(name, it) } }.joinToString("\n").ifEmpty { null },
            pick(Regex("(?i)^(?:changelog|changes|history)(?:\\.\\w+)?$"))?.let { soft { sources.file(name, it) } }, known ?: soft { sources.releases(name)?.first }, paths, soft { sources.commit(name) }.orEmpty(),
        )
    }

    /** Que falte un archivo no impide hacer la ficha: saldrá como no disponible. */
    private suspend fun <T> soft(f: suspend () -> T?): T? = try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (e is NoConnection) throw e; null }
}
