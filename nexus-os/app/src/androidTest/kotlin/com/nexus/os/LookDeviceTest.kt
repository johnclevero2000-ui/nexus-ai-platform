package com.nexus.os

import android.app.UiAutomation
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.TrafficStats
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.nexus.os.agents.AgentSettings
import com.nexus.os.assistant.AgentState
import com.nexus.os.code.CodeGo
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.core.code.ProjectKind
import com.nexus.os.data.Settings
import com.nexus.os.data.TaskRecord
import com.nexus.os.data.Usage
import com.nexus.os.radar.RadarSettings
import com.nexus.os.ui.Page
import com.nexus.os.voice.ListenState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nexus.motion.Loop
import nexus.motion.NexusWaveView
import nexus.motion.NexusWaveView.Mode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** El diseño rojo y negro: colores, navegación, núcleo animado y tamaños. Con IA simulada. */
@RunWith(AndroidJUnit4::class)
class LookDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph get() = context.graph
    private val provider = TestApp.provider
    private lateinit var device: UiDevice
    private lateinit var before: Settings

    private fun shell(c: String) = device.executeShellCommand(c)
    private fun log(t: String) = Log.i("NEXUS-TEST", "DISEÑO $t")
    private fun fresh() { instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).clearCache() }
    private fun shot(name: String) { Thread.sleep(700); fresh(); shell("screencap -p /sdcard/nexus-shots/$name.png") }
    private fun look(s: BySelector): UiObject2? { fresh(); return device.findObject(s) }
    private fun seen(s: BySelector, ms: Long = 12_000): UiObject2? { val end = System.currentTimeMillis() + ms; while (true) { look(s)?.let { return it }; if (System.currentTimeMillis() > end) return null; Thread.sleep(150) } }
    private fun lost(why: String): Nothing { runCatching { shot("fallo-v") }; fresh(); Log.i("NEXUS-TEST", "EN PANTALLA: " + runCatching { device.findObjects(By.textContains("")).mapNotNull { it.text }.filter { it.isNotBlank() }.joinToString(" | ").take(1_500) }.getOrElse { "$it" }); error(why) }
    private fun find(text: String, ms: Long = 12_000) = seen(By.text(text), ms) ?: lost("No apareció «$text»")
    private fun desc(text: String) = seen(By.desc(text)) ?: lost("No apareció el control «$text»")
    private fun press(text: String) { for (i in 1..5) try { return find(text).click() } catch (e: androidx.test.uiautomator.StaleObjectException) { Thread.sleep(250) }; lost("«$text» no se dejó pulsar") }
    private fun seek(s: BySelector, what: String): UiObject2 { seen(s, 1_200); val x = device.displayWidth / 2; val h = device.displayHeight
        for (i in 1..50) { try { look(s)?.let { if (it.visibleBounds.height() > 5) { Thread.sleep(200); return look(s) ?: return@let } } } catch (e: androidx.test.uiautomator.StaleObjectException) { continue }
            val from = android.graphics.Point(x, h * (if (i <= 30) 66 else 45) / 100); val to = android.graphics.Point(x, h * (if (i <= 30) 45 else 66) / 100); device.swipe(arrayOf(from, to, to), 24); Thread.sleep(250) }
        lost("No encontré «$what»") }
    private fun hide() { Thread.sleep(900); for (i in 1..3) { if ("mInputShown=true" !in shell("dumpsys input_method")) return; device.pressBack(); Thread.sleep(900) } }
    private fun launch() { shell("am start -W -n com.nexus.os/.MainActivity"); Thread.sleep(700) }
    /** Siempre hay una barra con los cinco destinos: se vuelve a ella desde cualquier sitio. */
    private fun home() { for (i in 1..4) { launch(); if (seen(By.text("Inicio").pkg("com.nexus.os"), 4_000) != null) break; device.pressHome(); Thread.sleep(1_500) }; press("Inicio"); Thread.sleep(400) }
    private fun more(text: String) { press("Más"); Thread.sleep(700); val w = device.displayWidth; val h = device.displayHeight; for (i in 1..4) { if (look(By.text(text))?.let { it.visibleBounds.bottom < h - 20 } == true) break; device.swipe(w / 2, h * 85 / 100, w / 2, h * 55 / 100, 30); Thread.sleep(500) }; press(text); Thread.sleep(600) }
    private fun wave(): NexusWaveView? { var found: NexusWaveView? = null
        instrumentation.runOnMainSync { fun walk(v: View) { if (v is NexusWaveView && v.isShown) found = v; if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }; ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach { walk(it.window.decorView) } }; return found }
    private fun waves(): Int { var n = 0; instrumentation.runOnMainSync { fun walk(v: View) { if (v is NexusWaveView && v.isShown) n++; if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }; ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach { walk(it.window.decorView) } }; return n }
    private fun expect(m: Mode, why: String) { val end = System.currentTimeMillis() + 10_000; while (wave()?.mode() != m) { if (System.currentTimeMillis() > end) lost("$why: esperaba $m y está ${wave()?.mode()}"); Thread.sleep(100) } }
    private fun frames(v: NexusWaveView, ms: Long): Long { val a = v.frames(); Thread.sleep(ms); return v.frames() - a }
    @Suppress("UNCHECKED_CAST") private fun <T> state(of: Any, name: String): MutableStateFlow<T> = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of) as MutableStateFlow<T>
    private fun size(width: Int, font: Float) { shell("wm density ${1080 * 160 / width}"); shell("settings put system font_scale $font"); Thread.sleep(1_800); launch() }

    @Before fun setUp() {
        Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES); device = UiDevice.getInstance(instrumentation)
        shell("mkdir -p /sdcard/nexus-shots"); shell("pm grant com.nexus.os android.permission.POST_NOTIFICATIONS"); before = graph.settings.value
        graph.assistant.stop(); runBlocking { withTimeout(20_000) { graph.assistant.turn.first { !it.busy } } }; graph.assistant.open(null); graph.secrets.setApiKey("ou-clave-de-prueba-123456"); graph.settings.update { it.copy(calm = false, cacheEnabled = false, dailyUsd = 5.0, monthlyUsd = 50.0) }; graph.agentSettings.update { AgentSettings() }
        provider.status = 200; provider.chats.clear(); provider.answer = { "Respuesta de prueba" }; shell("settings put global animator_duration_scale 1")
    }
    @After fun tearDown() {
        state<ListenState>(graph.listener, "state").value = ListenState(); state<AgentState>(graph.agent, "_state").value = AgentState(); graph.assistant.stop(); graph.settings.update { before }; graph.agentSettings.update { AgentSettings() }; provider.status = 200; provider.answer = { "{}" }
        shell("wm size reset"); shell("wm density reset"); shell("settings put system font_scale 1.0"); shell("settings put global animator_duration_scale 0"); shell("settings put global low_power 0"); shell("dumpsys battery reset"); device.unfreezeRotation()
    }

    @Test fun v01_geometriaDelCiclo() = Loop.main(emptyArray())

    /** Los siete destinos y las diez páginas de antes, cada uno con su captura y sin rastro del azul y el turquesa. */
    @Test fun v02_todosLosDestinosEnRojoYNegro(): Unit = runBlocking {
        fun colours(name: String) { shot(name); val b: Bitmap = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot(); var blue = 0; var n = 0
            for (y in 90 until b.height - 60 step 3) for (x in 0 until b.width step 3) { val c = b.getPixel(x, y); val r = c shr 16 and 255; val g = c shr 8 and 255; val u = c and 255; n++; if (u > r + 45 && u > g - 25) blue++ }
            assertTrue("$name conserva azul o turquesa: $blue de $n", blue < n / 2_000); val c = b.getPixel(3, b.height * 3 / 10); assertTrue("$name: fondo ${Integer.toHexString(c)}", (c shr 16 and 255) < 12 && (c shr 8 and 255) < 12 && (c and 255) < 12) }
        graph.radarSettings.update { RadarSettings(mode = com.nexus.os.radar.RadarMode.MANUAL, translate = false, avatars = false) }
        home(); find("¿Qué hacemos hoy?"); colours("v02-inicio"); press("Radar"); find("Buscar ahora"); colours("v02-radar"); press("Code"); colours("v02-code"); press("Ajustes"); find("OpenUncensored"); colours("v02-ajustes")
        press("Más"); for (t in listOf("Historial", "Rutinas", "Consumo", "Agentes")) find(t); shot("v02-mas"); device.pressBack(); Thread.sleep(500); assertNull("Atrás cierra la hoja", look(By.text("Más secciones"))); assertNotNull("y sigue en Ajustes", look(By.text("OpenUncensored")))
        more("Historial"); find("Chats"); colours("v02-historial"); more("Rutinas"); find("Automatizaciones"); colours("v02-automatizaciones"); more("Consumo"); find("Este mes"); colours("v02-consumo"); more("Agentes"); find("Especialistas"); colours("v02-agentes")
        for (p in Page.entries) { graph.goTo.value = p; withTimeout(10_000) { graph.goTo.first { it == null } }; Thread.sleep(900); assertNotNull("abre ${p.name}", seen(By.text(p.title), 8_000)); colours("v02-pagina-${p.name.lowercase()}") }
        assertTrue("mirar no gasta", provider.chats.isEmpty())
    }

    @Test fun v03_navegarSinPerderNada(): Unit = runBlocking {
        home(); val bar = listOf("Inicio", "Radar", "Code", "Ajustes", "Más").map { find(it).visibleBounds }; val step = device.displayWidth / 5; bar.forEachIndexed { i, b -> assertTrue("columna $i: ${b.centerX()}", kotlin.math.abs(step * i + step / 2 - b.centerX()) < 12) }
        find("Escribe o habla").click(); Thread.sleep(500); shell("input text borrador"); Thread.sleep(700); find("borrador"); assertTrue("el cuadro queda a la vista con el teclado", find("borrador").visibleBounds.bottom < device.displayHeight); hide()
        (seen(By.textContains("Agentes")) ?: lost("sin Agentes")).click(); find("Especialistas"); device.pressBack(); find("borrador"); shot("v03-borrador")
        press("Radar"); find("Buscar ahora"); more("Historial"); find("Chats"); desc("Volver").click(); assertNotNull("vuelve al Radar, de donde venía", seen(By.text("Buscar ahora")))
        press("Ajustes"); find("OpenUncensored"); val x = device.displayWidth / 2; repeat(3) { device.swipe(x, device.displayHeight * 7 / 10, x, device.displayHeight * 3 / 10, 20); Thread.sleep(400) }; val shown = device.findObjects(By.clickable(true)).mapNotNull { runCatching { it.findObject(By.textContains(""))?.text }.getOrNull() }.toSet()
        press("Radar"); find("Buscar ahora"); press("Ajustes"); Thread.sleep(900); fresh(); assertNull("conserva la altura", look(By.text("Probar conexión"))); assertTrue(device.findObjects(By.clickable(true)).mapNotNull { runCatching { it.findObject(By.textContains(""))?.text }.getOrNull() }.toSet().intersect(shown).isNotEmpty())
        repeat(3) { for (t in listOf("Inicio", "Radar", "Code", "Ajustes")) look(By.text(t))?.click() }; Thread.sleep(900); find("Ajustes"); assertNotNull("título y contenido van juntos", look(By.desc("Buscar un ajuste"))); assertNull(look(By.text("Escribe o habla")))
        press("Inicio"); find("borrador"); device.setOrientationLeft(); Thread.sleep(2_000); shot("v03-horizontal"); assertNotNull("girar conserva el borrador", seen(By.text("borrador"))); device.setOrientationNatural(); Thread.sleep(1_500); device.unfreezeRotation(); find("borrador")
        assertTrue(provider.chats.isEmpty())
    }

    /** Cada estado sale de lo que pasa de verdad, con su prioridad y solo en su conversación. */
    @Test fun v04_losCincoEstados(): Unit = runBlocking {
        home(); log("v04 paso 1"); expect(Mode.IDLE, "en reposo"); assertEquals("una sola instancia", 1, waves()); shot("v04-reposo")
        val voice = state<ListenState>(graph.listener, "state"); val agent = state<AgentState>(graph.agent, "_state")
        voice.value = ListenState(listening = true, level = 0.8f); log("v04 paso 2"); expect(Mode.LISTENING, "dictando"); assertNotNull(seen(By.text("Te escucho"))); shot("v04-escucha"); voice.value = ListenState(); log("v04 paso 3"); expect(Mode.IDLE, "al dejar de dictar")
        // Con una respuesta de verdad en camino.
        val gate = java.util.concurrent.CountDownLatch(1); provider.answer = { gate.await(20, java.util.concurrent.TimeUnit.SECONDS); "Hola, soy la prueba" }
        graph.assistant.send("cuéntame algo", com.nexus.os.assistant.Mode.CHAT); log("v04 paso 4"); expect(Mode.THINKING, "esperando a la IA"); assertNotNull(seen(By.text("Pensando…"))); assertEquals("solo la compacta", 1, waves()); shot("v04-piensa"); val chat = graph.assistant.conversation.value
        agent.value = AgentState(running = true, task = "Tarea de prueba", chat = chat); log("v04 paso 5"); expect(Mode.THINKING, "decidir no es ejecutar"); agent.value = agent.value.copy(acting = true); log("v04 paso 6"); expect(Mode.EXECUTING, "tocando la pantalla"); assertNotNull(find("DETENER")); shot("v04-ejecuta")
        agent.value = agent.value.copy(chat = -1); log("v04 paso 7"); expect(Mode.THINKING, "una tarea de otro chat no cambia este"); assertNotNull("pero DETENER sigue a mano", look(By.text("DETENER"))); voice.value = ListenState(listening = true); log("v04 paso 8"); expect(Mode.LISTENING, "el dictado va antes"); voice.value = ListenState(); agent.value = AgentState()
        gate.countDown(); find("Hola, soy la prueba"); val end = System.currentTimeMillis() + 5_000; while (waves() > 0 && System.currentTimeMillis() < end) Thread.sleep(100); assertEquals("terminada, el núcleo se retira", 0, waves())
        // Cancelar.
        val hold = java.util.concurrent.CountDownLatch(1); provider.answer = { hold.await(20, java.util.concurrent.TimeUnit.SECONDS); "tarde" }; graph.assistant.send("otra cosa", com.nexus.os.assistant.Mode.CHAT); log("v04 paso 9"); expect(Mode.THINKING, "segunda"); desc("Detener respuesta").click(); withTimeout(10_000) { graph.assistant.turn.first { !it.busy } }; hold.countDown(); Thread.sleep(1_200); assertEquals("lo que llega tarde no revive el estado", 0, waves()); assertNull(look(By.text("tarde")))
        // Error real, con palabras y salida.
        provider.status = 500; graph.assistant.send("esto falla", com.nexus.os.assistant.Mode.CHAT); log("v04 paso 10"); expect(Mode.ERROR, "fallo real"); assertNotNull(find("Reintentar")); assertNotNull(look(By.desc("Error"))); shot("v04-error"); press("Cerrar"); Thread.sleep(900); assertEquals("descartado, desaparece", 0, waves()); provider.status = 200
        graph.assistant.open(null); log("v04 paso 11"); expect(Mode.IDLE, "chat nuevo"); find("¿Qué hacemos hoy?")
    }

    /** Sesenta cambios seguidos con las animaciones encendidas, en el tamaño compacto: es lo que tumbaba el emulador. */
    @Test fun v11_cambiosRapidosDeEstado(): Unit = runBlocking {
        shell("settings put global animator_duration_scale 1")
        try {
            val gate = java.util.concurrent.CountDownLatch(1); provider.answer = { gate.await(60, java.util.concurrent.TimeUnit.SECONDS); "Ya está" }
            device.pressHome(); Thread.sleep(600); home(); graph.assistant.send("cuéntame algo", com.nexus.os.assistant.Mode.CHAT); expect(Mode.THINKING, "pensando"); val chat = graph.assistant.conversation.value
            val voice = state<ListenState>(graph.listener, "state"); val agent = state<AgentState>(graph.agent, "_state"); val v = wave()!!
            repeat(20) { agent.value = AgentState(running = true, task = "Prueba", chat = chat, acting = true); Thread.sleep(110); voice.value = ListenState(listening = true, level = 0.7f); Thread.sleep(110); voice.value = ListenState(); agent.value = AgentState(); Thread.sleep(110) }
            expect(Mode.THINKING, "tras los cambios"); val n = frames(v, 2_000); log("compacto: $n dibujos en 2 s, ${"%.2f".format(v.averageDrawMs())} ms de media"); assertTrue("sigue moviéndose: $n", n > 5)
            gate.countDown(); find("Ya está")
        } finally { shell("settings put global animator_duration_scale 0") }
    }

    @Test fun v05_soloSeMueveCuandoSeVe(): Unit = runBlocking {
        home(); val v = wave() ?: lost("sin núcleo"); Thread.sleep(1_500); val seenFrames = frames(v, 3_000); log("ondas a la vista: $seenFrames dibujos en 3 s, ${"%.2f".format(v.averageDrawMs())} ms de media en el hilo de la pantalla, ${v.lines()} líneas"); assertTrue("se mueve: $seenFrames", seenFrames > 15)
        val mine = android.os.Process.myUid(); val rx = TrafficStats.getUidRxBytes(mine); val tx = TrafficStats.getUidTxBytes(mine); val asked = provider.chats.size; Thread.sleep(3_000); log("tráfico en 3 s: ${TrafficStats.getUidRxBytes(mine) - rx} y ${TrafficStats.getUidTxBytes(mine) - tx} bytes"); assertEquals(asked, provider.chats.size); assertTrue("las ondas no usan la red", TrafficStats.getUidTxBytes(mine) - tx < 2_000)
        assertTrue("sin micrófono abierto", context.getSystemService(AudioManager::class.java).activeRecordingConfigurations.isEmpty()); assertFalse(graph.listener.flow.value.listening)
        graph.settings.update { it.copy(calm = true) }; Thread.sleep(700); assertTrue("Reducir movimiento la para", frames(v, 1_500) <= 1); graph.settings.update { it.copy(calm = false) }; Thread.sleep(500); assertTrue(frames(v, 1_500) > 5)
        press("Más"); Thread.sleep(1_200); val covered = frames(v, 1_500); assertTrue("tapada por la hoja se para: $covered", covered <= 2); device.pressBack(); Thread.sleep(700); assertTrue(frames(v, 1_500) > 5)
        press("Radar"); Thread.sleep(1_200); assertTrue("en otra pestaña no dibuja", frames(v, 1_500) == 0L); home(); val again = wave()!!; Thread.sleep(600); device.pressHome(); Thread.sleep(1_500); assertTrue("en segundo plano no dibuja", frames(again, 2_000) == 0L); launch(); Thread.sleep(900); assertTrue("al volver sigue", frames(wave()!!, 2_000) > 5)
        shell("dumpsys battery unplug"); shell("settings put global low_power 1"); Thread.sleep(2_500); if (context.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode) assertTrue("con ahorro de batería se para", frames(wave()!!, 1_500) <= 1) else log("el emulador no entró en ahorro de batería"); shell("settings put global low_power 0"); shell("dumpsys battery reset"); Thread.sleep(1_500)
        shell("settings put global animator_duration_scale 0"); device.pressHome(); Thread.sleep(800); launch(); Thread.sleep(1_200); assertTrue("sin animaciones en Android no se mueve", frames(wave()!!, 1_500) <= 2)
    }

    /** Doce combinaciones de ancho y letra. En todas: los cinco destinos enteros y el cuadro de escritura por encima de la barra. */
    @Test fun v06_anchosYTamanosDeLetra(): Unit = runBlocking {
        val p = graph.projects.create(ProjectKind.WEBAPP, "Ventas"); fun code() { graph.codeGo.value = CodeGo(CodeSection.HOME); runBlocking { withTimeout(15_000) { graph.codeGo.first { it == null } } }; Thread.sleep(800) }
        for (w in listOf(320, 360, 400, 430)) for (font in listOf(1.0f, 1.3f, 2.0f)) { val at = "$w dp, letra $font"; size(w, font); home(); seek(By.text("¿Qué hacemos hoy?"), "título en $at"); val tag = "$w-${(font * 100).toInt()}"
            var last = -1; val boxes = listOf("Inicio", "Radar", "Code", "Ajustes", "Más").map { find(it).visibleBounds }; boxes.forEach { b -> assertTrue("$at: destinos sin pisarse", b.left > last && b.right <= device.displayWidth); last = b.right }
            val field = find("Escribe o habla").visibleBounds; assertTrue("$at: escribir a la vista", field.height() > 20 && field.bottom < boxes[0].top); assertNotNull("$at: modo a la vista", look(By.text("Automático"))); assertNotNull(look(By.desc("Hablar"))); shot("v06-$tag-inicio")
            for (t in listOf("Investigar", "Usar pantalla", "Crear rutina", "Programar")) seek(By.text(t), "$t en $at")
            code(); val run = seek(By.text("Ejecutar"), "Ejecutar en $at").visibleBounds; val review = seek(By.text("Revisar cambios"), "Revisar cambios en $at").visibleBounds; assertTrue("$at: acciones enteras", run.left >= 0 && review.right <= device.displayWidth && review.left >= 0)
            if (w == 320 || font == 2.0f) { shot("v06-$tag-code"); press("Radar"); find("Tendencias"); shot("v06-$tag-radar"); seek(By.text("Buscar ahora"), "Buscar ahora en $at"); for (t in listOf("Resumen", "Para ti", "Tendencias")) { val b = find(t).visibleBounds; assertTrue("$at: pestaña $t", b.left >= 0 && b.right <= device.displayWidth) }; assertNotNull(look(By.desc("Más secciones de Radar"))); press("Ajustes"); seek(By.text("Probar conexión"), "Probar conexión en $at"); shot("v06-$tag-ajustes"); more("Consumo"); find("Este mes"); for (t in listOf("Por modelo", "Límites")) { val b = find(t).visibleBounds; assertTrue("$at: $t", b.right <= device.displayWidth) }; shot("v06-$tag-consumo"); more("Agentes"); for (t in listOf("Consultar", "Especialistas", "Memoria")) { val b = find(t).visibleBounds; assertTrue("$at: $t", b.right <= device.displayWidth) }; for (m in listOf("Local", "Eco", "Equipo", "Auditoría")) { val b = seek(By.text(m), "$m en $at").visibleBounds; assertTrue("$at: $m entero", b.left >= 0 && b.right <= device.displayWidth) }; shot("v06-$tag-agentes") }
        }
        graph.projects.delete(p)
    }

    @Test fun v07_buscarUnAjusteYUnaSolaPreferencia(): Unit = runBlocking {
        graph.settings.update { it.copy(saver = true) }; home(); press("Ajustes"); desc("Buscar un ajuste").click(); find("Buscar un ajuste").click(); Thread.sleep(400); shell("input text termux"); find("Usar Termux"); Thread.sleep(400); assertNull("solo lo que coincide", look(By.text("Probar conexión"))); shot("v07-buscar"); desc("Cerrar búsqueda").click(); find("Probar conexión")
        seek(By.text("Ahorro extremo"), "Ahorro extremo").click(); withTimeout(5_000) { while (graph.settings.value.saver) delay(50) }; more("Consumo"); press("Límites"); val sw = find("Ahorro extremo"); assertFalse(graph.settings.value.saver); sw.click(); withTimeout(5_000) { while (!graph.settings.value.saver) delay(50) }
        press("Ajustes"); graph.catalog.refresh(); seek(By.text("Conversación"), "Conversación").click(); find("Selección"); assertNotNull(look(By.text("Automática"))); shot("v07-modelo"); press("Cerrar")
        assertFalse("la clave no aparece", device.findObjects(By.textContains("ou-clave")).isNotEmpty()); assertTrue(provider.chats.isEmpty())
    }

    @Test fun v08_consumoSinRedondearNiDuplicar(): Unit = runBlocking {
        val db = graph.database.openHelper.writableDatabase; db.execSQL("DELETE FROM usage"); val now = System.currentTimeMillis()
        fun use(role: String, model: String, cost: Double) = Usage(at = now, model = model, role = role, promptTokens = 1_000, completionTokens = 200, costUsd = cost, estimated = false)
        graph.dao.insert(use("CHAT", "glm-5.3-flash-uncensored", 0.0000071)); graph.dao.insert(use(RadarSettings.ROLE, "barato", 0.00031)); graph.dao.insert(use(CodeSettings.ROLE, "barato", 0.0042)); graph.dao.insert(use(AgentSettings.ROLE, "barato", 0.0015))
        home(); more("Consumo"); val total = com.nexus.os.ai.AiEngine.exact(0.0000071 + 0.00031 + 0.0042 + 0.0015); log("total $total"); assertNotNull("total exacto", seen(By.text(total))); shot("v08-resumen"); seek(By.text("US$0.0000071"), "importe pequeño"); seek(By.text("Son partes del total del mes, no gastos aparte."), "aclaración"); shot("v08-partes")
        press("Por modelo"); find("GLM 5.3 Flash"); assertNotNull("y su identificador", look(By.text("glm-5.3-flash-uncensored"))); shot("v08-modelos"); press("Límites"); find("Guardar límites"); shot("v08-limites"); db.execSQL("DELETE FROM usage")
    }

    @Test fun v09_historialPorDiasYEstados(): Unit = runBlocking {
        val db = graph.database.openHelper.writableDatabase; db.execSQL("DELETE FROM tasks"); val now = System.currentTimeMillis()
        for ((i, s) in listOf("completada", "detenida", "error").withIndex()) graph.dao.insert(TaskRecord(at = now - i * 86_400_000L, task = "Tarea $s", status = s, result = "Resultado $s", steps = "uno\ndos", seconds = 4, tokens = i * 100, costUsd = 0.0, batteryMah = null))
        graph.assistant.send("qué hora es"); withTimeout(15_000) { while (graph.assistant.conversation.value == null || graph.assistant.turn.value.busy) delay(50) }
        home(); more("Historial"); find("Hoy"); assertNotNull(look(By.desc("Conversaciones"))); val c = find("qué hora es"); shot("v09-chats"); assertNotNull(c); press("Tareas"); find("Completada"); shot("v09-tareas"); find("Ayer"); press("Error"); Thread.sleep(500); assertNull(look(By.text("Tarea completada"))); press("Tarea error"); find("• uno"); shot("v09-detalle")
        press("Chats"); desc("Opciones de la conversación").click(); press("Borrar conversación"); find("Cancelar"); shot("v09-borrar"); press("Cancelar"); find("qué hora es"); press("Actividad"); desc("Más opciones").click(); press("Vaciar registro"); find("Cancelar"); press("Cancelar"); db.execSQL("DELETE FROM tasks")
    }

    @Test fun v10_accesosDeInicio(): Unit = runBlocking {
        home(); seek(By.text("Investigar"), "Investigar").click(); assertNotNull(seen(By.desc("Volver"))); device.pressBack(); find("¿Qué hacemos hoy?")
        seek(By.text("Usar pantalla"), "Usar pantalla").click(); find("Tarea en pantalla"); shot("v10-modo"); press("Tarea en pantalla"); find("Conversar"); shot("v10-modos"); press("Automático"); hide()
        seek(By.text("Crear rutina"), "Crear rutina").click(); find("Una orden por línea"); hide(); shot("v10-rutina"); press("Cancelar"); Thread.sleep(600); device.pressBack(); find("¿Qué hacemos hoy?"); seek(By.text("Programar"), "Programar").click(); find("Herramientas"); press("Herramientas"); for (t in listOf("Cambios", "GitHub", "Pruebas", "Compilaciones", "Historial", "Self Development", "Diagnóstico", "Configuración")) seek(By.text(t), t); shot("v10-herramientas")
        home(); desc("Acciones y adjuntos").click(); find("Enciende la linterna"); find("Recuérdame tomar agua en 30 minutos"); shot("v10-acciones"); device.pressBack()
        graph.agentSettings.update { it.copy(enabled = false) }; Thread.sleep(500); assertNull("Agentes apagado no se enseña", look(By.textContains("Agentes"))); press("Ajustes"); val row = seek(By.text("Agentes"), "volver a activar Agentes"); row.click(); withTimeout(5_000) { while (!graph.agentSettings.value.enabled) delay(50) }
        assertTrue(provider.chats.isEmpty())
    }
}
