package com.nexus.os.screen

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.nexus.os.AppGraph
import com.nexus.os.MainActivity
import com.nexus.os.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Panel flotante. Usa la capa de accesibilidad, así que no necesita el permiso «mostrar sobre otras apps».
 * Durante una tarea siempre está visible con el botón DETENER. Todos sus métodos se llaman desde el hilo principal.
 */
class OverlayPanel(private val service: NexusAccessibilityService, private val graph: AppGraph) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private var root: LinearLayout? = null
    private var bubble = false
    private var busy = false
    private var y = dp(120)
    private var reading: Job? = null

    private fun dp(v: Int) = (v * density).toInt()

    fun bounds(): Rect? = root?.takeIf { it.isAttachedToWindow }?.let { v ->
        val p = IntArray(2).also(v::getLocationOnScreen)
        Rect(p[0], p[1], p[0] + v.width, p[1] + v.height)
    }

    fun setBubbleEnabled(enabled: Boolean) { bubble = enabled; if (!busy) idle() }

    fun idle() {
        busy = false
        reading?.cancel()
        if (!bubble) return remove()
        show(wide = false) {
            addView(ImageView(service).apply {
                setImageResource(R.drawable.ic_logo)
                contentDescription = "Abrir panel de NEXUS"
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                setOnClickListener { menu() }
            })
        }
    }

    private fun menu() = show(wide = true) {
        title("NEXUS")
        row(
            button("Leer") { readAloud() },
            button("Resumir") { summarize() },
        )
        row(
            button("Abrir NEXUS") {
                idle()
                service.startActivity(Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            },
            button("Cerrar") { idle() },
        )
    }

    private fun readAloud() {
        message("Leyendo la pantalla…")
        reading = graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val r = graph.pageReader.read()
            r.onSuccess { result(it, speakNow = true) }.onFailure { result(it.message ?: "No pude leer la pantalla", speakNow = false) }
        }
    }

    private fun summarize() {
        message("Resumiendo con OpenUncensored…")
        reading = graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val r = graph.pageReader.summarize()
            r.onSuccess { result(it, speakNow = graph.settings.value.speakReplies) }.onFailure { result(it.message ?: "No pude resumir", speakNow = false) }
        }
    }

    private fun message(text: String) = show(wide = true) { title("NEXUS"); body(text); row(button("Cancelar") { idle() }) }

    private fun result(text: String, speakNow: Boolean) {
        show(wide = true) {
            title("NEXUS")
            body(text, scroll = true)
            row(
                button("Escuchar") { graph.speaker.speak(text) },
                button("Callar") { graph.speaker.stop() },
                button("Cerrar") { graph.speaker.stop(); idle() },
            )
        }
        if (speakNow) graph.speaker.speak(text)
    }

    fun working(step: String) {
        busy = true
        show(wide = true) {
            title("NEXUS está controlando el teléfono")
            body(step)
            row(stop())
        }
    }

    fun confirm(description: String, reason: String, answer: (Boolean) -> Unit) {
        busy = true
        show(wide = true) {
            title("¿Lo autorizas?")
            body("$description\n\nMotivo: $reason")
            row(
                button("Permitir esta vez", ACCENT) { answer(true) }.apply { filterTouchesWhenObscured = true },
                button("No") { answer(false) },
            )
            row(stop())
        }
    }

    private fun stop() = button("DETENER", DANGER) { graph.agent.stop("Detenido por ti") }

    fun remove() {
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
    }

    // --- Construcción de la vista ---

    private fun show(wide: Boolean, content: LinearLayout.() -> Unit) {
        remove()
        val view = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (wide) 14 else 4), dp(if (wide) 10 else 4), dp(if (wide) 14 else 4), dp(if (wide) 10 else 4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F2091222")); cornerRadius = dp(if (wide) 20 else 28).toFloat(); setStroke(dp(1), ACCENT)
            }
            content()
        }
        val params = WindowManager.LayoutParams(
            if (wide) minOf(service.resources.displayMetrics.widthPixels - dp(24), dp(420)) else WRAP_CONTENT, WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        ).apply { gravity = if (wide) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.TOP or Gravity.END; y = this@OverlayPanel.y; title = "NEXUS" }
        makeDraggable(view, params)
        wm.addView(view, params)
        root = view
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeDraggable(view: LinearLayout, params: WindowManager.LayoutParams) {
        var startY = 0f
        var origin = 0
        var moved = false
        val handler = View.OnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startY = e.rawY; origin = params.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val d = (e.rawY - startY).toInt()
                    if (abs(d) > dp(8)) moved = true
                    if (moved) {
                        params.y = (origin + d).coerceIn(0, service.resources.displayMetrics.heightPixels - dp(120))
                        y = params.y
                        runCatching { wm.updateViewLayout(view, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!moved) v.performClick(); true }
                else -> false
            }
        }
        // Se arrastra desde el título o desde la burbuja; los botones conservan su pulsación normal.
        view.getChildAt(0)?.setOnTouchListener(handler)
    }

    private fun LinearLayout.title(text: String) = addView(TextView(service).apply {
        this.text = text; setTextColor(ACCENT); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    })

    private fun LinearLayout.body(text: String, scroll: Boolean = false) {
        val t = TextView(service).apply { this.text = text; setTextColor(Color.WHITE); textSize = 15f; setPadding(0, dp(6), 0, dp(8)) }
        if (!scroll) { t.maxLines = 7; addView(t) } else addView(ScrollView(service).apply { addView(t) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(if (text.length > 280) 220 else 110)))
    }

    private fun LinearLayout.row(vararg buttons: View) = addView(LinearLayout(service).apply {
        buttons.forEach { addView(it, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }) }
    })

    private fun button(text: String, color: Int = Color.parseColor("#1B2A44"), onClick: () -> Unit) = TextView(service).apply {
        this.text = text
        gravity = Gravity.CENTER
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (color == ACCENT) Color.parseColor("#05080F") else Color.WHITE)
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }
        isClickable = true
        setOnClickListener { onClick() }
    }

    private companion object {
        val ACCENT = Color.parseColor("#1FE5D0")
        val DANGER = Color.parseColor("#D92D4A")
    }
}
