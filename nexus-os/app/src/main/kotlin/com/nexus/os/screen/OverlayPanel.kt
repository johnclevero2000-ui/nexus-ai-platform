package com.nexus.os.screen

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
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
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.nexus.os.AppGraph
import com.nexus.os.MainActivity
import com.nexus.os.R
import com.nexus.os.assistant.AgentController
import com.nexus.os.assistant.AgentState
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.voice.VoiceActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Panel flotante. Usa la capa de accesibilidad, así que no necesita el permiso «mostrar sobre otras apps».
 * Durante una tarea siempre está visible con el botón DETENER. Todos sus métodos se llaman desde el hilo principal.
 */
class OverlayPanel(private val service: NexusAccessibilityService, private val graph: AppGraph) {
    private enum class Mode { NONE, BUBBLE, MENU, WORKING, CONFIRM, RESULT, TEACH, CHOICE }

    private val wm = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private var root: LinearLayout? = null
    private var mode = Mode.NONE
    private var bubble = false
    private var small = false
    private var y = dp(120)
    private var background: Job? = null
    private var pulse: ObjectAnimator? = null

    // Vistas que cambian en cada paso, sin volver a crear el panel.
    private var headline: TextView? = null
    private var detail: TextView? = null

    private fun dp(v: Int) = (v * density).toInt()

    fun bounds(): Rect? = root?.takeIf { it.isAttachedToWindow }?.let { v ->
        val p = IntArray(2).also(v::getLocationOnScreen)
        Rect(p[0], p[1], p[0] + v.width, p[1] + v.height)
    }

    /** Cambio imperceptible que obliga a Android a componer un fotograma nuevo. */
    fun redraw() { root?.let { it.alpha = if (it.alpha == 1f) 0.99f else 1f } }

    fun setBubbleEnabled(enabled: Boolean) {
        bubble = enabled
        // Si ya hay algo importante en pantalla (una tarea, un permiso, un resultado) no se toca.
        if (mode == Mode.NONE || mode == Mode.BUBBLE || mode == Mode.MENU) idle()
    }

    fun idle() {
        background?.cancel()
        small = false
        if (!bubble) return remove()
        show(Mode.BUBBLE) {
            addView(ImageView(service).apply {
                setImageResource(R.drawable.ic_logo)
                contentDescription = "Abrir panel de NEXUS"
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                setOnClickListener { menu() }
            })
            if (graph.settings.value.teachButton) addView(text("ENSEÑAR", 10f, TITLE).apply {
                gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD; isClickable = true
                setOnClickListener { graph.skills.offerTeaching(service) }
            }, LinearLayout.LayoutParams(dp(56), dp(40)))
        }
    }

    private fun menu() = show(Mode.MENU) {
        header("NEXUS", dot = false)
        row(button("Hablar", ACCENT) { idle(); launch(VoiceActivity::class.java) }, button("Leer") { readAloud() }, button("Resumir") { summarize() })
        row(button("Enseñar") { graph.skills.offerTeaching(service) }, button("Habilidades") { openSkills() })
        row(button("Abrir NEXUS") { idle(); launch(MainActivity::class.java) }, button("Cerrar") { idle() })
    }

    fun openSkills() { graph.goTo.value = com.nexus.os.ui.Page.SKILLS; idle(); launch(MainActivity::class.java) }

    private fun launch(activity: Class<*>) =
        service.startActivity(Intent(service, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))

    private fun readAloud() = run("Leyendo la pantalla…", { graph.pageReader.read() }) { true }
    private fun summarize() = run("Resumiendo con OpenUncensored…", { graph.pageReader.summarize() }) { graph.settings.value.speakReplies }

    private fun run(message: String, work: suspend () -> Result<String>, speak: () -> Boolean) {
        show(Mode.MENU) { header("NEXUS", dot = true); body(message); row(button("Cancelar") { idle() }) }
        background = graph.scope.launch(Dispatchers.Main) {
            val r = work()
            r.onSuccess { message(it); if (speak()) graph.speaker.speak(it) }.onFailure { message(it.message ?: "No se pudo completar") }
        }
    }

    /** Muestra un texto con opción de escucharlo. */
    fun message(text: String) = show(Mode.RESULT) {
        header("NEXUS", dot = false)
        body(text, scroll = true)
        row(button("Escuchar") { graph.speaker.speak(text) }, button("Callar") { graph.speaker.stop() }, button("Cerrar") { graph.speaker.stop(); idle() })
    }

    /** Pide autorización para aprender en una aplicación. Explica qué se registra y qué no antes de empezar. */
    fun consent(label: String, authorized: Boolean, start: () -> Unit) = show(Mode.CHOICE) {
        header("¿Aprender en $label?", dot = false)
        body("Se abrirá desde el principio. Registraré qué controles usas, el texto final de los campos y los desplazamientos, solo hasta que pulses FINALIZAR.\n\nNo registro contraseñas, códigos, datos bancarios ni conversaciones.").maxLines = 12
        row(button(if (authorized) "Empezar" else "Autorizar y empezar", ACCENT) { start() }.apply { filterTouchesWhenObscured = true }, button("Cancelar") { idle() })
    }

    private var teachLine: TextView? = null
    private var teachDetail: TextView? = null
    private var teachCandidate = false

    /** Indicador permanente de aprendizaje. Se puede mover, pero no ocultar. */
    fun teaching(s: com.nexus.os.skills.TeachState) {
        val candidate = s.candidate != null
        if (mode != Mode.TEACH || candidate != teachCandidate) {
            teachCandidate = candidate
            show(Mode.TEACH) {
                val top = LinearLayout(service).apply { gravity = Gravity.CENTER_VERTICAL }
                top.addView(dot(DANGER))
                teachLine = text("", 13f, Color.WHITE).also { it.typeface = Typeface.DEFAULT_BOLD; it.maxLines = 1; top.addView(it, LinearLayout.LayoutParams(0, dp(26), 1f)) }
                addView(top)
                teachDetail = text("", 12f, MIST).also { it.maxLines = 3; addView(it) }
                if (candidate) row(button("Autorizar", ACCENT) { graph.teacher.authorizeCandidate() }.apply { filterTouchesWhenObscured = true }, button("FINALIZAR", DANGER) { graph.teacher.finish() })
                else row(button("SEÑALAR") { graph.teacher.mark(service) }, button("Deshacer") { graph.teacher.undo() }, button("FINALIZAR", DANGER) { graph.teacher.finish() })
            }
        }
        teachLine?.text = if (s.paused != null) "EN PAUSA" else "${if (s.correcting) "ENSÉÑAME EL PASO" else "APRENDIENDO"} · ${s.count} ${if (s.count == 1) "paso" else "pasos"}"
        teachLine?.setTextColor(if (s.paused != null) WARNING else Color.WHITE)
        teachDetail?.text = s.paused?.let { "No registro nada: $it." } ?: s.hint.ifEmpty { s.last.ifEmpty { s.app } }
    }

    /** Pregunta con varias salidas. La última fila siempre permite detener la tarea. */
    fun choose(title: String, text: String, options: List<Pair<String, () -> Unit>>) = showOrStop(Mode.CHOICE) {
        header(title, dot = false)
        body(text)
        options.chunked(2).forEach { pair -> row(*pair.map { (label, action) -> button(label, if (label == options[0].first) ACCENT else IDLE) { action() } }.toTypedArray()) }
        // En gris: dos botones rojos iguales se confunden.
        row(button("DETENER", IDLE) { graph.agent.stop("Detenido por ti") })
    }

    fun working(state: AgentState) {
        background?.cancel()
        showOrStop(Mode.WORKING) {
            if (small) {
                val line = LinearLayout(service).apply { gravity = Gravity.CENTER_VERTICAL }
                line.addView(dot())
                headline = text("", 13f, Color.WHITE).also { line.addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); it.maxLines = 1 }
                line.addView(button("Ver") { small = false; working(graph.agent.state.value) }, LinearLayout.LayoutParams(dp(64), dp(48)))
                line.addView(stop(), LinearLayout.LayoutParams(dp(110), dp(48)).apply { marginStart = dp(6) })
                addView(line)
                detail = null
            } else {
                header("Controlando el teléfono", dot = true)
                headline = text("", 12f, MIST).also { addView(it) }
                detail = body("")
                if (state.pausable) row(button("Reducir") { small = true; working(graph.agent.state.value) }, button("PAUSAR") { graph.skills.pause() }, stop())
                else row(button("Reducir") { small = true; working(graph.agent.state.value) }, stop())
            }
            fill(state)
        }
    }

    /** Actualiza el paso en curso. No interrumpe una pregunta de permiso. */
    fun step(state: AgentState) { if (mode == Mode.WORKING) fill(state) }

    private fun fill(state: AgentState) {
        val stage = state.plan.getOrNull(state.stage - 1)
        val now = state.steps.lastOrNull() ?: "Preparando: ${state.task}"
        if (small) { headline?.text = now; return }
        headline?.text = when {
            stage != null -> "Etapa ${state.stage} de ${state.plan.size}: $stage"
            state.steps.isNotEmpty() -> "Paso ${state.steps.size}"
            else -> "Empezando"
        } + if (state.alert) "  ·  ⚠ texto sospechoso" else ""
        headline?.setTextColor(if (state.alert) WARNING else MIST)
        detail?.text = now
    }

    /** Si no se puede preguntar, la respuesta es no. */
    fun confirm(description: String, reason: String, answer: (Boolean) -> Unit) { if (!askConfirm(description, reason, answer)) answer(false) }

    private fun askConfirm(description: String, reason: String, answer: (Boolean) -> Unit) = tryShow(Mode.CONFIRM) {
        header("¿Lo autorizas?", dot = false)
        body(description).apply { typeface = Typeface.DEFAULT_BOLD }
        addView(text("Motivo: $reason", 13f, MIST).apply { setPadding(0, 0, 0, dp(6)) })
        row(button("Permitir esta vez", ACCENT) { answer(true) }.apply { filterTouchesWhenObscured = true }, button("No") { answer(false) })
        row(stop())
    }

    /** Enseña el resultado un momento y vuelve a la burbuja. Si hace falta el usuario, se queda hasta que lo cierre. */
    fun finished(result: AgentResult) {
        val text = AgentController.text(result)
        show(Mode.RESULT) {
            header(if (result is AgentResult.Completed) "Tarea terminada" else if (result is AgentResult.NeedsUser) "Necesito tu ayuda" else "Tarea detenida", dot = false)
            body(text)
            row(button("Abrir NEXUS") { idle(); launch(MainActivity::class.java) }, button("Cerrar") { idle() })
        }
        // Dentro de NEXUS el resultado ya queda en la conversación o en el historial: el aviso no debe quedarse tapando.
        if (result !is AgentResult.NeedsUser || graph.visible.isShown.value) background = graph.scope.launch(Dispatchers.Main) { delay(7_000); if (mode == Mode.RESULT) { background = null; idle() } }
    }

    /** NEXUS acaba de ponerse delante: el resultado ya se ve dentro, y su aviso taparía los botones de arriba. */
    fun opened() { if (mode == Mode.RESULT) idle() }

    private fun stop() = button("DETENER", DANGER) { graph.agent.stop("Detenido por ti") }

    fun remove() {
        pulse?.cancel(); pulse = null
        headline = null; detail = null; teachLine = null; teachDetail = null
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        mode = Mode.NONE
    }

    // --- Construcción de la vista ---

    private fun show(next: Mode, content: LinearLayout.() -> Unit) { tryShow(next, content) }

    /** Una tarea solo sigue si su botón DETENER está a la vista. */
    private fun showOrStop(next: Mode, content: LinearLayout.() -> Unit) { if (!tryShow(next, content)) graph.agent.stop("No se pudo mostrar el botón DETENER") }

    /** Falso si no se pudo mostrar. */
    private fun tryShow(next: Mode, content: LinearLayout.() -> Unit): Boolean {
        val animate = mode != next
        remove()
        mode = next
        val wide = next != Mode.BUBBLE
        val view = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (wide) 16 else 4), dp(if (wide) 12 else 4), dp(if (wide) 16 else 4), dp(if (wide) 12 else 4))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#F2180F11"), Color.parseColor("#F2050505"))).apply {
                cornerRadius = dp(if (wide) 24 else 28).toFloat()
                setStroke(dp(1), if (next == Mode.CONFIRM || next == Mode.CHOICE) WARNING else if (next == Mode.TEACH) DANGER else Color.parseColor("#80FF5361"))
            }
            elevation = dp(8).toFloat()
            content()
        }
        val params = WindowManager.LayoutParams(
            if (wide) minOf(service.resources.displayMetrics.widthPixels - dp(20), dp(440)) else WRAP_CONTENT, WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        ).apply { gravity = if (wide) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.TOP or Gravity.END; y = this@OverlayPanel.y; title = "NEXUS" }
        makeDraggable(view, params)
        // Si Android está desconectando el servicio, ya no admite ventanas: no se muestra nada y la app sigue.
        if (runCatching { wm.addView(view, params) }.isFailure) { remove(); return false }
        root = view
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            view.alpha = 0f; view.scaleX = 0.94f; view.scaleY = 0.94f
            view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(DecelerateInterpolator()).start()
        }
        return true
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

    private fun LinearLayout.header(title: String, dot: Boolean) = addView(LinearLayout(service).apply {
        gravity = Gravity.CENTER_VERTICAL
        if (dot) addView(dot())
        addView(text(title, 13f, TITLE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    })

    /** Punto que late mientras hay actividad. */
    private fun dot(color: Int = ACCENT) = View(service).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) }
        if (ValueAnimator.areAnimatorsEnabled()) pulse = ObjectAnimator.ofFloat(this, View.ALPHA, 1f, 0.25f).apply { duration = 700; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start() }
    }

    private fun text(value: String, size: Float, color: Int) = TextView(service).apply { text = value; textSize = size; setTextColor(color) }

    private fun LinearLayout.body(value: String, scroll: Boolean = false): TextView {
        val t = text(value, 15f, Color.WHITE).apply { setPadding(0, dp(6), 0, dp(8)) }
        if (!scroll) { t.maxLines = 7; addView(t) } else addView(ScrollView(service).apply { addView(t) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(if (value.length > 280) 220 else 110)))
        return t
    }

    private fun LinearLayout.row(vararg buttons: View) = addView(LinearLayout(service).apply {
        buttons.forEach { addView(it, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }) }
    })

    private fun button(label: String, color: Int = IDLE, onClick: () -> Unit) = text(label, 14f, Color.WHITE).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(16).toFloat() }
        isClickable = true
        setOnClickListener { onClick() }
    }

    private companion object {
        val ACCENT = Color.parseColor("#D81630")
        val TITLE = Color.parseColor("#FF5361")
        val IDLE = Color.parseColor("#2A2A2E")
        val DANGER = Color.parseColor("#D81630")
        val WARNING = Color.parseColor("#FFC66D")
        val MIST = Color.parseColor("#B5B5BC")
    }
}
