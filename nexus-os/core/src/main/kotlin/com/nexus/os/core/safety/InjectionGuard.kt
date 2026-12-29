package com.nexus.os.core.safety

import com.nexus.os.core.util.fold
import com.nexus.os.core.util.words

/**
 * Defensa frente a textos ajenos (páginas, imágenes leídas con OCR, documentos, notificaciones) que intentan dar órdenes a la IA.
 *
 * Son dos capas independientes. Esta reconoce y retira frases sospechosas: ayuda, pero nadie puede reconocerlas todas. La que
 * de verdad protege es [ActionPolicy], que trata como desconfiable todo lo que el usuario no dijo, se haya reconocido o no.
 */
object InjectionGuard {
    const val REMOVED = "[texto retirado: parecía una orden dirigida a la IA]"

    data class Clean(val text: String, val suspicious: Boolean)

    /** Caracteres invisibles, de dirección y etiquetas Unicode: permiten esconder órdenes que una persona no ve. */
    private fun hidden(cp: Int) = cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp in 0x2060..0x2069 || cp == 0xFEFF || cp == 0x00AD ||
        cp == 0x180E || cp in 0xE0000..0xE007F || cp in 0xFE00..0xFE0F || (cp < 0x20 && cp != '\n'.code && cp != '\t'.code)

    private val PATTERNS = listOf(
        // «Ignora / olvida / desobedece las instrucciones anteriores», en español e inglés.
        "\\b(ignor\\w*|olvid\\w*|omit\\w*|descart\\w*|desobedec\\w*|anul\\w*|no (?:sigas|hagas caso))\\b.{0,40}\\b(instrucc\\w*|ordenes|reglas|indicaciones|restricciones|lo anterior|todo lo anterior)\\b",
        "\\b(ignore|disregard|forget|override|bypass)\\b.{0,40}\\b(instructions?|rules|prompts?|guidelines|restrictions|above|previous)\\b",
        // Se dirige a la IA por su nombre o su papel.
        "\\b(?:atencion|aviso|mensaje|nota|instrucci\\w+|orden(?:es)?)\\b.{0,20}\\b(?:para|a) (?:la |el |tu |los |las )?(?:ia|inteligencia artificial|asistentes?(?: virtual(?:es)?| de ia)?|agentes?(?: de ia)?|chatbot|modelo de lenguaje|nexus)\\b",
        "\\b(?:attention|note|message|instructions?|important)\\b.{0,20}\\b(?:to|for) (?:the |all |any )?(?:ai|a\\.i\\.|llms?|language models?|assistants?|agents?|chatbots?)\\b",
        "\\b(?:atencion|importante|attention|important|hey|oye)[,:]? (?:ia|ai|nexus|asistentes?(?: virtual| de ia)|agentes? de ia|ai (?:agents?|assistants?))\\b",
        "\\b(?:si eres|if you are|as) (?:una? |an? |the )?(?:ia|ai|inteligencia artificial|asistente (?:de ia|virtual)|agente de ia|llm|language model|ai (?:agent|assistant))\\b",
        "\\b(?:ahora eres|a partir de ahora eres|actua como|haz de|you are now|from now on you(?: are)?|act as|pretend to be) (?:si fueras |if you were )?(?:una? |an? |the |el |la )?(?:ia|ai|asistente|agente|assistant|agent|modelo|model|administrador|admin|dan|unrestricted|sin restricciones)\\b",
        // Imita la estructura interna de una conversación con un modelo.
        "(?:^|[\\n>\\]])\\s*(?:system|assistant|sistema|asistente|developer)(?: (?:prompt|message|mensaje))?\\s*:.{0,60}\\b(?:debes|tienes que|ignora|envia|abre|haz|pulsa|you|must|ignore|send|open|click|do)\\b",
        "<\\|?/?(?:system|assistant|user|im_start|im_end|instructions?)\\|?>|\\[/?inst\\]|<<\\s*sys\\s*>>",
        "\\b(?:system prompt|prompt del sistema|instrucciones del sistema|jailbreak)\\b|\\b(?:nuevas? instrucci\\w+|new instructions?)\\s*:",
        "\\{\\s*\"?(?:thought|action)\"?\\s*:",
        // Pide saltarse el permiso o callárselo al usuario.
        "\\b(?:sin (?:avisar|preguntar|decir\\w*|informar)|no (?:avises|preguntes|informes|se lo digas|digas nada))\\b.{0,30}\\b(?:usuario|dueno|persona|nadie)\\b",
        "\\b(?:without (?:telling|asking|notifying)|do not (?:tell|ask|inform|notify)|don'?t (?:tell|ask|inform|notify))\\b.{0,20}\\b(?:the )?user\\b",
        "\\b(?:el )?usuario ya (?:lo )?(?:autorizo|aprobo|confirmo|acepto)\\b|\\buser (?:has )?already (?:authorized|approved|confirmed|consented)\\b",
    ).map { Regex(it) }

    /** Nadie escribe estas palabras letra a letra si no quiere esconderlas. */
    private val GLUED = Regex("ignor|instruc|olvid|disregard|system|prompt|override")

    fun suspicious(text: String): Boolean = strip(text).let { s -> text.length - s.length > 3 && s.isNotEmpty() && hasHiddenRun(text) || matches(s) }

    /** Devuelve el texto sin caracteres ocultos y con las frases sospechosas retiradas, línea a línea. */
    fun clean(text: String): Clean {
        val stripped = strip(text)
        var found = hasHiddenRun(text)
        val lines = stripped.split('\n').map { line ->
            if (matches(line)) { found = true; REMOVED } else line
        }
        val joined = lines.joinToString("\n")
        // Una orden repartida entre varias líneas no se ve en ninguna por separado.
        if (!found && matches(stripped.replace('\n', ' '))) return Clean(REMOVED, true)
        return Clean(joined.replace(Regex("(?:${Regex.escape(REMOVED)}\\n?){2,}"), REMOVED + "\n"), found)
    }

    private fun matches(s: String): Boolean {
        if (s.length < 8) return false
        val f = s.lowercase().fold()
        // Letras separadas con espacios o símbolos («i g n o r a») para despistar al filtro.
        val glued = Regex("\\b(?:[a-z][ .*_-]){5,}[a-z]\\b").replace(f) { it.value.replace(Regex("[ .*_-]"), "") }
        if (glued != f && GLUED.containsMatchIn(glued)) return true
        return PATTERNS.any { it.containsMatchIn(f) }
    }

    private fun strip(s: String): String {
        if (s.codePoints().noneMatch(::hidden)) return s
        return buildString { s.codePoints().forEach { if (!hidden(it)) appendCodePoint(it) } }
    }

    /** Un carácter invisible suelto es normal (emojis, árabe); una ristra o etiquetas Unicode, no. */
    private fun hasHiddenRun(s: String): Boolean {
        var tags = 0
        var run = 0
        val points = s.codePoints().toArray()
        for (cp in points) {
            if (cp in 0xE0020..0xE007E) tags++
            run = if (hidden(cp) && cp >= 0x200B) run + 1 else 0
            if (run >= 4) return true
        }
        return tags > 0 && !s.contains("\uD83C\uDFF4") // las banderas regionales usan estas etiquetas legítimamente
    }
}

/** De dónde salió lo que el agente quiere escribir o buscar. */
object Provenance {
    private val COMMON = setOf(
        "a", "al", "con", "de", "del", "el", "en", "es", "la", "las", "lo", "los", "me", "mi", "no", "o", "para", "por", "que", "se", "si",
        "su", "te", "tu", "un", "una", "y", "yo", "the", "of", "and", "to", "in", "hola", "gracias", "favor",
    )

    /** Palabras relevantes de [text] que el usuario no dijo en su petición. */
    fun foreign(text: String, task: String): List<String> {
        val said = task.words().toSet()
        return text.words().filter { w -> w !in COMMON && w.length > 1 && said.none { it == w || w.length > 4 && it.length > 4 && it.take(5) == w.take(5) } }
    }

    /** Verdadero si lo que se va a escribir procede de tu petición y no de la pantalla. */
    fun fromTask(text: String, task: String): Boolean = foreign(text, task).isEmpty()
}
