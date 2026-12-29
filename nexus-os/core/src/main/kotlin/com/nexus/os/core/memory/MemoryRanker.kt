package com.nexus.os.core.memory

import com.nexus.os.core.util.words
import kotlin.math.ln

/** Recuperación local de recuerdos (BM25). No usa red ni tokens. */
object MemoryRanker {
    private val STOP = setOf(
        "a", "al", "con", "cual", "cuando", "de", "del", "el", "en", "es", "esta", "este", "la", "las", "le", "lo", "los", "me", "mi",
        "mis", "no", "o", "para", "por", "que", "quien", "se", "si", "su", "sus", "te", "tu", "un", "una", "y", "yo", "como", "donde",
        "soy", "son", "tengo", "the", "of", "and",
    )

    fun terms(text: String): List<String> = text.words().filter { it !in STOP && it.length > 1 }.map(::stem)

    /** Raíz muy simple: une plurales y género («gatos» y «gata» → «gat»). */
    private fun stem(w: String): String {
        val singular = w.removeSuffix("s")
        return if (singular.length > 3 && singular.last() in "aeo") singular.dropLast(1) else singular
    }

    fun rank(query: String, documents: List<String>, limit: Int): List<Int> {
        val q = terms(query).toSet()
        if (q.isEmpty() || documents.isEmpty()) return emptyList()
        val docs = documents.map(::terms)
        val avg = docs.sumOf { it.size }.toDouble().coerceAtLeast(1.0) / docs.size
        val df = q.associateWith { t -> docs.count { t in it } }
        return docs.mapIndexed { i, d ->
            i to q.sumOf { t ->
                val tf = d.count { it == t }
                if (tf == 0) 0.0 else {
                    val idf = ln(1 + (docs.size - df.getValue(t) + 0.5) / (df.getValue(t) + 0.5))
                    idf * tf * 2.2 / (tf + 1.2 * (0.25 + 0.75 * d.size / avg))
                }
            }
        }.filter { it.second > 0 }.sortedByDescending { it.second }.take(limit).map { it.first }
    }
}
