package com.nexus.os.core.ai

import com.nexus.os.core.util.clip
import java.security.MessageDigest

/** Arma el contexto mínimo útil: instrucciones, recuerdos relevantes, resumen y los mensajes recientes que quepan. */
object ContextBuilder {
    fun build(
        system: String,
        memories: List<String>,
        summary: String?,
        history: List<ChatMessage>,
        user: ChatMessage,
        maxTokens: Int,
    ): List<ChatMessage> {
        val head = buildString {
            append(system)
            if (memories.isNotEmpty()) append("\n\nDatos que el usuario pidió recordar:\n").append(memories.joinToString("\n") { "- $it" })
            if (!summary.isNullOrBlank()) append("\n\nResumen de lo hablado antes:\n").append(summary)
        }
        val fixed = listOf(ChatMessage("system", head), user)
        var room = maxTokens - Tokens.estimate(fixed)
        val recent = ArrayDeque<ChatMessage>()
        for (m in history.asReversed()) {
            val cost = Tokens.estimate(listOf(m))
            if (cost > room) break
            room -= cost
            recent.addFirst(m)
        }
        return listOf(fixed[0]) + recent + user
    }
}

/** Comprime la conversación: los mensajes antiguos se sustituyen por un resumen acumulado. */
object Compressor {
    const val KEEP_RECENT = 6
    private const val TRIGGER_TOKENS = 1_800

    /** Cuántos mensajes, desde el más antiguo, conviene resumir ahora. Cero si todavía no compensa. */
    fun countToCompress(pending: List<ChatMessage>): Int =
        if (pending.size > KEEP_RECENT && Tokens.estimate(pending) > TRIGGER_TOKENS) pending.size - KEEP_RECENT else 0

    fun request(model: String, previous: String?, old: List<ChatMessage>) = ChatRequest(
        model = model,
        maxTokens = 350,
        temperature = 0.1,
        messages = listOf(
            ChatMessage(
                "system",
                "Resume la conversación en español, en menos de 150 palabras. Conserva nombres, cifras, fechas, decisiones y " +
                    "tareas pendientes. No añadas nada que no aparezca. Devuelve solo el resumen.",
            ),
            ChatMessage(
                "user",
                (previous?.let { "RESUMEN ANTERIOR:\n$it\n\n" } ?: "") + "MENSAJES:\n" +
                    old.joinToString("\n") { "${it.role}: ${it.text.clip(1_500)}" },
            ),
        ),
    )
}

object CacheKey {
    /** Huella de la petición completa: solo coincide si el modelo, el contexto y la pregunta son idénticos. */
    fun of(r: ChatRequest): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun add(s: String) { md.update(s.toByteArray()); md.update(0) }
        add(r.model); add(r.maxTokens.toString()); add(r.temperature.toString()); add(r.jsonOutput.toString())
        r.messages.forEach { add(it.role); add(it.text); add(it.imageJpegBase64.orEmpty()) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private val VOLATILE = Regex("\\b(hoy|ahora|ayer|manana|actual|actuales|ultim[oa]s?|noticias?|clima|hora|precio|cotizacion)\\b")

    /** Las preguntas cuya respuesta caduca no se guardan. */
    fun cacheable(foldedQuestion: String): Boolean = !VOLATILE.containsMatchIn(foldedQuestion)
}
