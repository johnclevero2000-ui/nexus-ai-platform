package com.nexus.os

import android.app.NotificationManager
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.nexus.os.assistant.AssistantEngine
import com.nexus.os.assistant.Mode
import com.nexus.os.automation.RoutineWorker
import com.nexus.os.automation.Routines
import com.nexus.os.code.CodeSettings
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.Decision
import com.nexus.os.core.code.ModelProfile
import com.nexus.os.core.code.ProjectKind
import com.nexus.os.core.code.TaskCodec
import com.nexus.os.core.code.TaskState
import com.nexus.os.core.code.TaskStatus
import com.nexus.os.data.CodeProject
import com.nexus.os.data.Conversation
import com.nexus.os.data.Message
import com.nexus.os.data.Routine
import com.nexus.os.data.SecretStore
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Fallos encontrados en la auditoría del 1 de enero de 2027. «Antes» describe lo que hacía el código anterior, no una ejecución. */
@RunWith(AndroidJUnit4::class)
class AuditDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val graph = context.graph
    private val provider = TestApp.provider
    private val work = WorkManager.getInstance(context)

    @Before fun setUp(): Unit = runBlocking {
        graph.secrets.setApiKey("ou-clave-de-prueba-123456"); provider.status = 200; provider.chats.clear(); provider.answer = { "respuesta de prueba" }
        graph.assistant.stop(); withTimeout(20_000) { graph.assistant.turn.first { !it.busy } }; graph.assistant.open(null); graph.codeSettings.update { CodeSettings() }
        graph.dao.allRoutines().forEach { graph.routines.delete(it.id) }
        instrumentation.uiAutomation.executeShellCommand("pm grant com.nexus.os android.permission.POST_NOTIFICATIONS").close(); delay(300)
    }
    @After fun tearDown(): Unit = runBlocking { provider.status = 200; provider.answer = { "{}" }; graph.assistant.stop(); graph.code.cancel(); graph.codeSettings.update { CodeSettings() }; graph.dao.allRoutines().forEach { graph.routines.delete(it.id) } }

    private fun log(s: String) = Log.i("NEXUS-TEST", "AUDITORÍA $s")
    private suspend fun say(s: String): String { graph.assistant.send(s, Mode.AUTO); delay(150); withTimeout(30_000) { graph.assistant.turn.first { !it.busy } }; return graph.dao.messagesAfter(graph.assistant.conversation.value!!, 0).last().text }
    private suspend fun states(name: String) = work.getWorkInfosForUniqueWorkFlow(name).first().map { it.state }

    /** Antes: la respuesta llegaba a una conversación borrada, la base de datos la rechazaba y la aplicación se cerraba. */
    @Test fun w01_borrarUnaConversacionQueEspera(): Unit = runBlocking {
        provider.answer = { Thread.sleep(2_500); "tarde" }; graph.assistant.send("explícame algo largo", Mode.CHAT); withTimeout(10_000) { graph.assistant.turn.first { it.chat != null && provider.chats.isNotEmpty() } }
        val id = graph.assistant.conversation.value!!; graph.assistant.delete(id); assertNull(graph.dao.conversation(id)); assertNull(graph.assistant.conversation.value); assertFalse(graph.assistant.turn.value.busy)
        // Aunque algo la borre por otro camino, lo siguiente que escribas abre una nueva.
        provider.answer = { "aquí estoy" }; val other = graph.dao.insert(Conversation(title = "x", updatedAt = 1)); graph.assistant.open(other); graph.dao.deleteConversation(other); graph.assistant.send("hola", Mode.CHAT); delay(200); withTimeout(20_000) { graph.assistant.turn.first { !it.busy } }
        assertEquals("aquí estoy", graph.dao.messagesAfter(graph.assistant.conversation.value!!, 0).last().text)
    }

    /** La respuesta va a su conversación aunque estés mirando otra. */
    @Test fun w02_mirarOtraMientrasResponde(): Unit = runBlocking {
        val other = graph.dao.insert(Conversation(title = "otra", updatedAt = 1)); provider.answer = { Thread.sleep(1_500); "para la primera" }; graph.assistant.send("pregunta", Mode.CHAT); val id = withTimeout(10_000) { graph.assistant.turn.first { it.chat != null }.chat!! }
        graph.assistant.open(other); withTimeout(20_000) { graph.assistant.turn.first { !it.busy } }; assertEquals(other, graph.assistant.conversation.value); assertTrue(graph.dao.messagesAfter(other, 0).isEmpty()); assertEquals("para la primera", graph.dao.messagesAfter(id, 0).last().text)
    }

    /** Antes: la siguiente vez se programaba tres segundos después de terminar. Si Android cerraba la aplicación, la rutina no volvía nunca. */
    @Test fun w03_laRutinaDejaProgramadaLaSiguiente(): Unit = runBlocking {
        val r = graph.routines.save(Routine(name = "Prueba", minuteOfDay = 420, days = 127, commands = "qué hora es")); work.cancelUniqueWork("rutina-${r.id}").result.get(); assertTrue(states("rutina-${r.id}").none { it == WorkInfo.State.ENQUEUED })
        val worker = TestListenableWorkerBuilder<RoutineWorker>(context).setInputData(workDataOf(Routines.ID to r.id)).build(); assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals("al terminar ya está la próxima", 1, states("rutina-${r.id}").count { it == WorkInfo.State.ENQUEUED }); worker.doWork(); assertEquals("y solo una", 1, states("rutina-${r.id}").count { it == WorkInfo.State.ENQUEUED })
        // Una rutina que se hubiera quedado parada vuelve al abrir la aplicación.
        work.cancelUniqueWork("rutina-${r.id}").result.get(); graph.routines.restore(); withTimeout(10_000) { while (states("rutina-${r.id}").none { it == WorkInfo.State.ENQUEUED }) delay(100) }
    }

    /** De verdad, con WorkManager: se ejecuta sola y la siguiente queda en espera. */
    @Test fun w04_cicloRealDeUnaRutina(): Unit = runBlocking {
        val soon = java.time.LocalTime.now().plusMinutes(1); val r = graph.routines.save(Routine(name = "Ciclo", minuteOfDay = soon.hour * 60 + soon.minute, days = 127, commands = "avisa: tomar agua"))
        withTimeout(100_000) { while (graph.dao.routine(r.id)!!.lastRun == null) delay(500) }; assertEquals("tomar agua", graph.dao.routine(r.id)!!.lastResult)
        withTimeout(15_000) { while (states("rutina-${r.id}").none { it == WorkInfo.State.ENQUEUED }) delay(200) }
        val next = work.getWorkInfosForUniqueWorkFlow("rutina-${r.id}").first().first { it.state == WorkInfo.State.ENQUEUED }; val hours = (next.nextScheduleTimeMillis - System.currentTimeMillis()) / 3_600_000.0; log("próxima vez en ${"%.2f".format(hours)} h"); assertTrue("$hours", hours in 23.8..24.1)
        val nm = context.getSystemService(NotificationManager::class.java); assertTrue(nm.activeNotifications.any { it.tag == Channels.ROUTINES && it.id == r.id.toInt() })
    }

    /** Antes: «todos los días» avisaba una vez, y «el lunes» avisaba hoy. */
    @Test fun w05_recordatoriosConDiaYRepetidos(): Unit = runBlocking {
        val a = say("recuérdame todos los días a las 8 de la mañana tomar agua"); log(a); assertTrue(a, "todos los días" in a); val r = graph.dao.allRoutines().single(); assertEquals(listOf("Tomar agua", 480, 127, "avisa: tomar agua"), listOf(r.name, r.minuteOfDay, r.days, r.commands))
        assertTrue("Ya lo tenías" in say("recuérdame todos los días a las 8 de la mañana tomar agua")); assertEquals(1, graph.dao.allRoutines().size); assertNull("se puede editar en Rutinas", Routines.invalidLine(r.commands))
        val b = say("recuérdame el lunes a las 7 de la mañana ir al banco"); log(b); val x = graph.dao.pendingRemindersNow().last { it.text == "ir al banco" }; val at = java.time.Instant.ofEpochMilli(x.at).atZone(java.time.ZoneId.systemDefault()); assertEquals(java.time.DayOfWeek.MONDAY, at.dayOfWeek); assertEquals(7, at.hour); graph.reminders.cancel(x.id)
        assertEquals("15% de 230 = 34.5", say("15% de 230")); assertEquals("nada de esto gasta", 0, provider.chats.size)
    }

    /** Antes: cualquier tropiezo del almacén seguro de Android borraba la clave. */
    @Test fun w06_laClaveSoloSeBorraSiEsIrrecuperable() {
        val prefs = context.getSharedPreferences("secrets", 0); val s = SecretStore(context); s.setApiKey("ou-secreto-largo"); val good = prefs.all.entries.first { s.hasApiKey() && it.value is String }; val name = prefs.all.keys.first { k -> val v = prefs.getString(k, null); prefs.edit().remove(k).commit(); val gone = !s.hasApiKey(); prefs.edit().putString(k, v).commit(); gone }
        assertNotNull(good); assertEquals("ou-secreto-largo", s.apiKey()); val stored = prefs.getString(name, null)!!; val bytes = android.util.Base64.decode(stored, 2); bytes[bytes.size - 1] = (bytes.last() + 1).toByte(); prefs.edit().putString(name, android.util.Base64.encodeToString(bytes, 2)).commit()
        assertNull("dañada: no se usa", s.apiKey()); assertFalse("y se pide otra vez", s.hasApiKey()); s.setApiKey("ou-clave-de-prueba-123456")
    }

    /** Antes: un enlace a un informe de otro teléfono abría aquí uno distinto, y tus reglas de permiso no iban en la copia. */
    @Test fun w07_copiaCompleta(): Unit = runBlocking {
        val old = graph.settings.value; val id = graph.dao.insert(Conversation(title = "Con informe", updatedAt = 77)); graph.dao.insert(Message(conversationId = id, role = "assistant", text = "Informe listo", createdAt = 77, source = AssistantEngine.REPORT + "12")); graph.settings.update { it.copy(askWords = setOf("factura"), calm = true) }
        val file = Uri.fromFile(File(context.cacheDir, "copia2.json")); graph.backup.export(file); graph.dao.deleteConversation(id); graph.settings.update { it.copy(askWords = emptySet(), calm = false) }; graph.backup.import(file)
        assertEquals("local", graph.dao.allMessages().last { it.text == "Informe listo" }.source); assertEquals(setOf("factura"), graph.settings.value.askWords); assertTrue(graph.settings.value.calm); graph.settings.update { old }
    }

    /** El fallo de la captura: el económico se queda en el plan, recibe el motivo y, si sigue igual, se pasa una vez a uno mejor. */
    @Test fun w08_codePasaAUnModeloMejor(): Unit = runBlocking {
        fun model(id: String, price: String) = """{"id":"$id","modality":"text","input_modalities":["text"],"context_length":100000,"available":true,"pricing":{"prompt":"$price","completion":"$price"},"providers":[]}"""
        suspend fun run(p: CodeProject): TaskState { val id = graph.code.start(p, "quiero que muestre un catalogo de productos", CodeMode.AGENT); return withTimeout(90_000) { while (true) { graph.code.pending.value?.let { graph.code.answer(Decision(true)) }; val s = TaskCodec.decode(graph.codeDao.task(id)!!.json)!!; if (s.finished && !graph.code.live.value.running) return@withTimeout s; delay(60) }; error("") } }
        val plan = """{"plan":["Añadir función para manejar clics en productos"]}"""; val fix = """{"actions":[{"tool":"create_file","path":"catalogo.js","content":"const productos = [];\n"}]}"""; val done = """{"done":{"summary":"Catálogo añadido"}}"""
        try {
            provider.catalog = """{"data":[${model("qwen-eco", "0.0000001")},${model("deepseek-mayor", "0.0000008")}]}"""; graph.catalog.refresh(); val p = graph.projects.create(ProjectKind.WEB, "Tienda de prueba"); provider.chats.clear()
            provider.answer = { q -> if ("deepseek-mayor" !in q) plan else if (graph.projects.of(p.id).workspace.exists("catalogo.js")) done else fix }; val s = run(p); val used = provider.chats.map { JSONObject(it).getString("model") }; log("modelos: $used, ${s.status} ${s.problem}")
            assertEquals(s.problem, TaskStatus.DONE, s.status); assertEquals(setOf("catalogo.js"), s.changed); assertEquals(listOf("qwen-eco", "qwen-eco", "deepseek-mayor", "deepseek-mayor"), used); assertTrue(s.steps.any { it.action == "Cambio a un modelo mejor" })
            // Si fijaste tú el modelo, se respeta aunque se atasque.
            provider.chats.clear(); graph.codeSettings.update { it.copy(models = mapOf(ModelProfile.AUTO to "qwen-eco")) }; val fixed = run(p); assertEquals(TaskStatus.ERROR, fixed.status); assertTrue(provider.chats.all { JSONObject(it).getString("model") == "qwen-eco" }); assertTrue(fixed.problem, "mandó un plan, pero ninguna acción" in fixed.problem)
            // Y si no cabe en el límite de la tarea, tampoco se cambia.
            provider.chats.clear(); graph.codeSettings.update { CodeSettings(taskUsd = 0.004) }; val small = run(p); log("sin margen: ${provider.chats.size} consultas, ${small.costUsd}"); assertTrue(provider.chats.all { JSONObject(it).getString("model") == "qwen-eco" }); assertTrue(small.costUsd <= 0.004)
            graph.projects.delete(p)
        } finally { provider.catalog = FakeProvider.CATALOG; graph.catalog.refresh() }
    }

    /** Un fallo suelto en segundo plano se anota; no cierra NEXUS. Va el último: deja un error a propósito en el registro. */
    @Test fun w09_unFalloDeFondoNoCierraLaApp(): Unit = runBlocking {
        graph.scope.launch { throw IllegalStateException("fallo de prueba") }.join(); delay(500); assertTrue(graph.dao.log().first().any { "fallo de prueba" in it.text }); assertTrue(say("qué hora es").startsWith("Son las"))
    }
}
