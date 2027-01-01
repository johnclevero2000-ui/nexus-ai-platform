package com.nexus.os.core

import com.nexus.os.core.agent.AgentAction
import com.nexus.os.core.agent.AgentEnvironment
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.agent.AgentRunner
import com.nexus.os.core.agent.FrameMemo
import com.nexus.os.core.agent.LocalPlanner
import com.nexus.os.core.agent.Planner
import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.core.agent.Supervisor
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.ai.CacheKey
import com.nexus.os.core.memory.MemoryExtractor
import com.nexus.os.core.safety.ActionPolicy
import com.nexus.os.core.safety.SensitiveDetector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanningTest {
    private val launcher = screen(node(1, "Teléfono"), pkg = "launcher", label = "Inicio")
    private val tube = screen(node(1, "Buscar", role = "boton-imagen"), node(2, "Inicio"), pkg = "tube", label = "YouTube")
    private val searching = screen(node(1, "", role = "campo", edit = true, hint = "Buscar en YouTube"), pkg = "tube", label = "YouTube")
    private val results = screen(node(1, "huaynos moqueguanos", role = "campo", edit = true), node(2, "Huaynos moqueguanos mix"), pkg = "tube", label = "YouTube")

    /** Un YouTube de mentira que responde a cada acción como lo haría el real. */
    private inner class Tube : AgentEnvironment {
        var current: ScreenSnapshot = launcher
        val done = mutableListOf<AgentAction>()
        var broken = 0
        override suspend fun observe() = current
        override suspend fun perform(action: AgentAction, on: ScreenSnapshot): String? {
            done += action
            if (broken-- > 0) return "el elemento ya no responde"
            current = when {
                action is AgentAction.OpenApp -> if (action.name.equals("youtube", true)) tube else return "no hay ninguna aplicación llamada «${action.name}»"
                action is AgentAction.Tap && on == tube && action.id == 1 -> searching
                action is AgentAction.TypeText -> results
                else -> current
            }
            return null
        }
    }

    private class Log(val yes: Boolean = true) : Supervisor {
        val plans = mutableListOf<Pair<List<String>, Int>>()
        var asked = 0
        override suspend fun confirm(description: String, reason: String): Boolean { asked++; return yes }
        override fun onStep(number: Int, description: String) = Unit
        override fun onPlan(plan: List<String>, stage: Int) { plans += plan to stage }
    }

    private fun run(env: AgentEnvironment, planner: Planner, task: String, log: Log = Log(), max: Int = 15) = runBlocking {
        val d = SensitiveDetector()
        AgentRunner(env, planner, ActionPolicy(d, "com.nexus.os"), d, log, maxSteps = max, settleMillis = 0).run(task)
    }

    @Test fun tareaDeVariosPasosSinIa() {
        for (task in listOf("Abre YouTube y busca huaynos moqueguanos", "busca huaynos moqueguanos en YouTube", "Nexus, abre youtube, busca huaynos moqueguanos")) {
            val env = Tube(); val log = Log()
            val planner = LocalPlanner.forTask(task, fallback = null)!!
            val r = run(env, planner, task, log) as AgentResult.Completed
            assertTrue(task, r.verified)
            assertEquals(3, env.done.size)
            assertEquals("huaynos moqueguanos", (env.done[2] as AgentAction.TypeText).text)
            assertEquals("no hace falta permiso para buscar lo que pediste", 0, log.asked)
        }
    }

    @Test fun loQueNoEntiendeQuedaParaLaIa() {
        for (t in listOf("abre WhatsApp y dile a Juan que ya llego", "resume mis correos", "entra a Facebook y publica una foto", "organiza mis archivos",
            "escribe hola mundo y envíalo", "abre WhatsApp, escribe ya llego y mándalo", "busca zapatos y cómpralos", "escribe hola y luego confirma"))
            assertNull(t, LocalPlanner.forTask(t, null))
        assertEquals(listOf("Abrir Ajustes", "Bajar", "Pulsar «Pantalla»"), LocalPlanner.forTask("abre Ajustes, baja y pulsa Pantalla", null)!!.plan)
        assertEquals(listOf("Abrir chrome", "Buscar «casas en moquegua»"), LocalPlanner.forTask("abre chrome y busca casas en moquegua", null)!!.plan)
    }

    @Test fun elTextoNormalSiSeEntiende() {
        assertEquals(listOf("Escribir «pan y leche»"), LocalPlanner.forTask("escribe pan y leche", null)!!.plan)
        assertEquals(listOf("Abrir youtube", "Buscar «huaynos y marineras»"), LocalPlanner.forTask("abre youtube y busca huaynos y marineras", null)!!.plan)
    }

    @Test fun esperaSiLaPantallaAunEstaCargando() {
        val loading = tube.copy(nodes = listOf(node(1, "Cargando", click = false)))
        val env = object : AgentEnvironment {
            var current = loading
            var waits = 0
            override suspend fun observe() = current
            override suspend fun perform(action: AgentAction, on: ScreenSnapshot): String? {
                current = when { action == AgentAction.Wait -> { waits++; if (waits == 2) searching else loading }; action is AgentAction.TypeText -> results; else -> current }
                return null
            }
        }
        val r = run(env, LocalPlanner.forTask("abre youtube y busca huaynos moqueguanos", null)!!, "abre youtube y busca huaynos moqueguanos")
        assertTrue("$r", r is AgentResult.Completed && r.verified)
        assertEquals(2, env.waits)
    }

    @Test fun cedeALaIaCuandoLaPantallaNoEncaja() {
        val env = Tube()
        env.current = tube.copy(nodes = listOf(node(1, "Aceptar cookies")))
        var used = 0
        val ai = Planner { _, _, _ -> used++; """{"action":"ask","text":"¿Acepto las cookies?","confidence":1}""" }
        assertEquals(AgentResult.NeedsUser("¿Acepto las cookies?"), run(env, LocalPlanner.forTask("abre youtube y busca huaynos", ai)!!, "abre youtube y busca huaynos"))
        assertEquals(1, used)
        val alone = run(Tube().apply { current = tube.copy(nodes = listOf(node(1, "Aceptar cookies"))) }, LocalPlanner.forTask("abre youtube y busca huaynos", null)!!, "x")
        assertTrue(alone is AgentResult.NeedsUser)
    }

    /** Un modelo que lee el historial: si algo falla, prueba el otro botón. */
    @Test fun seRecuperaDeUnaAccionQueNoSirve() {
        val menu = screen(node(1, "Abrir menú"), node(2, "Más opciones"))
        val open = screen(node(1, "Idioma"))
        val env = object : AgentEnvironment {
            var current = menu
            val done = mutableListOf<AgentAction>()
            override suspend fun observe() = current
            override suspend fun perform(action: AgentAction, on: ScreenSnapshot): String? { done += action; if (action == AgentAction.Tap(2)) current = open; return null }
        }
        val log = Log()
        val planner = Planner { _, s, h ->
            when {
                s.shows("Idioma") -> """{"action":"done","text":"Encontrado","expect":"Idioma","confidence":1}"""
                h.any { "SIN EFECTO" in it } -> """{"plan":["Probar más opciones","Buscar idioma"],"stage":1,"action":"tap","id":2,"expect":"Idioma","confidence":0.8}"""
                else -> """{"plan":["Abrir menú","Buscar idioma"],"stage":1,"action":"tap","id":1,"expect":"Idioma","confidence":0.8}"""
            }
        }
        assertEquals(AgentResult.Completed("Encontrado", true), run(env, planner, "busca el idioma", log))
        assertEquals(2, env.done.size)
        assertEquals("cambió de plan", 2, log.plans.map { it.first }.filter { it.isNotEmpty() }.distinct().size)
    }

    @Test fun corrigeUnElementoEquivocadoSinDetenerse() {
        var n = 0
        val planner = Planner { _, s, _ -> if (s == results || s.shows("mix")) """{"action":"done","text":"ok","expect":"mix","confidence":1}""" else if (n++ == 0) """{"action":"tap","id":99,"confidence":1}""" else """{"action":"type","id":1,"text":"huaynos","submit":true,"confidence":1}""" }
        val env = Tube().apply { current = searching }
        assertEquals(AgentResult.Completed("ok", true), run(env, planner, "busca huaynos"))
    }

    @Test fun seDetieneSiNadaFunciona() {
        val env = Tube().apply { current = tube; broken = 99 }
        var n = 0
        val r = run(env, { _, _, _ -> listOf("""{"action":"tap","id":1,"confidence":1}""", """{"action":"back","confidence":1}""", """{"action":"scroll","confidence":1}""", """{"action":"home","confidence":1}""")[n++ % 4] }, "x")
        assertTrue(r is AgentResult.Stopped)
        assertEquals(4, env.done.size)
    }

    @Test fun exigeUnaPruebaAntesDeDarPorTerminado() {
        var n = 0
        val heard = mutableListOf<String>()
        val r = run(Tube(), { _, _, h -> heard += h; n++; """{"action":"done","text":"Listo","expect":"Mensaje enviado","confidence":1}""" }, "x")
        assertEquals(AgentResult.Completed("Listo", verified = false), r)
        assertEquals("se le pide comprobar una vez", 2, n)
        assertTrue(heard.any { "NO se ve «Mensaje enviado»" in it })
    }

    @Test fun reintentaCortesDeRedPeroNoRechazos() {
        var n = 0
        val ok = Planner { _, _, _ -> if (n++ < 2) throw AiException(503, null, "caído") else """{"action":"done","text":"ok","expect":"Teléfono","confidence":1}""" }
        assertEquals(AgentResult.Completed("ok", true), run(Tube(), ok, "x"))
        assertEquals(3, n)
        n = 0
        assertThrows(AiException::class.java) { run(Tube(), { _, _, _ -> n++; throw AiException(402, null, "sin saldo") }, "x") }
        assertEquals("sin saldo no se insiste", 1, n)
    }

    @Test fun noRepiteCapturasIguales() {
        fun frame(shift: Int, dot: Boolean = false) = FrameMemo.hash(IntArray(FrameMemo.WIDTH * FrameMemo.HEIGHT) { i -> if ((i / FrameMemo.WIDTH + shift) % 9 < 4 && i % 7 < 3) 20 else 230 }.also { if (dot) it[5] = 0 })
        val memo = FrameMemo()
        assertNull(memo.recall("a", frame(0)))
        memo.remember("a", frame(0), listOf(node(1, "hola")))
        assertNotNull(memo.recall("a", frame(0)))
        assertNotNull("un punto que parpadea no es otra pantalla", memo.recall("a", frame(0, dot = true)))
        assertNull(memo.recall("a", frame(3)))
        assertNull(memo.recall("b", frame(0)))
        assertTrue(memo.imagePending()); assertTrue("mirarla no es enviarla", memo.imagePending())
        memo.markImageSent(); assertFalse("la misma imagen no se envía dos veces", memo.imagePending())
        memo.remember("a", frame(3), emptyList()); assertTrue(memo.imagePending())
    }

    @Test fun elOcrSeSumaSinQuitarLosCamposReales() {
        val tree = screen(node(1, "Buscar", role = "texto", click = false), node(2, "", role = "campo", edit = true, hint = "Mensaje"))
        val lines = listOf(node(1, "BUSCAR"), node(2, "Mensaje", top = 210), node(3, "Oferta del día", top = 900))
        val s = tree.withOcr(lines)
        assertEquals(listOf("Buscar", "", "Oferta del día"), s.nodes.map { it.label })
        assertTrue(s.node(2)!!.editable && !s.node(2)!!.ocr && s.node(3)!!.ocr && s.fromOcr)
        assertFalse(tree.withOcr(emptyList()).fromOcr)
    }

    @Test fun memoriaInteligente() {
        assertEquals("Me llamo John", MemoryExtractor.extract("Hola. Me llamo John y quiero ayuda").single().text)
        assertEquals("vivo en Moquegua", MemoryExtractor.extract("yo vivo en Moquegua.").single().text)
        assertEquals("Soy alérgico a la penicilina", MemoryExtractor.extract("Soy alérgico a la penicilina").single().text)
        for (s in listOf("ya no vivo en Lima", "no me llamo Juan", "tengo un trabajo en grupo para mañana", "el trabajo de mi hermano es duro", "no soy alérgico al polvo")) assertTrue(s, MemoryExtractor.extract(s).isEmpty())
        assertEquals("Trabajo en una mina", MemoryExtractor.extract("Trabajo en una mina").single().text); assertEquals("vivo en Ilo", MemoryExtractor.extract("ya no vivo en Lima, ahora vivo en Ilo").single().text)
        for (s in listOf("¿vivo en Moquegua?", "cuéntame un chiste", "mi clave es 1234 y vivo en Ilo")) assertTrue(s, MemoryExtractor.extract(s).isEmpty())
        val old = listOf("vivo en Tacna", "soy alérgico al polvo", "Me llamo John")
        assertEquals("lo nuevo sustituye", listOf(0), MemoryExtractor.replaced("vivo en Moquegua", old))
        assertEquals("las alergias se acumulan", emptyList<Int>(), MemoryExtractor.replaced("soy alérgico a la penicilina", old))
        assertEquals(listOf(1), MemoryExtractor.replaced("Soy alérgico al polvo.", old))
    }

    @Test fun preguntasEquivalentes() = assertEquals(CacheKey.normalize("¿Qué es un volcán?"), CacheKey.normalize("que es un volcan"))
}
