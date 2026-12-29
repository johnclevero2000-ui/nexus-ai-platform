package com.nexus.os

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexus.os.ai.AiEngine
import com.nexus.os.ai.CatalogRepository
import com.nexus.os.automation.Routines
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.OpenUncensoredClient
import com.nexus.os.core.ai.Role
import com.nexus.os.data.CacheEntry
import com.nexus.os.data.Conversation
import com.nexus.os.data.Message
import com.nexus.os.data.NexusDatabase
import com.nexus.os.data.Routine
import com.nexus.os.data.Settings
import com.nexus.os.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime

/** El motor de IA contra un proveedor simulado: límites, registro del gasto y caché, sobre una base de datos y unos ajustes reales. */
@RunWith(AndroidJUnit4::class)
class AiEngineTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, NexusDatabase::class.java).allowMainThreadQueries().build()
    private val dao = db.dao()
    private val provider = FakeProvider()
    private val settings = SettingsStore(context)
    private val client = OpenUncensoredClient({ "ou-clave-de-prueba" }, provider.url)
    private val catalog = CatalogRepository(client, File(context.cacheDir, "m${System.nanoTime()}.json"), CoroutineScope(Dispatchers.IO))
    private val ai = AiEngine(client, catalog, dao, settings)
    private val hello = listOf(ChatMessage("user", "hola"))

    @After fun close() { provider.close(); db.close(); settings.update { Settings() } }

    @Test fun registraElCosteReal(): Unit = runBlocking {
        assertEquals("respuesta de prueba", ai.complete(Role.CHAT, hello, 100).text)
        val u = dao.usageSince(0).first()
        assertEquals(0.0005, u.costUsd, 1e-9); assertEquals(100L, u.promptTokens); assertEquals(1, u.requests)
    }

    @Test fun elLimiteImpideLaConsulta() {
        settings.update { it.copy(dailyUsd = 0.00001) }
        val e = assertThrows(AiException::class.java) { runBlocking { ai.complete(Role.CHAT, hello, 100) } }
        assertEquals("budget", e.code)
        assertTrue("no debe llegar al proveedor", provider.chats.isEmpty())
    }

    @Test fun consultasSimultaneasNoSuperanElLimite(): Unit = runBlocking {
        // Peor caso de cada una: unos 0,000207. El límite solo admite dos reservas a la vez.
        settings.update { it.copy(dailyUsd = 0.00045) }
        provider.answer = { Thread.sleep(1_500); "ok" }
        val results = (1..5).map { async(Dispatchers.IO) { runCatching { ai.complete(Role.CHAT, listOf(ChatMessage("user", "$it")), 100) }.isSuccess } }.awaitAll()
        assertEquals(2, results.count { it })
        assertEquals(2, provider.chats.size)
    }

    @Test fun laCacheEvitaRepetirElGasto(): Unit = runBlocking {
        assertFalse(ai.complete(Role.CHAT, hello, 100, cacheAs = "").fromCache)
        assertTrue(ai.complete(Role.CHAT, hello, 100, cacheAs = "").fromCache)
        assertEquals(1, provider.chats.size)
        settings.update { it.copy(cacheEnabled = false) }
        assertFalse(ai.complete(Role.CHAT, hello, 100, cacheAs = "").fromCache)
        settings.update { it.copy(cacheEnabled = true) }
        ai.complete(Role.CHAT, listOf(ChatMessage("system", "s"), ChatMessage("user", "¿Qué es un volcán?")), 100, cacheAs = "que es un volcan")
        assertTrue("la misma pregunta escrita distinto", ai.complete(Role.CHAT, listOf(ChatMessage("system", "s"), ChatMessage("user", "que es un volcan")), 100, cacheAs = "que es un volcan").fromCache)
    }

    @Test fun unRechazoNoCuentaComoGastoPeroUnFalloDelServidorSi(): Unit = runBlocking {
        provider.status = 401
        runCatching { ai.complete(Role.CHAT, hello, 100) }
        assertEquals(0, dao.usageSince(0).first().requests)
        provider.status = 502
        runCatching { ai.complete(Role.CHAT, hello, 100) }
        val u = dao.usageSince(0).first()
        assertEquals(1, u.requests); assertTrue(u.costUsd > 0)
    }

    @Test fun saldo(): Unit = runBlocking { assertEquals(4.18, client.remainingUsd()!!, 1e-9) }

    @Test fun baseDeDatos(): Unit = runBlocking {
        val id = dao.insert(Conversation(title = "a", updatedAt = 1))
        dao.add(Message(conversationId = id, role = "user", text = "x", createdAt = 5))
        assertEquals(5L, dao.conversation(id)!!.updatedAt)
        dao.deleteConversation(id)
        assertTrue(dao.messagesAfter(id, 0).isEmpty())
        dao.insert(CacheEntry("k", "v", "m", 100))
        assertNull(dao.cached("k", 101)); assertEquals("v", dao.cached("k", 100)!!.text)
    }

    @Test fun ajustesPersisten() {
        settings.update { it.copy(allowImages = true, chatModel = "x", blockedPackages = setOf("a.b")) }
        SettingsStore(context).value.let { assertTrue(it.allowImages); assertEquals("x", it.chatModel); assertEquals(setOf("a.b"), it.blockedPackages) }
    }

    @Test fun lasRutinasSoloAceptanOrdenesLocales() {
        assertNull(Routines.invalidLine("volumen al 60\n\ndi Buenos días\nlee mis notificaciones"))
        assertEquals("abre whatsapp y escribe a Ana", Routines.invalidLine("di hola\nabre whatsapp y escribe a Ana"))
        assertEquals("cuéntame algo", Routines.invalidLine("cuéntame algo"))
        val r = Routine(name = "x", minuteOfDay = 60, days = 1, commands = "")
        assertEquals(LocalDateTime.of(2027, 1, 4, 1, 0), Routines.next(r, LocalDateTime.of(2026, 12, 29, 0, 0)))
    }
}
