package com.nexus.os

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.room.Room
import androidx.room.withTransaction
import com.nexus.os.ai.AiEngine
import com.nexus.os.ai.CatalogRepository
import com.nexus.os.assistant.AgentController
import com.nexus.os.assistant.AssistantEngine
import com.nexus.os.assistant.CommandExecutor
import com.nexus.os.assistant.SessionNotice
import com.nexus.os.automation.Reminders
import com.nexus.os.automation.Routines
import com.nexus.os.core.ai.OpenUncensoredClient
import com.nexus.os.core.skill.LearningPolicy
import com.nexus.os.agents.AgentEngine
import com.nexus.os.agents.AgentService
import com.nexus.os.agents.AgentSettingsStore
import com.nexus.os.agents.AgentTools
import com.nexus.os.code.CodeDocs
import com.nexus.os.code.CodeEngine
import com.nexus.os.code.CodeGo
import com.nexus.os.code.CodeService
import com.nexus.os.code.CodeSettingsStore
import com.nexus.os.code.CodeTermux
import com.nexus.os.code.CodeTools
import com.nexus.os.code.JsSandbox
import com.nexus.os.code.Projects
import com.nexus.os.core.code.UrlWeb
import com.nexus.os.core.code.Web
import com.nexus.os.data.Backup
import com.nexus.os.data.EventLog
import com.nexus.os.data.NexusDatabase
import com.nexus.os.data.Routine
import com.nexus.os.data.SecretStore
import com.nexus.os.data.SettingsStore
import com.nexus.os.device.DeviceControls
import com.nexus.os.device.PowerMeter
import com.nexus.os.diagnostics.Diagnostics
import com.nexus.os.files.DocumentReader
import com.nexus.os.files.FileStore
import com.nexus.os.core.radar.Http
import com.nexus.os.radar.Network
import com.nexus.os.radar.RadarAnalyst
import com.nexus.os.radar.RadarBackup
import com.nexus.os.radar.RadarEngine
import com.nexus.os.radar.RadarNotifier
import com.nexus.os.radar.RadarSchedule
import com.nexus.os.radar.RadarSettingsStore
import com.nexus.os.radar.RadarTools
import com.nexus.os.radar.RadarTranslator
import com.nexus.os.radar.RadarTranslations
import com.nexus.os.radar.RadarPictures
import com.nexus.os.radar.ApkProbe
import com.nexus.os.device.DeviceProbe
import com.nexus.os.radar.UrlHttp
import com.nexus.os.research.ReportPdf
import com.nexus.os.research.ResearchEngine
import com.nexus.os.research.ResearchService
import com.nexus.os.research.SearchProvider
import com.nexus.os.research.WebReader
import com.nexus.os.research.WebSearch
import com.nexus.os.screen.NexusAccessibilityService
import com.nexus.os.screen.Ocr
import com.nexus.os.screen.PageReader
import com.nexus.os.screen.ScreenReader
import com.nexus.os.screen.Summarizer
import com.nexus.os.skills.SkillManager
import com.nexus.os.skills.Teacher
import com.nexus.os.terminal.CommandProposer
import com.nexus.os.terminal.Termux
import com.nexus.os.ui.Page
import com.nexus.os.visual.VisualAssistant
import com.nexus.os.voice.Listener
import com.nexus.os.voice.Speaker
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.lang.ref.WeakReference

object Channels {
    const val SESSION = "sesion"
    const val REMINDERS = "recordatorios"
    const val ROUTINES = "rutinas"
}

open class NexusApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(Channels.REMINDERS, "Recordatorios", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(Channels.ROUTINES, "Rutinas", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(Channels.SESSION, "Control y captura de pantalla", NotificationManager.IMPORTANCE_LOW))
        graph = createGraph()
        registerActivityLifecycleCallbacks(graph.visible)
        recordCrashes()
        graph.radarNotifier.createChannels()
        graph.scope.launch { graph.routines.scheduleMaintenance(); graph.routines.restore(); if (radarInBackground) graph.radarSchedule.apply(opening = true) }
    }

    /** En las pruebas el radar solo consulta cuando la prueba lo pide. */
    protected open val radarInBackground = true

    /** Las pruebas en dispositivo lo sustituyen para hablar con un servidor local. */
    protected open fun createGraph() = AppGraph(this)

    /** Guarda el último fallo grave en un archivo y lo pasa al registro en el siguiente arranque. */
    private fun recordCrashes() {
        val file = File(filesDir, "crash.txt")
        if (file.exists()) { graph.log.add(EventLog.ERROR, "Cierre inesperado anterior:\n" + file.readText()); file.delete() }
        val default = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { file.writeText(e.stackTraceToString().take(550)) }
            default?.uncaughtException(t, e)
        }
    }
}

/** Dependencias de la aplicación, creadas una sola vez y sin bibliotecas de inyección. */
class AppGraph(
    app: Application,
    baseUrl: String = OpenUncensoredClient.BASE_URL,
    /** Solo para pruebas: páginas de un servidor en el propio teléfono y un buscador simulado. */
    localPages: Boolean = false,
    search: SearchProvider = WebSearch(),
    radarHttp: Http = UrlHttp(),
    codeWeb: Web = UrlWeb(),
) {
    /** Un fallo en una tarea de fondo se anota y solo termina esa tarea: no cierra la aplicación con todo lo demás. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> unexpected(e) })
    private fun unexpected(e: Throwable) { android.util.Log.e("NEXUS-FALLO", "Tarea de fondo", e); if (e is Error && e !is NotImplementedError && e !is AssertionError) throw e; log.error("Fallo interno", e) }
    val visible = VisibleActivity()
    internal val database = Room.databaseBuilder(app, NexusDatabase::class.java, "nexus.db").build()
    val dao = database.dao()
    val radarDao = database.radar()
    val log = EventLog(dao, scope)
    val secrets = SecretStore(app)
    val settings = SettingsStore(app)
    val client = OpenUncensoredClient(secrets::apiKey, baseUrl)
    val catalog = CatalogRepository(client, File(app.filesDir, "models.json"), scope)
    val ai = AiEngine(client, catalog, dao, settings)
    val device = DeviceControls(app)
    val speaker = Speaker(app)
    val listener = Listener(app)
    val reminders = Reminders(app, dao)
    val routines = Routines(app, dao)
    val files = FileStore(app, log)
    val termux = Termux(app, log)
    val proposer = CommandProposer(ai)
    val ocr = Ocr()
    val power = PowerMeter(app)
    val screen = ScreenReader(ocr, settings)
    private val summarizer = Summarizer(ai, settings)
    val pageReader = PageReader(screen, summarizer)
    val documents = DocumentReader(app, files, ocr)
    val backup: Backup = Backup(app, dao, settings, routines, reminders, { radarBackup }, { database.agents() }) { LearningPolicy(screen.detector(), app.packageName) }
    val diagnostics by lazy { Diagnostics(app, this) }
    val commands: CommandExecutor = CommandExecutor(app, device, dao, reminders, routines, speaker, screen, pageReader, files, documents, summarizer, diagnose = { diagnostics.quickSummary() }, core = { t -> core.order(t).onSuccess { goTo.value = Page.CORE } }, stop = { agent.stop("Detenido por ti") }, simulate = { agent.simulate(it) }, foreground = visible::get)
    private val notice = SessionNotice(app)
    val agent: AgentController = AgentController(scope, screen, ai, secrets::hasApiKey, settings, dao, power, log, notice, app.packageName) { action, service -> commands.open(action, service) }
    /** Página que debe mostrar la aplicación al abrirse desde el panel flotante. */
    val goTo = MutableStateFlow<Page?>(null)
    val teacher = Teacher(app, scope, screen, settings, log, notice)
    val skills: SkillManager = SkillManager(app, scope, dao, settings, agent, teacher, screen, ai, secrets::hasApiKey, commands, device, log) { it.overlay.openSkills() }
    val research = ResearchEngine(scope, WebReader(app, localPages), search, ai, secrets::hasApiKey, dao, log, perDomain = if (localPages) 9 else 2) { on -> ResearchService.keepAlive(app, on) }
    val reportPdf = ReportPdf(app)

    // Radar
    val network = Network(app)
    val radarSettings = RadarSettingsStore(app)
    val radarNotifier = RadarNotifier(app)
    val radarTranslator = RadarTranslator()
    val radarTranslations = RadarTranslations(scope, radarDao, radarSettings, radarTranslator, network)
    val probe = DeviceProbe(app)
    val visual by lazy { VisualAssistant(app, ocr, ai, secrets::hasApiKey, radarTranslator, radarTranslations) }
    val radarPictures = RadarPictures(app, network, radarSettings)
    val radar: RadarEngine = RadarEngine(scope, radarDao, radarSettings, radarHttp, secrets::githubToken, network, radarNotifier, log, { ids -> radarTranslations.run(ids, download = false) }, probe::profile, ApkProbe()) { work -> database.withTransaction { work() } }
    val radarAnalyst = RadarAnalyst(radarDao, radar, ai, secrets::hasApiKey, log).also { a -> radar.after = { found -> scope.launch { radarTranslations.recent() }; a.automatic(found) } }
    val radarSchedule = RadarSchedule(app, radarSettings)
    private val radarBackup = RadarBackup(radarDao, radarSettings)
    /** Qué debe mostrar la pantalla del radar al abrirse desde un aviso, la conversación o la voz. */
    val radarGo = MutableStateFlow<RadarGo?>(null)
    suspend fun radarProfile(): String = radarBackup.profile()
    /** Proyectos elegidos para comparar. */
    val radarCompare = MutableStateFlow<List<Long>>(emptyList())
    val radarTools = RadarTools(radarDao, radar, radarAnalyst, secrets::hasApiKey, appOnScreen = { NexusAccessibilityService.current.value?.activeApp()?.takeIf { it.first != app.packageName }?.second }) {
        radarGo.value = RadarGo()
        if (!visible.isShown.value) app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // NEXUS CODE
    val codeDao = database.code()
    val codeSettings = CodeSettingsStore(app)
    val projects = Projects(app, codeDao, log, codeSettings)
    private val codeDocs = CodeDocs(WebReader(app, localPages), search)
    val code: CodeEngine = CodeEngine(scope, codeDao, projects, codeSettings, ai, catalog, secrets, log, CodeTermux(termux), JsSandbox(app), codeWeb, codeDocs::find) { on -> CodeService.keepAlive(app, on) }
    /** Qué debe mostrar la pantalla CODE al abrirse desde la voz, el radar o un aviso. */
    val codeGo = MutableStateFlow<CodeGo?>(null)
    val codeTools = CodeTools(code, codeDao, radarDao, secrets::hasApiKey) { g ->
        codeGo.value = g
        if (!visible.isShown.value) app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // NEXUS AGENTS
    val agentSettings = AgentSettingsStore(app)
    val agents: AgentEngine = AgentEngine(scope, database.agents(), dao, agentSettings, settings, ai, secrets::hasApiKey, log, { work -> database.withTransaction { work() } }) { on -> AgentService.keepAlive(app, on) }
    /** Abre la pantalla de especialistas, con la consulta que haya preparada. */
    val openAgents: () -> Unit = { goTo.value = Page.AGENTS; if (!visible.isShown.value) app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    val agentTools = AgentTools(scope, agents, code, codeDao, radarDao, dao, documents, termux, CodeTermux(termux), agent, agent::simulate, codeDocs::find, { codeGo.value = it }, openAgents)

    // NEXUS AGENT CORE
    val coreSettings = com.nexus.os.hermes.CoreSettings(app)
    val core: com.nexus.os.hermes.CoreEngine = com.nexus.os.hermes.CoreEngine(app, scope, coreSettings, secrets, ai, catalog, log, termux, com.nexus.os.hermes.CoreTools(commands, agent, screen, WebReader(app, localPages), search), baseUrl, { agent.stop("Detenido por ti") }) { visible.isShown.value }

    val assistant = AssistantEngine(scope, dao, ai, commands, agent, research, skills, radarTools, codeTools, agentTools, settings, speaker, log) { NexusAccessibilityService.current.value?.overlay?.message(it) }

}

/** Sin proyectos = la pantalla principal del radar. */
data class RadarGo(val ids: List<Long> = emptyList(), val analyze: Boolean = false)

class VisibleActivity : Application.ActivityLifecycleCallbacks {
    private var ref = WeakReference<Activity>(null)
    private val shown = MutableStateFlow(false)
    val isShown: StateFlow<Boolean> = shown.asStateFlow()
    fun get(): Context? = ref.get()
    override fun onActivityResumed(a: Activity) { ref = WeakReference(a); shown.value = true }
    override fun onActivityPaused(a: Activity) { if (ref.get() === a) { ref.clear(); shown.value = false } }
    override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
    override fun onActivityStarted(a: Activity) = Unit
    override fun onActivityStopped(a: Activity) = Unit
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
    override fun onActivityDestroyed(a: Activity) = Unit
}

val Context.graph: AppGraph get() = (applicationContext as NexusApp).graph
