package com.nexus.os.core

import com.nexus.os.core.motion.Pulse
import com.nexus.os.core.motion.Pulses
import com.nexus.os.core.motion.Pulses.Work
import org.junit.Assert.assertEquals
import org.junit.Test

class PulseTest {
    private val none = Work(false, null)
    private fun at(chat: Long?, error: Boolean = false, listening: Boolean = false, turn: Work = none, phone: Work = none, acting: Boolean = false) = Pulses.of(chat, error, listening, turn, phone, acting)

    @Test fun prioridad() {
        val turn = Work(true, 1); val phone = Work(true, 1)
        assertEquals(Pulse.ERROR, at(1, error = true, listening = true, turn = turn, phone = phone, acting = true))
        assertEquals(Pulse.LISTENING, at(1, listening = true, turn = turn, phone = phone, acting = true))
        assertEquals(Pulse.EXECUTING, at(1, turn = turn, phone = phone, acting = true))
        assertEquals("preparar una propuesta no es ejecutar", Pulse.THINKING, at(1, phone = phone))
        assertEquals(Pulse.THINKING, at(1, turn = turn)); assertEquals(Pulse.IDLE, at(1))
    }

    @Test fun soloCuentaElChatVisible() {
        assertEquals("otro chat", Pulse.IDLE, at(2, turn = Work(true, 1), phone = Work(true, 1), acting = true))
        assertEquals("sin dueño cuenta siempre", Pulse.EXECUTING, at(2, phone = Work(true, null), acting = true))
        assertEquals("cancelado: su chat ya no importa", Pulse.IDLE, at(1, turn = Work(false, 1), phone = Work(false, 1), acting = true))
    }
}
