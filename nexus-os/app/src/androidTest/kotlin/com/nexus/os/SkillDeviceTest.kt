package com.nexus.os

import android.app.UiAutomation
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.skill.Pick
import com.nexus.os.core.skill.Skill
import com.nexus.os.core.skill.SkillCodec
import com.nexus.os.core.skill.SkillStep
import com.nexus.os.core.skill.StepKind
import com.nexus.os.core.skill.Variable
import com.nexus.os.screen.CaptureService
import com.nexus.os.screen.NexusAccessibilityService
import com.nexus.os.skills.Draft
import com.nexus.os.skills.Learned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

private const val SHOP = "com.nexus.os.test"
private const val CHROME = "com.android.chrome"

/** Aprender y repetir en un Android real, con toques y teclas de verdad sobre aplicaciones ajenas a NEXUS. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class SkillDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val graph get() = context.graph
    private val provider = TestApp.provider
    private lateinit var device: UiDevice

    private fun shell(c: String) = device.executeShellCommand(c)
    private fun shot(name: String) { Thread.sleep(600); shell("screencap -p /sdcard/nexus-shots/$name.png") }
    private fun find(s: BySelector, what: String = "$s", ms: Long = 20_000) = device.wait(Until.findObject(s), ms) ?: error("No apareció $what. Panel: ${graph.teacher.state.value} Pasos: ${graph.agent.state.value.steps}")
    /** Altura del texto dibujado: desde Android 15 la vista empieza en el borde de la pantalla. */
    private val drawn = if (android.os.Build.VERSION.SDK_INT >= 35) 1_470 else 1_744
    /** El panel se vuelve a dibujar entre pasos: si cambió justo al tocar, se busca otra vez. */
    private fun press(text: String) { for (i in 1..4) try { return find(By.text(text), "«$text»").click() } catch (e: androidx.test.uiautomator.StaleObjectException) { Thread.sleep(200) }; error("«$text» no se dejó pulsar") }
    private fun id(name: String) = By.res(SHOP, name)
    private fun type(text: String) { shell("input text ${text.replace(" ", "%s")}"); Thread.sleep(900) }

    @Before fun setUp() {
        Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        device = UiDevice.getInstance(instrumentation)
        shell("mkdir -p /sdcard/nexus-shots")
        shell("pm grant com.nexus.os android.permission.POST_NOTIFICATIONS")
        if (NexusAccessibilityService.current.value == null) {
            // Si ya estaba escrito igual, Android no vuelve a conectar el servicio.
            shell("settings delete secure enabled_accessibility_services"); Thread.sleep(500)
            shell("settings put secure enabled_accessibility_services com.nexus.os/com.nexus.os.screen.NexusAccessibilityService")
            shell("settings put secure accessibility_enabled 1")
        }
        runBlocking { withTimeout(20_000) { NexusAccessibilityService.current.first { it != null } } }
        graph.secrets.setApiKey("ou-clave-de-prueba-123456")
        provider.status = 200; provider.chats.clear(); provider.answer = { error("nadie debe llamar a la IA") }
        graph.settings.update { it.copy(learnApps = emptySet()) }
        graph.skills.edit(null)
        instrumentation.runOnMainSync { NexusAccessibilityService.current.value!!.overlay.idle() }
        runBlocking { graph.dao.allSkills().forEach { graph.dao.deleteSkill(it.id) } }
        variant("normal")
    }

    @After fun tearDown() {
        graph.teacher.cancel()
        graph.agent.stop("fin de la prueba")
        CaptureService.stop(context)
        graph.skills.edit(null)
        runBlocking { withTimeout(15_000) { graph.agent.state.first { !it.running }; graph.teacher.state.first { !it.active } } }
    }

    private fun variant(v: String) { shell("am start -W -S -n $SHOP/com.nexus.os.target.ShopActivity --es variant $v"); Thread.sleep(1_000) }

    /** Toca ENSEÑAR sobre la aplicación abierta, la autoriza y espera a que empiece. */
    private fun startTeaching(authorized: Boolean = false) {
        find(By.text("ENSEÑAR")); if (!authorized) shot("k0-boton"); press("ENSEÑAR")
        press(if (authorized) "Empezar" else "Autorizar y empezar")
        find(By.textStartsWith("APRENDIENDO"), "el indicador")
        Thread.sleep(2_500)
    }

    private fun finishTeaching(): Draft {
        Thread.sleep(1_200)
        press("FINALIZAR")
        return runBlocking { withTimeout(15_000) { graph.skills.draft.first { it != null }!! } }.also { android.util.Log.i("NEXUS-TEST", "aprendido: ${it.skill.steps.map { s -> s.describe() + " ⇒ " + s.expect }} ${it.skill.variables} ${it.notes}") }
    }

    private fun save(d: Draft, name: String): Learned = runBlocking {
        assertEquals(emptyList<String>(), graph.skills.approve(d.copy(skill = d.skill.copy(name = name))))
        withTimeout(5_000) { graph.skills.skills.first { l -> l.any { it.skill.name == name } } }.single { it.skill.name == name }
    }

    private fun current(name: String) = runBlocking { Learned(graph.dao.allSkills().single { it.name == name }, SkillCodec.decode(graph.dao.allSkills().single { it.name == name }.json)) }

    private fun start(l: Learned, values: Map<String, String>): CompletableDeferred<AgentResult> {
        val done = CompletableDeferred<AgentResult>()
        assertNull(runBlocking { graph.skills.run(l, values) { done.complete(it) } })
        return done
    }

    private fun CompletableDeferred<AgentResult>.get(seconds: Int = 90): AgentResult = runBlocking { kotlinx.coroutines.withTimeoutOrNull(seconds * 1_000L) { await() } } ?: run {
        // Sin esto solo se sabía que pasó el tiempo, no qué estaba esperando.
        val panel = device.findObjects(By.pkg("com.nexus.os")).mapNotNull { try { it.text } catch (_: Exception) { null } }.filter { it.isNotBlank() }.distinct().take(25); shot("fallo-habilidad"); error("La habilidad no terminó en $seconds s. Pasos: ${graph.agent.state.value.steps} Panel: $panel")
    }
    private fun lastRun() = runBlocking { withTimeout(8_000) { graph.dao.skillRuns().first { it.isNotEmpty() }.first() } }

    private fun teachSearch(product: String = "zapatillas"): Draft {
        startTeaching()
        find(id("search_field")).click(); Thread.sleep(700)
        type(product)
        find(id("search_button")).click()
        find(By.text("Resultados para $product")); Thread.sleep(1_200)
        find(id("result_row")).click()
        find(By.text("Ficha de $product Andes")); Thread.sleep(800)
        shot("k-aprendiendo")
        return finishTeaching()
    }

    /** Consultar la información de un producto, repetirlo por voz con otra variable, y todo sin una sola consulta a la IA. */
    @Test fun k1_aprendeYRepiteConOtraVariable() {
        val d = teachSearch()
        val s = d.skill
        assertEquals("$s", listOf(StepKind.OPEN_APP, StepKind.TYPE, StepKind.TAP, StepKind.TAP), s.steps.map { it.kind })
        assertEquals(listOf(Variable("producto", "zapatillas")), s.variables)
        assertEquals("search_button", s.steps[2].target!!.viewId)
        assertEquals(Pick.LIST_POSITION to 1, s.steps[3].target!!.let { it.pick to it.order })
        assertEquals("Ficha de {producto} Andes", s.expect)
        // La revisión se abre sola y hasta aprobarla no hay nada guardado.
        assertTrue(runBlocking { graph.dao.allSkills() }.isEmpty())
        find(By.text("Revisa antes de guardar")); shot("k1-revision")
        find(By.clazz("android.widget.EditText")).text = "Buscar producto"
        for (i in 1..14) { if (device.hasObject(By.text("Aprobar y guardar"))) break; device.swipe(1_000, 1_700, 1_000, 700, 20); Thread.sleep(300) }
        shot("k1-revision-2"); press("Aprobar y guardar")
        find(By.text("Buscar producto"))
        assertEquals(listOf(1), runBlocking { graph.dao.allSkills().map { it.version } })
        shot("k1-habilidades")

        shell("input keyevent 3")
        graph.assistant.open(null)
        graph.assistant.send("buscar producto mochilas")
        shot("k1-repitiendo")
        find(By.text("Ficha de mochilas Andes"), ms = 60_000)
        runBlocking { withTimeout(30_000) { graph.agent.state.first { !it.running } } }
        val r = lastRun()
        assertEquals("$r", "completada", r.status)
        assertEquals(0, r.tokens); assertTrue("cero consultas a la IA", provider.chats.isEmpty())
        assertEquals("mochilas", current("Buscar producto").lastValues["producto"])
        // Otra vez, con otro valor: el aprendizaje no se repite.
        assertTrue(start(current("Buscar producto"), mapOf("producto" to "gorras")).get() is AgentResult.Completed)
        assertNotNull(device.findObject(By.text("Ficha de gorras Andes")))
    }

    @Test fun k2_seAdaptaACambiosMenores() {
        val l = save(teachSearch(), "Buscar producto")
        variant("cambiada")
        val r = start(l, mapOf("producto" to "gorras")).get()
        assertTrue("$r ${graph.agent.state.value.steps}", r is AgentResult.Completed && r.verified)
        assertTrue(lastRun().adapted, lastRun().adapted.contains("Buscar ahora"))
        assertNotNull("se propone, no se cambia sola", current("Buscar producto").record.proposal)
        assertEquals(1, current("Buscar producto").record.version)
    }

    /** Desaparece un elemento: se para y pregunta. Luego el usuario enseña el paso, y solo se guarda cuando lo aprueba. */
    @Test fun k3_seDetieneSeCorrigeYSeVersiona() {
        val l = save(teachSearch(), "Buscar producto")
        variant("sinboton")
        val stopped = start(l, mapOf("producto" to "gorras"))
        find(By.text("Necesito tu ayuda"), ms = 60_000); shot("k3-ayuda")
        press("DETENER")
        assertTrue(stopped.get() is AgentResult.Stopped)
        assertNull("no siguió por su cuenta", device.findObject(By.textStartsWith("Resultados")))
        assertEquals(3, lastRun().failedStep); assertTrue(lastRun().reason, lastRun().reason.contains("no encuentro «Buscar»"))

        val fixed = start(l, mapOf("producto" to "gorras"))
        find(By.text("Necesito tu ayuda"), ms = 60_000)
        press("Enseñar el paso")
        find(By.textStartsWith("ENSÉÑAME EL PASO")); Thread.sleep(1_500)
        find(id("go_button")).click()
        find(By.text("Resultados para gorras")); Thread.sleep(1_500); shot("k3-corrigiendo")
        press("FINALIZAR")
        val r = fixed.get()
        assertTrue("$r ${graph.agent.state.value.steps}", r is AgentResult.Completed)
        val waiting = current("Buscar producto")
        assertEquals("sin aprobar sigue la versión 1", 1, waiting.record.version)
        val proposal = SkillCodec.decode(waiting.record.proposal!!)
        assertEquals("go_button", proposal.steps[2].target!!.viewId)
        shell("am start -W -n com.nexus.os/.MainActivity"); graph.goTo.value = com.nexus.os.ui.Page.SKILLS
        press("Buscar producto"); press("Aprobar cambio")
        runBlocking { withTimeout(8_000) { graph.skills.skills.first { it.single().record.version == 2 } } }
        shot("k3-versiones")
        assertTrue(start(current("Buscar producto"), mapOf("producto" to "medias")).get() is AgentResult.Completed)
        // La versión anterior se puede recuperar.
        runBlocking {
            val v1 = graph.dao.skillVersions(l.id).first().single { it.version == 1 }
            assertEquals(emptyList<String>(), graph.skills.restore(current("Buscar producto"), v1))
        }
        assertEquals(3, current("Buscar producto").record.version)
        assertEquals("search_button", current("Buscar producto").skill.steps[2].target!!.viewId)
        assertTrue(provider.chats.isEmpty())
    }

    @Test fun k4_creaUnaNota() {
        startTeaching()
        // «Notas» no informa de su toque: NEXUS lo nota y lo dice. Señalado, sí se aprende.
        val notes = find(id("notes_button")).visibleCenter
        find(id("notes_button")).click(); find(By.text("Bloc de notas")); Thread.sleep(1_800)
        assertEquals(1, graph.teacher.state.value.count)
        assertTrue("${graph.teacher.state.value}", graph.teacher.state.value.hint.contains("SEÑALAR")); shot("k4-aviso")
        graph.teacher.cancel(); runBlocking { withTimeout(8_000) { graph.teacher.state.first { !it.active } } }
        variant("normal"); startTeaching(authorized = true)
        press("SEÑALAR"); Thread.sleep(800); device.click(notes.x, notes.y)
        find(By.text("Bloc de notas")); Thread.sleep(1_500)
        find(id("note_field")).click(); Thread.sleep(700); type("prueba")
        find(id("save_button")).click(); find(By.text("Nota guardada: prueba"))
        val l = save(finishTeaching(), "Crear nota")
        assertEquals("Nota guardada: {nota}", l.skill.expect)
        assertEquals(listOf("notes_button", "note_field", "save_button"), l.skill.steps.drop(1).map { it.target!!.viewId })
        val r = start(l, mapOf("nota" to "comprar pan")).get()
        assertTrue("$r", r is AgentResult.Completed && r.verified)
        assertNotNull(device.findObject(By.text("Nota guardada: comprar pan")))
    }

    /** Paso de NEXUS dentro de una habilidad: crear y encontrar documentos, solo en la carpeta que el usuario autorizó. */
    @Test fun k5_documentosAutorizados() {
        shell("mkdir -p /sdcard/Documents/NexusDocs")
        val s = Skill("Mi documento", steps = listOf(
            SkillStep(StepKind.NEXUS, text = "crea una nota llamada {nombre_archivo} que diga acta de prueba", expect = "guardada"),
            SkillStep(StepKind.NEXUS, text = "busca el documento {nombre_archivo}", expect = "{nombre_archivo}"),
        ), variables = listOf(Variable("nombre_archivo", "acta")))
        val l = save(Draft(s), "Mi documento")
        graph.settings.update { it.copy(bubble = true) }
        val denied = start(l, emptyMap())
        find(By.text("Necesito tu ayuda")); assertNotNull(find(By.textContains("autoriza una carpeta"))); press("DETENER"); denied.get(); Thread.sleep(500)
        instrumentation.runOnMainSync { NexusAccessibilityService.current.value!!.overlay.idle() }

        shell("am start -W -n com.nexus.os/.MainActivity")
        press("Más"); press("Rutinas"); press("Archivos"); press("Autorizar una carpeta")
        device.wait(Until.findObject(By.text("Documents")), 6_000)?.click()
        device.wait(Until.findObject(By.text("NexusDocs")), 6_000)?.click()
        Thread.sleep(1_000); press("USE THIS FOLDER"); press("ALLOW")
        find(By.text("NexusDocs"))
        // Varias veces: una vez de cada muchas, este paso se quedó esperando ayuda.
        val base = System.currentTimeMillis() % 100_000
        for (i in 1..6) { val r = start(l, mapOf("nombre_archivo" to "informe$base-$i")).get(); assertTrue("vuelta $i: $r", r is AgentResult.Completed && r.verified && "Encontré 1" in r.message); Thread.sleep(300) }
        runBlocking { graph.files.folders().filter { it.name == "NexusDocs" }.forEach { f -> graph.files.list(f.uri).forEach { graph.files.delete(it.uri) }; graph.files.revoke(f.uri) } }
    }

    @Test fun k6_buscaEnChrome() {
        // Chrome pregunta por sus avisos encima de la página la segunda vez que se abre.
        shell("pm grant $CHROME android.permission.POST_NOTIFICATIONS")
        // Con una página abierta la barra queda arriba. En la pestaña nueva, el panel de NEXUS cae justo sobre el buscador.
        provider.pages["/p/inicio"] = "<!doctype html><title>Inicio</title><h1>Inicio</h1>"; shell("am start -W -a android.intent.action.VIEW -d ${provider.site}/p/inicio $CHROME"); Thread.sleep(6_000)
        for (t in listOf("No thanks", "No, gracias")) device.findObject(By.text(t))?.let { it.click(); Thread.sleep(1_000) }
        Thread.sleep(3_000); startTeaching(); Thread.sleep(3_000)
        shot("k6-chrome-inicio")
        (device.findObject(By.res(CHROME, "search_box_text")) ?: find(By.res(CHROME, "url_bar"))).click(); Thread.sleep(1_500)
        // Letra a letra: de golpe, el teclado del emulador a veces las desordena. Se compara con lo que de verdad quedó escrito.
        for (c in "volcan misti") { shell("input text ${if (c == ' ') "%s" else c}"); Thread.sleep(150) }
        Thread.sleep(1_500)
        val written = find(By.res(CHROME, "url_bar")).text.lowercase()
        shell("input keyevent 66"); Thread.sleep(7_000)
        shot("k6-chrome")
        val d = finishTeaching()
        val typed = d.skill.steps.single { it.kind == StepKind.TYPE }
        assertTrue("${d.skill}", typed.submit)
        assertTrue("${d.skill.variables} «$written»", d.skill.variables.single().value.lowercase().let { it.length >= 10 && written.startsWith(it) })
        val l = save(d, "Buscar en Chrome")
        val r = start(l, mapOf(l.skill.variables.single().name to "volcan ubinas")).get(150)
        shot("k6-chrome-repetido")
        assertTrue("$r ${graph.agent.state.value.steps}", r is AgentResult.Completed)
        val seen = runBlocking { withTimeout(20_000) { var t = ""; while ("ubinas" !in t.lowercase()) { kotlinx.coroutines.delay(1_000); t = NexusAccessibilityService.current.value!!.snapshot()?.nodes?.joinToString(" ") { it.label }.orEmpty() }; t } }
        assertTrue(seen.isNotEmpty()); assertTrue(provider.chats.isEmpty())
    }

    /**
     * Lo que pasó en el teléfono del dueño: una página con inicio de sesión que además cambia sola. El menú solo responde a un dedo de verdad
     * (pointerdown), como los de muchas webs. La contraseña la pone la persona y esa pantalla nunca llega a la IA.
     */
    @Test fun k6b_actuaDentroDeUnaPagina() {
        shell("pm grant $CHROME android.permission.POST_NOTIFICATIONS")
        provider.pages["/p/panel"] = """<!doctype html><html lang="es"><meta name="viewport" content="width=device-width"><title>Panel</title><style>body{font:22px sans-serif;padding:170px 16px}button,input{font:22px sans-serif;padding:14px;margin:10px 0;display:block}</style>
            <p id="r">0</p><form id="f"><p>Hola, entra a tu cuenta</p><input type="password" aria-label="Clave"><button type="button" onclick="f.remove();d.hidden=false">Entrar</button></form>
            <div id="d" hidden><h1>Mi panel</h1><button id="m">Abrir menú</button><button id="n">Botón muerto</button><div id="o"></div><a href="/otra">Ayuda</a></div>
            <script>setInterval(()=>r.textContent=Date.now(),250);m.addEventListener('pointerdown',e=>{if(e.isTrusted)o.innerHTML='<button onclick="o.textContent=\'Tienes 42 créditos\'">Ver créditos</button>'})</script></html>"""
        fun id(body: String, label: String) = Regex("""\[(\d+)] \S+ "${Regex.escape(label)}"""").find(body.replace("\\\"", "\""))?.groupValues?.get(1)
        provider.answer = { b ->
            when {
                "- Tienes 42 créditos" in b -> """{"action":"done","text":"Tienes 42 créditos","expect":"Tienes 42 créditos","confidence":0.9}"""
                id(b, "Ver créditos") != null -> """{"action":"tap(${id(b, "Ver créditos")})","expect":"Tienes 42","confidence":0.9}"""
                id(b, "Abrir menú") != null -> """{"action":"tap","id":${id(b, "Abrir menú")},"expect":"Ver créditos","confidence":0.9}"""
                else -> """{"action":"wait","confidence":0.9}"""
            }
        }
        fun openPage() { shell("am start -W -a android.intent.action.VIEW -d ${provider.site}/p/panel $CHROME"); Thread.sleep(3_000); for (t in listOf("No thanks", "No, gracias")) device.findObject(By.text(t))?.let { it.click(); Thread.sleep(1_000) } }
        openPage(); shot("k6b-pagina"); find(By.text("Entrar"))
        val done = CompletableDeferred<AgentResult>(); assertNull(graph.agent.start("averigua cuántos créditos tengo en la página que está abierta") { done.complete(it) })
        find(By.text("Te toca a ti")); shot("k6b-te-toca"); assertTrue("la pantalla de la contraseña no sale del teléfono", provider.chats.isEmpty())
        find(By.text("Entrar")).click(); find(By.text("Mi panel")); press("SEGUIR")
        val r = done.get(120); shot("k6b-fin")
        assertTrue("$r ${graph.agent.state.value.steps}", r is AgentResult.Completed && r.verified && "42" in r.message)
        assertTrue("${provider.chats.size} consultas", provider.chats.size <= 6); assertFalse(provider.chats.any { "Clave" in it })

        // Un botón que no hace nada, en una página que no para de cambiar: se rinde pronto en vez de seguir pulsando.
        provider.chats.clear(); provider.answer = { b -> id(b, "Botón muerto")?.let { """{"action":"tap","id":$it,"expect":"Bienvenido","confidence":0.9}""" } ?: """{"action":"wait","confidence":0.9}""" }
        val end = CompletableDeferred<AgentResult>(); assertNull(graph.agent.start("consigue la bienvenida en la página que está abierta") { end.complete(it) })
        val s = end.get(150); val steps = graph.agent.state.value.steps; android.util.Log.i("NEXUS-TEST", "PÁGINA $s $steps")
        assertTrue("$s", s is AgentResult.Stopped); assertTrue("${provider.chats.size} consultas", provider.chats.size <= 7)
        provider.pages.remove("/p/panel")
    }

    /** Una aplicación que se dibuja sola no informa de los toques: SEÑALAR la enseña, y el OCR local la encuentra al repetir. */
    @Test fun k7_senalarDondeAndroidNoInforma() {
        shell("appops set com.nexus.os PROJECT_MEDIA allow")
        shell("am start -W -n com.nexus.os/.MainActivity")
        press("Ajustes")
        for (i in 1..6) { if (device.hasObject(By.text("Capturar la pantalla"))) break; device.swipe(500, 1600, 500, 900, 20); Thread.sleep(400) }
        press("Capturar la pantalla")
        runBlocking { withTimeout(15_000) { CaptureService.current.first { it != null } } }
        variant("dibujo")
        startTeaching()
        device.click(400, drawn); Thread.sleep(1_500)
        assertEquals("Android no informa de ese toque", 1, graph.teacher.state.value.count)
        // Se vuelve a empezar, ahora señalando.
        graph.teacher.cancel(); runBlocking { withTimeout(8_000) { graph.teacher.state.first { !it.active } } }
        variant("dibujo"); startTeaching(authorized = true)
        press("SEÑALAR"); Thread.sleep(800); shot("k7-senalar")
        device.click(400, drawn)
        runBlocking { withTimeout(15_000) { graph.teacher.state.first { it.count == 2 } } }
        val l = save(finishTeaching(), "Tocar dibujo")
        assertTrue("${l.skill.steps} ${runBlocking { graph.dao.log().first().take(6).map { it.text } }}", l.skill.steps[1].target!!.label.startsWith("PULSAR"))
        val r = start(l, emptyMap()).get()
        assertTrue("$r ${graph.agent.state.value.steps}", r is AgentResult.Completed)
        shot("k7-tocado")
    }

    @Test fun k8_noAprendeContrasenasNiOtrasAplicaciones() {
        startTeaching()
        find(id("account_button")).click(); find(By.text("Tu cuenta")); Thread.sleep(1_000)
        find(id("secret_field")).click(); Thread.sleep(500); type("tomate77")
        find(By.text("EN PAUSA")); shot("k8-pausa")
        // Fuera de lo autorizado tampoco se registra nada, y el indicador sigue a la vista.
        val before = graph.teacher.state.value.count
        shell("am start -W -a android.settings.SETTINGS"); Thread.sleep(2_500)
        find(By.text("EN PAUSA")); assertNotNull(find(By.text("Autorizar"))); shot("k8-otra-app")
        device.findObject(By.textStartsWith("Network"))?.click(); Thread.sleep(1_500)
        assertEquals(before, graph.teacher.state.value.count)
        val d = finishTeaching()
        val json = SkillCodec.encode(d.skill.copy(name = "x"))
        assertFalse(json, json.contains("tomate") || json.contains("com.android.settings") || json.contains("secret_field"))
        assertTrue("${d.notes}", d.notes.any { "contraseña" in it })
        val log = runBlocking { graph.dao.log().first().joinToString { it.text } }
        assertFalse(log.contains("tomate77"))
    }

    /** El aviso del resultado no puede quedarse tapando los botones de NEXUS. */
    @Test fun k9_alAbrirNexusSeQuitaElResultado() {
        val l = save(teachSearch(), "Buscar producto"); variant("normal")
        assertTrue(start(l, mapOf("producto" to "gorras")).get() is AgentResult.Completed)
        find(By.text("Tarea terminada")); shell("am start -W -n com.nexus.os/.MainActivity")
        assertTrue("el aviso sigue encima", device.wait(Until.gone(By.text("Tarea terminada")), 2_500))
        assertTrue(runBlocking { graph.dao.skillRuns().first() }.isNotEmpty())
    }

    @Test fun k9_exportaImportaPausaYLimites() {
        val l = save(teachSearch(), "Buscar producto")
        val file = File(context.cacheDir, "habilidad.json")
        runBlocking {
            graph.skills.export(l, Uri.fromFile(file))
            assertFalse(file.readText().contains("zapatillas"))
            graph.dao.deleteSkill(l.id)
            withTimeout(5_000) { graph.skills.skills.first { it.isEmpty() } }
            val good = file.readText()
            file.writeText(good.replace("search_button", "delete_button"))
            assertTrue(graph.skills.import(Uri.fromFile(file))!!.contains("dañado"))
            assertNull(graph.skills.draft.value)
            graph.settings.update { it.copy(learnApps = emptySet()) }
            file.writeText(good)
            assertNull(graph.skills.import(Uri.fromFile(file)))
            assertTrue("importar no guarda ni autoriza", graph.dao.allSkills().isEmpty())
            val d = graph.skills.draft.value!!
            assertTrue(graph.skills.approve(d).any { "Autoriza" in it })
            graph.skills.authorize(SHOP)
            save(d.copy(skill = d.skill.copy(maxRunsPerDay = 1)), "Importada")
        }
        val again = current("Importada")
        assertTrue(runBlocking { graph.skills.run(again, emptyMap()) }!!.contains("producto"))
        // La habilidad entera dura unos tres segundos: sin esta espera de la herramienta de pruebas, da tiempo a pulsar.
        val idle = Configurator.getInstance().waitForIdleTimeout; Configurator.getInstance().waitForIdleTimeout = 0
        val r = start(again, mapOf("producto" to "gorras"))
        try { press("PAUSAR") } finally { Configurator.getInstance().waitForIdleTimeout = idle }
        find(By.text("En pausa")); shot("k9-pausa"); press("Seguir")
        assertTrue(r.get() is AgentResult.Completed)
        assertTrue(runBlocking { graph.skills.run(again, mapOf("producto" to "gorras")) }!!.contains("límite"))
        graph.skills.revoke(SHOP)
        assertTrue(runBlocking { graph.skills.run(again.copy(skill = again.skill.copy(maxRunsPerDay = 0)), mapOf("producto" to "gorras")) }!!.contains("permiso"))

    }
}
