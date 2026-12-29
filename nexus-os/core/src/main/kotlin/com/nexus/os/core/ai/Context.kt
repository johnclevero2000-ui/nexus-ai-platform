package com.nexus.os.core.ai

import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import java.security.MessageDigest

/** Cuánto se gasta en cada cosa. El ahorro extremo envía menos contexto y pide respuestas más cortas. */
data class Profile(
    val contextTokens: Int,
    val answerTokens: Int,
    val memories: Int,
    val compressAt: Int,
    val screenChars: Int,
    val agentHistory: Int,
    val agentTokens: Int,
) {
    companion object {
        val NORMAL = Profile(3_000, 700, 5, 1_800, 5_000, 8, 300)
        val SAVER = Profile(1_200, 320, 3, 700, 2_400, 5, 200)
        fun of(saver: Boolean) = if (saver) SAVER else NORMAL
    }
}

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

    /** Cuántos mensajes, desde el más antiguo, conviene resumir ahora. Cero si todavía no compensa. */
    fun countToCompress(pending: List<ChatMessage>, trigger: Int = Profile.NORMAL.compressAt): Int =
        if (pending.size > KEEP_RECENT && Tokens.estimate(pending) > trigger) pending.size - KEEP_RECENT else 0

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

    /** «¿Qué es un volcán?» y «que es un volcan» son la misma pregunta. */
    fun normalize(question: String): String = question.fold().filter { it.isLetterOrDigit() || it == ' ' }.trim()

    private val VOLATILE = Regex("\\b(hoy|ahora|ayer|manana|actual|actuales|ultim[oa]s?|noticias?|clima|hora|precio|cotizacion)\\b")

    /** Las preguntas cuya respuesta caduca no se guardan. */
    fun cacheable(foldedQuestion: String): Boolean = !VOLATILE.containsMatchIn(foldedQuestion)
}
