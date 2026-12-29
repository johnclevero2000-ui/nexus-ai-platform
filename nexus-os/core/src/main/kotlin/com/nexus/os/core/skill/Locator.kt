package com.nexus.os.core.skill

import com.nexus.os.core.agent.ScreenNode
import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.core.util.fold
import com.nexus.os.core.util.words
import kotlin.math.abs

sealed interface Match {
    /** [note] explica en qué cambió el elemento, o está vacío si es idéntico. */
    data class Found(val node: ScreenNode, val note: String = "") : Match
    /** Hay algo parecido, pero no lo bastante para pulsarlo sin preguntar. */
    data class Doubt(val reason: String) : Match
    data object Missing : Match
}

/**
 * Encuentra en la pantalla actual el control que se enseñó. Suma pistas (identificador, texto, tipo, posición) y solo acepta si hay
 * bastantes y ninguna otra opción se le acerca. La posición por sí sola nunca basta cuando el elemento tenía nombre.
 */
object Locator {
    private const val ENOUGH = 45
    private const val MARGIN = 10

    fun find(t: Target, s: ScreenSnapshot, editable: Boolean = false): Match {
        val pool = s.nodes.filter { n -> !n.password && if (editable) n.editable else n.clickable || n.editable || n.ocr }
        if (t.pick == Pick.LIST_POSITION) return listItem(t, pool, s)
        if (t.onlyPosition) {
            val near = pool.filter { distance(t, it, s) < 40 && it.role == t.role }.minByOrNull { distance(t, it, s) }
            // Ni siquiera hay un control ahí: es un dibujo o un juego. Se representa como una zona para tocar.
            return Match.Found(near ?: point(t, s))
        }
        val scored = pool.map { it to score(t, it, s, editable) }.sortedByDescending { it.second }
        val (best, points) = scored.firstOrNull() ?: return Match.Missing
        // Un único campo de texto en pantalla, si no contradice al que se enseñó, es el mismo aunque le cambiaran la pista.
        if (editable && pool.size == 1 && points in 20 until ENOUGH) return Match.Found(best, "cambió la pista del campo")
        if (points < ENOUGH) {
            val same = scored.firstOrNull { t.viewId.isNotEmpty() && it.first.viewId == t.viewId && t.label.isNotEmpty() }?.first
            return if (same != null && same.label.isNotEmpty()) Match.Doubt("en su lugar hay «${same.label.take(50)}»") else Match.Missing
        }
        val rival = scored.getOrNull(1)
        if (rival != null && points - rival.second < MARGIN) return Match.Doubt("hay varios elementos iguales")
        return Match.Found(best, difference(t, best, s, editable))
    }

    private fun score(t: Target, n: ScreenNode, s: ScreenSnapshot, editable: Boolean): Int {
        var p = 0
        if (t.viewId.isNotEmpty() && n.viewId == t.viewId) p += 50
        if (n.role == t.role) p += 10
        // Lo que haya escrito en un campo no sirve para reconocerlo: cambia cada vez.
        if (!editable && !n.editable && t.label.isNotEmpty()) {
            val sim = similarity(t.label, n.label)
            p += if (sim >= 0.5) (40 * sim).toInt() else if (n.label.isNotEmpty()) -40 else 0
        }
        if (t.hint.isNotEmpty() && n.hint.isNotEmpty()) { val sim = similarity(t.hint, n.hint); p += if (sim >= 0.5) (30 * sim).toInt() else 0 }
        val d = distance(t, n, s)
        p += when { d < 25 -> 15; d < 90 -> 10; d < 250 -> 5; else -> 0 }
        return p
    }

    private fun difference(t: Target, n: ScreenNode, s: ScreenSnapshot, editable: Boolean): String = when {
        !editable && !n.editable && t.label.isNotEmpty() && tight(t.label.fold()) != tight(n.label.fold()) -> "«${t.label.take(40)}» ahora dice «${n.label.take(40)}»"
        t.viewId.isNotEmpty() && n.viewId.isNotEmpty() && t.viewId != n.viewId -> "${t.name()} cambió por dentro"
        distance(t, n, s) >= 250 -> "${t.name()} cambió de sitio"
        else -> ""
    }

    private fun listItem(t: Target, pool: List<ScreenNode>, s: ScreenSnapshot): Match {
        val items = pool.filter { n -> if (t.viewId.isNotEmpty()) n.viewId == t.viewId else n.role == t.role && abs(n.box.centerX * 1000 / wide(s) - t.x) < 60 }
            .filter { it.label.isNotEmpty() || t.viewId.isNotEmpty() }.sortedWith(compareBy({ it.box.top }, { it.box.left }))
        return items.getOrNull(t.order - 1)?.let { Match.Found(it) } ?: Match.Missing
    }

    /** Elementos hermanos de [n] en una lista, ordenados. Vacío si no parece una lista. */
    fun siblings(n: ScreenNode, s: ScreenSnapshot): List<ScreenNode> {
        val same = s.nodes.filter { o ->
            o.clickable && !o.editable && o.role == n.role &&
                if (n.viewId.isNotEmpty()) o.viewId == n.viewId else n.role == "elemento" && abs(o.box.left - n.box.left) < 8 && abs(o.box.right - n.box.right) < 8
        }
        return if (same.size < 2) emptyList() else same.sortedWith(compareBy({ it.box.top }, { it.box.left }))
    }

    fun target(n: ScreenNode, s: ScreenSnapshot?): Target = Target(
        viewId = n.viewId, role = n.role, label = if (n.editable) "" else n.label, hint = if (n.editable) n.hint else "",
        x = s?.let { (n.box.centerX * 1000 / wide(it)).coerceIn(0, 1000) } ?: 0, y = s?.let { (n.box.centerY * 1000 / tall(it)).coerceIn(0, 1000) } ?: 0,
    )

    /** Zona de toque para algo que la accesibilidad no ve. */
    private fun point(t: Target, s: ScreenSnapshot): ScreenNode {
        val x = t.x * wide(s) / 1000
        val y = t.y * tall(s) / 1000
        return ScreenNode((s.nodes.maxOfOrNull { it.id } ?: 0) + 1, "zona", "", com.nexus.os.core.agent.Box(x - 24, y - 24, x + 24, y + 24), clickable = true, ocr = true)
    }

    private fun distance(t: Target, n: ScreenNode, s: ScreenSnapshot): Int = maxOf(abs(n.box.centerX * 1000 / wide(s) - t.x), abs(n.box.centerY * 1000 / tall(s) - t.y))
    private fun wide(s: ScreenSnapshot) = s.width.takeIf { it > 0 } ?: s.nodes.maxOfOrNull { it.box.right }?.coerceAtLeast(1) ?: 1
    private fun tall(s: ScreenSnapshot) = s.height.takeIf { it > 0 } ?: s.nodes.maxOfOrNull { it.box.bottom }?.coerceAtLeast(1) ?: 1

    private fun tight(s: String) = s.replace(" ", "")

    /** Parecido entre dos textos, de 0 a 1, por palabras. «Buscar» y «Buscar ahora» se parecen; «Guardar» y «Eliminar», nada. */
    fun similarity(a: String, b: String): Double {
        val fa = a.fold(); val fb = b.fold()
        // El OCR a veces junta o separa palabras: «PULSARAQUI» es «PULSAR AQUI».
        if (tight(fa) == tight(fb)) return 1.0
        val x = a.words().toSet(); val y = b.words().toSet()
        if (x.isEmpty() || y.isEmpty()) return 0.0
        fun near(p: String, q: String) = p == q || p.length > 4 && q.length > 4 && p.take(5) == q.take(5)
        val common = x.count { w -> y.any { near(w, it) } }
        return common.toDouble() / maxOf(x.size, y.size)
    }
}
