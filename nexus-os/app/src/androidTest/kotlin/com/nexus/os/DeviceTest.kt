package com.nexus.os

import android.app.NotificationManager
import android.app.UiAutomation
import android.media.AudioManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.nexus.os.assistant.Mode
import com.nexus.os.automation.RoutineWorker
import com.nexus.os.automation.Routines
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.safety.SensitiveDetector
import com.nexus.os.core.terminal.CommandReviewer
import com.nexus.os.core.terminal.Review
import com.nexus.os.data.Memory
import com.nexus.os.data.Routine
import com.nexus.os.data.SecretStore
import com.nexus.os.device.NotificationReader
import com.nexus.os.screen.CaptureService
import com.nexus.os.screen.NexusAccessibilityService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/** Pruebas en un Android real (emulado): servicio de accesibilidad, panel flotante, captura, OCR, avisos y archivos. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val graph get() = context.graph
    private val provider = TestApp.provider
    private lateinit var device: UiDevice

    private fun shell(c: String) = device.executeShellCommand(c)
    private fun shot(name: String) { Thread.sleep(700); shell("screencap -p /sdcard/nexus-shots/$name.png") }

    @Before fun setUp() {
        // Sin esta marca, las pruebas de Android apagan los servicios de accesibilidad.
        Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        device = UiDevice.getInstance(instrumentation)
        shell("mkdir -p /sdcard/nexus-shots")
        shell("pm grant com.nexus.os android.permission.POST_NOTIFICATIONS")
        shell("pm grant com.nexus.os android.permission.RECORD_AUDIO")
        if (NexusAccessibilityService.current.value == null) {
            shell("settings put secure enabled_accessibility_services com.nexus.os/com.nexus.os.screen.NexusAccessibilityService")
            shell("settings put secure accessibility_enabled 1")
        }
        runBlocking { withTimeout(20_000) { NexusAccessibilityService.current.first { it != null } } }
        graph.secrets.setApiKey("ou-clave-de-prueba-123456")
        provider.status = 200
        provider.chats.clear()
        provider.answer = { "respuesta de prueba" }
    }

    @After fun tearDown() {
        provider.answer = { "{}" }
        graph.agent.stop("fin de la prueba")
        runBlocking { withTimeout(5_000) { graph.agent.state.first { !it.running } } }
    }

    private fun target(mode: String) {
        shell("am start -W -n com.nexus.os.test/com.nexus.os.target.TargetActivity --es mode $mode")
        Thread.sleep(1_500)
    }

    /** Texto que el modelo recibe en el último mensaje, tal como sale por la red. */
    private fun prompt(body: String): String {
        val content = Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray.last().jsonObject["content"]!!
        return if (content is JsonPrimitive) content.content else (content as JsonArray).first().jsonObject["text"]!!.jsonPrimitive.content
    }

    private fun id(screen: String, regex: String) = Regex("\\[(\\d+)] \\S+ $regex").find(screen)?.groupValues?.get(1) ?: error("No está «$regex» en:\n$screen")

    private fun begin(task: String): CompletableDeferred<AgentResult> {
        val done = CompletableDeferred<AgentResult>()
        assertNull(graph.agent.start(task) { done.complete(it) })
        return done
    }

    private fun CompletableDeferred<AgentResult>.get(seconds: Int = 60) = runBlocking { withTimeout(seconds * 1_000L) { await() } }
    private fun press(text: String) = (device.wait(Until.findObject(By.text(text)), 20_000) ?: error("No apareció «$text»")).click()

    private val sendForm: (String) -> String = { body ->
        val s = prompt(body)
        when {
            "Enviado: hola mundo" in s -> """{"action":"done","text":"Mensaje enviado","expect":"Enviado: hola mundo","confidence":1}"""
            "\"hola mundo\"" in s -> """{"action":"tap","id":${id(s, "\"(?i:enviar)\"")},"expect":"Enviado","confidence":0.9}"""
            else -> """{"action":"type","id":${id(s, "\\(sin etiqueta\\) pista=\"Mensaje")},"text":"hola mundo","confidence":0.9}"""
        }
    }

    @Test fun a1_agenteEscribePideConfirmacionYComprueba() {
        target("form")
        provider.answer = sendForm
        val r = begin("escribe hola mundo y envíalo")
        shot("a1-panel")
        assertNotNull("el panel debe estar visible", device.wait(Until.findObject(By.text("DETENER")), 10_000))
        assertNotNull(device.wait(Until.findObject(By.text("Permitir esta vez")), 20_000))
        shot("agente-confirmacion")
        press("Permitir esta vez")
        assertEquals(AgentResult.Completed("Mensaje enviado", verified = true), r.get())
        assertNotNull(device.findObject(By.text("Enviado: hola mundo")))
    }

    @Test fun a2_sinPermisoNoPulsa() {
        target("form")
        provider.answer = sendForm
        val r = begin("escribe hola mundo y envíalo")
        press("No")
        assertTrue(r.get() is AgentResult.Stopped)
        assertNull(device.findObject(By.textStartsWith("Enviado")))
    }

    @Test fun a3_botonDetener() {
        target("form")
        provider.answer = { Thread.sleep(25_000); "{}" }
        val r = begin("tarea larga")
        Thread.sleep(1_000)
        press("DETENER")
        assertEquals(AgentResult.Stopped("Detenido por ti"), r.get(4))
    }

    @Test fun a4_paradaConBotonDeVolumen() {
        target("form")
        provider.answer = { Thread.sleep(25_000); "{}" }
        val r = begin("tarea larga")
        Thread.sleep(1_500)
        // «input keyevent» se salta el filtro de teclas: esta vía entra por el mismo sitio que un botón físico.
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val inject = UiAutomation::class.java.getMethod("injectInputEventToInputFilter", android.view.InputEvent::class.java)
        for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) inject.invoke(automation, SystemClock.uptimeMillis().let { KeyEvent(it, it, a, KeyEvent.KEYCODE_VOLUME_DOWN, 0, 0, 0, 0, 0, InputDevice.SOURCE_KEYBOARD) })
        assertTrue((r.get(4) as AgentResult.Stopped).reason.contains("volumen"))
    }

    @Test fun a5_contrasenaNuncaSaleDelTelefono() {
        target("password")
        val r = begin("inicia sesión").get()
        shot("a5-contrasena")
        assertTrue("$r", r is AgentResult.NeedsUser)
        assertTrue(provider.chats.isEmpty())
        val read = runBlocking { graph.pageReader.read() }
        assertTrue(read.isFailure)
    }

    @Test fun a6_abreAplicacionesYSeDesplaza() {
        shell("input keyevent 3")
        var scrolled = false
        provider.answer = { body ->
            val s = prompt(body)
            when {
                "com.android.settings" !in s -> """{"action":"open_app","text":"Ajustes","confidence":1}"""
                !scrolled -> { scrolled = true; """{"action":"scroll","direction":"down","confidence":1}""" }
                else -> """{"action":"done","text":"Listo","expect":"System","confidence":1}"""
            }
        }
        val r = begin("abre los ajustes y baja").get()
        assertTrue("$r", r is AgentResult.Completed)
        assertEquals("com.android.settings", device.currentPackageName)
    }

    @Test fun a7_noAbreAplicacionesProtegidasNiObedeceAccionesInventadas() {
        target("form")
        provider.answer = { """{"action":"open_app","text":"Yape","confidence":1}""" }
        assertTrue(begin("abre yape").get() is AgentResult.NeedsUser)
        provider.answer = { """{"action":"shell","text":"rm -rf /","confidence":1}""" }
        assertTrue(begin("borra todo").get() is AgentResult.Stopped)
    }

    @Test fun b1_capturaYOcr() {
        shell("appops set com.nexus.os PROJECT_MEDIA allow")
        shell("am start -W -n com.nexus.os/.MainActivity")
        press("Ajustes")
        for (i in 1..6) { if (device.hasObject(By.text("Capturar la pantalla"))) break; device.swipe(500, 1600, 500, 900, 20); Thread.sleep(400) }
        press("Capturar la pantalla")
        runBlocking { withTimeout(15_000) { CaptureService.current.first { it != null } } }

        target("canvas")
        var sawImage = false
        val script: (String) -> String = { body ->
            val s = prompt(body)
            sawImage = sawImage || "image_url" in body
            if ("ZONA TOCADA" in s) """{"action":"done","text":"ok","expect":"ZONA TOCADA","confidence":1}"""
            else """{"action":"tap","id":${id(s, "\"PULSAR AQU[IÍ]\"")},"expect":"ZONA TOCADA","confidence":1}"""
        }
        provider.answer = script
        assertEquals(AgentResult.Completed("ok", verified = true), begin("pulsa la zona").get())
        assertFalse("sin permiso la captura no sale del teléfono", sawImage)

        graph.settings.update { it.copy(allowImages = true) }
        target("canvas")
        assertEquals(AgentResult.Completed("ok", verified = true), begin("pulsa la zona").get())
        assertTrue("con permiso sí se envía", sawImage)
        graph.settings.update { it.copy(allowImages = false) }

        CaptureService.stop(context)
        runBlocking { withTimeout(5_000) { CaptureService.current.first { it == null } } }
    }

    @Test fun b2_leePaginaWebEnChrome() {
        device.executeShellCommand("am start -W -a android.intent.action.VIEW -d https://example.com com.android.chrome")
        for (t in listOf("Use without an account", "Accept & continue", "No thanks", "Got it", "Not now")) device.wait(Until.findObject(By.text(t)), 4_000)?.click()
        val text = runBlocking {
            withTimeoutOrNull(40_000) { var t: String? = null; while (t == null) { kotlinx.coroutines.delay(1_500); t = graph.pageReader.read().getOrNull()?.takeIf { "Example Domain" in it } }; t }
        }
        shot("chrome")
        assertNotNull("no se leyó la página", text)
    }

    @Test fun c1_ordenesDelTelefono(): Unit = runBlocking {
        val audio = context.getSystemService(AudioManager::class.java)
        assertTrue(graph.commands.run(LocalCommand.SetVolume(100)).ok)
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        graph.commands.run(LocalCommand.StepVolume(false))
        assertTrue(audio.getStreamVolume(AudioManager.STREAM_MUSIC) < audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        assertTrue(graph.commands.run(LocalCommand.Battery).text.contains("%"))
        shell("input keyevent 3")
        assertTrue(graph.commands.run(LocalCommand.OpenApp("configuración")).ok)
        assertTrue(device.wait(Until.hasObject(By.pkg("com.android.settings")), 8_000))
        assertTrue(graph.commands.run(LocalCommand.Home).ok)
        assertFalse(graph.commands.run(LocalCommand.OpenApp("aplicación inexistente")).ok)
        assertFalse(graph.commands.run(LocalCommand.Remember("mi clave es 1234")).ok)
        android.util.Log.i("NEXUS-TEST", "linterna: " + graph.commands.run(LocalCommand.Torch(true)).text)
    }

    @Test fun c2_recordatorioSuena(): Unit = runBlocking {
        val r = graph.reminders.add("regar las plantas", System.currentTimeMillis() + 3_000)
        val nm = context.getSystemService(NotificationManager::class.java)
        withTimeout(20_000) { while (nm.activeNotifications.none { it.tag == Channels.REMINDERS && it.id == r.id.toInt() }) kotlinx.coroutines.delay(300) }
        withTimeout(5_000) { while (!graph.dao.reminder(r.id)!!.done) kotlinx.coroutines.delay(100) }
    }

    @Test fun c3_leeNotificacionesSinCodigos(): Unit = runBlocking {
        shell("cmd notification allow_listener com.nexus.os/com.nexus.os.device.NotificationReader")
        withTimeout(15_000) { while (NotificationReader.current == null) kotlinx.coroutines.delay(300) }
        shell("cmd notification post -t Reunion uno Llega_a_las_5")
        shell("cmd notification post -t Codigo_de_verificacion dos 482913")
        val all = withTimeout(10_000) { var l = NotificationReader.current!!.read(SensitiveDetector()); while (l.size < 2) { kotlinx.coroutines.delay(300); l = NotificationReader.current!!.read(SensitiveDetector()) }; l.toString() }
        assertTrue(all, all.contains("Reunion"))
        assertFalse(all, all.contains("482913"))
    }

    @Test fun c4_rutina(): Unit = runBlocking {
        val r = graph.routines.save(Routine(name = "Mañana", minuteOfDay = 420, days = 127, commands = "volumen al 50\nqué hora es"))
        val info = WorkManager.getInstance(context).getWorkInfosForUniqueWork("rutina-${r.id}").get()
        assertEquals(WorkInfo.State.ENQUEUED, info.single().state)
        val worker = TestListenableWorkerBuilder<RoutineWorker>(context).setInputData(workDataOf(Routines.ID to r.id)).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        val after = graph.dao.routine(r.id)!!
        assertTrue(after.lastResult!!, after.lastResult!!.lines().size == 2 && after.lastResult!!.lines().all { it.startsWith("✓") })
    }

    @Test fun d1_claveCifrada() {
        val store = SecretStore(context)
        store.setApiKey("ou-secreto-abcdef")
        assertEquals("ou-secreto-abcdef", SecretStore(context).apiKey())
        assertFalse(context.getSharedPreferences("secrets", 0).all.toString().contains("abcdef"))
        store.clear()
        assertNull(store.apiKey())
    }

    @Test fun d2_carpetaAutorizada() {
        shell("mkdir -p /sdcard/Documents/NexusPrueba")
        shell("am start -W -n com.nexus.os/.MainActivity")
        press("Rutinas"); press("Archivos"); press("Autorizar una carpeta")
        device.wait(Until.findObject(By.text("Documents")), 6_000)?.click()
        device.wait(Until.findObject(By.text("NexusPrueba")), 6_000)?.click()
        Thread.sleep(1_000); shot("selector")
        press("USE THIS FOLDER"); press("ALLOW")
        assertNotNull(device.wait(Until.findObject(By.text("NexusPrueba")), 8_000))
        runBlocking {
            withTimeout(10_000) { while (graph.files.folders().none { it.name == "NexusPrueba" }) kotlinx.coroutines.delay(200) }
            val folder = graph.files.folders().single { it.name == "NexusPrueba" }
            val f = graph.files.createText(folder.uri, "nota.txt")
            graph.files.writeText(f.uri, "hola ñandú")
            assertEquals("hola ñandú", graph.files.readText(f.uri))
            graph.files.rename(f.uri, "otra.txt")
            assertEquals(listOf("otra.txt"), graph.files.list(folder.uri).map { it.name })
            graph.files.delete(graph.files.list(folder.uri).single().uri)
            assertTrue(graph.files.list(folder.uri).isEmpty())
            graph.files.revoke(folder.uri)
            assertTrue(graph.files.folders().none { it.name == "NexusPrueba" })
        }
    }

    @Test fun e1_conversacionConMemoriaYSinSecretos() {
        shell("am start -W -n com.nexus.os/.MainActivity")
        runBlocking { graph.dao.insert(Memory(text = "mi gata se llama Killa", createdAt = 1)) }
        provider.answer = { "Tu gata se llama Killa." }
        graph.assistant.open(null)
        graph.assistant.send("¿cómo se llama mi gata? mi tarjeta es 4557 8800 1234 5678", Mode.CHAT)
        assertNotNull(device.wait(Until.findObject(By.text("Tu gata se llama Killa.")), 15_000))
        val sent = provider.chats.single()
        assertTrue(sent, sent.contains("mi gata se llama Killa"))
        assertFalse(sent, sent.contains("4557"))
        shot("chat")
        val stored = runBlocking { graph.dao.messagesAfter(graph.assistant.conversation.value!!, 0) }.joinToString { it.text }
        assertFalse("tampoco se guarda en el historial", stored.contains("4557"))
        val before = provider.chats.size
        graph.assistant.send("pon el volumen al 30")
        assertNotNull(device.wait(Until.findObject(By.textStartsWith("Volumen al")), 10_000))
        assertEquals("las órdenes locales no usan la red", before, provider.chats.size)
    }

    @Test fun e2_pantallas() {
        graph.secrets.clear()
        graph.assistant.open(null)
        shell("am force-stop com.android.settings")
        shell("am start -W -n com.nexus.os/.MainActivity")
        press("NEXUS"); shot("1-asistente")
        press("Historial"); shot("2-historial")
        press("Rutinas"); shot("3-rutinas")
        press("Terminal"); shot("4-terminal"); device.pressBack()
        press("Consumo"); shot("5-consumo")
        press("Ajustes"); shot("6-ajustes")
        device.swipe(500, 1900, 500, 500, 20); shot("7-ajustes-permisos")
        device.swipe(500, 1900, 500, 500, 20); shot("8-ajustes-privacidad")
    }

    @Test fun f1_termuxEjecutaSoloLoRevisado(): Unit = runBlocking {
        assumeTrue("Termux no está instalado", graph.termux.installed())
        shell("pm grant com.nexus.os com.termux.permission.RUN_COMMAND")
        assertTrue(graph.termux.permitted())
        shell("am start -W -n com.nexus.os/.MainActivity")
        suspend fun run(line: String) = graph.termux.run(CommandReviewer.review(line) as Review.Accepted, "~")
        val echo = run("echo 'hola desde termux, id'")
        assertEquals(echo.output, 0, echo.exitCode); assertEquals("hola desde termux, id", echo.output)
        assertEquals(0, run("mkdir proyecto").exitCode)
        assertTrue(run("ls").output.contains("proyecto"))
        assertTrue(run("ls no-existe").exitCode != 0)
    }
}
