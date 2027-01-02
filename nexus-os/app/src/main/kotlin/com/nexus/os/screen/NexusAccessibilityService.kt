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
 * Ojos y manos de NEXUS. La pantalla solo se consulta cuando el usuario pide algo. Los avisos de lo que hace el usuario se ignoran
 * siempre, salvo mientras dura una demostración que él inició con ENSEÑAR.
 */
class NexusAccessibilityService : AccessibilityService() {
    private var scope: CoroutineScope? = null
    lateinit var overlay: OverlayPanel
        private set
    lateinit var pointer: PointerOverlay
        private set
    @Volatile private var refs: Map<Int, AccessibilityNodeInfo> = emptyMap()

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlay = OverlayPanel(this, graph)
        pointer = PointerOverlay(this)
        instance.value = this
        scope = MainScope().also { s ->
            // Dentro de NEXUS la burbuja sobra y taparía contenido.
            s.launch { combine(graph.settings.flow, graph.visible.isShown) { c, shown -> (c.bubble && !shown) to c.teachButton }.distinctUntilChanged().collect { overlay.setBubbleEnabled(it.first) } }
            s.launch { graph.visible.isShown.collect { if (it) overlay.opened() } }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { if (event != null) graph.teacher.onEvent(event) }

    /** Los tipos de aviso que hacen falta para aprender se piden solo mientras dura la demostración. */
    fun setTeaching(on: Boolean) {
        serviceInfo = serviceInfo.apply {
            eventTypes = if (on) AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            else AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            notificationTimeout = if (on) 0 else 200
        }
    }

    /** Aplicación que está a la vista, sin leer su contenido. */
    fun activeApp(): Pair<String, String>? = appRoot()?.packageName?.toString()?.let { it to labelOf(it) }
    /** Campo en el que se está escribiendo y su texto, sin lo que la aplicación haya completado sola. Null si es una contraseña. */
    fun focusedField(): Triple<String, ScreenNode, String>? {
        val n = appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable && !it.isPassword && !it.isShowingHintText } ?: return null
        val text = n.text?.toString().orEmpty()
        // El autocompletado aparece seleccionado al final del texto.
        val typed = if (n.textSelectionStart in 1 until text.length && n.textSelectionEnd == text.length) text.take(n.textSelectionStart) else text
        return Triple(n.packageName?.toString() ?: return null, NodeReader().single(n), typed)
    }

    fun keyboardVisible() = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    override fun onInterrupt() { graph.agent.stop("Android interrumpió el servicio"); graph.teacher.cancel() }

    override fun onUnbind(intent: android.content.Intent?): Boolean { shutdown(); return super.onUnbind(intent) }
    override fun onDestroy() { shutdown(); super.onDestroy() }

    private fun shutdown() {
        if (instance.value !== this) return
        instance.value = null
        graph.agent.stop("El servicio de accesibilidad se desactivó")
        graph.teacher.cancel()
        scope?.cancel()
        overlay.remove()
        pointer.remove()
    }

    /** Con una tarea en marcha, bajar el volumen funciona como parada de emergencia física. */
    fun setEmergencyKey(enabled: Boolean) {
        serviceInfo = serviceInfo.apply {
            flags = if (enabled) flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            else flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || !graph.agent.state.value.running && !graph.teacher.state.value.active) return false
        if (event.action == KeyEvent.ACTION_DOWN) { graph.agent.stop("Parada de emergencia con el botón de volumen"); graph.teacher.cancel() }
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
        val m = getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
        ScreenSnapshot(pkg, labelOf(pkg), reader.nodes, width = m.width(), height = m.height())
    }

    /**
     * Zona de la ventana activa. Si ocupa toda la pantalla, sin la barra de estado: su reloj y, desde Android 15, el contador de la captura
     * cambian solos y harían parecer distinta una pantalla igual. Null si no hay nada que recortar. Android no informa de lo que
     * se ve detrás de un aviso, así que la captura se recorta a esta zona para no leer ni enviar nada ajeno.
     */
    fun captureArea(): Rect? {
        val window = windows.firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: return null
        val b = Rect().also(window::getBoundsInScreen)
        val m = getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
        if (b.width() >= m.width() * 0.98 && b.height() >= m.height() * 0.85) return statusBar(m)?.let { Rect(m.left, it, m.right, m.bottom) }
        // El borde transparente de un aviso también deja ver lo de atrás.
        val margin = (16 * resources.displayMetrics.density).toInt()
        return b.apply { inset(margin, margin); intersect(m) }
    }

    /** Borde inferior de la barra de estado, si está a la vista. */
    private fun statusBar(screen: Rect): Int? = windows.filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }.map { w -> Rect().also(w::getBoundsInScreen) }
        .firstOrNull { it.top == screen.top && it.width() >= screen.width() * 0.9 && it.height() in 1..screen.height() / 10 }?.bottom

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

    suspend fun click(id: Int): Boolean {
        val node = refs[id] ?: return false
        if (!node.refresh()) return false
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable || n.isCheckable) {
                finger(n)?.let { (x, y) -> if (tapAt(x, y)) return true }
                return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            n = n.parent
        }
        return false
    }

    /**
     * Muchos menús y botones de páginas web solo responden a un toque de verdad, no a la orden de accesibilidad. Devuelve dónde tocar,
     * o null si no es una página o si en ese punto hay otra cosa: entonces se usa la orden, que no puede equivocarse de elemento.
     */
    private fun finger(n: AccessibilityNodeInfo): Pair<Int, Int>? {
        if (n.extras.getCharSequence("AccessibilityNodeInfo.chromeRole")?.toString() == "link") return null
        val parents = generateSequence(n.parent) { it.parent }.take(60).toList()
        val page = parents.firstOrNull { it.className == "android.webkit.WebView" } ?: return null
        val b = Rect().also(n::getBoundsInScreen); val w = Rect().also(page::getBoundsInScreen)
        if (!b.intersect(w) || b.width() < 8 || b.height() < 8) return null
        val x = b.centerX(); val y = b.centerY()
        if (overlay.bounds()?.contains(x, y) == true) return null
        val r = Rect()
        // El teclado, un aviso o una barra encima.
        val own = n.windowId
        if (windows.any { it.id != own && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && (windows.firstOrNull { o -> o.id == own }?.layer ?: 0) < it.layer && r.also(it::getBoundsInScreen).contains(x, y) }) return null
        val other = refs.values.any { o -> o != n && o.isClickable && o !in parents && r.also(o::getBoundsInScreen).contains(x, y) }
        return if (other) null else x to y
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
