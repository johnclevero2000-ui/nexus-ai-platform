package com.nexus.os.radar

import com.nexus.os.core.radar.Alert
import com.nexus.os.core.radar.Alerts
import com.nexus.os.core.radar.ApkInfo
import com.nexus.os.core.radar.ApkState
import com.nexus.os.core.radar.AppFit
import com.nexus.os.core.radar.Ask
import com.nexus.os.core.radar.Candidate
import com.nexus.os.core.radar.DeviceProfile
import com.nexus.os.core.radar.Evidence
import com.nexus.os.core.radar.Fit
import com.nexus.os.core.radar.Level
import com.nexus.os.core.radar.Light
import com.nexus.os.core.radar.ModelCodec
import com.nexus.os.core.radar.ModelFit
import com.nexus.os.core.radar.ModelInfo
import com.nexus.os.core.radar.ReviewCodec
import com.nexus.os.core.radar.Special
import com.nexus.os.core.radar.TopKind
import com.nexus.os.core.radar.TopTen
import com.nexus.os.core.radar.BadResponse
import com.nexus.os.core.radar.Canonical
import com.nexus.os.core.radar.Defaults
import com.nexus.os.core.radar.FilterCodec
import com.nexus.os.core.radar.Found
import com.nexus.os.core.radar.Gate
import com.nexus.os.core.radar.Growth
import com.nexus.os.core.radar.Http
import com.nexus.os.core.radar.News
import com.nexus.os.core.radar.NewsType
import com.nexus.os.core.radar.NoConnection
import com.nexus.os.core.radar.Planner
import com.nexus.os.core.radar.Project
import com.nexus.os.core.radar.RadarFilter
import com.nexus.os.core.radar.RadarWait
import com.nexus.os.core.radar.Relevance
import com.nexus.os.core.radar.Release
import com.nexus.os.core.radar.Score
import com.nexus.os.core.radar.SourceId
import com.nexus.os.core.radar.Sources
import com.nexus.os.core.radar.Taste
import com.nexus.os.core.radar.UserEvent
import com.nexus.os.data.EventLog
import com.nexus.os.data.RadarAsset
import com.nexus.os.data.RadarDao
import com.nexus.os.data.RadarFavorite
import com.nexus.os.data.RadarFilterRow
import com.nexus.os.data.RadarNotification
import com.nexus.os.data.RadarPreference
import com.nexus.os.data.RadarRelease
import com.nexus.os.data.RadarRepository
import com.nexus.os.data.RadarSnapshot
import com.nexus.os.data.RadarSource
import com.nexus.os.data.RadarSubscription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.time.LocalTime

enum class Trigger { MANUAL, PERIODIC, ACTIVE }

/** [running] solo es verdadero mientras se consulta de verdad: la animación sale de aquí. */
data class RadarState(val running: Boolean = false, val phase: String = "", val notes: List<String> = emptyList(), val offline: Boolean = false, val found: Int = 0)

/** Qué cambió con una marca del usuario. */
enum class Mark(val label: String, val amount: Double) {
    LIKE("Me interesa", 1.0), DISLIKE("No me interesa", -1.0), MORE("Mostrar más como este", 1.5), MUTE("No volver a mostrar", -0.6), LATER("Analizar después", 0.5), FAVORITE("Favorito", 0.8), NEXUS("Candidato para NEXUS", 0.8),
}

/**
 * El radar. Cada sincronización reparte pocas consultas entre los radares, las fuentes y los seguimientos, guarda lo que encaja y decide qué
 * merece un aviso. No usa IA ni la necesita.
 */
class RadarEngine(
    private val scope: CoroutineScope,
    private val dao: RadarDao,
    val settings: RadarSettingsStore,
    http: Http,
    token: () -> String?,
    private val network: Network,
    private val notifier: RadarNotifier,
    private val log: EventLog,
    /** Traduce en el teléfono las descripciones de esos proyectos, si se activó. */
    private val translate: suspend (List<Long>) -> Unit,
    private val device: () -> DeviceProfile,
    /** Lee un trozo de un archivo publicado: dirección, tamaño total y rango. */
    private val probe: ApkProbe,
    /** Agrupa muchas escrituras: guardar cien proyectos uno a uno sería cien veces más lento. */
    private val batch: suspend (suspend () -> Unit) -> Unit,
) {
    private val memory = RadarStore(dao)
    val gate = Gate(http, memory, token)
    val sources = Sources(gate, memory)
    private val busy = Mutex()
    private val _state = MutableStateFlow(RadarState())
    val state: StateFlow<RadarState> = _state.asStateFlow()
    /** Proyecto que se está viendo: «este proyecto» en una orden de voz. */
    val current = MutableStateFlow<Long?>(null)
    private var job: Job? = null
    /** Se ejecuta tras cada sincronización con los proyectos que merecieron aviso. */
    var after: suspend (List<RadarRepository>) -> Unit = {}

    private fun now() = System.currentTimeMillis()
    fun phone(): DeviceProfile = device()
    private fun phase(t: String) = _state.update { it.copy(phase = t) }

    fun start(trigger: Trigger = Trigger.MANUAL) { if (!_state.value.running) job = scope.launch { try { sync(trigger) } catch (e: CancellationException) { throw e } catch (e: Exception) { log.error("Radar", e) } } }
    fun cancel() { job?.cancel() }

    /** Radares y fuentes de fábrica. Solo añade lo que falta: nunca pisa lo que cambiaste. */
    suspend fun seed() {
        if (dao.allFilters().none { it.builtIn.isNotEmpty() }) Defaults.radars.forEachIndexed { i, f -> dao.insert(RadarFilterRow(builtIn = f.builtIn, json = FilterCodec.encode(f), position = i)) }
        SourceId.entries.filter { it != SourceId.RSS }.forEach { dao.addSource(RadarSource(it.name, it.name, it.label, it.home, enabled = it in setOf(SourceId.GITHUB, SourceId.HUGGING_FACE, SourceId.FDROID))) }
        FEEDS.forEach { (label, url) -> dao.addSource(RadarSource("RSS:$url", "RSS", label, url, enabled = false)) }
    }

    private class Session(val filters: List<RadarFilter>, val taste: Map<String, Double>, val s: RadarSettings, val at: Long, val device: DeviceProfile, /** Cuándo terminó la búsqueda anterior. */ val previous: Long?) {
        val news = mutableListOf<News>(); val quiet = mutableListOf<News>(); val notes = linkedSetOf<String>()
        var added = 0; var details = 0
    }

    private suspend fun session() = Session(dao.allFilters().mapNotNull { it.filter() }.filter { it.enabled }, if (settings.value.learning) dao.preferences().associate { it.trait to it.weight } else emptyMap(), settings.value, now(), device(), dao.state(LAST)?.at)

    /** Verdadero si se pudo consultar. */
    suspend fun sync(trigger: Trigger): Boolean {
        if (!busy.tryLock()) return false
        try {
            return withContext(Dispatchers.IO) { run(trigger) }
        } finally {
            _state.update { it.copy(running = false, phase = "") }
            busy.unlock()
        }
    }

    private suspend fun run(trigger: Trigger): Boolean {
        seed()
        dao.save(com.nexus.os.data.RadarSyncState(TRY, trigger.name, now()))
        val x = session()
        if (!network.online()) { _state.update { it.copy(offline = true, notes = listOf("Sin conexión. Seguiré cuando vuelva")) }; return false }
        if (trigger != Trigger.MANUAL && x.s.wifiOnly && network.metered()) { _state.update { it.copy(offline = false, notes = listOf("Esperando una red Wi-Fi")) }; return false }
        _state.update { RadarState(running = true, phase = "Preparando la búsqueda") }
        gate.online()
        val previous = dao.state(LAST)?.at
        val enabled = dao.allSources().filter { it.enabled }
        var connected = true; var silent = 0; val answered = gate.answers; val failed = mutableMapOf<String, String>()
        /** Un servicio que falla o pide esperar no detiene a los demás. Sin conexión, se para todo. */
        suspend fun step(source: String, what: String, f: suspend () -> Unit) {
            if (!connected) return
            phase(what)
            val before = x.added
            val error = try { f(); "" } catch (e: CancellationException) { throw e } catch (e: NoConnection) {
                log.add(EventLog.RADAR, "${e.service?.label ?: what}: ${e.cause?.javaClass?.simpleName} ${e.cause?.message.orEmpty().take(160)}")
                // Que un servicio no conteste no significa que no haya internet: se prueba con los demás antes de rendirse.
                if (network.online() && ++silent < 3) "${e.service?.source?.label ?: what} no respondió" else { connected = false; e.message!! }
            } catch (e: RadarWait) { e.message!! } catch (e: BadResponse) { e.message!! } catch (e: Exception) { log.error("Radar: $what", e); "No pude leer la respuesta" }
            if (error.isEmpty()) silent = 0 else { x.notes += error; failed.putIfAbsent(source, error) }
            // GitHub se consulta en varios pasos: que el siguiente no tenga nada que pedir no borra el fallo del anterior.
            dao.sourceRan(source, now(), failed[source].orEmpty(), x.added - before)
        }

        if (enabled.any { it.key == SourceId.GITHUB.name }) {
            step("GITHUB", "Buscando proyectos nuevos en GitHub") { searches(x, trigger) }
            step("GITHUB", "Revisando lo que sigues") { follows(x, trigger) }
            step("GITHUB", "Midiendo el crecimiento") { refresh(x, trigger) }
        }
        if (trigger != Trigger.ACTIVE) for (src in enabled.filter { it.key != SourceId.GITHUB.name }) {
            val every = when (src.kind) { SourceId.FDROID.name -> 180; SourceId.HUGGING_FACE.name, SourceId.HACKER_NEWS.name -> 30; else -> 60 }
            if (trigger == Trigger.PERIODIC && now() - src.lastRun < (every - 2) * 60_000L) continue
            step(src.key, "Consultando ${src.label}") { other(x, src) }
        }
        if (connected && enabled.any { it.key == SourceId.GITHUB.name }) step("GITHUB", "Buscando versiones y APK") { inspect(x, trigger) }
        if (connected && trigger != Trigger.ACTIVE && enabled.any { it.key == SourceId.HUGGING_FACE.name }) step("HUGGING_FACE", "Comprobando el tamaño de los modelos") { sizes(x, dao.toSize(if (trigger == Trigger.MANUAL) 12 else 6)) }
        if (connected && !network.metered()) step("GITHUB", "Leyendo las APK más interesantes") { probes(x, if (trigger == Trigger.MANUAL) 3 else 1) }

        phase("Guardando")
        tell(x, previous, trigger)
        if (connected && dao.state(FIRST) == null) memory.save(FIRST, "1")
        // Si algo falló y nadie contestó, la última actualización correcta sigue siendo la anterior.
        if (connected && (gate.answers > answered || x.notes.isEmpty())) dao.save(com.nexus.os.data.RadarSyncState(LAST, "${x.added}", now()))
        clean(x.s)
        _state.update { it.copy(running = false, notes = x.notes.toList(), offline = !connected, found = x.added) }
        return connected
    }

    // --- GitHub ---

    private suspend fun searches(x: Session, trigger: Trigger) {
        val rows = dao.allFilters().associateBy { it.id }
        val due = x.filters.filter { f -> trigger == Trigger.MANUAL || f.everyMinutes == 0 || x.at - (rows[f.id]?.lastRun ?: 0) >= (f.everyMinutes - 2) * 60_000L }
        val marks = dao.states("github:%").associate { it.key to it.value.toLong() }
        val plan = due.flatMap { Planner.plan(it, marks::get, x.at) }
        val untouched = plan.count { it.key !in marks }
        // Una búsqueda manual recorre todo lo que nunca se consultó, esperando a GitHub si hace falta. En segundo plano se turnan.
        val chosen = Planner.choose(plan, marks::get, when (trigger) { Trigger.MANUAL -> maxOf(9, untouched); Trigger.PERIODIC -> 8; Trigger.ACTIVE -> 3 })
        val patience = if (trigger == Trigger.MANUAL) 62_000L else 0
        var extra = if (trigger == Trigger.ACTIVE) 0 else 2
        chosen.forEachIndexed { i, q ->
            val name = x.filters.firstOrNull { it.id == q.radar }?.name.orEmpty()
            phase("$name: consulta ${i + 1} de ${chosen.size}")
            val first = q.key !in marks
            // Otra persona con la misma dirección de internet puede haber gastado la cuota: a mano se espera una vez, sin insistir.
            val page = try { sources.search(q.text, q.sort, patience = patience) } catch (e: RadarWait) {
                if (trigger != Trigger.MANUAL || e.ms > 75_000L) throw e
                phase("GitHub pide esperar ${(e.ms + 999) / 1000} segundos"); kotlinx.coroutines.delay(e.ms); sources.search(q.text, q.sort)
            }
            batch { page.projects.forEach { ingest(x, it, q.radar, silent = first) } }
            if (page.total > 100 && page.projects.size == 100 && q.sort == "updated" && extra > 0) { extra--; sources.search(q.text, q.sort, page = 2, patience = patience).projects.let { l -> batch { l.forEach { ingest(x, it, q.radar, silent = first) } } } }
            if (page.incomplete) x.notes += "GitHub avisó de que una búsqueda quedó incompleta"
            memory.save(q.key, "${x.at}")
            dao.filterRan(q.radar, x.at)
        }
    }

    private suspend fun refresh(x: Session, trigger: Trigger) {
        val rows = dao.toRefresh(x.at - 55 * 60_000L, x.at - 21 * RadarFilter.DAY, if (trigger == Trigger.ACTIVE) Planner.REFRESH else 2 * Planner.REFRESH)
        var asked = 0
        for (q in Planner.refresh(rows.map { it.fullName })) sources.search("$q fork:true", "updated", reserve = if (trigger == Trigger.MANUAL) 0 else 1).projects.let { l -> batch { l.forEach { ingest(x, it, 0, silent = false, onlyKnown = true) } } }
        for (r in rows) {
            val now = dao.repo(r.id) ?: continue
            if (now.lastSeen > r.lastSeen) continue
            // No salió: pudo cambiar de nombre o desaparecer. Solo se averigua para lo que sigues.
            val moved = if (dao.following(r.id) != null && asked++ < 2) sources.repo(r.fullName) else null
            if (moved != null) ingest(x, moved, 0, silent = false, onlyKnown = true) else dao.update(now.copy(lastSeen = x.at))
        }
    }

    private suspend fun follows(x: Session, trigger: Trigger) {
        val reserve = if (trigger == Trigger.MANUAL) 0 else RESERVE
        for (sub in dao.allSubscriptions().take(if (trigger == Trigger.ACTIVE) 3 else 12)) {
            if (trigger != Trigger.MANUAL && x.at - sub.lastCheck < 4 * 60_000L) continue
            if (sub.type == USER) user(x, sub, reserve) else project(x, sub, reserve)
        }
    }

    private suspend fun user(x: Session, sub: RadarSubscription, reserve: Int) {
        val (events, confirm) = sources.events(sub.target, sub.organization, reserve) ?: run { dao.update(sub.copy(lastCheck = x.at)); return }
        val since = maxOf(sub.createdAt, sub.lastEvent)
        for (e in events.filter { (it.at ?: 0) > since }.sortedBy { it.at }) {
            val known = dao.byCanonical(Canonical.of("https://github.com/${e.repo}"))
            if (e.type == UserEvent.Type.PUSH && (known == null || dao.following(known.id) == null)) continue
            // Pedir los datos de cada proyecto cuesta una consulta: si hay muchos, el resto queda para la próxima.
            val repo = known ?: run { if (x.details++ >= 8) return; sources.repo(e.repo)?.let { ingest(x, it, 0, silent = true, keep = true) } } ?: continue
            when (e.type) {
                UserEvent.Type.NEW_REPO, UserEvent.Type.MADE_PUBLIC -> x.news += news(repo, NewsType.AUTHOR_REPO, "repo:${repo.source}:${repo.externalId}", e.at, followed = true)
                UserEvent.Type.RELEASE -> e.release?.let { release(x, repo, it, alert = true, followed = true) }
                UserEvent.Type.PUSH -> if (dao.following(repo.id)?.commits == true) x.news += news(repo, NewsType.COMMIT, "commit:${repo.id}:${e.at?.div(RadarFilter.DAY)}", e.at, followed = true)
                UserEvent.Type.WIKI -> x.news += news(repo, NewsType.DOCS, "docs:${repo.id}:${e.at?.div(RadarFilter.DAY)}", e.at, followed = true)
            }
            dao.subscription(sub.id)?.let { dao.update(it.copy(lastEvent = e.at ?: it.lastEvent)) }
        }
        dao.subscription(sub.id)?.let { dao.update(it.copy(lastCheck = x.at)) }
        confirm()
    }

    private suspend fun project(x: Session, sub: RadarSubscription, reserve: Int) {
        val repo = sub.repoId?.let { dao.repo(it) } ?: return
        if (repo.source == SourceId.GITHUB.name) sources.releases(repo.fullName, reserve, etag = true)?.let { (list, confirm) ->
            // Lo publicado antes de empezar a seguirlo se guarda sin avisar.
            list.sortedBy { it.publishedAt }.forEach { release(x, repo, it, alert = (it.publishedAt ?: 0) > sub.createdAt && (sub.prereleases || !it.prerelease), followed = true) }
            latest(repo.id, list, x)
            confirm()
        }
        dao.update(sub.copy(lastCheck = x.at))
    }

    /**
     * Mira las publicaciones de lo que merece la pena, para saber si tiene APK antes de avisar. Primero lo que exige un radar tuyo; después lo que
     * guardas, lo que habla de Android y lo que más puntúa. Nunca todos: cada uno cuesta una de las 60 consultas por hora sin cuenta.
     */
    private suspend fun inspect(x: Session, trigger: Trigger) {
        val wanted = dao.repos((x.news + x.quiet).map { it.projectId }.distinct().take(400)).filter { r -> r.hasApk == null && r.source == SourceId.GITHUB.name && x.filters.any { it.apkOnly && it.matches(r.project(), x.at) } }
        val best = dao.toInspect(x.s.rules.minScore - 10, x.at - 7 * RadarFilter.DAY, x.at - RadarFilter.DAY, 60)
        val rich = gate.quota(com.nexus.os.core.radar.Service.GITHUB_CORE).auth
        for (r in (wanted + best).distinctBy { it.id }.take(when (trigger) { Trigger.MANUAL -> if (rich) 50 else 16; Trigger.PERIODIC -> if (rich) 25 else 8; Trigger.ACTIVE -> 2 })) look(r, x, if (trigger == Trigger.MANUAL) 5 else RESERVE)
        // Un radar que exige APK no avisa de lo que no la tiene.
        for (n in x.news.toList()) {
            val r = dao.repo(n.projectId) ?: continue
            val radars = x.filters.filter { ",${it.id}," in r.radars }
            if (!n.followed && radars.isNotEmpty() && radars.all { it.apkOnly } && r.hasApk != true) { x.news -= n; x.quiet += n } else x.news[x.news.indexOf(n)] = n.copy(score = r.score, level = if (n.level == Level.CRITICAL) n.level else x.s.rules.level(r.score, false, n.special))
        }
    }

    private suspend fun look(r: RadarRepository, x: Session, reserve: Int): RadarRepository {
        val (list, _) = sources.releases(r.fullName, reserve) ?: return r
        val custom = x.filters.any { it.builtIn.isEmpty() && it.apkOnly && ",${it.id}," in r.radars }
        list.forEach { release(x, r, it, alert = false, followed = false, note = true, custom = custom) }
        return latest(r.id, list, x) ?: r
    }

    /** Lo que se ve en pantalla se revisa antes que lo demás, sin tocar el margen reservado. */
    suspend fun see(ids: List<Long>) = withContext(Dispatchers.IO) {
        if (!network.online() || busy.isLocked) return@withContext
        try {
            val x = session()
            for (id in dao.unchecked(ids).take(4)) dao.repo(id)?.let { look(it, x, RESERVE) }
            if (dao.allSources().any { it.key == SourceId.HUGGING_FACE.name && it.enabled }) sizes(x, dao.unsized(ids).take(6))
        } catch (e: CancellationException) { throw e } catch (_: RadarWait) { } catch (_: NoConnection) { } catch (e: Exception) { log.error("Radar: a la vista", e) }
    }

    /** Vuelve a mirar las publicaciones de un proyecto porque lo pidió el usuario. */
    suspend fun releases(id: Long): RadarRepository? = withContext(Dispatchers.IO) { dao.repo(id)?.let { if (it.source == SourceId.GITHUB.name) look(it, session(), 0) else it } }

    private suspend fun latest(id: Long, list: List<Release>, x: Session): RadarRepository? {
        val r = dao.repo(id) ?: return null
        val top = list.maxByOrNull { it.publishedAt ?: 0 }
        val apk = list.filter { it.apks.isNotEmpty() }
        val out = r.copy(hasApk = r.hasApk == true || apk.isNotEmpty(), latestTag = top?.tag ?: r.latestTag, latestAt = top?.publishedAt ?: r.latestAt, releasesAt = x.at, apkAt = apk.mapNotNull { v -> v.apks.mapNotNull { it.createdAt }.maxOrNull() ?: v.publishedAt }.maxOrNull() ?: r.apkAt)
        return graded(out.copy(apkState = ApkState.of(r.project(), stored(id)).name), x).also { dao.update(it) }
    }

    /** Lee por dentro las mejores APK que todavía no se comprobaron: unos 100 KB cada una, sin descargarlas. */
    private suspend fun probes(x: Session, n: Int) {
        val rows = dao.listOnce(com.nexus.os.data.RadarList(apk = true, minScore = x.s.rules.minScore, limit = 40).sql()).map { it.repo }.filter { it.source == SourceId.GITHUB.name && it.light != Light.RED.name }
        var done = 0
        for (r in rows) { if (done >= n) break; if (dao.apks(r.id).isEmpty() && dao.state("probe:${r.id}") == null) { done++; memory.save("probe:${r.id}", "1"); try { probe(r.id) } catch (e: BadResponse) { log.add(EventLog.RADAR, "No pude leer la APK de ${r.fullName}: ${e.message}") } } }
    }

    /** Requisitos, permisos y firma de la APK más reciente, leídos de la propia APK. */
    suspend fun probe(id: Long): ApkInfo = withContext(Dispatchers.IO) {
        val versions = dao.releases(id).sortedByDescending { it.publishedAt ?: 0 }; val files = dao.assets(id)
        val a = versions.asSequence().flatMap { v -> files.filter { it.releaseId == v.id && it.apk && it.url.startsWith("https://") && it.name.endsWith(".apk", true) }.sortedByDescending { f -> com.nexus.os.core.radar.Asset(f.externalId, f.name, f.size).let { (if (it.fitsArm64) 2 else 0) + if (f.name.contains("arm64", true)) 1 else 0 } } }.firstOrNull() ?: throw BadResponse("No hay una APK que pueda leer")
        val info = probe.read(a.url, a.size)
        dao.save(info.row(a.id, id, now()))
        dao.repo(id)?.let { dao.update(graded(it, session())) }
        info
    }

    /** Consulta el tamaño real de los archivos de cada modelo y decide si cabe en este teléfono. */
    private suspend fun sizes(x: Session, ids: List<Long>) { for (id in ids) size(id, x) }
    suspend fun size(id: Long) = withContext(Dispatchers.IO) { size(id, session()) }
    private suspend fun size(id: Long, x: Session) {
        val r = dao.repo(id) ?: return; val old = dao.model(id) ?: return
        val m = sources.model(r.fullName)
        val files = m?.files ?: emptyList()
        val info = old.info(r.fullName).let { o -> o.copy(files = files, params = m?.params ?: o.params, paramsMeasured = m?.paramsMeasured ?: o.paramsMeasured, architecture = m?.architecture?.ifEmpty { o.architecture } ?: o.architecture, context = m?.context ?: o.context) }
        val (file, _) = ModelFit.best(x.device, info)
        dao.save(info.row(id, null).copy(files = ModelCodec.encode(files), filesAt = x.at, bestFile = file?.name.orEmpty()))
        dao.update(graded(r, x))
    }

    // --- Otras fuentes ---

    private suspend fun other(x: Session, src: RadarSource) {
        val first = src.lastRun == 0L
        var confirm: suspend () -> Unit = {}
        val found = when (src.kind) {
            SourceId.HUGGING_FACE.name -> sources.huggingFace()
            SourceId.FDROID.name -> sources.fdroid()
            SourceId.GITLAB.name -> sources.gitlab()
            SourceId.CODEBERG.name -> sources.codeberg()
            SourceId.HACKER_NEWS.name -> sources.hackerNews(maxOf(src.lastRun - Planner.OVERLAP, x.at - 2 * RadarFilter.DAY))
            else -> sources.feed(src.url).let { (l, done) -> confirm = done; l }
        }
        batch { found.forEach { add(x, it, first) } }
        confirm()
    }

    private suspend fun add(x: Session, f: Found, silent: Boolean) {
        val old = dao.repo(f.project.source.name, f.project.externalId)
        // Un cambio de F-Droid sin nombre solo interesa si la aplicación ya estaba guardada.
        if (old == null && f.project.source == SourceId.FDROID && f.project.name == f.project.externalId) return
        val r = ingest(x, if (old != null && f.project.name == f.project.externalId) old.project() else f.project, 0, silent, model = f.model) ?: return
        f.release?.let { release(x, r, it, alert = !silent && dao.following(r.id) != null, followed = true); latest(r.id, listOf(it), x) }
    }

    // --- Guardar ---

    /** Puntuación explicada de un proyecto con todo lo que se sabe de él. */
    suspend fun rating(r: RadarRepository, taste: Map<String, Double>? = null, at: Long = now()): Score = settings.value.let { s ->
        Relevance.score(r.project(), s.interests, evidence(r, null), taste ?: if (s.learning) dao.preferences().associate { it.trait to it.weight } else emptyMap(), s.weights, at)
    }
    private suspend fun evidence(r: RadarRepository, model: ModelInfo?) = Evidence(if (r.id == 0L) emptyList() else dao.snapshots(r.id).map { it.point() }, if (r.hasApk == null) null else stored(r.id), if (r.about == 0) 0 else dao.twins(r.about, r.owner), r.lightOf, r.lightWhy, model ?: if (r.id == 0L) null else dao.model(r.id)?.info(r.fullName))
    suspend fun stored(id: Long): List<Release> = if (id == 0L) emptyList() else dao.assets(id).let { a -> dao.releases(id).map { it.release(a) } }

    /** Compatibilidad con este teléfono, con lo que se haya podido comprobar hasta ahora. */
    suspend fun fit(r: RadarRepository, d: DeviceProfile = device(), model: ModelInfo? = null): Fit {
        val m = model ?: if (r.id == 0L) null else dao.model(r.id)?.info(r.fullName)
        if (m != null) return ModelFit.best(d, m).second
        val sheet = if (r.id == 0L) null else dao.analysis(r.id, RadarAnalyst.SHEET)?.let { ReviewCodec.decode(it.text) }
        return AppFit.of(d, r.project(), if (r.hasApk == null) null else stored(r.id), if (r.hasApk == true) dao.apks(r.id).firstOrNull()?.info() else null, sheet?.readme.orEmpty(), sheet?.minSdk)
    }

    /** Recalcula compatibilidad y puntuación. No guarda. */
    private suspend fun graded(r: RadarRepository, x: Session, model: ModelInfo? = null): RadarRepository {
        val f = fit(r, x.device, model)
        val with = r.copy(light = f.light.name, lightWhy = f.why, compat = com.nexus.os.core.radar.Compatibility.of(r.project(), if (r.hasApk == true) stored(r.id) else emptyList()).level.name)
        return with.copy(score = Relevance.score(with.project(), x.s.interests, evidence(with, model), x.taste, x.s.weights, x.at).total)
    }
    /** Tras leer la ficha de un proyecto se sabe más: se vuelve a calificar. */
    suspend fun regrade(id: Long) { dao.repo(id)?.let { dao.update(graded(it, session())) } }

    /**
     * Guarda o actualiza un proyecto y anota la novedad. [radar]: el que hizo la consulta; ahí GitHub ya comprobó las palabras clave.
     * Devuelve null si no interesa lo bastante como para guardarlo.
     */
    private suspend fun ingest(x: Session, p: Project, radar: Long, silent: Boolean, onlyKnown: Boolean = false, keep: Boolean = false, model: ModelInfo? = null): RadarRepository? {
        val at = now()
        var old = dao.repo(p.source.name, p.externalId)
        if (old == null) {
            // El mismo proyecto por otra fuente: se anota dónde más está y no se avisa dos veces.
            (dao.byCanonical(p.canonical) ?: p.homepage.takeIf { it.isNotEmpty() && p.source == SourceId.FDROID }?.let { dao.byCanonical(Canonical.of(it)) })?.let { twin ->
                if (twin.source == p.source.name) old = twin // Borrado y vuelto a crear con el mismo nombre.
                else { if (p.source.name !in twin.alsoIn) dao.update(twin.copy(alsoIn = (twin.alsoIn.split(',') + p.source.name).filter { it.isNotEmpty() }.joinToString(","))); return twin }
            }
        }
        if (old == null && onlyKnown) return null
        val matched = x.filters.filter { f -> if (f.id == radar) f.copy(keywords = emptyList()).matches(p, at, old?.hasApk) else f.matches(p, at, old?.hasApk) }
        val base = p.row(old, at)
        val radars = (base.radars.split(',') + matched.map { "${it.id}" }).filter { it.isNotEmpty() }.distinct().joinToString(",", ",", ",").replace(",,", ",")
        var row = base.copy(radars = radars)
        if (old == null) {
            row = graded(row.copy(apkState = ApkState.of(p, null).name), x, model)
            val custom = matched.any { it.builtIn.isEmpty() }
            val official = model != null && !model.lineage.derived && model.lineage != com.nexus.os.core.radar.Lineage.UNKNOWN
            if (!keep && !custom && !official && !critical(p, matched) && (model == null || row.score < 25) && (matched.isEmpty() && row.score < x.s.bands.mid || row.score < x.s.keepFrom)) return null
            row = row.copy(id = dao.insert(row))
            x.added++
            if (row.stars != null) dao.insert(RadarSnapshot(repoId = row.id, at = at, stars = row.stars!!, forks = row.forks ?: 0))
            model?.let { dao.save(it.row(row.id, null)) }
            // Una cuantización o una conversión no es un modelo nuevo: se guarda, pero no se anuncia como tal.
            val type = when { model != null && model.lineage.derived && model.lineage != com.nexus.os.core.radar.Lineage.FINETUNE && model.lineage != com.nexus.os.core.radar.Lineage.MERGE -> NewsType.NEW_QUANT; !row.isNew -> NewsType.DISCOVERED; model != null -> NewsType.NEW_MODEL; else -> NewsType.NEW_REPO }
            val n = news(row, type, "repo:${row.source}:${row.externalId}", row.createdAt, matched, model = model).let { if (type == NewsType.NEW_QUANT) it.copy(alert = if (it.alert == Alert.OFF) Alert.OFF else Alert.LOW, level = Level.LOW) else it }
            if (silent) x.quiet += n else x.news += n
            return row
        }
        val points = dao.snapshots(row.id)
        if (row.stars != null && (points.isEmpty() || at - points.last().at > 9 * 60_000L)) dao.insert(RadarSnapshot(repoId = row.id, at = at, stars = row.stars!!, forks = row.forks ?: 0))
        val fresh = dao.snapshots(row.id).map { it.point() }
        val speed = Growth.momentum(fresh, row.createdAt, row.pushedAt, at)
        val grown = Growth.report(fresh, row.createdAt, at)
        model?.let { dao.save(it.row(row.id, dao.model(row.id))) }
        row = graded(row.copy(momentum = speed?.let { (it * 1000).toInt() }, gained = grown.h24 ?: grown.h6 ?: grown.observed?.stars, speed = grown.speed, percent = grown.percent, accel = grown.acceleration, sustained = grown.sustained, grownAt = if (grown.measured || grown.observed != null) at else row.grownAt), x)
        dao.update(row)
        val sub = dao.following(row.id)
        if (old!!.fullName != row.fullName && old!!.source == SourceId.GITHUB.name) {
            val n = news(row, NewsType.RENAMED, "name:${row.id}:${row.fullName}", at, matched, followed = sub != null)
            if (sub != null) x.news += n else x.quiet += n
        }
        if (sub?.commits == true && (row.pushedAt ?: 0) > maxOf(old!!.pushedAt ?: 0, sub.createdAt)) x.news += news(row, NewsType.COMMIT, "commit:${row.id}:${row.pushedAt!! / RadarFilter.DAY}", row.pushedAt, matched, followed = true)
        val fast = (grown.h24 ?: 0) >= maxOf(30, (row.stars ?: 0) / 10) || (grown.h6 ?: 0) >= maxOf(10, (row.stars ?: 0) / 10)
        if (fast && x.filters.any { it.builtIn == Planner.TRENDING }) {
            val n = news(row, NewsType.TRENDING, "trend:${row.id}:${at / (7 * RadarFilter.DAY)}", at, matched)
            if (silent) x.quiet += n else x.news += n
        }
        return row
    }

    /** Coincide con algo que elegiste expresamente: un tema crítico o un radar tuyo de prioridad máxima. */
    private fun critical(p: Project, matched: List<RadarFilter>) = matched.any { it.builtIn.isEmpty() && it.alert == Alert.HIGH } || settings.value.critical.any { com.nexus.os.core.radar.Words.matches(p.text, it) }

    private suspend fun news(r: RadarRepository, type: NewsType, key: String, at: Long?, matched: List<RadarFilter> = emptyList(), followed: Boolean = false, model: ModelInfo? = null): News {
        val mark = dao.mark(r.id)
        val alert = if (mark?.muted == true || mark?.interest == -1) Alert.OFF else if (followed) Alert.NORMAL else matched.map { it.alert }.minByOrNull { it.ordinal } ?: Alert.LOW
        val p = r.project(); val s = settings.value
        val critical = critical(p, matched)
        val special = Special.of(p, type, r.score, model, followed)
        return News(key, type, r.id, r.fullName, r.score, alert, r.categoryList.firstOrNull() ?: com.nexus.os.core.radar.Category.OTHER, followed && alert != Alert.OFF, at, s.rules.level(r.score, critical, special), special?.takeIf { it in s.rules.specials })
    }

    /** Guarda una versión y sus archivos. Una APK añadida después a una versión ya vista también cuenta como novedad. */
    private suspend fun release(x: Session, r: RadarRepository, v: Release, alert: Boolean, followed: Boolean, /** Anotar en el historial las APK encontradas al revisar. */ note: Boolean = false, custom: Boolean = false) {
        val id = dao.insert(RadarRelease(repoId = r.id, externalId = v.id, tag = v.tag, name = v.name, publishedAt = v.publishedAt, prerelease = v.prerelease, notes = v.notes, url = v.url, seenAt = now()))
        val fresh = id != -1L
        val release = if (fresh) id else dao.release(r.id, v.id)?.id ?: return
        val apk = v.assets.map { a -> a to dao.insert(RadarAsset(releaseId = release, externalId = a.id, name = a.name, size = a.size, digest = a.digest, url = a.url, apk = a.isApk, downloads = a.downloads, createdAt = a.createdAt, seenAt = now())) }.filter { (a, n) -> n != -1L && a.isApk }.map { it.first }
        // «Nueva» es la que apareció después de la búsqueda anterior. Una APK de hace meses que se ve hoy por primera vez no lo es.
        val born = apk.mapNotNull { it.createdAt }.maxOrNull() ?: v.publishedAt
        if (note) {
            if (apk.isEmpty()) return
            val new = born != null && x.previous != null && born >= x.previous - 10 * 60_000L
            val n = news(r, if (new) NewsType.NEW_APK else NewsType.FOUND_APK, "release:${r.id}:${v.id}", born, followed = false).copy(title = "${r.fullName} ${v.tag}")
            if (new && custom) x.news += n.copy(level = Level.CRITICAL, alert = Alert.HIGH) else x.quiet += n
            return
        }
        val type = when { apk.isNotEmpty() -> NewsType.NEW_APK; !fresh -> return; v.prerelease -> NewsType.PRERELEASE; else -> NewsType.NEW_RELEASE }
        val n = news(r, type, if (fresh) "release:${r.id}:${v.id}" else "apk:${r.id}:${v.id}", v.publishedAt, followed = followed).copy(title = "${r.fullName} ${v.tag}")
        if (alert) x.news += n
    }

    // --- Avisar ---

    private suspend fun tell(x: Session, previous: Long?, trigger: Trigger) {
        val all = x.news + x.quiet
        val known = all.map { it.key }.distinct().chunked(400).flatMap { dao.known(it) }.toSet()
        val rules = if (x.s.notifyWifiOnly && network.metered()) x.s.rules.copy(enabled = false) else x.s.rules
        val away = trigger != Trigger.MANUAL && previous != null && x.at - previous > AWAY && x.s.afterOffline
        var d = Alerts.decide(x.news, rules, dao.soundedSince(x.at - Growth.HOUR), known, LocalTime.now().let { it.hour * 60 + it.minute }, first = previous == null)
        val allowed = notifier.allowed()
        // Tras muchas horas sin consultar, un solo resumen en lugar de una lista de avisos.
        val summary = away && d.single.size + d.grouped.size > 2
        if (summary) d = d.copy(single = d.single.filter { it.followed }, grouped = emptyList(), silent = d.silent + (d.single + d.grouped).filter { !it.followed })
        suspend fun save(l: List<News>, state: String) = l.filter { it.key !in known }.forEach { n -> dao.insert(RadarNotification(key = n.key, type = n.type.name, repoId = n.projectId, title = n.title, score = n.score, at = now(), eventAt = n.at, state = state, followed = n.followed, level = n.level.name, special = n.special?.name.orEmpty())) }
        if (x.s.translate) translate(d.single.map { it.projectId } + d.grouped.take(6).map { it.projectId })
        val told = dao.repos((d.single + d.grouped).map { it.projectId }.distinct()).associateBy { it.id }
        if (allowed) {
            for (n in d.single) told[n.projectId]?.let { notifier.one(n, it, x.s.bands.top) }
            if (d.grouped.isNotEmpty()) notifier.group(d.grouped, told)
        }
        save(d.single, if (allowed) "sola" else "sin permiso"); save(d.grouped, if (allowed) "grupo" else "sin permiso"); save(d.silent, "callada"); save(x.quiet, "callada")
        if (summary && allowed) notifier.digest(digest("Mientras no tenías conexión", previous!!))
        after(told.values.toList())
    }

    /** Resumen por plantilla de lo detectado desde [since]. */
    suspend fun digest(title: String, since: Long): String {
        val list = dao.newsSince(since)
        val repos = dao.repos(list.map { it.repoId }.distinct().take(900)).associateBy { it.id }
        val marks = dao.allMarks().associateBy { it.repoId }
        val items = list.groupBy { it.repoId }.mapNotNull { (id, l) ->
            val r = repos[id] ?: return@mapNotNull null
            if (marks[id]?.muted == true || marks[id]?.interest == -1) return@mapNotNull null
            val n = l.first()
            com.nexus.os.core.radar.DigestItem(r.fullName, r.score, NewsType.valueOf(n.type), r.categoryList, r.hasApk == true, n.followed || marks[id]?.favorite == true, r.nexusPart.isNotEmpty(), r.spanish.ifEmpty { com.nexus.os.core.radar.Blurb.of(r.project(), r.hasApk == true) })
        }
        return com.nexus.os.core.radar.Digest.text(title, items, repos.size)
    }

    // --- Lo que pide el usuario ---

    /** Busca ahora en GitHub y guarda lo encontrado, sin avisos. */
    suspend fun search(words: List<String>, days: Int? = null, language: String = "", minStars: Int? = null, readme: Boolean = false, updated: Boolean = false): List<RadarRepository> = withContext(Dispatchers.IO) {
        seed()
        val x = session()
        var q = Planner.manual(words, now(), days, language, minStars)
        if (updated) q = q.replace("created:", "pushed:")
        if (readme) q += " in:name,description,topics,readme"
        _state.update { it.copy(running = true, phase = "Buscando «${words.joinToString(" ")}» en GitHub") }
        try {
            sources.search(q, if (days != null) "updated" else "", patience = 20_000).projects.take(60).let { l -> buildList { batch { l.forEach { p -> ingest(x, p, 0, silent = true, keep = true)?.let(::add) } } } }.sortedByDescending { it.score }
        } finally { if (!busy.isLocked) _state.update { it.copy(running = false, phase = "") } }
    }

    /** Resultado de buscar en internet: lo encontrado, con su fuente, y lo que no se pudo consultar. */
    data class Online(val ids: List<Long>, val counts: Map<SourceId, Int>, val notes: List<String>)

    /** «Buscar en internet»: pregunta a cada fuente activada y guarda lo encontrado, sin avisos. */
    suspend fun search(ask: Ask): Online = withContext(Dispatchers.IO) {
        seed()
        if (!network.online()) throw NoConnection()
        val x = session(); val on = dao.allSources().filter { it.enabled }.mapNotNull { r -> SourceId.entries.firstOrNull { it.name == r.kind } }.toSet()
        val counts = linkedMapOf<SourceId, Int>(); val notes = mutableListOf<String>(); val ids = linkedSetOf<Long>()
        val plain = ask.plain()
        suspend fun from(s: SourceId, f: suspend () -> List<Found>) {
            if (s !in on) return
            _state.update { it.copy(running = true, phase = "Buscando en ${s.label}") }
            try {
                val found = f().take(60)
                batch { found.forEach { e -> ingest(x, e.project, 0, silent = true, keep = true, model = e.model)?.let { r -> ids += r.id } } }
                counts[s] = found.size
            } catch (e: CancellationException) { throw e } catch (e: NoConnection) { if (!network.online()) throw e; notes += "${s.label} no respondió" } catch (e: Exception) { notes += e.message ?: "${s.label} no respondió" }
        }
        try {
            if (ask.models || ask.gguf || ask.ramGb != null) from(SourceId.HUGGING_FACE) { sources.models(com.nexus.os.core.radar.Models.search((ask.words.filter { it != "ai" } + listOfNotNull("gguf".takeIf { ask.gguf || ask.ramGb != null })).joinToString(" ").ifEmpty { "gguf" }, if (ask.maxAge != null) "createdAt" else "trendingScore")) }
            from(SourceId.GITHUB) { sources.search(ask.github(now()), if (ask.maxAge != null) "updated" else "", patience = 20_000).projects.map { Found(it) } }
            if (!ask.models && plain.isNotEmpty()) {
                if (ask.android || ask.apk || ask.noRoot || ask.free) from(SourceId.FDROID) { sources.fdroidSearch(plain.replace("alternative", "").trim().ifEmpty { "android" }).map { Found(it) } }
                from(SourceId.GITLAB) { sources.gitlab(listOf(plain)) }; from(SourceId.CODEBERG) { sources.codeberg(listOf(plain)) }; from(SourceId.HACKER_NEWS) { sources.hackerNewsSearch(plain) }
            }
            // Para cumplir «con APK» o «que quepa en 8 GB» hay que comprobarlo: solo en los primeros, que cada comprobación cuesta una consulta.
            val top = dao.repos(ids.toList()).sortedByDescending { it.score }
            try { if (ask.apk) for (r in top.filter { it.source == SourceId.GITHUB.name && it.hasApk == null }.take(10)) look(r, x, 5) } catch (e: RadarWait) { notes += e.message!! }
            if (ask.ramGb != null) sizes(x, dao.unsized(top.map { it.id }).take(12))
        } finally { if (!busy.isLocked) _state.update { it.copy(running = false, phase = "") } }
        Online(ids.toList(), counts, notes)
    }

    /** «Buscar en mi radar»: solo la base de datos del teléfono. */
    suspend fun local(ask: Ask, limit: Int = 200): List<com.nexus.os.data.RadarRow> = withContext(Dispatchers.Default) {
        val t = now()
        val rows = dao.listOnce(com.nexus.os.data.RadarList(source = if (ask.models && ask.gguf) SourceId.HUGGING_FACE.name else "", bornAfter = ask.maxAge?.let { t - it } ?: 0, limit = 5_000).sql())
        val models = if (ask.models || ask.gguf || ask.ramGb != null) rows.map { it.repo.id }.chunked(800).flatMap { dao.models(it) }.associateBy { it.repoId } else emptyMap()
        rows.filter { x -> ask.ok(x.repo.project(), x.repo.spanish, x.repo.hasApk, x.repo.lightOf, models[x.repo.id]?.info(x.repo.fullName), t) }.take(limit)
    }

    /** Las listas de «Lo mejor para ti». La de hoy se rehace con lo nuevo; las de días anteriores sirven para no repetir. */
    suspend fun top(kind: TopKind): List<Pair<RadarRepository, String>> = withContext(Dispatchers.Default) {
        val t = now(); val day = com.nexus.os.ai.AiEngine.startOfDay()
        // De madrugada «hoy» estaría vacío: cuenta también lo de las últimas seis horas.
        val today = minOf(day, t - RadarFilter.DAY / 4)
        val since = when (kind) { TopKind.DAY -> today; TopKind.H24 -> t - RadarFilter.DAY; TopKind.WEEK -> t - 7 * RadarFilter.DAY; else -> t - 60 * RadarFilter.DAY }
        val rows = dao.candidates(since, 1_500); val models = rows.filter { it.source == SourceId.HUGGING_FACE.name }.map { it.id }.toSet()
        val taste = if (settings.value.learning) dao.preferences().associate { it.trait to it.weight } else emptyMap()
        val picks = TopTen.choose(kind, rows.map { Candidate(it.id, it.project(), it.score, it.firstSeen, it.hasApk, it.lightOf, it.momentum, it.latestAt, it.id in models) }, dao.shown(kind.name, day, day - 7 * RadarFilter.DAY).associate { it.repoId to it.n }, t, today, taste)
        dao.clearTop(kind.name, day); dao.insert(picks.mapIndexed { i, p -> com.nexus.os.data.RadarTop(kind.name, day, i, p.id, p.why) })
        val by = rows.associateBy { it.id }
        picks.mapNotNull { p -> by[p.id]?.let { it to p.why } }
    }

    /** Visitar una sección o comparar también dice algo de tus gustos, si autorizaste aprender. */
    suspend fun visited(c: com.nexus.os.core.radar.Category) { if (settings.value.learning) { val k = "cat:${c.name}"; val w = dao.preferences().firstOrNull { it.trait == k }?.weight ?: 0.0; dao.save(RadarPreference(k, (w + 0.02).coerceAtMost(0.6), now())) } }
    suspend fun compared(ids: List<Long>) { if (settings.value.learning) dao.repos(ids).forEach { learn(it, 0.2) } }

    suspend fun open(id: Long) {
        if (current.value == id) return
        current.value = id
        if (settings.value.learning) dao.repo(id)?.let { learn(it, 0.1) }
    }

    suspend fun mark(id: Long, mark: Mark, on: Boolean = true) {
        val r = dao.repo(id) ?: return
        val f = dao.mark(id) ?: RadarFavorite(id, at = now())
        val next = when (mark) {
            Mark.LIKE, Mark.MORE -> f.copy(interest = if (on) 1 else 0); Mark.DISLIKE -> f.copy(interest = if (on) -1 else 0); Mark.MUTE -> f.copy(muted = on); Mark.LATER -> f.copy(later = on); Mark.FAVORITE -> f.copy(favorite = on); Mark.NEXUS -> f.copy(nexus = on)
        }.copy(at = now())
        if (!next.favorite && !next.later && !next.muted && !next.nexus && next.interest == 0) dao.deleteMark(id) else dao.save(next)
        if (settings.value.learning) learn(r, if (on) mark.amount else -mark.amount)
    }

    private suspend fun learn(r: RadarRepository, amount: Double) {
        val have = dao.preferences().associate { it.trait to it.weight }
        Taste.learn(r.project(), amount).forEach { (t, w) -> dao.save(RadarPreference(t, ((have[t] ?: 0.0) + w * 0.5).coerceIn(-1.0, 1.0), now())) }
    }

    /** Guarda el proyecto si hace falta y lo devuelve. [ref]: «dueño/repositorio» o un enlace. */
    suspend fun fetch(ref: String): RadarRepository = withContext(Dispatchers.IO) {
        val name = Canonical.github(ref) ?: throw BadResponse("Eso no es un proyecto de GitHub")
        dao.byCanonical(Canonical.of("https://github.com/$name")) ?: run { seed(); sources.repo(name)?.let { ingest(session(), it, 0, silent = true, keep = true) } } ?: throw BadResponse("No encontré «$name» en GitHub")
    }

    suspend fun followProject(id: Long, commits: Boolean = false): String {
        val r = dao.repo(id) ?: return "Ese proyecto ya no está guardado"
        if (r.source != SourceId.GITHUB.name && r.source != SourceId.FDROID.name) return "Solo puedo seguir versiones de proyectos de GitHub y F-Droid"
        if (dao.insert(RadarSubscription(type = REPO, target = "${r.source}:${r.externalId}", repoId = id, commits = commits, createdAt = now())) == -1L) return "Ya sigues ${r.fullName}"
        if (settings.value.learning) learn(r, 0.8)
        return "Sigues ${r.fullName}. Te avisaré de sus nuevas versiones y APK"
    }

    suspend fun followUser(text: String): String = withContext(Dispatchers.IO) {
        val login = Canonical.githubUser(text) ?: return@withContext "Escribe un usuario de GitHub o su enlace"
        val account = sources.user(login) ?: return@withContext "No existe «$login» en GitHub"
        if (dao.insert(RadarSubscription(type = USER, target = account.login, organization = account.organization, createdAt = now(), note = account.name)) == -1L) "Ya sigues a ${account.login}"
        else "Sigues a ${account.login}${if (account.organization) " (organización)" else ""}. Te avisaré de sus repositorios y versiones nuevas. GitHub publica esa actividad con un retraso de entre 30 segundos y 6 horas"
    }

    suspend fun setCommits(id: Long, on: Boolean) { dao.following(id)?.let { dao.update(it.copy(commits = on)) } }
    suspend fun unfollow(id: Long) = dao.deleteSubscription(id)
    suspend fun forget() = dao.forget()

    suspend fun saveFilter(f: RadarFilter): String? {
        f.problem()?.let { return it }
        val old = dao.allFilters().firstOrNull { it.id == f.id }
        val row = RadarFilterRow(f.id, old?.builtIn.orEmpty(), FilterCodec.encode(f), f.enabled, old?.position ?: 100)
        if (old == null) dao.insert(row.copy(id = 0)) else dao.update(row)
        return null
    }

    suspend fun addFeed(raw: String): String {
        val url = Sources.feedUrl(raw) ?: return "Solo valen direcciones públicas que empiecen por https://"
        return try { val n = sources.feed(url).first.size; dao.save(RadarSource("RSS:$url", "RSS", url.removePrefix("https://").substringBefore('/'), url, enabled = true)); "Fuente añadida, con $n entradas" }
        catch (e: CancellationException) { throw e } catch (e: Exception) { "No pude leerla: ${e.message}" }
    }

    /** Comprueba el permiso de GitHub sin gastar cuota, y avisa si puede hacer más de lo que el radar necesita. */
    suspend fun checkToken(): String = withContext(Dispatchers.IO) {
        val scopes = sources.tokenScopes()
        if (scopes.isNotEmpty()) "Funciona, pero ese permiso también permite: ${scopes.joinToString(", ")}. El radar solo lee. Es más prudente crear uno de solo lectura" else "Funciona. 5000 consultas por hora"
    }

    /** Recalcula las puntuaciones guardadas al cambiar intereses, pesos o preferencias. */
    fun rescore() { scope.launch { val x = session(); dao.best("", 0, false, 3_000).chunked(100).forEach { l -> batch { l.forEach { r -> graded(r, x).let { if (it != r) dao.update(it) } } } } } }

    /** Mediana del tiempo entre la creación de un proyecto y su detección, en la última semana. Lo creado antes de empezar a mirar no cuenta. */
    suspend fun latency(): Long? = dao.delays(maxOf(now() - 7 * RadarFilter.DAY, dao.state(FIRST)?.at ?: now())).filter { it in 0..3 * RadarFilter.DAY }.let { if (it.size < 5) null else it[it.size / 2] }

    private suspend fun clean(s: RadarSettings) {
        val t = now()
        if (t - (dao.state(CLEANED)?.at ?: 0) < 20 * Growth.HOUR) return
        dao.prune(t - s.keepDays * RadarFilter.DAY); dao.trim(s.keepMax)
        dao.thinSnapshots(t - 8 * RadarFilter.DAY, t - 2 * RadarFilter.DAY, 6 * Growth.HOUR); dao.thinSnapshots(0, t - 8 * RadarFilter.DAY, RadarFilter.DAY); dao.pruneSnapshots(t - 90 * RadarFilter.DAY)
        dao.pruneTop(t - 30 * RadarFilter.DAY); dao.pruneNews(t - 60 * RadarFilter.DAY); dao.pruneUsage(t - 35 * RadarFilter.DAY); dao.pruneEtags(t - 30 * RadarFilter.DAY)
        memory.save(CLEANED, "1")
    }

    companion object {
        /** Fila de prueba, con la misma forma que las que guarda una búsqueda. */
        @androidx.annotation.VisibleForTesting fun testRow(p: Project, at: Long): RadarRepository = p.row(null, at).copy(score = 40 + (p.externalId.hashCode() and 63))
        const val USER = "USER"; const val REPO = "REPO"; const val LAST = "sync:last"; /** Último intento, saliera bien o no. */ const val TRY = "sync:try"; const val FIRST = "sync:first"; const val CLEANED = "sync:clean"
        /** De las 60 consultas por hora sin cuenta, las que el trabajo en segundo plano no toca. */
        const val RESERVE = 20
        const val AWAY = 6 * 3_600_000L
        val FEEDS = listOf("Product Hunt (canal público)" to "https://www.producthunt.com/feed", "Blog de Kotlin" to "https://blog.jetbrains.com/kotlin/feed/", "Blog de desarrolladores de Google" to "https://developers.googleblog.com/feeds/posts/default", "Android Developers" to "https://android-developers.googleblog.com/atom.xml", "Novedades de GitHub" to "https://github.blog/changelog/feed/", "Blog de Hugging Face" to "https://huggingface.co/blog/feed.xml", "Noticias de F-Droid" to "https://f-droid.org/feed.xml")
    }
}
