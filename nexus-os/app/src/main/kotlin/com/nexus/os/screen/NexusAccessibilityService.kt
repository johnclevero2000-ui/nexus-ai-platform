package com.nexus.os.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.nexus.os.core.agent.ScreenNode
import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Ojos y manos de NEXUS. No reacciona a los eventos del sistema: la pantalla solo se consulta cuando el usuario pide
 * algo, lo que además evita gastar batería.
 */
class NexusAccessibilityService : AccessibilityService() {
    private var scope: CoroutineScope? = null
    lateinit var overlay: OverlayPanel
        private set
    @Volatile private var refs: Map<Int, AccessibilityNodeInfo> = emptyMap()

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlay = OverlayPanel(this, graph)
        instance.value = this
        scope = MainScope().also { s ->
            // Dentro de NEXUS la burbuja sobra y taparía contenido.
            s.launch { combine(graph.settings.flow, graph.visible.isShown) { c, shown -> c.bubble && !shown }.distinctUntilChanged().collect(overlay::setBubbleEnabled) }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() { graph.agent.stop("Android interrumpió el servicio") }

    override fun onUnbind(intent: android.content.Intent?): Boolean { shutdown(); return super.onUnbind(intent) }
    override fun onDestroy() { shutdown(); super.onDestroy() }

    private fun shutdown() {
        if (instance.value !== this) return
        instance.value = null
        graph.agent.stop("El servicio de accesibilidad se desactivó")
        scope?.cancel()
        overlay.remove()
    }

    /** Con una tarea en marcha, bajar el volumen funciona como parada de emergencia física. */
    fun setEmergencyKey(enabled: Boolean) {
        serviceInfo = serviceInfo.apply {
            flags = if (enabled) flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            else flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || !graph.agent.state.value.running) return false
        if (event.action == KeyEvent.ACTION_DOWN) graph.agent.stop("Parada de emergencia con el botón de volumen")
        return true
    }

    /** Ventana de la aplicación visible, sin contar el teclado ni el panel de NEXUS. */
    private fun appRoot(): AccessibilityNodeInfo? {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.type == AccessibilityWindowInfo.TYPE_SYSTEM && it.isActive }
        return (apps.firstOrNull { it.isActive } ?: apps.firstOrNull { it.isFocused } ?: apps.firstOrNull())?.root ?: rootInActiveWindow
    }

    /** Mientras una aplicación se abre, Android puede no tener ventana todavía: se espera un poco antes de rendirse. */
    private suspend fun awaitRoot(): AccessibilityNodeInfo? {
        repeat(8) {
            // Android guarda copias de los elementos y puede servir la pantalla anterior. Decidir sobre ella sería peligroso.
            clearCache()
            appRoot()?.takeIf { it.childCount > 0 }?.let { return it }
            delay(400)
        }
        return appRoot()
    }

    suspend fun snapshot(includeOffscreen: Boolean = false): ScreenSnapshot? = withContext(Dispatchers.Default) {
        val root = awaitRoot() ?: return@withContext null
        val pkg = root.packageName?.toString() ?: return@withContext null
        if (pkg == packageName) {
            refs = emptyMap()
            return@withContext ScreenSnapshot(pkg, "NEXUS OS", listOf(ownScreen))
        }
        val reader = NodeReader(includeOffscreen).read(root)
        refs = reader.refs
        ScreenSnapshot(pkg, labelOf(pkg), reader.nodes)
    }

    /**
     * Zona de la ventana activa si no ocupa toda la pantalla (un aviso, pantalla dividida); null si la ocupa. Android no informa de lo que
     * se ve detrás de un aviso, así que la captura se recorta a esta zona para no leer ni enviar nada ajeno.
     */
    fun partialArea(): Rect? {
        val window = windows.firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: return null
        val b = Rect().also(window::getBoundsInScreen)
        val m = getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
        if (b.width() >= m.width() * 0.98 && b.height() >= m.height() * 0.85) return null
        // El borde transparente de un aviso también deja ver lo de atrás.
        val margin = (16 * resources.displayMetrics.density).toInt()
        return b.apply { inset(margin, margin); intersect(m) }
    }

    /** Todas las ventanas de aplicaciones a la vista: con pantalla dividida o un aviso encima, la captura las incluye a todas. */
    suspend fun allVisible(): List<ScreenSnapshot> = withContext(Dispatchers.Default) {
        clearCache()
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { w ->
            val root = w.root ?: return@mapNotNull null
            val pkg = root.packageName?.toString() ?: return@mapNotNull null
            ScreenSnapshot(pkg, labelOf(pkg), NodeReader().read(root).nodes)
        }
    }

    private fun labelOf(pkg: String) = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    fun click(id: Int): Boolean {
        val node = refs[id] ?: return false
        if (!node.refresh()) return false
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable || n.isCheckable) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            n = n.parent
        }
        return false
    }

    fun type(id: Int, text: String, submit: Boolean): Boolean {
        val node = refs[id] ?: return false
        if (!node.refresh() || node.isPassword) return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        if (!submit) return true
        node.refresh()
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    suspend fun scroll(down: Boolean): Boolean {
        if (refs.isEmpty()) snapshot()
        val box = Rect()
        val target = refs.values.filter { it.isScrollable }.maxByOrNull { it.getBoundsInScreen(box); box.width().toLong() * box.height() }
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (target?.performAction(action) == true) return true
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val (from, to) = if (down) 0.70f to 0.30f else 0.30f to 0.70f
        return gesture(Path().apply { moveTo(x, m.heightPixels * from); lineTo(x, m.heightPixels * to) }, 300)
    }

    /** Toque por coordenadas, solo para texto reconocido con OCR. Nunca sobre el propio panel. */
    suspend fun tapAt(x: Int, y: Int): Boolean {
        if (overlay.bounds()?.contains(x, y) == true) return false
        return gesture(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 60)
    }

    private suspend fun gesture(path: Path, millis: Long): Boolean = suspendCancellableCoroutine { c ->
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, millis)).build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { if (c.isActive) c.resume(true) }
            override fun onCancelled(d: GestureDescription?) { if (c.isActive) c.resume(false) }
        }, null)
        if (!sent && c.isActive) c.resume(false)
    }

    companion object {
        private val instance = MutableStateFlow<NexusAccessibilityService?>(null)
        val current: StateFlow<NexusAccessibilityService?> = instance.asStateFlow()

        /** La propia pantalla de NEXUS no se lee: contiene ajustes y conversaciones. */
        private val ownScreen = ScreenNode(1, "texto", "Estás en NEXUS. Abre la aplicación que necesites con open_app, search u open_url.", com.nexus.os.core.agent.Box(0, 0, 1, 1))

        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, NexusAccessibilityService::class.java)
            return Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
