package com.nexus.os.core.ai

/** Nombre corto y legible de un modelo. Solo para familias conocidas; del resto se enseña el identificador tal como llega. */
object ModelNames {
    private val FAMILIES = mapOf("glm" to "GLM", "deepseek" to "DeepSeek", "qwen" to "Qwen", "gemma" to "Gemma", "kimi" to "Kimi", "llama" to "Llama", "mistral" to "Mistral", "mixtral" to "Mixtral", "gpt" to "GPT", "grok" to "Grok", "phi" to "Phi", "hermes" to "Hermes")
    private val PLAIN = mapOf("flash" to "Flash", "pro" to "Pro", "large" to "Large", "small" to "Small", "mini" to "Mini", "thinking" to "(razona)", "vl" to "VL", "it" to "", "uncensored" to "", "oss" to "OSS")
    private val NUMBER = Regex("v?\\d+(?:\\.\\d+)*[a-z]{0,2}")

    fun short(id: String): String {
        val parts = id.lowercase().split('-'); val first = Regex("([a-z]+)(\\d.*)?").matchEntire(parts[0]) ?: return id
        val family = FAMILIES[first.groupValues[1]] ?: return id
        val rest = listOfNotNull(first.groupValues[2].ifEmpty { null }) + parts.drop(1)
        // Un fragmento desconocido puede distinguir dos modelos: entonces no se acorta.
        val words = rest.map { PLAIN[it] ?: if (NUMBER.matches(it)) it.uppercase() else return id }
        return (listOf(family) + words.filter { it.isNotEmpty() }).joinToString(" ")
    }
}
