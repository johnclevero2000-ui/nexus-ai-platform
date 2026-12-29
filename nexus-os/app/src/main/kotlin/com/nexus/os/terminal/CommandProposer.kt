package com.nexus.os.terminal

import com.nexus.os.ai.AiEngine
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.ai.Role

/** La IA solo redacta una propuesta. Pasa por CommandReviewer y espera a que el usuario pulse «Ejecutar». */
class CommandProposer(private val ai: AiEngine) {
    suspend fun propose(goal: String): String = ai.complete(
        Role.CHAT, maxTokens = 120, temperature = 0.0, cacheable = true,
        messages = listOf(
            ChatMessage("system", "Escribe UNA orden para Termux que cumpla lo que pide el usuario. Devuelve solo la orden, sin explicación ni Markdown. " +
                "No uses tuberías, redirecciones, variables, ; ni &&. Programas disponibles: ls cat pwd head tail wc grep find echo date df du uname file sort diff tree " +
                "mkdir touch cp mv rm git python node pip pkg npm. Si no es posible con una sola orden, devuelve: IMPOSIBLE"),
            ChatMessage("user", goal),
        ),
    ).text.trim().removeSurrounding("```").trim('`').trim().removePrefix("$ ").also {
        check(it != "IMPOSIBLE") { "Eso no se puede hacer con una sola orden permitida" }
    }
}
