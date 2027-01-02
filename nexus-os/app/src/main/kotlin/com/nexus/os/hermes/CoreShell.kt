package com.nexus.os.hermes

import com.nexus.os.core.hermes.ShellHints
import com.nexus.os.core.safety.Redactor
import com.nexus.os.data.EventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShellLine(val id: Long, val folder: String, val text: String, val output: String = "", val exit: Int? = null, val running: Boolean = true, val cut: Boolean = false, val hint: String = "")
data class ShellState(val folder: String = HOME, val lines: List<ShellLine> = emptyList()) { val running get() = lines.lastOrNull()?.running == true; companion object { const val HOME = "/root/trabajo" } }

/** La terminal del usuario en el Debian del motor. Solo ejecuta lo que él escribe y confirma. La orden sigue viva aunque cambie de pantalla. */
class CoreShell(private val box: CoreBox, private val scope: CoroutineScope, private val settings: CoreSettings, private val log: EventLog) {
    private val state = MutableStateFlow(ShellState()); val live: StateFlow<ShellState> = state.asStateFlow()

    fun clear() = state.update { if (it.running) it else it.copy(lines = emptyList()) }
    private fun line(id: Long, f: (ShellLine) -> ShellLine) = state.update { s -> s.copy(lines = s.lines.map { if (it.id == id) f(it) else it }) }

    fun run(text: String) { val t = text.trim().take(8_000); if (t.isEmpty() || state.value.running) return; val id = System.currentTimeMillis(); settings.history = settings.history.filterNot { it == t } + t.takeUnless(Redactor::hasSecret).orEmpty()
        state.update { it.copy(lines = it.lines.takeLast(19) + ShellLine(id, it.folder, t)) }; log.add(EventLog.TERMINAL, "Terminal del motor: ${Redactor.redact(t).take(200)}")
        scope.launch(Dispatchers.Default) { try { box.place(); box.order(id, state.value.folder, t); follow(id) } catch (e: CancellationException) { throw e } catch (e: Exception) { line(id) { it.copy(running = false, output = (it.output + "\n" + e.message).trim(), exit = -1) } } } }

    private suspend fun follow(id: Long) { var all = ByteArray(0); var wait = 400L
        while (true) { val p = box.output(id, all.size.toLong()); all += p.bytes; if (p.bytes.isNotEmpty()) { wait = 400; val shown = all.decodeToString().replace(ANSI, "").replace(PROOT, "").replace("\r\n", "\n").let { if (it.length > 60_000) "…" + it.takeLast(60_000) else it }; line(id) { it.copy(output = shown) } } else wait = minOf(2_500, wait + 300)
            if (!p.alive && p.bytes.isEmpty()) { state.update { s -> s.copy(folder = p.folder.takeIf { it.startsWith("/") } ?: s.folder, lines = s.lines.map { if (it.id == id) it.copy(running = false, exit = p.exit, hint = if (it.cut || p.exit == 0) "" else ShellHints.of(it.output, p.exit)) else it }) }; return }
            if (all.size > 3_000_000) { box.cut(id); line(id) { it.copy(running = false, cut = true, output = it.output + "\n(Se detuvo: escribía sin parar)") }; return }
            if (p.bytes.size < 24_000) delay(wait) } }

    fun cut() { val l = state.value.lines.lastOrNull()?.takeIf { it.running } ?: return; line(l.id) { it.copy(cut = true) }; scope.launch(Dispatchers.Default) { runCatching { box.cut(l.id) } } }
    private companion object { val PROOT = Regex("(?m)^proot info: .*\\n?"); val ANSI = Regex("\u001B\\[[0-9;?]*[a-zA-Z]|\u001B\\][^\u0007]*\u0007") }
}
