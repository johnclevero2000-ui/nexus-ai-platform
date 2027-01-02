package com.nexus.os.core.agent

import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold

data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
}

data class ScreenNode(
    val id: Int,
    /** boton, campo, imagen, interruptor, texto, lista… */
    val role: String,
    val label: String,
    val box: Box,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val password: Boolean = false,
    val checked: Boolean? = null,
    /** Pista o nombre interno del campo; ayuda a reconocer buscadores y campos sensibles. */
    val hint: String = "",
    /** Se vio en la imagen, no en el árbol de accesibilidad: solo se puede tocar por coordenadas. */
    val ocr: Boolean = false,
    /** Identificador del control dentro de su aplicación, sin el paquete. Suele sobrevivir a cambios de idioma y de diseño. */
    val viewId: String = "",
) {
    val interactive get() = clickable || editable || scrollable
}

data class ScreenSnapshot(
    val packageName: String,
    val appLabel: String,
    val nodes: List<ScreenNode>,
    val fromOcr: Boolean = false,
    /** Captura reducida en JPEG. Solo existe si el usuario permitió enviar imágenes al proveedor. */
    val imageJpegBase64: String? = null,
    /** Tamaño de la pantalla, para guardar posiciones relativas. Cero si no se conoce. */
    val width: Int = 0,
    val height: Int = 0,
) {
    fun node(id: Int?) = nodes.firstOrNull { it.id == id }

    /** Dos pantallas con el mismo contenido y disposición tienen la misma huella. */
    val fingerprint: Int get() = nodes.fold(packageName.hashCode()) { h, n -> ((h * 31 + n.label.hashCode()) * 31 + n.box.top) * 31 + (n.checked?.hashCode() ?: 0) }

    /**
     * Suma lo leído con OCR a lo que ya informa la accesibilidad. Los campos y botones reales se conservan, porque son los que admiten
     * escribir y pulsar con seguridad; del OCR solo entra lo que faltaba.
     */
    fun withOcr(lines: List<ScreenNode>): ScreenSnapshot {
        val known = nodes.map { it.label.fold() }.filter { it.isNotEmpty() }
        val fields = nodes.filter { it.editable }.map { it.box }
        val fresh = lines.filter { l ->
            val t = l.label.fold()
            t.isNotEmpty() && known.none { it.contains(t) } && fields.none { l.box.centerX in it.left..it.right && l.box.centerY in it.top..it.bottom }
        }
        val first = (nodes.maxOfOrNull { it.id } ?: 0) + 1
        return if (fresh.isEmpty()) this else copy(nodes = nodes + fresh.mapIndexed { i, l -> l.copy(id = first + i, ocr = true) }, fromOcr = true)
    }

    fun shows(text: String): Boolean = text.fold().let { t -> t.isNotEmpty() && nodes.any { n -> n.label.fold().let { it.contains(t) || n.ocr && it.replace(" ", "").contains(t.replace(" ", "")) } } }
}

/** Convierte la pantalla en texto breve para el modelo, sin datos sensibles y con un tope de tamaño. */
object ScreenSerializer {
    /** Quita de la pantalla lo que parezca una orden para la IA. Los elementos siguen ahí, pero sin ese texto. */
    fun sanitize(s: ScreenSnapshot): Pair<ScreenSnapshot, Boolean> {
        var found = false
        val nodes = s.nodes.map { n ->
            val label = InjectionGuard.clean(n.label)
            val hint = InjectionGuard.clean(n.hint)
            if (label.suspicious || hint.suspicious) found = true
            if (label.text == n.label && hint.text == n.hint) n else n.copy(label = label.text, hint = hint.text)
        }
        // La orden puede venir troceada en varios elementos seguidos.
        val texts = nodes.filter { !it.interactive }
        if (!found && InjectionGuard.suspicious(texts.joinToString(" ") { it.label })) {
            found = true
            val bad = texts.windowed(4, 1, partialWindows = true).filter { w -> InjectionGuard.suspicious(w.joinToString(" ") { it.label }) }.flatten().map { it.id }.toSet()
            return s.copy(nodes = nodes.map { if (it.id in bad) it.copy(label = InjectionGuard.REMOVED) else it }, imageJpegBase64 = null) to true
        }
        // Una imagen con órdenes escritas no se enseña al modelo de visión.
        return s.copy(nodes = nodes, imageJpegBase64 = s.imageJpegBase64.takeUnless { found }) to found
    }

    fun serialize(s: ScreenSnapshot, maxChars: Int = 5_000): String = buildString {
        append("APP: ").append(s.appLabel).append(" (").append(s.packageName).append(")\n")
        if (s.fromOcr) append("(parte del texto se leyó con OCR; sus números marcan zonas que se pueden tocar)\n")
        var omitted = 0
        var last = ""
        // Si no cabe todo, se recorta antes el texto que los botones: sin ellos no se puede hacer nada en la página.
        val tight = s.nodes.sumOf { minOf(it.label.length, 160) + 20 } > maxChars
        var prose = if (tight) maxChars * 2 / 5 else Int.MAX_VALUE
        for (n in s.nodes) {
            val label = Redactor.redact(n.label).replace('\n', ' ').clip(if (n.interactive) 90 else 160)
            if (label.isEmpty() && !n.interactive) continue
            if (label == last && !n.interactive) continue
            last = label
            val line = if (n.interactive) {
                buildString {
                    append('[').append(n.id).append("] ").append(n.role)
                    append(if (label.isEmpty()) " (sin etiqueta)" else " \"$label\"")
                    if (n.hint.isNotEmpty() && n.editable) append(" pista=\"").append(n.hint.clip(40)).append('"')
                    n.checked?.let { append(if (it) " activado" else " desactivado") }
                    if (n.scrollable) append(" desplazable")
                }
            } else "- ${if (tight) label.clip(90) else label}"
            if (length + line.length > maxChars || !n.interactive && line.length > prose) { omitted++; continue }
            if (!n.interactive) prose -= line.length
            append(line).append('\n')
        }
        if (omitted > 0) append("(").append(omitted).append(" elementos más; desplázate para verlos)\n")
    }

    /** Texto corrido para leer en voz alta una página o pantalla. */
    fun readable(s: ScreenSnapshot): String =
        s.nodes.asSequence().filter { !it.password && !it.editable && it.label.isNotBlank() }
            .map { it.label.trim() }.distinct().joinToString("\n").let(Redactor::redact)
}
