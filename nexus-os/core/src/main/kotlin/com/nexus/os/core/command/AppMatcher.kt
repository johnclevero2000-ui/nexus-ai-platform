package com.nexus.os.core.command

import com.nexus.os.core.util.fold

/** Encuentra la aplicación que el usuario nombró, tolerando tildes, artículos y pequeñas erratas. */
object AppMatcher {
    private val ALIASES = mapOf(
        "ajustes" to listOf("configuracion", "settings"), "configuracion" to listOf("ajustes", "settings"),
        "camara" to listOf("camera"), "galeria" to listOf("gallery", "fotos", "photos"), "fotos" to listOf("google fotos", "photos", "galeria"),
        "navegador" to listOf("chrome", "internet", "samsung internet"), "calculadora" to listOf("calculator"),
        "reloj" to listOf("clock"), "alarmas" to listOf("reloj", "clock"), "mensajes" to listOf("messages"),
        "telefono" to listOf("phone"), "archivos" to listOf("mis archivos", "files", "my files"), "mapas" to listOf("maps", "google maps"),
        "wasap" to listOf("whatsapp"), "whatsap" to listOf("whatsapp"), "guasap" to listOf("whatsapp"), "correo" to listOf("gmail", "email"),
    )

    /** Índice de la mejor coincidencia en [labels], o null si ninguna es razonable. */
    fun best(query: String, labels: List<String>): Int? {
        val q = query.fold()
        if (q.isEmpty()) return null
        val names = labels.map { it.fold() }
        for (candidate in listOf(q) + ALIASES[q].orEmpty()) {
            val score = names.mapIndexed { i, n -> i to score(candidate, n) }.filter { it.second > 0 }
                .maxWithOrNull(compareBy({ it.second }, { -names[it.first].length }))
            if (score != null) return score.first
        }
        return null
    }

    private fun score(q: String, n: String): Int = when {
        n == q -> 100
        n.startsWith("$q ") -> 80
        " $n ".contains(" $q ") -> 70
        q.length >= 4 && n.startsWith(q) -> 60
        q.length >= 5 && distance(q, n) <= if (q.length >= 8) 2 else 1 -> 40
        else -> 0
    }

    private fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 99
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
