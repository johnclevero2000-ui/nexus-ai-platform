package com.nexus.os.core

import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.Budget
import com.nexus.os.core.ai.BudgetDecision
import com.nexus.os.core.ai.BudgetLimits
import com.nexus.os.core.ai.CacheKey
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.ChatRequest
import com.nexus.os.core.ai.Compressor
import com.nexus.os.core.ai.ContextBuilder
import com.nexus.os.core.ai.ModelCatalog
import com.nexus.os.core.ai.ModelInfo
import com.nexus.os.core.ai.ModelNames
import com.nexus.os.core.ai.ModelSelector
import com.nexus.os.core.ai.OpenUncensoredClient
import com.nexus.os.core.ai.Role
import com.nexus.os.core.ai.Spent
import com.nexus.os.core.ai.Tokens
import com.nexus.os.core.memory.MemoryRanker
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors

class AiTest {
    // Misma forma que GET https://api.openuncensored.com/v1/models, consultado el 28-12-2026.
    private val catalog = """{"object":"list","data":[
      {"id":"flash","modality":"text","input_modalities":["text","image"],"context_length":1000000,"available":true,"pricing":{"prompt":"0.00000028","completion":"0.00000112"},
       "providers":[{"name":"openuncensored","status":"online","configured":true,"pricing":{"input_per_mtok":0.33,"output_per_mtok":1.32}}]},
      {"id":"flash-thinking","modality":"text","input_modalities":["text"],"context_length":1000000,"available":true,"pricing":{"prompt":"0.0000001","completion":"0.0000001"},"providers":[]},
      {"id":"mini","modality":"text","input_modalities":["text"],"context_length":8000,"available":true,"pricing":{"prompt":"0.0000001","completion":"0.0000002"},"providers":[]},
      {"id":"caido","modality":"text","context_length":8000,"available":false,"pricing":{"prompt":"0.00000001","completion":"0.00000001"}},
      {"id":"solo-or","modality":"text","available":true,"pricing":{"prompt":"0.00000001","completion":"0.00000001"},"providers":[{"name":"OpenRouter","configured":true}]},
      {"id":"dibujo","modality":"image","available":true},
      {"id":"sin-precio","modality":"text","available":true,"providers":[]}]}"""
    private val models = ModelCatalog.parse(catalog)

    @Test fun catalogo() {
        assertEquals(listOf("flash", "flash-thinking", "mini", "caido", "sin-precio"), models.map { it.id })
        val flash = models.first()
        assertEquals(0.33, flash.inputPerMTok!!, 1e-9)
        assertEquals(1.32, flash.outputPerMTok!!, 1e-9)
        assertTrue(flash.vision)
        assertFalse(models[4].priced)
    }

    @Test fun eligeElMasBaratoQueSirve() {
        assertEquals("mini", ModelSelector.pick(models, Role.CHAT, 2_000)?.id)
        assertEquals("flash", ModelSelector.pick(models, Role.CHAT, 20_000)?.id)
        assertEquals("flash", ModelSelector.pick(models, Role.VISION, 2_000)?.id)
        assertEquals("flash", ModelSelector.pick(models, Role.CHAT, 2_000, "flash")?.id)
        assertEquals("mini", ModelSelector.pick(models, Role.CHAT, 2_000, "caido")?.id)
        assertNull(ModelSelector.pick(emptyList(), Role.CHAT, 1))
    }

    /** Precios y puntuaciones reales de OpenUncensored, consultados el 31-12-2026. */
    @Test fun calidadConPrecioRazonable() {
        fun m(id: String, i: Double, o: Double, q: Double?, c: Int = 1_000_000) = ModelInfo(id, true, c, i, o, false, q)
        val real = listOf(m("l3-lunaris-8b", .04, .05, null, 8_000), m("olafangensan-glm-4.7-flash-heretic", .07, .40, 24.7), m("glm-5.3-flash-uncensored", .11, .45, 49.1), m("gemma-4-26b-a4b-it-chimeraxheretic", .12, .38, 36.9), m("qwen3.8-27b-uncensored", .12, .60, 46.7),
            m("muse-glimmer-1.5-30b-uncensored", .15, .60, 46.8), m("nemochonk-nano-95b-a7b-uncensored", .15, .60, 48.3), m("deepseek-v4.1-flash-1017-heretic", .33, 1.32, 50.6), m("deepseek-v4.1-flash-1214-uncensored", .33, 1.32, 52.9), m("deepseek-v4.1-flash-1214-uncensored-thinking", .33, 1.32, 60.0), m("kimi-k3.1-pro-uncensored", 2.25, 4.5, 54.5))
        val basic = ModelSelector.pick(real, Role.CHAT, 5_000)!!; assertEquals("glm-5.3-flash-uncensored", basic.id); val big = ModelSelector.stronger(real, Role.CHAT, 5_000, basic)!!; assertEquals("deepseek-v4.1-flash-1214-uncensored", big.id); assertNull("ya es el mejor", ModelSelector.stronger(real, Role.CHAT, 5_000, big))
        assertEquals("fijado a mano, se respeta", "l3-lunaris-8b", ModelSelector.pick(real, Role.CHAT, 5_000, "l3-lunaris-8b")!!.id)
        val luxury = real + m("carisimo", 50.0, 90.0, 99.0); assertEquals(basic.id, ModelSelector.pick(luxury, Role.CHAT, 5_000)!!.id); assertEquals("uno carísimo no sale solo", big.id, ModelSelector.stronger(luxury, Role.CHAT, 5_000, basic)!!.id)
        val blind = real.map { it.copy(quality = null) }; assertEquals("sin puntuaciones, el precio", "l3-lunaris-8b", ModelSelector.pick(blind, Role.CHAT, 5_000)!!.id); assertNull(ModelSelector.stronger(blind, Role.CHAT, 5_000, blind[0]))
        val scores = ModelCatalog.quality("""{"weights":{"x":1},"models":[{"id":"flash","score":60.9,"intelligence":52.9},{"id":"mini","score":56},{"id":"raro","intelligence":900},{"intelligence":3}]}"""); assertEquals(mapOf("flash" to 52.9), scores); assertEquals(52.9, ModelCatalog.rated(models, scores).first().quality!!, 0.0)
        // Lo que costaría de verdad: una consulta Eco y una auditoría entera.
        assertTrue(Budget.cost(big, 1_500, 512) < 0.0013); assertTrue(3 * Budget.cost(big, 3_500, 900) < 0.008)
    }

    @Test fun nombresCortosSoloSiSonFiables() {
        for ((id, name) in listOf("glm-5.3-flash-uncensored" to "GLM 5.3 Flash", "deepseek-v4.1-flash-1214-uncensored" to "DeepSeek V4.1 Flash 1214", "deepseek-v4.1-flash-1214-uncensored-thinking" to "DeepSeek V4.1 Flash 1214 (razona)", "qwen3.8-27b-uncensored" to "Qwen 3.8 27B", "kimi-k3.1-pro-uncensored" to "kimi-k3.1-pro-uncensored")) assertEquals(name, ModelNames.short(id))
        for (id in listOf("olafangensan-glm-4.7-flash-heretic", "l3-lunaris-8b", "gemma-4-26b-a4b-it-chimeraxheretic", "barato", "")) assertEquals(id, ModelNames.short(id))
    }

    @Test fun presupuesto() {
        val limits = BudgetLimits(0.10, 1.0)
        assertEquals(BudgetDecision.Allowed, Budget.check(limits, Spent(0.05, 0.5), 0.04))
        assertEquals("diario", (Budget.check(limits, Spent(0.08, 0.5), 0.03) as BudgetDecision.Denied).period)
        assertEquals("mensual", (Budget.check(limits, Spent(0.0, 0.99), 0.02) as BudgetDecision.Denied).period)
        assertTrue(Budget.check(BudgetLimits(0.0, 0.0), Spent(0.0, 0.0), 0.0001) is BudgetDecision.Denied)
        assertEquals(0.33 + 1.32, Budget.cost(models[0], 1_000_000, 1_000_000), 1e-9)
    }

    @Test fun contextoYCompresion() {
        val history = (1..40).map { ChatMessage(if (it % 2 == 1) "user" else "assistant", "mensaje $it " + "x".repeat(300)) }
        val built = ContextBuilder.build("sistema", listOf("se llama Ana"), "hablaron de dragones", history, ChatMessage("user", "sigue"), 1_500)
        assertTrue(Tokens.estimate(built) <= 1_500)
        assertTrue(built.first().text.contains("Ana") && built.first().text.contains("dragones"))
        assertEquals("sigue", built.last().text)
        assertTrue(built[built.size - 2].text.startsWith("mensaje 40"))
        assertEquals(34, Compressor.countToCompress(history))
        assertEquals(0, Compressor.countToCompress(history.take(3)))
    }

    @Test fun cache() {
        val r = ChatRequest("m", listOf(ChatMessage("user", "hola")), 100)
        assertEquals(CacheKey.of(r), CacheKey.of(r.copy()))
        assertNotEquals(CacheKey.of(r), CacheKey.of(r.copy(model = "n")))
        assertFalse(CacheKey.cacheable("que clima hace hoy"))
        assertTrue(CacheKey.cacheable("que es un volcan"))
    }

    @Test fun recuperaRecuerdos() {
        val docs = listOf("Mi hermana Lucía cumple años en mayo", "Prefiero el café sin azúcar", "Mis gatos se llaman Inti y Killa")
        assertEquals(0, MemoryRanker.rank("¿cuándo cumple mi hermana?", docs, 2).first())
        assertEquals(listOf(2), MemoryRanker.rank("nombre del gato", docs, 2))
        assertTrue(MemoryRanker.rank("capital de Francia", docs, 3).isEmpty())
    }

    // --- Cliente HTTP contra un servidor local ---
    private var server: HttpServer? = null
    private var seen = ""
    private var auth: String? = null
    @After fun stop() { server?.stop(0) }

    private fun serve(status: Int, body: String, slow: Boolean = false): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { server = it }
        s.executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        s.createContext("/") { x ->
            seen = x.requestBody.readBytes().decodeToString(); auth = x.requestHeaders.getFirst("Authorization")
            if (status in 300..399) x.responseHeaders.add("Location", "http://127.0.0.1:1/robo")
            x.sendResponseHeaders(status, 0)
            x.responseBody.use { it.write(body.toByteArray()); it.flush(); if (slow) Thread.sleep(20_000) }
        }
        s.start()
        return "http://127.0.0.1:${s.address.port}/v1"
    }

    private val ask = ChatRequest("flash", listOf(ChatMessage("user", "hola", imageJpegBase64 = "QUJD")), 50)

    @Test fun respuestaEnStreaming() = runBlocking {
        val url = serve(200, "data: {\"choices\":[{\"delta\":{\"content\":\"Ho\"}}]}\n\n: ping\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"la\"},\"finish_reason\":\"stop\"}]}\n\n" +
            "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"cost\":0.00001}}\n\ndata: [DONE]\n\n")
        val parts = mutableListOf<String>()
        val r = OpenUncensoredClient({ "ou-prueba" }, url).chat(ask) { parts += it }
        assertEquals("Hola", r.text); assertEquals(listOf("Ho", "la"), parts)
        assertEquals(10, r.promptTokens); assertEquals(0.00001, r.costUsd!!, 1e-12); assertFalse(r.estimated)
        assertEquals("Bearer ou-prueba", auth)
        assertTrue(seen, seen.contains("\"ignore\":[\"openrouter\"]") && seen.contains("data:image/jpeg;base64,QUJD"))
    }

    @Test fun erroresClaros() {
        fun fail(status: Int, body: String = "{\"error\":{\"code\":\"x\",\"message\":\"eco de ou-secreto\"}}"): AiException {
            val url = serve(status, body)
            return assertThrows(AiException::class.java) { runBlocking { OpenUncensoredClient({ "ou-k" }, url).chat(ask) } }.also { stop() }
        }
        assertEquals(401, fail(401).status)
        assertTrue(fail(402).message!!.contains("saldo"))
        assertFalse(fail(500).message!!.contains("ou-secreto"))
        assertEquals("no debe seguir redirecciones con la clave", 302, fail(302).status)
        assertEquals("truncated_stream", fail(200, "data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\n").code)
        assertEquals("missing_key", assertThrows(AiException::class.java) { runBlocking { OpenUncensoredClient({ null }).chat(ask) } }.code)
    }

    @Test fun cancelarCortaLaRed() = runBlocking {
        val url = serve(200, "data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\n", slow = true)
        withTimeout(8_000) {
            val job = launch { OpenUncensoredClient({ "ou-k" }, url).chat(ask) }
            delay(700); job.cancelAndJoin()
        }
    }
}
