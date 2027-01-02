package com.nexus.os.core.agent

/** Direcciones como las escribe la gente y los modelos: «ejemplo.com» es «https://ejemplo.com». */
object WebAddress {
    private val PLAIN = Regex("""^(?://)?(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,}(?::\d{1,5})?(?:[/?#]\S*)?$""", RegexOption.IGNORE_CASE)
    private val WRAP = charArrayOf('"', '\'', '<', '>', '«', '»', '`', ' ')

    /** Solo añade lo que falta. Cualquier otra cosa se deja igual para que la revisión la rechace. */
    fun of(raw: String): String {
        val t = raw.trim(*WRAP, '.', ',')
        return if (PLAIN.matches(t)) "https://" + t.removePrefix("//") else t
    }
}
