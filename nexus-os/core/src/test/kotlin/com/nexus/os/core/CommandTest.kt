package com.nexus.os.core

import com.nexus.os.core.command.AppMatcher
import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.command.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

class CommandTest {
    private val now = LocalDateTime.of(2026, 12, 28, 21, 0) // lunes
    private fun p(s: String) = LocalCommandParser.parse(s, now)
    private fun remind(s: String) = p(s) as LocalCommand.Remind

    @Test fun ordenesDelTelefono() {
        assertEquals(LocalCommand.Torch(true), p("Nexus, enciende la linterna"))
        assertEquals(LocalCommand.Torch(false), p("apaga la linterna por favor"))
        assertEquals(LocalCommand.SetVolume(40), p("Pon el volumen al 40%"))
        assertEquals(LocalCommand.SetVolume(100), p("volumen a 300"))
        assertEquals(LocalCommand.StepVolume(true), p("sube el volumen"))
        assertEquals(LocalCommand.StepVolume(false), p("Baja el volumen."))
        assertEquals(LocalCommand.Scroll(true), p("baja"))
        assertEquals(LocalCommand.Scroll(false), p("sube la página"))
        assertEquals(LocalCommand.ReadScreen, p("lee la pantalla"))
        assertEquals(LocalCommand.ReadScreen, p("léeme esta página"))
        assertEquals(LocalCommand.ReadNotifications, p("lee mis notificaciones"))
        assertEquals(LocalCommand.TellTime, p("¿Qué hora es?"))
        assertEquals(LocalCommand.Battery, p("¿cuánta batería me queda?"))
        for (s in listOf("para", "detente", "DETENTE!", "cancela todo", "stop")) assertEquals(s, LocalCommand.Stop, p(s))
    }

    @Test fun aplicacionesYBusquedas() {
        assertEquals(LocalCommand.OpenApp("youtube"), p("Abre YouTube"))
        assertEquals(LocalCommand.OpenApp("camara"), p("abre la cámara"))
        assertEquals(LocalCommand.OpenUrl("https://wikipedia.org"), p("abre wikipedia.org"))
        assertEquals(LocalCommand.WebSearch("volcanes de Moquegua"), p("busca volcanes de Moquegua"))
        assertEquals(LocalCommand.WebSearch("recetas"), p("busca en internet recetas"))
    }

    @Test fun variosPasosVanAlAgente() {
        for (s in listOf("abre WhatsApp y escribe a Juan que ya llego", "abre youtube, busca huaynos", "busca huaynos en youtube", "abre ajustes y luego activa el bluetooth")) {
            assertNull(s, p(s))
            assertTrue(s, LocalCommandParser.looksLikeTask(s))
        }
        assertFalse(LocalCommandParser.looksLikeTask("¿Qué es la fotosíntesis?"))
        assertNull(p("explícame qué es un dragón"))
    }

    @Test fun recuerdos() {
        assertEquals(LocalCommand.Remember("mi hermana cumple años en Mayo"), p("recuerda que mi hermana cumple años en Mayo"))
        assertEquals(LocalCommand.Forget("mi hermana"), p("olvida lo de mi hermana"))
    }

    @Test fun recordatorios() {
        assertEquals(LocalCommand.Remind("sacar la ropa", now.plusMinutes(10)), p("recuérdame sacar la ropa en 10 minutos"))
        assertEquals(now.plusMinutes(30), remind("avísame en media hora").at)
        assertEquals(now.plusMinutes(90), remind("recuérdame en una hora y media llamar").at)
        assertEquals(LocalDateTime.of(2026, 12, 29, 7, 30), remind("recuérdame mañana a las 7 y media ir al médico").at)
        assertEquals("ir al medico", remind("recuérdame mañana a las 7 y media ir al médico").text.replace("é", "e"))
        assertEquals(LocalDateTime.of(2026, 12, 28, 22, 15), remind("recuérdame a las 10:15 de la noche dormir").at)
        // A las 21:00, «a las 8» solo puede ser mañana por la mañana; «a las 10», esta noche.
        assertEquals(LocalDateTime.of(2026, 12, 29, 8, 0), remind("recuérdame a las 8 desayunar").at)
        assertEquals(LocalDateTime.of(2026, 12, 28, 22, 0), remind("recuérdame a las 10 apagar todo").at)
        assertEquals(LocalDateTime.of(2026, 12, 29, 0, 0), remind("recuérdame a las 12 de la noche brindar").at)
        assertEquals(LocalCommand.RemindWithoutTime("comprar pan"), p("recuérdame comprar pan"))
    }

    @Test fun rutinas() {
        val seven = LocalTime.of(7, 0)
        assertEquals(LocalDateTime.of(2026, 12, 29, 7, 0), Schedule.next(seven, DayOfWeek.entries.toSet(), now))
        assertEquals(LocalDateTime.of(2027, 1, 4, 7, 0), Schedule.next(seven, setOf(DayOfWeek.MONDAY), now))
        assertEquals(LocalDateTime.of(2026, 12, 28, 22, 0), Schedule.next(LocalTime.of(22, 0), setOf(DayOfWeek.MONDAY), now))
        assertNull(Schedule.next(seven, emptySet(), now))
    }

    @Test fun investigaciones() {
        for (s in listOf("Haz un informe sobre el volcán Huaynaputina", "investiga el volcán Huaynaputina", "Investiga en internet sobre el volcán Huaynaputina",
            "busca en la red el volcán Huaynaputina y haz un informe", "Busca información sobre el volcán Huaynaputina y hazme un informe", "Nexus, quiero un informe detallado sobre el volcán Huaynaputina",
            "busca en internet el volcán Huaynaputina para hacer un informe completo")) assertEquals(s, LocalCommand.Research("el volcán Huaynaputina"), p(s))
        assertEquals(LocalCommand.WebSearch("volcanes"), p("busca volcanes"))
        assertEquals(LocalCommand.SummarizeFile("informe.txt"), p("resume el archivo informe.txt"))
    }

    @Test fun ordenesDeArchivos() {
        assertEquals(LocalCommand.CreateNote("compras", "Leche y pan"), p("crea una nota llamada compras que diga Leche y pan"))
        assertEquals(LocalCommand.CreateNote("nota 2026-12-28 21.00", "llamar a Luz"), p("crea una nota que diga llamar a Luz"))
        assertEquals(LocalCommand.ReadFile("compras"), p("lee la nota compras"))
        assertEquals(LocalCommand.SummarizeFile("informe.txt"), p("resume el archivo informe.txt"))
        assertEquals(LocalCommand.ListFiles, p("lista mis archivos"))
        assertEquals(LocalCommand.Diagnose, p("diagnóstico"))
    }

    @Test fun nombresDeAplicaciones() {
        val apps = listOf("YouTube", "YouTube Music", "WhatsApp", "Cámara", "Ajustes", "Chrome", "Google Maps", "WhatsApp Business")
        fun find(q: String) = AppMatcher.best(q, apps)?.let { apps[it] }
        assertEquals("YouTube", find("youtube"))
        assertEquals("YouTube Music", find("youtube music"))
        assertEquals("WhatsApp", find("wasap"))
        assertEquals("WhatsApp", find("whatsaap"))
        assertEquals("Cámara", find("camara"))
        assertEquals("Ajustes", find("configuración"))
        assertEquals("Chrome", find("navegador"))
        assertEquals("Google Maps", find("maps"))
        assertNull(find("tinder"))
        assertNull(find("a"))
    }
}
