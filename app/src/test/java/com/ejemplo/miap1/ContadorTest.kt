package com.ejemplo.miap1

import org.junit.Assert.assertEquals
import org.junit.Test

class ContadorTest {
    @Test
    fun suma() {
        val c = Contador(2)
        assertEquals(3, c.sumar())
    }

    @Test
    fun reinicia() {
        val c = Contador(9)
        c.reiniciar()
        assertEquals(0, c.valor)
    }
}
