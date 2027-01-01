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

    /** Lunes 28 de diciembre de 2026, 21:00. Antes, el día se ignoraba si no iba pegado a la hora y el aviso quedaba para hoy. */
    @Test fun recordatoriosConDia() {
        fun at(s: String, mo: Int, d: Int, h: Int, mi: Int = 0, y: Int = 2026, text: String) { val r = remind(s); assertEquals(s, LocalDateTime.of(y, mo, d, h, mi), r.at); assertEquals(s, text, r.text) }
        at("recuérdame el viernes a las 7 ir al banco", 1, 1, 7, y = 2027, text = "ir al banco")
        at("recuérdame ir al banco el próximo viernes a las 7 de la noche", 1, 1, 19, y = 2027, text = "ir al banco")
        at("recuérdame mañana ir al banco a las 9", 12, 29, 9, text = "ir al banco")
        at("recuérdame pasado mañana a las 9 ir al banco", 12, 30, 9, text = "ir al banco")
        at("recuérdame el lunes a las 8 de la mañana reunión", 1, 4, 8, y = 2027, text = "reunión")
        at("recuérdame el 15 de enero a las 10 pagar la luz", 1, 15, 10, y = 2027, text = "pagar la luz")
        at("recuérdame el 30 a las 10 pagar la luz", 12, 30, 10, text = "pagar la luz")
        at("recuérdame el 2 de setiembre de 2027 a las 4 cita", 9, 2, 16, y = 2027, text = "cita")
        at("recuérdame mañana a las 3 ir al dentista", 12, 29, 15, text = "ir al dentista")
        at("recuérdame mañana a las 3 de la madrugada ver el eclipse", 12, 29, 3, text = "ver el eclipse")
        at("recuérdame mañana a las 8 por la noche llamar", 12, 29, 20, text = "llamar")
        at("recuerda llamar a mamá a las 10", 12, 28, 22, text = "llamar a mamá")
        assertEquals(LocalCommand.Remember("llamar a mamá me alegra"), p("recuerda llamar a mamá me alegra"))
        assertTrue("sin hora se pregunta", p("recuérdame el viernes pagar la luz") is LocalCommand.RemindWithoutTime)
        assertTrue("esa fecha no existe", p("recuérdame el 31 de febrero a las 8 algo") is LocalCommand.RemindWithoutTime)
    }

    @Test fun recordatoriosQueSeRepiten() {
        fun every(s: String, minute: Int, days: Int, text: String) { val r = p(s) as LocalCommand.RemindEvery; assertEquals(s, Triple(minute, days, text), Triple(r.minuteOfDay, r.days, r.text)); assertTrue(r.first.isAfter(now)) }
        every("recuérdame todos los días a las 8 tomar agua", 480, 127, "tomar agua")
        every("recuérdame tomar la pastilla cada día a las 9 de la noche", 1260, 127, "tomar la pastilla")
        every("recuérdame cada lunes a las 7 sacar la basura", 420, 1, "sacar la basura")
        every("recuérdame los martes y jueves a las 6 de la tarde ir al gimnasio", 1080, 10, "ir al gimnasio")
        every("recuérdame de lunes a viernes a las 6:30 de la mañana levantarme", 390, 31, "levantarme")
        every("recuérdame los fines de semana a las 10 regar", 600, 96, "regar")
        every("recuérdame todos los sábados y domingos a las 10 regar", 600, 96, "regar")
        assertEquals(LocalCommand.Notice("tomar agua"), p("avisa: tomar agua"))
    }

    @Test fun cuentasSinGastar() {
        fun is_(s: String, r: String) = assertEquals(s, LocalCommand.Calculate(r), p(s))
        is_("¿Cuánto es 25 por 4?", "25 por 4 = 100"); is_("15% de 230", "15% de 230 = 34.5"); is_("cuanto es el 18 por ciento de 1,500", "18 por ciento de 1,500 = 270"); is_("calcula (3 + 2) * 8", "(3 + 2) * 8 = 40")
        is_("100 entre 3", "100 entre 3 = 33.333333"); is_("2 más 3 por 4", "2 mas 3 por 4 = 14"); is_("cuánto es 1000000 por 2", "1000000 por 2 = 2,000,000"); is_("cuánto es 10 menos 25", "10 menos 25 = -15"); is_("cuanto es 5 entre 0", "No se puede dividir entre cero.")
        for (s in listOf("01-05-2027", "999-888-777", "cuánto es una docena", "cuánto cuesta un pasaje a Lima por 2 días", "5 por ciento", "24/7", "cuánto es 2 +")) assertFalse(s, p(s) is LocalCommand.Calculate)
    }

    @Test fun masFormasDePedirLoMismo() {
        assertEquals(LocalCommand.StepVolume(true), p("sube el volumen un poco")); assertEquals(LocalCommand.StepVolume(false), p("baja un poco el volumen")); assertEquals(LocalCommand.SetVolume(100), p("pon el volumen al máximo"))
        assertEquals(LocalCommand.Torch(false), p("apaga el flash")); assertEquals(LocalCommand.TellTime, p("me dices la hora")); assertEquals(LocalCommand.Battery, p("a cuánto está la batería"))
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
