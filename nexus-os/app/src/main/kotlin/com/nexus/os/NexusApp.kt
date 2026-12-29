package com.nexus.os

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import androidx.room.Room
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
import com.nexus.os.voice.Listener
import com.nexus.os.voice.Speaker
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
        graph.scope.launch { graph.routines.scheduleMaintenance() }
    }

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
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val visible = VisibleActivity()
    private val database = Room.databaseBuilder(app, NexusDatabase::class.java, "nexus.db").build()
    val dao = database.dao()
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
    val backup = Backup(app, dao, settings, routines, reminders) { LearningPolicy(screen.detector(), app.packageName) }
    val diagnostics by lazy { Diagnostics(app, this) }
    val commands: CommandExecutor = CommandExecutor(app, device, dao, reminders, speaker, screen, pageReader, files, documents, summarizer, diagnose = { diagnostics.quickSummary() }, stop = { agent.stop("Detenido por ti") }, foreground = visible::get)
    private val notice = SessionNotice(app)
    val agent: AgentController = AgentController(scope, screen, ai, secrets::hasApiKey, settings, dao, power, log, notice, app.packageName) { action, service -> commands.open(action, service) }
    /** Página que debe mostrar la aplicación al abrirse desde el panel flotante. */
    val goTo = MutableStateFlow<Page?>(null)
    val teacher = Teacher(app, scope, screen, settings, log, notice)
    val skills: SkillManager = SkillManager(app, scope, dao, settings, agent, teacher, screen, ai, secrets::hasApiKey, commands, device, log) { it.overlay.openSkills() }
    val research = ResearchEngine(scope, WebReader(app, localPages), search, ai, secrets::hasApiKey, dao, log, perDomain = if (localPages) 9 else 2) { on -> ResearchService.keepAlive(app, on) }
    val reportPdf = ReportPdf(app)
    val assistant = AssistantEngine(scope, dao, ai, commands, agent, research, skills, settings, speaker, log) { NexusAccessibilityService.current.value?.overlay?.message(it) }

    /** Reprograma una rutina cuando su ejecución actual ya terminó. */
    fun scheduleLater(r: Routine) { scope.launch { delay(3_000); dao.routine(r.id)?.let(routines::schedule) } }
}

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
