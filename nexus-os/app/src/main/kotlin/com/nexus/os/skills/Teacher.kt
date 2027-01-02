package com.nexus.os.skills

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.nexus.os.assistant.SessionNotice
import com.nexus.os.core.agent.Box
import com.nexus.os.core.agent.ScreenNode
import com.nexus.os.core.skill.DemoRecorder
import com.nexus.os.core.skill.LearningPolicy
import com.nexus.os.core.skill.Recording
import com.nexus.os.core.skill.StepKind
import com.nexus.os.data.EventLog
import com.nexus.os.data.SettingsStore
import com.nexus.os.screen.CaptureService
import com.nexus.os.screen.NexusAccessibilityService
import com.nexus.os.screen.NodeReader
import com.nexus.os.screen.ScreenReader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TeachState(
    val active: Boolean = false,
    val app: String = "",
    val count: Int = 0,
    val last: String = "",
    /** Motivo por el que ahora mismo no se registra nada. */
    val paused: String? = null,
    /** Aplicación a la vista que todavía no está autorizada, para poder autorizarla sin salir. */
    val candidate: Pair<String, String>? = null,
    val hint: String = "",
    val correcting: Boolean = false,
)

/**
 * Modo ENSEÑAR. Solo funciona mientras el usuario lo mantiene encendido, con el indicador a la vista, y solo atiende a las aplicaciones que
 * autorizó una por una. El filtro por aplicación es lo primero que se mira: de las demás no se lee ni el contenido del aviso.
 */
class Teacher(private val context: Context, private val scope: CoroutineScope, private val screen: ScreenReader, private val settings: SettingsStore, private val log: EventLog, private val notice: SessionNotice) {
    private val _state = MutableStateFlow(TeachState())
    val state: StateFlow<TeachState> = _state.asStateFlow()
    @Volatile private var recorder: DemoRecorder? = null
    private var done: CompletableDeferred<Boolean>? = null
    private var dirtyAt = 0L
    private var firstDirtyAt = 0L
    private var ignoreClicksUntil = 0L
    private var scrollIndex = -1
    /** El campo con el cursor y lo que tenía al llegar a él. */
    private var watched: Pair<String, String>? = null

    fun policy() = LearningPolicy(screen.detector(), context.packageName)

    /**
     * Observa hasta que el usuario pulse FINALIZAR. Null si lo canceló. Con [values] se corrige una habilidad en la aplicación que
     * ya está abierta; sin ellos, se empieza por [open], que la abre desde su pantalla principal.
     */
    suspend fun record(service: NexusAccessibilityService, pkg: String, label: String, values: Map<String, String>? = null, open: () -> Boolean = { true }): Result<Recording?> = withContext(Dispatchers.Main) {
        if (_state.value.active) return@withContext Result.failure(IllegalStateException("Ya hay una demostración en marcha."))
        val r = DemoRecorder(screen.detector(), policy(), values.orEmpty())
        r.allow(pkg, label)?.let { return@withContext Result.failure(IllegalStateException("No puedo aprender en $label: $it.")) }
        settings.value.learnApps.filter { it != pkg }.forEach { p -> r.allow(p, labelOf(p)) }
        val end = CompletableDeferred<Boolean>().also { done = it }
        _state.value = TeachState(active = true, app = label, correcting = values != null)
        recorder = r
        scrollIndex = -1; watched = null
        log.add(EventLog.SKILL, "Demostración iniciada en $label")
        try {
            notice.teaching(label)
            service.setTeaching(true)
            service.pointer.hide()
            service.setEmergencyKey(true)
            service.overlay.teaching(_state.value)
            if (values == null) { check(open()) { "Android no permitió abrir $label" }; r.begin(pkg) } else r.resume(pkg)
            touch()
            coroutineScope {
                val watcher = launch { watch(service, r) }
                val keep = end.await()
                watcher.cancel()
                if (!keep) Result.success(null) else r.finish().let { if (it.steps.any { p -> p.kind != StepKind.OPEN_APP }) Result.success(it) else Result.failure(IllegalStateException("No registré ninguna acción.")) }
            }
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } finally {
            withContext(NonCancellable) {
                recorder = null; done = null
                notice.hideTeaching()
                service.pointer.cancelPick()
                runCatching { service.setTeaching(false); if (values == null) service.setEmergencyKey(false) }
                _state.value = TeachState()
                log.add(EventLog.SKILL, "Demostración terminada en $label")
            }
        }
    }

    fun finish() { done?.complete(true) }
    fun cancel() { done?.complete(false) }

    fun undo() { recorder?.let { it.undo(); show() } }

    /** El usuario autoriza la aplicación que tiene delante, durante la propia demostración. */
    fun authorizeCandidate() {
        val (pkg, label) = _state.value.candidate ?: return
        val problem = recorder?.allow(pkg, label)
        if (problem == null) { settings.update { it.copy(learnApps = it.learnApps + pkg) }; recorder?.window(pkg, ""); touch() }
        _state.value = _state.value.copy(candidate = null, paused = problem?.let { "$label $it" })
        refresh()
    }

    /** SEÑALAR: para aplicaciones que no informan de sus toques. NEXUS recibe el toque, reconoce el elemento y lo pulsa por el usuario. */
    fun mark(service: NexusAccessibilityService) {
        val r = recorder ?: return
        service.pointer.pick { x, y ->
            scope.launch(Dispatchers.Main) {
                // El velo de color ya se quitó, pero la captura puede tardar un momento en enterarse.
                delay(300)
                screen.newTask()
                var s = screen.observe()
                // Donde la accesibilidad no ve nada hace falta el OCR, y la primera captura puede no estar lista.
                for (i in 1..3) { if (s == null || CaptureService.current.value == null || s.nodes.any { it.contains(x, y) && it.label.isNotEmpty() }) break; delay(500); s = screen.observe() }
                val seen = s
                if (seen == null || !r.isAllowed(seen.packageName) || screen.detector().blockedScreen(seen) != null || service.overlay.bounds()?.contains(x, y) == true) { hint("Ahí no puedo señalar."); return@launch }
                r.screen(seen, service.keyboardVisible())
                val node = seen.nodes.filter { !it.password && (it.clickable || it.editable) && it.contains(x, y) }
                    .minByOrNull { (it.box.right - it.box.left).toLong() * (it.box.bottom - it.box.top) }
                    // Algo que cubre casi toda la pantalla no identifica nada.
                    ?.takeIf { (it.box.right - it.box.left).toLong() * (it.box.bottom - it.box.top) < seen.width.toLong() * seen.height * 6 / 10 }
                    ?: ScreenNode(0, "zona", "", Box(x - 24, y - 24, x + 24, y + 24), clickable = true, ocr = true)
                ignoreClicksUntil = System.currentTimeMillis() + 1_500
                if (!r.click(seen.packageName, node, marked = true)) { hint("Ahora no estoy registrando."); return@launch }
                val ok = if (node.ocr) service.tapAt(x, y) else service.click(node.id)
                if (!ok) { r.undo(); hint("Ese elemento no respondió.") } else hint("")
                touch()
                log.add(EventLog.SKILL, "Señalado: ${r.lastStep().orEmpty()}" + if (seen.fromOcr) " (leído con OCR)" else "")
                show()
            }
        }
    }

    private fun ScreenNode.contains(x: Int, y: Int) = x in box.left..box.right && y in box.top..box.bottom

    /** Lo llama el servicio de accesibilidad con cada aviso de Android. Fuera de una demostración no hace nada. */
    fun onEvent(e: AccessibilityEvent) {
        val r = recorder ?: return
        val pkg = e.packageName?.toString() ?: return
        if (!r.isAllowed(pkg)) return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> { touch(); return }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> { touch(); val c = e.className?.toString().orEmpty(); if (isScreen(pkg, c)) r.window(pkg, c) else return }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> { touch(); if (System.currentTimeMillis() < ignoreClicksUntil || e.isPassword) return; r.click(pkg, node(e)) }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                touch()
                // Un cambio de texto solo cuenta si el usuario está en ese campo; muchas aplicaciones los modifican solas.
                if (e.isPassword) return
                val source = e.source
                if (com.nexus.os.BuildConfig.DEBUG) android.util.Log.i("NEXUS-DEMO", "texto en $pkg: ${source?.viewIdResourceName}, foco ${source?.isFocused}, editable ${source?.isEditable}, ${e.text.joinToString("").length} letras")
                if (source == null || !source.isFocused) { if (source?.isPassword != true) r.late(pkg, e.text.joinToString("")); return }
                if (source.isPassword || !source.isEditable) return
                r.text(pkg, NodeReader().single(source), if (source.isShowingHintText) "" else e.text.joinToString("").ifEmpty { source.text?.toString().orEmpty() })
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> scrolled(e, r, pkg)
            else -> return
        }
        show()
    }

    private fun scrolled(e: AccessibilityEvent, r: DemoRecorder, pkg: String) {
        val b = Rect().also { e.source?.getBoundsInScreen(it) }
        val dy = e.scrollDeltaY
        if (dy != 0 && dy != -1 && b.height() > 0) { r.scroll(pkg, dy > 0, kotlin.math.abs(dy).toDouble() / b.height()); return }
        // Las listas antiguas solo dicen cuál es el primer elemento visible.
        val i = e.fromIndex
        if (i >= 0 && e.itemCount > 0) {
            if (scrollIndex >= 0 && i != scrollIndex) r.scroll(pkg, i > scrollIndex, kotlin.math.abs(i - scrollIndex).toDouble() / maxOf(1, e.toIndex - i + 1))
            scrollIndex = i
        }
    }

    private fun node(e: AccessibilityEvent): ScreenNode {
        val source: AccessibilityNodeInfo? = e.source
        val fromTree = source?.let { NodeReader().single(it) }
        if (fromTree != null && (fromTree.label.isNotEmpty() || fromTree.viewId.isNotEmpty() || fromTree.editable)) return fromTree
        // La ventana ya se cerró: queda lo que dice el propio aviso.
        val label = (e.contentDescription?.toString() ?: e.text.joinToString(" · ")).trim()
        val c = e.className?.toString().orEmpty()
        val role = when { c.endsWith("ImageButton") || c.endsWith("ImageView") -> "boton-imagen"; c.contains("Button") -> "boton"; else -> "elemento" }
        return (fromTree ?: ScreenNode(0, role, "", Box(0, 0, 0, 0), clickable = true)).copy(label = label)
    }

    /** Solo cuentan las pantallas y los diálogos, no los menús ni las sugerencias que aparecen mientras se escribe. */
    private fun isScreen(pkg: String, c: String) = c.contains("Dialog") || runCatching { context.packageManager.getActivityInfo(ComponentName(pkg, c), PackageManager.ComponentInfoFlags.of(0)) }.isSuccess

    private fun touch() { val t = System.currentTimeMillis(); if (dirtyAt == 0L) firstDirtyAt = t; dirtyAt = t }

    private suspend fun watch(service: NexusAccessibilityService, r: DemoRecorder) {
        while (true) {
            delay(250)
            val here = withContext(Dispatchers.Default) { service.activeApp() }
            val outside = here != null && !r.isAllowed(here.first) && here.first != context.packageName
            if (outside) {
                val problem = policy().blocked(here!!.first, here.second)
                val home = here.first.contains("launcher") || here.first == "com.android.systemui"
                update { it.copy(paused = if (home) "vuelve a una aplicación autorizada" else problem?.let { p -> "${here.second} $p" } ?: "${here.second} no está autorizada", candidate = if (home || problem != null) null else here) }
                continue
            }
            val at = withContext(Dispatchers.Default) { service.focusedField() }
            if (at == null) watched = null else { val (app, field, text) = at; val id = "$app/${field.viewId}/${field.hint}"
                if (r.typing) r.refresh(app, field, text)
                // Algunas versiones de Chrome no avisan de cada letra: si el campo donde está el cursor cambió con el teclado abierto, lo escribió la persona.
                else if (watched?.first == id && watched?.second != text && text.isNotBlank() && !r.isTyped && r.isAllowed(app) && withContext(Dispatchers.Default) { service.keyboardVisible() }) r.text(app, field, text)
                if (watched?.first != id || r.isTyped) watched = id to text; show() }
            val t = System.currentTimeMillis()
            // La pantalla se lee cuando se queda quieta, o cada dos segundos si no para de moverse.
            if (dirtyAt != 0L && (t - dirtyAt > 450 || t - firstDirtyAt > 2_000)) {
                dirtyAt = 0L
                val s = service.snapshot() ?: continue
                val odd = r.screen(s, service.keyboardVisible())
                show(if (odd) "La pantalla cambió sin que Android informara de un toque. Si tocaste algo, vuelve atrás y repítelo con SEÑALAR." else null)
            } else if (_state.value.candidate != null || _state.value.paused != r.paused) show()
        }
    }

    private fun hint(text: String) { show(text) }

    private fun show(hint: String? = null) {
        val r = recorder ?: return
        update { it.copy(count = r.size, last = r.lastStep().orEmpty(), paused = r.paused, candidate = null, hint = hint ?: if (r.size != it.count) "" else it.hint) }
    }

    private fun update(change: (TeachState) -> TeachState) {
        val before = _state.value
        val after = change(before)
        if (after != before) { _state.value = after; refresh() }
    }

    private fun refresh() { if (_state.value.active) NexusAccessibilityService.current.value?.overlay?.teaching(_state.value) }
    private fun labelOf(pkg: String) = runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
}
