package com.nexus.os.core.code

import kotlinx.serialization.json.*
import java.util.Base64

class WebReply(val status: Int, headers: Map<String, String>, val body: ByteArray) { val headers = headers.mapKeys { it.key.lowercase() }; val text get() = body.decodeToString() }
/** La red. La aplicación decide a qué servidores se puede hablar y nunca reenvía el permiso a otro. */
fun interface Web { suspend fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, max: Long): WebReply }

data class RepoInfo(val name: String, val private: Boolean, val branch: String, val push: Boolean, val license: String, val about: String, val stars: Int, val sizeKb: Long, val updated: String) { val owner get() = name.substringBefore('/') }
data class CommitInfo(val sha: String, val message: String, val author: String, val date: String)
data class IssueInfo(val number: Int, val title: String, val state: String, val pull: Boolean, val body: String, val url: String)
data class RunInfo(val id: Long, val name: String, val branch: String, val status: String, val conclusion: String, val started: String, val updated: String, val sha: String, val url: String, val event: String) {
    val finished get() = status == "completed"
    val ok get() = conclusion == "success"
    val seconds: Long get() = runCatching { java.time.Duration.between(java.time.Instant.parse(started), java.time.Instant.parse(updated)).seconds }.getOrDefault(0)
    val label get() = when { !finished -> if (status == "queued") "En cola" else "En marcha"; ok -> "Bien"; conclusion == "cancelled" -> "Cancelada"; conclusion == "skipped" -> "Omitida"; else -> "Falló" }
}
data class JobInfo(val id: Long, val name: String, val status: String, val conclusion: String, val steps: List<Pair<String, String>>) { val done get() = steps.count { it.second.isNotEmpty() } }
data class ArtifactInfo(val id: Long, val name: String, val size: Long, val expired: Boolean)
data class ReleaseInfo(val tag: String, val name: String, val date: String, val assets: List<Pair<String, String>>)
data class WorkflowInfo(val id: Long, val name: String, val path: String, val active: Boolean)
data class TreeEntry(val path: String, val sha: String, val size: Long)
data class DeviceCode(val device: String, val user: String, val url: String, val interval: Int, val expires: Int)

class GitHubException(val status: Int, message: String, /** Segundos que pide esperar, si es por cuota. */ val wait: Long = 0) : Exception(message)

/** Lo que se va a publicar, con su destino, para enseñarlo antes. */
data class Publication(val repo: String, val branch: String, val base: String, val message: String, val changes: List<FileChange>, val newBranch: Boolean)

object Publishing {
    private val NAME = Regex("^(?!.*(\\.\\.|//|@\\{|\\.lock$|\\.lock/))[A-Za-z0-9][A-Za-z0-9._/-]{0,120}(?<![./])$")
    fun branch(name: String): String = name.trim().also { if (!NAME.matches(it)) fail("«${it.take(60)}» no sirve como nombre de rama") }

    /** Nombre de rama a partir de una petición. */
    fun suggest(goal: String, prefix: String = "nexus"): String = "$prefix/" + Words.of(goal, 12).filter { it.all { c -> c in 'a'..'z' || c.isDigit() } }.take(4).joinToString("-").ifEmpty { "cambios" }.take(50)

    /** Motivos por los que no se publica. Vacío: se puede preguntar al usuario. */
    fun blocked(p: Publication, default: String, allowDefault: Boolean): List<String> {
        val out = ArrayList<String>()
        if (p.branch == default && !allowDefault) out += "«$default» es la rama principal: publica en una rama de trabajo"
        p.changes.filter { Exclusions.secret(it.path) && it.after != null }.forEach { out += "«${it.path}» parece guardar claves o credenciales" }
        p.changes.forEach { c -> c.after?.let { t -> val old = c.before?.let(CodeRedactor::lines).orEmpty().size; val l = CodeRedactor.lines(t); if (l.size > old) out += "«${c.path}» lleva algo que parece una clave en la línea ${l.first()}" } }
        if (p.changes.isEmpty()) out += "No hay cambios que publicar"
        if (p.changes.size > 500) out += "Son más de 500 archivos: publícalos desde Git en una computadora"
        return out
    }

    /** Al mejorar la propia NEXUS: rama aparte y sin tocar lo que decide cómo se compila, se firma y se publica. */
    fun self(p: Publication): List<String> = buildList {
        if (!p.branch.startsWith("nexus-mejora/")) add("Las mejoras de NEXUS OS solo se publican en una rama «nexus-mejora/…»")
        p.changes.firstOrNull { it.path.startsWith(".github/") || it.path.startsWith("nexus-os/scripts/") }?.let { add("«${it.path}» decide cómo se compila, firma o publica NEXUS: ese cambio se revisa y se hace fuera de la aplicación") }
    }

    /** El mensaje de un commit puede activar una publicación oficial si lleva ciertas marcas: el agente no puede escribirlas. */
    fun message(raw: String): String = raw.replace(Regex("\\[(release|device[^\\]]*|skip ci|ci skip|deploy|publish)\\]", RegexOption.IGNORE_CASE), "").trim().ifEmpty { "Cambios desde NEXUS CODE" }.take(1_000)
}

/**
 * GitHub por su API oficial, sin Git instalado. Los commits se crean con la API de datos: un árbol nuevo sobre el anterior y la rama movida solo hacia
 * delante. No existe ninguna función para forzar, borrar ramas ni fusionar.
 */
class GitHub(private val web: Web, private val token: () -> String?, private val api: String = "https://api.github.com") {
    val connected get() = !token().isNullOrBlank()
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun call(method: String, path: String, body: JsonObject? = null, max: Long = 12_000_000, accept: String = "application/vnd.github+json"): WebReply {
        val h = LinkedHashMap<String, String>(); h["Accept"] = accept; h["X-GitHub-Api-Version"] = "2022-11-28"; h["User-Agent"] = "NEXUS-OS"
        token()?.trim()?.takeIf { it.isNotEmpty() }?.let { h["Authorization"] = "Bearer $it" }
        if (body != null) h["Content-Type"] = "application/json; charset=utf-8"
        val r = web.send(method, if (path.startsWith("https://")) path else api + path, h, body?.toString()?.toByteArray(), max)
        if (r.status in 200..299) return r
        val said = runCatching { json.parseToJsonElement(r.text).jsonObject["message"]?.jsonPrimitive?.content }.getOrNull().orEmpty().take(200)
        val quota = r.status == 429 || r.status == 403 && (r.headers["x-ratelimit-remaining"] == "0" || "rate limit" in said.lowercase())
        val wait = r.headers["retry-after"]?.toLongOrNull() ?: r.headers["x-ratelimit-reset"]?.toLongOrNull()?.let { it - System.currentTimeMillis() / 1000 } ?: 60
        throw GitHubException(r.status, when {
            quota -> "GitHub pide esperar ${maxOf(1, (wait + 59) / 60)} min: se agotó la cuota" + if (connected) "" else ". Con tu permiso de GitHub hay mucha más"
            r.status == 401 -> "GitHub no acepta tu permiso: puede haber caducado. Crea otro y pégalo en Configuración"
            r.status == 403 -> "Tu permiso de GitHub no alcanza para esto${if (said.isEmpty()) "" else " ($said)"}"
            r.status == 404 -> "GitHub no lo encuentra, o tu permiso no lo incluye"
            r.status == 409 -> "GitHub dice que hay un conflicto: el repositorio está vacío o cambió"
            r.status == 422 -> "GitHub rechazó los datos${if (said.isEmpty()) "" else " ($said)"}"
            r.status >= 500 -> "GitHub no está disponible ahora (${r.status})"
            else -> "GitHub respondió ${r.status}"
        }, if (quota) maxOf(1, wait) else 0)
    }
    private suspend fun obj(path: String) = json.parseToJsonElement(call("GET", path).text).jsonObject
    private suspend fun arr(path: String, key: String? = null) = json.parseToJsonElement(call("GET", path).text).let { if (key != null) it.jsonObject[key]!!.jsonArray else it.jsonArray }.map { it.jsonObject }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.o(k: String) = this[k] as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.n(k: String) = s(k).toLongOrNull() ?: 0L

    suspend fun me(): String = obj("/user").s("login")
    private fun info(o: JsonObject) = RepoInfo(o.s("full_name"), o.s("private") == "true", o.s("default_branch").ifEmpty { "main" }, o.o("permissions").s("push") == "true", o.o("license").s("spdx_id").let { if (it == "NOASSERTION") "Propia" else it }, o.s("description"), o.n("stargazers_count").toInt(), o.n("size"), o.s("pushed_at"))
    suspend fun repo(name: String) = info(obj("/repos/${name(name)}"))
    /** Los repositorios que tu permiso deja ver. */
    suspend fun mine(): List<RepoInfo> = arr("/user/repos?per_page=100&sort=pushed").map(::info)
    suspend fun branches(repo: String): List<Pair<String, String>> = arr("/repos/${name(repo)}/branches?per_page=100").map { it.s("name") to it.o("commit").s("sha") }
    suspend fun head(repo: String, branch: String): String = obj("/repos/${name(repo)}/git/ref/heads/${enc(branch)}").o("object").s("sha")
    suspend fun commits(repo: String, branch: String, n: Int = 20): List<CommitInfo> = arr("/repos/${name(repo)}/commits?per_page=$n&sha=${java.net.URLEncoder.encode(branch, "UTF-8")}").map { CommitInfo(it.s("sha"), it.o("commit").s("message"), it.o("commit").o("author").s("name"), it.o("commit").o("author").s("date")) }
    suspend fun issues(repo: String): List<IssueInfo> = arr("/repos/${name(repo)}/issues?per_page=30&state=open").map { IssueInfo(it.n("number").toInt(), it.s("title"), it.s("state"), it.containsKey("pull_request"), it.s("body").take(4_000), it.s("html_url")) }
    suspend fun releases(repo: String): List<ReleaseInfo> = arr("/repos/${name(repo)}/releases?per_page=10").map { r -> ReleaseInfo(r.s("tag_name"), r.s("name"), r.s("published_at"), (r["assets"] as? JsonArray).orEmpty().map { a -> a.jsonObject.s("name") to a.jsonObject.s("browser_download_url") }) }
    suspend fun license(repo: String): Pair<String, String> = obj("/repos/${name(repo)}/license").let { o -> o.o("license").s("spdx_id") to runCatching { Base64.getMimeDecoder().decode(o.s("content")).decodeToString() }.getOrDefault("") }

    /** El proyecto entero en un ZIP: una sola consulta, no una por archivo. */
    suspend fun zip(repo: String, ref: String, max: Long = 120_000_000): ByteArray = call("GET", "/repos/${name(repo)}/zipball/${enc(ref)}", max = max).body
    suspend fun tree(repo: String, sha: String): List<TreeEntry> { val o = obj("/repos/${name(repo)}/git/trees/$sha?recursive=1"); if (o.s("truncated") == "true") fail("El repositorio es demasiado grande para compararlo desde el teléfono"); return o["tree"]!!.jsonArray.map { it.jsonObject }.filter { it.s("type") == "blob" }.map { TreeEntry(it.s("path"), it.s("sha"), it.n("size")) } }
    suspend fun blob(repo: String, sha: String): ByteArray = Base64.getMimeDecoder().decode(obj("/repos/${name(repo)}/git/blobs/$sha").s("content"))

    suspend fun createBranch(repo: String, branch: String, from: String) { call("POST", "/repos/${name(repo)}/git/refs", buildJsonObject { put("ref", "refs/heads/${Publishing.branch(branch)}"); put("sha", from) }) }
    suspend fun createRepo(name: String, private: Boolean, about: String): RepoInfo { if (!Regex("^[A-Za-z0-9._-]{1,100}$").matches(name)) fail("Ese nombre no sirve para un repositorio"); return info(json.parseToJsonElement(call("POST", "/user/repos", buildJsonObject { put("name", name); put("private", private); put("description", about.take(300)); put("auto_init", true) }).text).jsonObject) }

    /** Un commit con todos los cambios. [parent] es el que conocías: si la rama avanzó, GitHub lo rechaza y no se pierde el trabajo de nadie. */
    suspend fun commit(repo: String, branch: String, parent: String, message: String, files: List<Pair<String, ByteArray?>>, executable: Set<String> = emptySet()): String {
        val r = name(repo); val b = Publishing.branch(branch); val base = obj("/repos/$r/git/commits/$parent").o("tree").s("sha")
        val entries = files.map { (path, data) ->
            val sha = data?.let { json.parseToJsonElement(call("POST", "/repos/$r/git/blobs", buildJsonObject { put("content", Base64.getEncoder().encodeToString(it)); put("encoding", "base64") }).text).jsonObject.s("sha") }
            buildJsonObject { put("path", Paths.clean(path)); put("mode", if (path in executable || path.endsWith("gradlew")) "100755" else "100644"); put("type", "blob"); put("sha", sha) }
        }
        val tree = json.parseToJsonElement(call("POST", "/repos/$r/git/trees", buildJsonObject { put("base_tree", base); putJsonArray("tree") { entries.forEach { add(it) } } }).text).jsonObject.s("sha")
        val sha = json.parseToJsonElement(call("POST", "/repos/$r/git/commits", buildJsonObject { put("message", Publishing.message(message)); put("tree", tree); putJsonArray("parents") { add(parent) } }).text).jsonObject.s("sha")
        try { call("PATCH", "/repos/$r/git/refs/heads/${enc(b)}", buildJsonObject { put("sha", sha); put("force", false) }) } catch (e: GitHubException) { if (e.status == 422) throw GitHubException(422, "La rama «$b» avanzó en GitHub desde tu última sincronización. Sincroniza y vuelve a publicar: no se sobrescribe el trabajo de nadie"); throw e }
        return sha
    }
    suspend fun createPull(repo: String, title: String, body: String, head: String, base: String): Pair<Int, String> = json.parseToJsonElement(call("POST", "/repos/${name(repo)}/pulls", buildJsonObject { put("title", title.take(250)); put("body", body); put("head", head); put("base", base) }).text).jsonObject.let { it.n("number").toInt() to it.s("html_url") }

    suspend fun workflows(repo: String): List<WorkflowInfo> = arr("/repos/${name(repo)}/actions/workflows?per_page=50", "workflows").map { WorkflowInfo(it.n("id"), it.s("name"), it.s("path"), it.s("state") == "active") }
    suspend fun runs(repo: String, branch: String? = null, n: Int = 15): List<RunInfo> = arr("/repos/${name(repo)}/actions/runs?per_page=$n" + (branch?.let { "&branch=${java.net.URLEncoder.encode(it, "UTF-8")}" } ?: ""), "workflow_runs").map(::run)
    suspend fun run(repo: String, id: Long): RunInfo = run(obj("/repos/${name(repo)}/actions/runs/$id"))
    private fun run(o: JsonObject) = RunInfo(o.n("id"), o.s("name"), o.s("head_branch"), o.s("status"), o.s("conclusion"), o.s("run_started_at").ifEmpty { o.s("created_at") }, o.s("updated_at"), o.s("head_sha"), o.s("html_url"), o.s("event"))
    suspend fun jobs(repo: String, run: Long): List<JobInfo> = arr("/repos/${name(repo)}/actions/runs/$run/jobs?per_page=50", "jobs").map { j -> JobInfo(j.n("id"), j.s("name"), j.s("status"), j.s("conclusion"), (j["steps"] as? JsonArray).orEmpty().map { it.jsonObject.s("name") to it.jsonObject.s("conclusion") }) }
    suspend fun log(repo: String, job: Long): String = call("GET", "/repos/${name(repo)}/actions/jobs/$job/logs", max = 30_000_000).text
    suspend fun artifacts(repo: String, run: Long): List<ArtifactInfo> = arr("/repos/${name(repo)}/actions/runs/$run/artifacts?per_page=50", "artifacts").map { ArtifactInfo(it.n("id"), it.s("name"), it.n("size_in_bytes"), it.s("expired") == "true") }
    suspend fun artifact(repo: String, id: Long, max: Long = 250_000_000): ByteArray = call("GET", "/repos/${name(repo)}/actions/artifacts/$id/zip", max = max).body
    suspend fun dispatch(repo: String, workflow: Long, ref: String) { call("POST", "/repos/${name(repo)}/actions/workflows/$workflow/dispatches", buildJsonObject { put("ref", ref) }) }
    suspend fun cancel(repo: String, run: Long) { call("POST", "/repos/${name(repo)}/actions/runs/$run/cancel", buildJsonObject { }) }

    // Conexión con una GitHub App propia, sin contraseña: GitHub enseña un código y tú lo apruebas en su web.
    suspend fun startDevice(client: String): DeviceCode { if (!Regex("^[A-Za-z0-9._]{10,60}$").matches(client)) fail("El identificador de la GitHub App no es válido"); val o = json.parseToJsonElement(call("POST", "https://github.com/login/device/code?client_id=$client", buildJsonObject { }, accept = "application/json").text).jsonObject; if (o.s("device_code").isEmpty()) fail("GitHub no aceptó esa aplicación: ${o.s("error_description").take(150)}"); return DeviceCode(o.s("device_code"), o.s("user_code"), o.s("verification_uri"), maxOf(5, o.n("interval").toInt()), o.n("expires_in").toInt()) }
    /** Null mientras no lo apruebes. */
    suspend fun pollDevice(client: String, code: DeviceCode): String? { val o = json.parseToJsonElement(call("POST", "https://github.com/login/oauth/access_token?client_id=$client&device_code=${code.device}&grant_type=urn:ietf:params:oauth:grant-type:device_code", buildJsonObject { }, accept = "application/json").text).jsonObject
        return when (o.s("error")) { "" -> o.s("access_token").ifEmpty { null }; "authorization_pending", "slow_down" -> null; "expired_token" -> fail("El código caducó. Empieza de nuevo"); "access_denied" -> fail("Cancelaste la conexión"); else -> fail("GitHub no completó la conexión: ${o.s("error")}") } }

    companion object {
        private val REPO = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})/[A-Za-z0-9._-]{1,100}$")
        fun name(raw: String): String { val n = raw.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("github.com/").removeSuffix("/").removeSuffix(".git").split('/').take(2).joinToString("/"); if (!REPO.matches(n) || n.substringAfter('/') in setOf(".", "..")) fail("Escribe el repositorio como «usuario/proyecto»"); return n }
        private fun enc(ref: String) = ref.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
    }
}

/** Compara lo que hay en el teléfono con lo que había al sincronizar, por huella y sin red. */
object Sync {
    data class Status(val added: List<String>, val modified: List<String>, val deleted: List<String>) { val all get() = (added + modified + deleted).sorted(); val clean get() = added.isEmpty() && modified.isEmpty() && deleted.isEmpty() }
    /** [base]: ruta → huella de Git de la última sincronización. */
    fun status(w: Workspace, base: Map<String, String>, skip: Exclusions = Exclusions(), cache: MutableMap<String, Triple<Long, Long, String>> = HashMap()): Status {
        val added = ArrayList<String>(); val modified = ArrayList<String>(); val left = base.keys.toMutableSet()
        w.walk(null) { n ->
            val known = base[n.path]; if (known == null && (n.path.split('/').dropLast(1).any(skip::folderIgnored) || Exclusions.secret(n.path))) return@walk
            left -= n.path
            if (known == null) { added += n.path; return@walk }
            val c = cache[n.path]; val h = if (c != null && c.first == n.size && c.second == n.modified) c.third else Hash.git(w.file(n.path).readBytes()).also { cache[n.path] = Triple(n.size, n.modified, it) }
            if (h != known) modified += n.path
        }
        return Status(added.sorted(), modified.sorted(), left.filter { !w.exists(it) }.sorted())
    }
    fun snapshot(w: Workspace): Map<String, String> = LinkedHashMap<String, String>().also { m -> w.walk(null) { n -> m[n.path] = Hash.git(w.file(n.path).readBytes()) } }
}
