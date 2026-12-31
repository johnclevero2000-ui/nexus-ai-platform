package com.nexus.os.screen

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.nexus.os.core.agent.Box

/**
 * Cursor de NEXUS: resalta el objetivo antes de actuar y marca cada toque. No recibe toques ni tapa los de otras aplicaciones, salvo
 * en [pick], cuando el usuario elige señalar un elemento. Todos los métodos se llaman desde el hilo principal.
 */
class PointerOverlay(private val service: NexusAccessibilityService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private var view: PointerView? = null
    private var picker: View? = null

    fun target(b: Box) {
        main.removeCallbacksAndMessages(null)
        val v = view ?: PointerView(service).also { if (runCatching { wm.addView(it, params(touchable = false)) }.isFailure) return; view = it }
        v.box = RectF(b.left - 4 * density, b.top - 4 * density, b.right + 4 * density, b.bottom + 4 * density)
        v.x0 = b.centerX.toFloat(); v.y0 = b.centerY.toFloat(); v.marking = false
        v.invalidate()
    }

    /** Marca el toque un momento y deja solo el cursor. */
    fun pressed() {
        val v = view ?: return
        v.marking = true; v.invalidate()
        main.postDelayed({ v.box = null; v.marking = false; v.invalidate() }, 450)
    }

    /** Verdadero si estaba a la vista. */
    fun hide(): Boolean {
        main.removeCallbacksAndMessages(null)
        val v = view ?: return false
        view = null
        runCatching { wm.removeViewImmediate(v) }
        return true
    }

    /** El siguiente toque lo recibe NEXUS en lugar de la aplicación, para saber qué elemento se quiere usar. */
    @SuppressLint("ClickableViewAccessibility")
    fun pick(onPick: (Int, Int) -> Unit) {
        cancelPick()
        val v = object : View(service) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 18 * density; textAlign = Paint.Align.CENTER }
            private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F2050505") }
            override fun onDraw(c: Canvas) {
                c.drawColor(Color.parseColor("#33FF5361"))
                val y = height - 90 * density
                c.drawRoundRect(RectF(width / 2f - 165 * density, y - 30 * density, width / 2f + 165 * density, y + 18 * density), 24 * density, 24 * density, back)
                c.drawText("Toca el elemento que quieres usar", width / 2f, y, paint)
            }
        }
        v.contentDescription = "Toca el elemento que quieres usar"
        v.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) { cancelPick(); onPick(e.rawX.toInt(), e.rawY.toInt()) }
            true
        }
        if (runCatching { wm.addView(v, params(touchable = true)) }.isSuccess) picker = v
    }

    fun cancelPick() { picker?.let { runCatching { wm.removeViewImmediate(it) } }; picker = null }
    fun remove() { hide(); cancelPick() }

    private fun params(touchable: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS; title = "NEXUS cursor" }

    private class PointerView(context: Context) : View(context) {
        var box: RectF? = null
        var x0 = 0f
        var y0 = 0f
        var marking = false
        private val d = resources.displayMetrics.density
        private val place = IntArray(2)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; color = Color.parseColor("#FF5361") }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33FF5361") }
        private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }

        override fun onDraw(c: Canvas) {
            // Las posiciones son de la pantalla; la vista puede no empezar en su esquina.
            getLocationOnScreen(place)
            c.translate(-place[0].toFloat(), -place[1].toFloat())
            box?.let { c.drawRoundRect(it, 12 * d, 12 * d, fill); c.drawRoundRect(it, 12 * d, 12 * d, stroke) }
            if (marking) c.drawCircle(x0, y0, 30 * d, fill)
            c.drawCircle(x0, y0, (if (marking) 20 else 11) * d, stroke)
            c.drawCircle(x0, y0, 4 * d, core)
        }
    }
}
