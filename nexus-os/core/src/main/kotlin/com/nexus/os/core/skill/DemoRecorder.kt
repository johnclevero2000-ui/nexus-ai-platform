package com.nexus.os.core.skill

import com.nexus.os.core.agent.ScreenNode
import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.safety.SensitiveDetector
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import com.nexus.os.core.util.words

/** Lo aprendido, todavía sin guardar: el usuario lo revisa antes. */
data class Recording(val steps: List<SkillStep>, val variables: List<Variable>, val apps: List<AppRef>, val notes: List<String>)

/**
 * Convierte lo que Android informa durante una demostración en pasos. Solo guarda qué control se usó y el texto final de cada campo:
 * nunca las pulsaciones, ni nada de aplicaciones no autorizadas o pantallas con contraseñas, códigos o datos bancarios.
 *
 * No conoce Android: recibe hechos ya resumidos, y así se puede probar por completo fuera del teléfono.
 */
class DemoRecorder(
    private val detector: SensitiveDetector,
    private val policy: LearningPolicy,
    /** Variables que ya tiene la habilidad, cuando se está corrigiendo una. */
    private val values: Map<String, String> = emptyMap(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Raw(
        val kind: StepKind, val app: String, val at: Long, val target: Target? = null, var value: String = "", var submit: Boolean = false,
        val field: String = "", val down: Boolean = true, var amount: Double = 0.0, var hidden: Boolean = false, val marked: Boolean = false, val clicked: String = "",
    ) {
        /** Textos nuevos que aparecieron después, y si son botones. */
        var appeared: List<Pair<String, Boolean>> = emptyList()
        var settled = 0L
    }

    private val allowed = linkedMapOf<String, String>()
    private val raws = mutableListOf<Raw>()
    private val notes = linkedSetOf<String>()
    private var last: ScreenSnapshot? = null
    private var app = ""
    private var windows = mutableListOf<String>()
    private var lastWindowAt = 0L
    /** Motivo por el que ahora no se registra nada, o null. */
    var paused: String? = null
        private set

    val size: Int get() = raws.size
    /** Verdadero mientras el usuario está escribiendo en un campo. */
    val typing: Boolean get() = paused == null && raws.lastOrNull()?.let { it.kind == StepKind.TYPE && !it.submit } == true
    /** Lo último registrado fue escribir, aunque ya se enviara. */
    val isTyped: Boolean get() = raws.lastOrNull()?.kind == StepKind.TYPE
    fun lastStep(): String? = raws.lastOrNull()?.let { r -> if (r.kind == StepKind.TYPE) "Escribir en ${r.target?.name()}" + (if (r.submit) " y pulsar Intro" else "") else toStep(r, "").describe() }
    fun isAllowed(pkg: String) = pkg in allowed

    /** Autoriza una aplicación para esta demostración. Devuelve el motivo si no se puede. */
    fun allow(pkg: String, label: String): String? = policy.blocked(pkg, label) ?: run { allowed[pkg] = label; null }

    /** Empieza la demostración con una aplicación ya abierta desde su pantalla principal. */
    fun begin(pkg: String) { if (pkg in allowed) { app = pkg; raws += Raw(StepKind.OPEN_APP, pkg, now()) } }

    /** Continúa en una aplicación que ya estaba abierta, para corregir un paso. */
    fun resume(pkg: String) { if (pkg in allowed) app = pkg }

    /** Cambió la ventana activa. [title] identifica la pantalla dentro de la aplicación. */
    fun window(pkg: String, title: String) {
        val t = now()
        if (pkg !in allowed) return
        val key = "$pkg/$title"
        val previous = raws.lastOrNull()
        val recent = previous != null && t - previous.at < CAUSED && previous.kind != StepKind.SCROLL
        if (pkg != app) {
            val byClick = recent && previous!!.app == app && previous.kind == StepKind.TAP
            app = pkg
            windows.clear()
            if (!byClick) raws += Raw(StepKind.OPEN_APP, pkg, t)
        } else if (windows.lastOrNull() != null && windows.last() != key) {
            when {
                recent -> if (previous!!.kind == StepKind.TYPE) previous.submit = true
                windows.size > 1 && windows[windows.size - 2] == key -> raws += Raw(StepKind.BACK, pkg, t)
            }
        }
        lastWindowAt = t
        if (windows.lastOrNull() == key) return
        if (windows.size > 1 && windows[windows.size - 2] == key) windows.removeAt(windows.size - 1) else windows += key
    }

    /** Un toque informado por Android, o señalado a mano ([marked]) cuando la aplicación no los informa. */
    fun click(pkg: String, node: ScreenNode, marked: Boolean = false): Boolean {
        if (!accepts(pkg) || node.password) return false
        val before = last?.takeIf { it.packageName == pkg }
        // La pantalla ya leída suele describir mejor el elemento que el aviso, que llega cuando ya está cambiando.
        val options = before?.nodes?.filter { it.clickable && !it.ocr || it.box == node.box }.orEmpty()
        val known = options.firstOrNull { it.box == node.box && it.role == node.role }
            // Si el elemento ya desapareció, el aviso solo trae su texto: se busca por él, y solo vale si no hay dos iguales.
            ?: options.filter { node.label.isNotEmpty() && it.label.fold() == node.label.fold() }.singleOrNull().takeIf { node.box.right <= node.box.left }
            ?: node
        var target = Locator.target(clean(known), before)
        if (before != null && !known.editable) {
            val list = Locator.siblings(known, before)
            val order = list.indexOfFirst { it.id == known.id } + 1
            // Los resultados de una búsqueda cambian: lo que se repite es «abrir el primero».
            if (order > 0 && raws.any { it.kind == StepKind.TYPE }) target = target.copy(pick = Pick.LIST_POSITION, order = order)
        }
        raws += Raw(StepKind.TAP, pkg, now(), target, marked = marked, clicked = if (known.editable) "" else known.label)
        return true
    }

    /** Texto final de un campo. Se llama en cada cambio, pero solo se conserva el último. */
    fun text(pkg: String, node: ScreenNode, text: String) {
        if (!accepts(pkg) || node.password || !node.editable) return
        val target = Locator.target(node, last?.takeIf { it.packageName == pkg })
        val previous = raws.lastOrNull()
        val same = previous != null && previous.app == pkg && previous.target?.let { it.viewId == target.viewId && it.hint == target.hint } == true
        if (previous?.kind == StepKind.TYPE && same) {
            // Al enviar, muchas aplicaciones vacían el campo solas.
            if (text.isNotBlank()) store(previous, text)
            return
        }
        if (text.isBlank()) return
        // Tocar un campo y escribir en él es un solo paso.
        if (previous?.kind == StepKind.TAP && same) raws.removeAt(raws.size - 1)
        raws += Raw(StepKind.TYPE, pkg, now(), target, field = (node.hint + " " + node.viewId.replace('_', ' ')).trim()).also { store(it, text) }
    }

    /** Relee el campo cuando la pantalla se queda quieta: hay aplicaciones que no avisan de los últimos cambios. Solo si ya se estaba escribiendo en él. */
    fun refresh(pkg: String, node: ScreenNode, text: String) {
        val previous = raws.lastOrNull()?.takeIf { it.kind == StepKind.TYPE && !it.submit && it.app == pkg } ?: return
        // Al enviar, algunas aplicaciones ponen otra cosa en el campo, como la dirección de la página. Eso no lo escribió el usuario.
        val continues = previous.hidden || text.startsWith(previous.value.take(3), ignoreCase = true)
        if (continues && previous.target?.let { it.viewId == node.viewId && it.hint == node.hint } == true) text(pkg, node, text)
    }

    /** Un aviso que llegó tarde, cuando el campo ya no tenía el foco o no existía. Solo vale si añade letras a lo que se acababa de escribir. */
    fun late(pkg: String, text: String) {
        val previous = raws.lastOrNull()?.takeIf { it.kind == StepKind.TYPE && it.app == pkg && !it.hidden && now() - it.at < 60_000 } ?: return
        if (accepts(pkg) && previous.value.isNotEmpty() && text.length > previous.value.length && text.startsWith(previous.value)) store(previous, text)
    }

    private fun store(r: Raw, text: String) {
        val secret = Redactor.hasSecret(text)
        r.hidden = secret || PRIVATE_FIELD.containsMatchIn(r.field.fold()) && !SEARCH.containsMatchIn(r.field.fold())
        r.value = if (r.hidden) "" else text.trim().clip(300)
    }

    fun scroll(pkg: String, down: Boolean, screens: Double) {
        if (!accepts(pkg)) return
        val previous = raws.lastOrNull()
        // Justo después de tocar o escribir, la aplicación se recoloca sola: eso no lo hizo el usuario.
        if (previous != null && previous.kind != StepKind.SCROLL && now() - previous.at < 900) return
        if (previous?.kind == StepKind.SCROLL && previous.down == down && previous.app == pkg) previous.amount += screens
        else raws += Raw(StepKind.SCROLL, pkg, now(), down = down, amount = screens)
    }

    /**
     * Pantalla ya quieta. Sirve para saber qué apareció y para descartar lo que se hizo en una pantalla protegida. Devuelve verdadero si la
     * pantalla cambió bastante sin que Android informara de ningún toque: hay aplicaciones que no los comunican.
     */
    fun screen(raw: ScreenSnapshot, keyboard: Boolean): Boolean {
        if (raw.packageName !in allowed) { last = null; return false }
        val s = raw.copy(imageJpegBase64 = null)
        val reason = policy.blocked(s.packageName, s.appLabel) ?: detector.blockedScreen(s)
        if (reason != null) {
            // Lo que ocurrió desde la última pantalla normal se olvida, salvo el primer toque: es el que trajo hasta aquí.
            val since = lastGoodAt
            val recent = raws.filter { it.at > since }
            raws.removeAll(recent.drop(if (recent.firstOrNull()?.kind == StepKind.TYPE) 0 else 1))
            if (paused == null) notes += "No registré una parte porque $reason. Ese tramo tendrás que hacerlo tú."
            paused = reason
            last = null
            return false
        }
        paused = null
        var unexplained = false
        val previous = raws.lastOrNull()
        val before = last
        if (previous != null && previous.app == s.packageName) {
            val old = before?.nodes?.map { it.label }?.toSet().orEmpty()
            val fresh = s.nodes.filter { it.label.isNotBlank() && !it.editable && it.label !in old }
            if (previous.settled == 0L) previous.settled = now()
            if (previous.kind == StepKind.TYPE && !previous.submit && !keyboard && before != null) {
                val gone = s.nodes.none { n -> n.editable && previous.target?.let { it.viewId == n.viewId && it.hint == n.hint } == true }
                if (gone || fresh.size >= 3) previous.submit = true
            }
            // La acción anterior ya había terminado de surtir efecto y aun así casi todo es distinto.
            unexplained = before != null && previous.kind != StepKind.SCROLL && previous.settled > 0L && now() - maxOf(previous.settled, previous.at, lastWindowAt) > 1_000 &&
                fresh.size >= 2 && old.isNotEmpty() && old.count { o -> s.nodes.any { it.label == o } } * 2 < old.size
            if (unexplained) notes += "Después del paso ${raws.size} la pantalla cambió sin que Android informara de un toque. Si tocaste algo ahí, falta ese paso: añádelo o vuelve a enseñarlo con SEÑALAR."
            if (fresh.isNotEmpty() && !unexplained) previous.appeared = fresh.map { it.label to it.role.startsWith("boton") }
        }
        last = s
        lastGoodAt = now()
        return unexplained
    }
    private var lastGoodAt = 0L

    /** Quita el último paso. El de abrir la primera aplicación se queda. */
    fun undo(): Boolean = if (raws.size > 1) { raws.removeAt(raws.size - 1); true } else false

    fun finish(): Recording {
        val names = linkedMapOf<Raw, String>()
        val variables = linkedMapOf<String, Variable>()
        for (r in raws.filter { it.kind == StepKind.TYPE }) {
            val known = values.entries.firstOrNull { it.value.isNotBlank() && it.value.equals(r.value, true) }?.key
                ?: variables.values.firstOrNull { it.value.isNotBlank() && it.value.equals(r.value, true) }?.name
            val base = nameFor(r.field)
            val name = known ?: generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base}_$it" }.first { it !in variables && it !in values }
            names[r] = name
            variables.getOrPut(name) { Variable(name, r.value, if (name.startsWith("fecha")) VariableKind.DATE else VariableKind.TEXT, remember = !r.hidden) }
            if (r.hidden) notes += "No guardé lo que escribiste en «${r.field.clip(40).ifEmpty { "un campo" }}» porque puede ser privado. Se te pedirá al ejecutarla."
        }
        val all = values + variables.mapValues { it.value.value }
        var typed = false
        val steps = raws.map { r ->
            if (r.kind == StepKind.TYPE) typed = true
            toStep(r, names[r].orEmpty()).let { s ->
                s.copy(target = s.target?.let { t -> t.copy(label = generalize(t.label, all)) }, expect = expectation(r, all, typed))
            }
        }
        return Recording(steps, variables.values.toList(), allowed.filterKeys { k -> steps.any { it.app == k } }.map { AppRef(it.key, it.value) }, notes.toList())
    }

    private fun toStep(r: Raw, variable: String) = SkillStep(
        kind = r.kind, app = r.app, target = r.target, text = if (r.kind == StepKind.TYPE) "{$variable}" else "", submit = r.submit, down = r.down,
        times = if (r.kind == StepKind.SCROLL) Math.round(r.amount).toInt().coerceIn(1, 10) else 1, waitMs = if (r.settled > r.at) (r.settled - r.at).toInt().coerceAtMost(20_000) else 0,
    )

    private fun generalize(text: String, all: Map<String, String>) = all.entries.fold(text) { t, (n, v) -> if (v.isBlank()) t else Template.generalize(t, n, v) }

    /**
     * Elige un texto que demuestre que el paso salió bien. Después de una búsqueda casi todo lo que aparece depende de lo buscado, así que
     * solo valen los textos que contienen la variable o los botones fijos.
     */
    private fun expectation(r: Raw, all: Map<String, String>, typed: Boolean): String {
        // La pantalla inicial de una aplicación cambia de un día a otro: no prueba nada.
        if (r.kind == StepKind.TYPE && !r.submit || r.kind == StepKind.SCROLL || r.kind == StepKind.OPEN_APP) return ""
        val options = r.appeared.map { (text, button) -> generalize(text.replace('\n', ' '), all) to button }
            .filter { (t, _) -> t.length in 3..60 && t != InjectionGuard.REMOVED && !Redactor.hasSecret(t) && !InjectionGuard.suspicious(t) }
            .filter { (t, _) -> Template.names(t).let { v -> v.fold(t) { a, n -> a.replace("{$n}", "") } }.none(Char::isDigit) }
        options.firstOrNull { Template.names(it.first).isNotEmpty() }?.let { return it.first }
        if (typed) {
            // Tras enviar una búsqueda, hasta los botones cambian según el resultado («Más opciones para Misti»).
            if (r.kind == StepKind.TYPE) return ""
            val said = all.values.flatMap { it.words() }.filter { it.length > 3 }.toSet()
            return options.firstOrNull { o -> o.second && o.first !in r.clicked && o.first.words().none { it in said } }?.first.orEmpty()
        }
        return (options.firstOrNull { !it.second } ?: options.firstOrNull())?.first.orEmpty()
    }

    private fun accepts(pkg: String): Boolean = pkg in allowed && paused == null && policy.blocked(pkg, allowed[pkg].orEmpty()) == null
    private fun clean(n: ScreenNode) = n.copy(label = Redactor.redact(InjectionGuard.clean(n.label).text).replace('\n', ' ').clip(80), hint = n.hint.clip(60))

    companion object {
        /** Un cambio de pantalla dentro de este tiempo se atribuye a la última acción. */
        private const val CAUSED = 4_000L
        private val SEARCH = Regex("buscar|busca|search|url|omnibox|direccion web|web address")
        private val PRIVATE_FIELD = Regex("\\b(mensaje|message|comentario|comment|respuesta|reply|correo|e-?mail|telefono|phone|celular|dni|ruc|documento de identidad|direccion|address|nombre completo|apellidos?|full name)\\b")
        private val NAMES = listOf(
            "producto|product|articulo" to "producto", "ciudad|city|distrito" to "ciudad", "presupuesto|budget|precio|price" to "presupuesto", "archivo|documento|file" to "nombre_archivo",
            "fecha|date" to "fecha", "titulo|title" to "titulo", "mensaje|message|comentario|comment" to "mensaje", "nota|note" to "nota",
            "buscar|busca|search|query|url|omnibox" to "busqueda", "nombre|name" to "nombre",
        ).map { Regex(it.first) to it.second }

        fun nameFor(field: String): String = field.fold().let { f -> NAMES.firstOrNull { it.first.containsMatchIn(f) }?.second } ?: Template.slug(field.split(' ').take(2).joinToString(" ")).ifEmpty { "texto" }
    }
}
