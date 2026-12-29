package com.nexus.os.screen

import android.graphics.Rect
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import com.nexus.os.core.agent.Box
import com.nexus.os.core.agent.ScreenNode

/** Traduce el árbol de accesibilidad a nodos neutros. Guarda cada referencia para poder actuar después sobre ella. */
class NodeReader(private val includeOffscreen: Boolean = false) {
    val nodes = mutableListOf<ScreenNode>()
    val refs = mutableMapOf<Int, AccessibilityNodeInfo>()
    private var visited = 0

    fun read(root: AccessibilityNodeInfo): NodeReader = apply { visit(root, covered = emptySet(), depth = 0) }

    private fun visit(n: AccessibilityNodeInfo, covered: Set<String>, depth: Int) {
        if (visited++ > MAX_NODES || depth > MAX_DEPTH) return
        if (!includeOffscreen && !n.isVisibleToUser) return

        val password = n.isPassword || isPasswordType(n.inputType)
        val editable = n.isEditable
        val own = when {
            password -> ""
            editable && n.isShowingHintText -> ""
            else -> (n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString()).orEmpty().trim()
        }
        val clickable = n.isClickable || n.isLongClickable && n.isCheckable
        // Un botón compuesto (tarjeta, fila de lista) suele llevar su texto en los hijos.
        val label = if (own.isEmpty() && clickable && !editable && !password) childText(n, 0).distinct().take(4).joinToString(" · ") else own
        val box = Rect().also(n::getBoundsInScreen)
        val onScreen = box.width() > 0 && box.height() > 0

        var nowCovered = covered
        if (onScreen || includeOffscreen) {
            val scrollable = n.isScrollable
            val useful = editable || clickable || scrollable || (label.isNotEmpty() && label !in covered)
            if (useful) {
                val id = nodes.size + 1
                refs[id] = n
                nodes += ScreenNode(
                    id = id,
                    role = role(n, editable, clickable, scrollable),
                    label = label,
                    box = Box(box.left, box.top, box.right, box.bottom),
                    clickable = clickable, editable = editable, scrollable = scrollable, password = password,
                    checked = if (n.isCheckable) n.isChecked else null,
                    hint = if (editable) hint(n) else "", viewId = viewId(n),
                )
                if (clickable && own.isEmpty()) nowCovered = covered + label.split(" · ")
            }
        }
        if (password) return
        for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, nowCovered, depth + 1) }
    }

    /** Un solo elemento, tal como quedaría en una lectura completa. Lo usa el aprendizaje. */
    fun single(n: AccessibilityNodeInfo): ScreenNode {
        val password = n.isPassword || isPasswordType(n.inputType)
        val editable = n.isEditable
        val own = if (password || editable) "" else (n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString()).orEmpty().trim()
        val label = if (own.isEmpty() && !editable && !password) childText(n, 0).distinct().take(4).joinToString(" · ") else own
        val b = Rect().also(n::getBoundsInScreen)
        return ScreenNode(0, role(n, editable, true, n.isScrollable), label, Box(b.left, b.top, b.right, b.bottom), clickable = true, editable = editable, password = password, hint = if (editable) hint(n) else "", viewId = viewId(n))
    }

    private fun viewId(n: AccessibilityNodeInfo) = n.viewIdResourceName?.substringAfterLast('/').orEmpty()
    private fun hint(n: AccessibilityNodeInfo) = listOf(n.hintText?.toString().orEmpty(), viewId(n).replace('_', ' ')).filter { it.isNotEmpty() }.joinToString(" ")

    private fun childText(n: AccessibilityNodeInfo, depth: Int): List<String> {
        if (depth > 3) return emptyList()
        return (0 until n.childCount).flatMap { i ->
            val c = n.getChild(i) ?: return@flatMap emptyList()
            if (c.isPassword || c.isEditable || c.isClickable) emptyList()
            else (c.text ?: c.contentDescription)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(::listOf) ?: childText(c, depth + 1)
        }
    }

    private fun role(n: AccessibilityNodeInfo, editable: Boolean, clickable: Boolean, scrollable: Boolean): String {
        val c = n.className?.toString().orEmpty().substringAfterLast('.')
        return when {
            editable -> "campo"
            n.isCheckable || c.contains("Switch") || c.contains("CheckBox") -> "interruptor"
            c.contains("Image") -> if (clickable) "boton-imagen" else "imagen"
            c.contains("Button") -> "boton"
            c.contains("Tab") -> "pestaña"
            clickable -> "elemento"
            scrollable -> "lista"
            else -> "texto"
        }
    }

    private fun isPasswordType(type: Int): Boolean {
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private companion object { const val MAX_NODES = 2_500; const val MAX_DEPTH = 60 }
}
