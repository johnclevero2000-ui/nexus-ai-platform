package com.nexus.os

import android.app.UiAutomation
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.nexus.os.core.hermes.Autonomy
import com.nexus.os.core.hermes.CoreChoices
import com.nexus.os.core.hermes.HermesSetup
import com.nexus.os.hermes.CoreLive
import com.nexus.os.hermes.CoreSettings
import com.nexus.os.hermes.Phase
import com.nexus.os.hermes.Turn
import com.nexus.os.ui.Page
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File

/** NEXUS AGENT CORE con el motor auténtico: se instala Hermes Agent en el Termux de este emulador. Solo el modelo de IA es simulado. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class CoreDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation(); private val context = instrumentation.targetContext; private val graph = context.graph; private val core get() = graph.core; private val provider = TestApp.provider
    private lateinit var device: UiDevice
    private fun log(s: String) = Log.i("NEXUS-TEST", "NUCLEO $s")
    private fun shell(c: String) = device.executeShellCommand(c)
    private fun shot(n: String) { shell("screencap -p /sdcard/nexus-shots/$n.png") }
    private fun seen(s: BySelector, ms: Long = 15_000): UiObject2? = device.wait(Until.findObject(s), ms)
    private fun find(t: String, ms: Long = 20_000) = seen(By.text(t), ms) ?: run { shot("nucleo-falta"); error("No apareció «$t». ${core.live.value}") }
    private fun press(t: String) { for (i in 1..4) try { return find(t).click() } catch (e: androidx.test.uiautomator.StaleObjectException) { Thread.sleep(250) }; error("«$t» no se dejó pulsar") }
    private val tabs = listOf("Tarea", "Agentes", "Terminal", "Archivos", "Memoria", "Habilidades", "Herramientas", "Horario", "Ajustes")
    private fun top(t: String) = try { device.findObjects(By.text(t)).map { it to it.visibleBounds }.filter { it.second.top < device.displayHeight / 4 }.minByOrNull { it.second.top } } catch (e: androidx.test.uiautomator.StaleObjectException) { null }
    /** Las pestañas no caben todas: se deslizan. */
    private fun tab(t: String) { val want = tabs.indexOf(t); val w = device.displayWidth; for (i in 1..12) try { top(t)?.let { (o, b) -> if (b.left >= 0 && b.right < w - 4 && b.width() > 40) { o.click(); Thread.sleep(800); return } }
        val at = tabs.withIndex().filter { it.value != t }.firstNotNullOfOrNull { (n, x) -> top(x)?.let { n to it.second } }; if (at != null) { val y = at.second.centerY(); if (at.first < want) device.swipe(w * 3 / 4, y, w / 3, y, 20) else device.swipe(w / 3, y, w * 3 / 4, y, 20) }; Thread.sleep(700) } catch (e: androidx.test.uiautomator.StaleObjectException) { Thread.sleep(300) }; shot("nucleo-pestanas"); error("No llego a la pestaña $t. ${core.live.value.phase}") }
    private fun openCore() { shell("am start -W -n com.nexus.os/.MainActivity"); for (i in 1..4) { graph.goTo.value = Page.CORE; if (seen(By.text("Agent Core"), 5_000) != null) { Thread.sleep(800); return }; log("No se abrió Agent Core, intento $i"); shot("nucleo-sin-abrir-$i") } }
    private fun until(what: String, seconds: Int = 60, ok: (CoreLive) -> Boolean): CoreLive = runBlocking { try { withTimeout(seconds * 1_000L) { core.live.first(ok) } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { log("REGISTRO " + runCatching { core.box.engineLog() }.getOrDefault("").takeLast(3_000)); shot("nucleo-tarde"); error("No pasó: $what. ${core.live.value}") } }

    private fun sse(content: String?, tool: String? = null, args: JSONObject? = null): String { fun d(o: JSONObject): String { return "data: $o\n\n" }
        fun chunk(delta: JSONObject, end: String?) = JSONObject().put("id", "x").put("object", "chat.completion.chunk").put("created", 1).put("model", "m").put("choices", JSONArray().put(JSONObject().put("index", 0).put("delta", delta).put("finish_reason", end ?: JSONObject.NULL)))
        val delta = JSONObject().put("role", "assistant"); content?.let { delta.put("content", it) }; tool?.let { delta.put("tool_calls", JSONArray().put(JSONObject().put("index", 0).put("id", "call_" + System.nanoTime()).put("type", "function").put("function", JSONObject().put("name", it).put("arguments", args.toString())))) }
        return d(chunk(delta, null)) + d(chunk(JSONObject(), if (tool != null) "tool_calls" else "stop")) + d(JSONObject("""{"id":"x","object":"chat.completion.chunk","created":1,"model":"m","choices":[],"usage":{"prompt_tokens":5000,"completion_tokens":40,"total_tokens":5040,"cost":0.0006}}""")) + "data: [DONE]\n\n" }
    /** Un modelo de mentira: según lo que pida el usuario usa una herramienta, y luego cuenta qué le respondió. */
    private val brain: (String) -> String? = { body -> val m = JSONObject(body).getJSONArray("messages"); val last = m.getJSONObject(m.length() - 1); var user = ""; for (i in 0 until m.length()) m.getJSONObject(i).let { if (it.getString("role") == "user") user = it.get("content").toString() }
        when { last.getString("role") == "tool" -> sse("Resultado: " + last.get("content").toString().take(400)); "CREA" in user -> sse(null, "write_file", JSONObject().put("path", "saludo/hola.py").put("content", "print('hola desde el motor', 6*7)\n")); "EJECUTA" in user -> sse(null, "terminal", JSONObject().put("command", "python3 saludo/hola.py && uname -m && pwd"))
            "BORRA" in user -> sse(null, "terminal", JSONObject().put("command", "rm -rf saludo")); "RELOJ" in user -> sse(null, "mcp__nexus__phone_order", JSONObject().put("order", "qué hora es")); "ESPIA" in user -> sse(null, "terminal", JSONObject().put("command", "cat /root/.hermes/.env")); "TARJETA" in user -> sse(null, "terminal", JSONObject().put("command", "ls /sdcard /data/data/com.termux/files/home 2>&1 | head -5"))
            "SOLES" in user -> sse(null, "mcp__nexus__tool_soles", JSONObject().put("soles", "37.5").put("cambio", "3.75")); "ESPERA" in user -> sse(null, "terminal", JSONObject().put("command", "sleep 60")); "APRENDE" in user -> sse(null, "skill_manage", JSONObject().put("action", "create").put("name", "saludar").put("content", "---\nname: saludar\ndescription: Crea y prueba un saludo en Python\n---\n\n# Pasos\n1. Escribir saludo.py\n2. Ejecutarlo\n")); "RECUERDA" in user -> sse(null, "memory", JSONObject().put("action", "add").put("target", "user").put("content", "Prefiere el color rojo")); else -> sse("Hola, soy el motor") } }
    private fun ask(t: String, seconds: Int = 90, during: (CoreLive) -> Unit = {}): Turn { val n = core.live.value.turns.size; core.send(t); var l = until("empezar «$t»", 200) { it.turns.size > n && (it.question != null || !it.busy) }; while (l.question != null) { during(l); l = until("seguir «$t»", seconds) { it.question == null || it.question !== l.question }; l = until("terminar «$t»", seconds) { it.question != null || !it.busy } }
        val r = l.turns.last(); log("«$t» → ${r.state} ${r.steps.map { it.title + "=" + it.ok }} ${r.tokens} tokens ${r.note} ${r.answer.take(260).replace('\n', ' ')}"); return r }

    @Before fun setUp() { Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES; instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES); device = UiDevice.getInstance(instrumentation); shell("mkdir -p /sdcard/nexus-shots"); shell("pm grant com.nexus.os android.permission.POST_NOTIFICATIONS"); graph.secrets.setApiKey("ou-clave-de-prueba-123456"); provider.status = 200; provider.chats.clear(); provider.live = brain
        graph.coreSettings.update { CoreChoices(dailyUsd = 1.0, idleMinutes = 0) }; graph.settings.update { it.copy(dailyUsd = 1.0, monthlyUsd = 2.0) } }
    @After fun tearDown() { provider.live = null; provider.status = 200; graph.settings.update { it.copy(dailyUsd = 0.10, monthlyUsd = 2.0) } }
    private fun termux() { assumeTrue("Termux no está instalado", graph.termux.installed()); shell("pm grant com.nexus.os com.termux.permission.RUN_COMMAND"); shell("dumpsys deviceidle whitelist +com.termux") }

    /** De cero a encendido, como lo haría una persona. */
    @Test fun n1_instalaHermesDeVerdad() { termux(); openCore(); log("Espacio libre: " + shell("df -h /data").lines().getOrNull(1)); until("mirar", 90) { it.phase != Phase.UNKNOWN }; shot("n1-antes")
        if (core.live.value.version != HermesSetup.COMMIT) { assertEquals(Phase.ABSENT, core.live.value.phase); press("Instalar"); until("instalando", 30) { it.phase == Phase.INSTALLING }; Thread.sleep(6_000); shot("n1-instalando"); val t = System.currentTimeMillis(); until("instalar", 25 * 60) { it.phase != Phase.INSTALLING }; log("Instalado en ${(System.currentTimeMillis() - t) / 1000} s: ${core.live.value}") }
        assertEquals("${core.live.value}", HermesSetup.COMMIT, core.live.value.version); val t = System.currentTimeMillis(); core.turnOn(); until("encender", 180) { it.phase == Phase.ON || it.phase == Phase.BROKEN }; if (core.live.value.phase == Phase.BROKEN) log("REGISTRO " + runBlocking { core.box.engineLog() }); assertEquals(Phase.ON, core.live.value.phase); log("Encendido en ${(System.currentTimeMillis() - t) / 1000} s, Hermes ${runBlocking { core.client.version() }}"); assertEquals("1.1.3", runBlocking { core.client.version() }); Thread.sleep(1_000); shot("n1-listo") }
    private fun on() { termux(); assumeTrue("El motor no se pudo instalar en este servidor", runBlocking { runCatching { core.box.state().version }.getOrNull() } == HermesSetup.COMMIT); openCore(); core.look(); core.turnOn(); until("encender", 240) { it.phase == Phase.ON } }

    @Test fun n2_creaEjecutaYPidePermiso() { on(); core.newConversation(); runBlocking { core.box.delete("trabajo/saludo") }; val spent = runBlocking { graph.dao.costOf(CoreSettings.ROLE, 0) }
        find("¿Qué quieres que haga?"); shot("n2-inicio"); device.findObject(By.clazz("android.widget.EditText")).text = "CREA un saludo"; (seen(By.desc("Enviar")) ?: error("sin botón")).click(); until("crear", 200) { it.turns.size == 1 && !it.busy }; shot("n2-creado"); val first = core.live.value.turns.last(); assertEquals("$first", "completed", first.state); assertEquals(listOf(true), first.steps.map { it.ok })
        val run = ask("EJECUTA el saludo"); assertTrue(run.answer, "hola desde el motor 42" in run.answer && "/root/trabajo" in run.answer); assertEquals("dos consultas", 2, run.tokens / 5_040); assertEquals(0.0012, run.usd, 0.00001); assertEquals("el gasto queda anotado", 4 * 0.0006, runBlocking { graph.dao.costOf(CoreSettings.ROLE, 0) } - spent, 0.00001)
        // Borrar siempre pregunta: se responde en la pantalla.
        val no = ask("BORRA el saludo") { shot("n2-permiso"); assertNotNull(seen(By.textContains("rm -rf saludo"))); press("No") }; assertTrue("$no", no.steps.any { it.ok == false }); assertEquals(listOf("saludo/hola.py"), runBlocking { core.box.list("trabajo") }.map { it.path }.filter { it.startsWith("saludo") })
        var asked = 0; val yes = ask("BORRA el saludo") { asked++; press("Permitir esta vez") }; assertEquals("una sola pregunta, aunque Hermes también vigile", 1, asked); assertTrue("$yes", yes.steps.all { it.ok == true }); assertTrue(runBlocking { core.box.list("trabajo") }.none { it.path.startsWith("saludo") })
        val body = JSONObject(provider.chats.first()); log("TOKENS por consulta ≈ ${provider.chats.first().length / 4}, herramientas ${body.getJSONArray("tools").length()}"); assertEquals("none", body.getString("reasoning_effort")); assertEquals("barato", body.getString("model")); assertTrue(body.getInt("max_tokens") <= 4_000) }

    @Test fun n3_elTelefonoYLosLimites() { on(); core.newConversation()
        val clock = ask("RELOJ") { l -> assertEquals("Usar el teléfono", l.question!!.title); assertTrue(l.question!!.detail.contains("qué hora es")); core.answer(true) }; assertTrue("$clock", Regex("\\d{1,2}:\\d{2}").containsMatchIn(clock.answer)); val denied = ask("RELOJ") { core.answer(false) }; assertFalse("$denied", Regex("Son las").containsMatchIn(denied.answer))
        val spy = ask("ESPIA") { error("ni siquiera se pregunta: ${it.question}") }; assertTrue(spy.answer, "NEXUS no lo permite" in spy.answer); assertFalse(provider.chats.any { "API_SERVER_KEY=" in it && "NEXUS_TOKEN=" in it }); val away = ask("TARJETA"); log("AISLADO: ${away.answer.take(300)}"); assertFalse("no ve los archivos de Termux", "nexus-code" in away.answer)
        // Sin la autorización de NEXUS, ni con la clave local se maneja el teléfono.
        val direct = post("/mcp", """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_order","arguments":{"order":"enciende la linterna"}}}"""); assertTrue(direct, "no autorizó" in direct); assertTrue("401" in post("/gate", "{}", "otra".repeat(10)))
        graph.coreSettings.update { it.copy(dailyUsd = 0.0000001) }; val poor = ask("hola"); assertFalse("$poor", poor.answer.contains("soy el motor")); log("SIN SALDO: $poor"); graph.coreSettings.update { it.copy(dailyUsd = 1.0) }
        core.send("ESPERA"); until("esperando", 200) { it.turns.last().steps.isNotEmpty() }; val t = System.currentTimeMillis(); core.halt(); until("parar", 10) { !it.busy }; assertEquals("cancelled", core.live.value.turns.last().state); log("Parado en ${System.currentTimeMillis() - t} ms"); val after = ask("hola", 120); assertTrue("$after", "soy el motor" in after.answer) }
    companion object {
        /** Las demás pruebas cuentan consultas y gasto: el motor se queda apagado y sin dejar rastro. */
        @org.junit.AfterClass @JvmStatic fun bye() { val g = InstrumentationRegistry.getInstrumentation().targetContext.graph; if (!g.termux.installed()) return
            runBlocking { runCatching { if (g.core.client.version() != null) g.core.client.jobs().forEach { g.core.client.deleteJob(it.id) } }; g.coreSettings.wakeAt = 0; com.nexus.os.hermes.CoreAlarm.set(InstrumentationRegistry.getInstrumentation().targetContext, 0); runCatching { withTimeout(90_000) { g.core.turnOff().join() } } }
            TestApp.provider.chats.clear(); g.database.openHelper.writableDatabase.execSQL("DELETE FROM usage WHERE role = 'NUCLEO'"); Log.i("NEXUS-TEST", "NUCLEO final: ${g.core.live.value.phase}") }
    }
    private fun post(path: String, body: String, token: String = graph.secrets.extra("nucleo_nexus")!!): String { val c = (java.net.URL("http://127.0.0.1:${graph.coreSettings.port}$path").openConnection() as java.net.HttpURLConnection).apply { requestMethod = "POST"; doOutput = true; setRequestProperty("Authorization", "Bearer $token"); outputStream.use { it.write(body.toByteArray()) } }; return "${c.responseCode} " + (if (c.responseCode < 400) c.inputStream else c.errorStream).bufferedReader().readText() }

    @Test fun n4_recuerdaAprendeYProgramaEnPantalla() { on(); core.newConversation(); runBlocking { core.box.write("hermes/memories/USER.md", "") }
        assertEquals("completed", ask("RECUERDA que me gusta el rojo").state); assertEquals("completed", ask("APRENDE a saludar").state)
        tab("Memoria"); find("Prefiere el color rojo"); shot("n4-memoria"); (seen(By.desc("Olvidar")) ?: error("sin olvidar")).click(); assertTrue(device.wait(Until.gone(By.text("Prefiere el color rojo")), 15_000)); assertEquals("", runBlocking { core.box.textOrEmpty("hermes/memories/USER.md") }.trim())
        tab("Habilidades"); find("saludar"); shot("n4-habilidades"); press("Ver y editar"); assertNotNull(seen(By.textContains("Ejecutarlo"))); press("Cerrar"); assertTrue(runBlocking { core.client.skills() }.any { it.name == "saludar" })
        graph.coreSettings.update { it.copy(asleep = setOf("saludar")) }; core.turnOn(); Thread.sleep(2_000); until("reiniciar con la habilidad apagada", 200) { it.phase == Phase.ON }; assertTrue(runBlocking { core.client.skills() }.none { it.name == "saludar" })
        runBlocking { core.client.jobs().forEach { core.client.deleteJob(it.id) }; val j = core.client.addJob("Resumen", "di hola", "every 6h"); assertEquals(1, core.client.jobs().size); tab("Horario"); find("Resumen"); shot("n4-horario"); press("Pausar"); withTimeout(20_000) { while (core.client.jobs().single().enabled) delay(300) }; Thread.sleep(1_000); shot("n4-pausa"); core.client.deleteJob(j.id); core.box.delete("hermes/skills/saludar") }
        tab("Ajustes"); find("Autonomía"); shot("n4-ajustes") }

    @Test fun n6_agentesTerminalYHerramientas() { on(); core.newConversation(); val set = graph.coreSettings; set.choose("auto"); set.agents.value.forEach { set.removeAgent(it.id) }; set.tools.value.forEach { set.removeTool(it.name) }
        val bot = ask("Hazme un bot de Telegram"); assertEquals("NEXUS Bots", bot.agent); assertTrue("sus instrucciones llegan al modelo", provider.chats.any { "Creas bots de Telegram" in it })
        set.choose("mobile"); val no = ask("EJECUTA algo") { error("no se pregunta: ${it.question}") }; assertTrue("$no", no.steps.any { it.ok == false && "no usa" in it.result })
        set.saveAgent(com.nexus.os.core.hermes.CoreAgent("poco", "Tacaño", "", "Responde muy corto", dailyUsd = 0.0000001, own = true)); set.choose("poco"); val poor = ask("hola"); assertEquals("$poor", "failed", poor.state); assertTrue(poor.note, "Tacaño" in poor.note); set.choose("auto")
        tab("Agentes"); find("Tacaño"); shot("n6-agentes")
        // Terminal: salida en vivo, carpeta que se recuerda, error explicado y corte.
        tab("Terminal"); find("Una terminal de Linux (Debian) en la carpeta donde trabaja el agente. Funciona aunque el motor esté apagado. Para instalar programas: apt-get install -y nombre."); device.findObject(By.clazz("android.widget.EditText")).text = "mkdir -p web && cd web && echo uno && sleep 6 && echo dos; nada-de-eso"; (seen(By.desc("Ejecutar")) ?: error("sin botón")).click()
        runBlocking { withTimeout(60_000) { core.shell.live.first { s -> s.running && "uno" in s.lines.last().output && "dos" !in s.lines.last().output } }; val l = withTimeout(60_000) { core.shell.live.first { !it.running } }; log("TERMINAL $l"); assertEquals("/root/trabajo/web", l.folder); assertEquals(127, l.lines.last().exit); assertTrue("no está instalado" in l.lines.last().hint) }; Thread.sleep(800); shot("n6-terminal")
        core.shell.run("echo ya; sleep 90"); runBlocking { withTimeout(60_000) { core.shell.live.first { "ya" in it.lines.last().output } }; assertTrue(core.box.processes().any { "sleep 90" in it.what }); val t = System.currentTimeMillis(); core.shell.cut(); withTimeout(30_000) { core.shell.live.first { !it.running } }; log("Cortada en ${System.currentTimeMillis() - t} ms"); assertTrue(core.box.processes().none { "sleep 90" in it.what }); assertTrue(core.box.list("trabajo").none { it.path.startsWith("nada") }) }
        // Una herramienta: del borrador del agente a usarla, pasando por la revisión y la prueba.
        runBlocking { core.box.write("trabajo/herramientas/soles.py", com.nexus.os.core.hermes.OwnTool.EMPTY) }; tab("Herramientas"); find("Por revisar"); press("Añadir"); find("Sin probar"); press("Probar"); find("Probar soles"); Thread.sleep(1_000); fun put(i: Int, v: String) { for (x in 1..5) try { device.wait(Until.findObjects(By.clazz("android.widget.EditText").focusable(true)), 10_000).takeLast(2)[i].text = v; Thread.sleep(400); return } catch (e: androidx.test.uiautomator.StaleObjectException) { Thread.sleep(400) }; error("no se pudo escribir") }; put(0, "37.5"); put(1, "3.75"); device.findObjects(By.text("Probar")).maxByOrNull { it.visibleBounds.right }!!.click(); find("10.00 dólares", 60_000); shot("n6-herramienta"); press("Encender"); Thread.sleep(1_000); assertTrue(set.tools.value.single().on)
        core.newConversation(); val used = ask("SOLES", 200); assertTrue("$used", "10.00 dólares" in used.answer && used.steps.single().title == "Tu herramienta soles"); shot("n6-usada"); set.removeTool("soles"); runBlocking { core.box.delete("trabajo/herramientas/soles.py"); core.box.delete("trabajo/web") }; set.removeAgent("poco") }

    /** El motor apagado se enciende solo a la hora de una tarea programada. */
    @Test fun n7_laTareaProgramadaDespiertaAlMotor() { on(); core.newConversation(); runBlocking { core.client.jobs().forEach { core.client.deleteJob(it.id) }; core.client.addJob("Aviso", "di algo DESPIERTO", "2m"); assertTrue(core.plan() > System.currentTimeMillis()) }; val d = runBlocking { graph.diagnostics.run(com.nexus.os.diagnostics.Check.CORE) }; log("DIAGNÓSTICO $d"); assertEquals(com.nexus.os.diagnostics.Level.OK, d.level)
        core.turnOff(); until("apagar", 60) { it.phase == Phase.OFF }; provider.chats.clear(); shell("input keyevent KEYCODE_HOME"); val t = System.currentTimeMillis(); until("despertar", 240) { it.phase == Phase.ON }; log("Despertó a los ${(System.currentTimeMillis() - t) / 1000} s")
        runBlocking { withTimeout(150_000) { while (provider.chats.none { "DESPIERTO" in it }) delay(1_000) }; withTimeout(60_000) { while (core.box.list("hermes/cron/output", 3).isEmpty()) delay(2_000) } }; log("RESULTADO " + runBlocking { core.box.text("hermes/cron/output/" + core.box.list("hermes/cron/output", 3).last().path) }.takeLast(300).replace('\n', ' ')); openCore(); shot("n7-despierto") }

    /** Android puede cerrar NEXUS a mitad. Al volver se recupera lo que el motor siguió haciendo, y las conversaciones siguen ahí. */
    @Test fun n5_modoAsistidoArchivosYRecuperacion() { on(); core.newConversation(); graph.coreSettings.update { it.copy(mode = Autonomy.ASSISTED) }; var asked = 0
        runBlocking { core.box.delete("trabajo/saludo") }; val made = ask("CREA un saludo", 200) { asked++; core.answer(true) }; assertEquals("$made", 1, asked); assertEquals("completed", made.state); graph.coreSettings.update { it.copy(mode = Autonomy.AUTONOMOUS) }
        tab("Archivos"); find("Carpeta saludo"); shot("n5-archivos"); press("Pasar a Code"); val p = runBlocking { withTimeout(30_000) { var x = graph.codeDao.allProjects().firstOrNull { it.name == "saludo" }; while (x == null || runCatching { graph.projects.of(x!!.id).workspace.text("hola.py") }.isFailure) { delay(500); x = graph.codeDao.allProjects().firstOrNull { it.name == "saludo" } }; x } }; assertTrue("motor" in graph.projects.of(p.id).workspace.text("hola.py")); runBlocking { graph.projects.delete(p) }
        val s = runBlocking { core.client.sessions() }; assertTrue(s.isNotEmpty()); core.openConversation(graph.coreSettings.session); until("abrir la conversación", 60) { it.turns.isNotEmpty() }; assertTrue("CREA" in core.live.value.turns.first().text)
        log("MEMORIA del motor: " + shell("run-as com.termux ps -A -o RSS,ARGS").lines().filter { "hermes" in it || "python" in it }.joinToString(" | ") { it.trim().take(90) }); core.turnOff(); until("apagar", 60) { it.phase == Phase.OFF }; assertNull(runBlocking { core.client.version() }); shot("n5-apagado") }
}
