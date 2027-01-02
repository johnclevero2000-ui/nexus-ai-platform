package com.nexus.os.hermes

import com.nexus.os.assistant.AgentController
import com.nexus.os.assistant.CommandExecutor
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.agent.ScreenSerializer
import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.hermes.PhoneTool
import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.safety.Redactor
import com.nexus.os.research.SearchProvider
import com.nexus.os.research.WebReader
import com.nexus.os.screen.ScreenReader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime

/** Lo que el motor puede pedirle al teléfono. Cada función usa las mismas piezas y protecciones que el resto de NEXUS: aquí no hay atajos. */
class CoreTools(private val commands: CommandExecutor, private val agent: AgentController, private val screen: ScreenReader, private val reader: WebReader, private val search: SearchProvider) {
    val all: List<PhoneTool> = listOf(
        PhoneTool("phone_open", "Abre una aplicación del teléfono por su nombre.", mapOf("app" to "Nombre, p. ej. Reloj")) { a -> run(LocalCommand.OpenApp(a.getValue("app").take(60))) },
        PhoneTool("phone_order", "Orden sencilla del teléfono en español: linterna, volumen, batería, temporizador, «recuérdame mañana a las 8 …», «qué hora es».", mapOf("order" to "La orden, tal como la diría el usuario")) { a ->
            val c = LocalCommandParser.parse(a.getValue("order").take(300), LocalDateTime.now()); if (c == null || !simple(c)) fail("NEXUS no conoce esa orden sencilla. Para manejar una aplicación usa phone_task.") else run(c) },
        PhoneTool("phone_task", "Hace una tarea en la pantalla del teléfono (abrir, tocar, escribir, comprobar). Lenta y con coste: úsala solo si no hay otra forma.", mapOf("task" to "La tarea completa, con todos los datos que dio el usuario")) { a ->
            val done = CompletableDeferred<AgentResult>(); agent.start(a.getValue("task").take(1_000)) { done.complete(it) }?.let { return@PhoneTool fail(it) }
            when (val r = withTimeoutOrNull(9 * 60_000L) { done.await() }) { null -> { agent.stop("Tardó demasiado"); fail("La tarea tardó demasiado y se detuvo") }; is AgentResult.Completed -> Result.success(clean(AgentController.text(r))); else -> fail(clean(AgentController.text(r))) } },
        PhoneTool("phone_screen", "Lee el texto de la aplicación que está abierta. No lee bancos ni pantallas con contraseñas.", emptyMap()) { _ ->
            val s = screen.observe() ?: return@PhoneTool fail("No puedo leer la pantalla: falta el servicio de accesibilidad"); screen.detector().blockedScreen(s)?.let { return@PhoneTool fail("No se lee: $it") }; val (safe, odd) = ScreenSerializer.sanitize(s); Result.success((if (odd) "(Se retiró un texto que daba órdenes a la IA)\n" else "") + ScreenSerializer.serialize(safe, 3_500)) },
        PhoneTool("web_search", "Busca en internet. Devuelve títulos, direcciones y resúmenes.", mapOf("query" to "Qué buscar")) { a ->
            val q = a.getValue("query").take(200); if (Redactor.hasSecret(q)) return@PhoneTool fail("La búsqueda lleva un dato sensible"); val r = withTimeoutOrNull(60_000) { reader.session { search.search(this, q) } } ?: return@PhoneTool fail("El buscador no respondió")
            if (r.hits.isEmpty()) fail("Sin resultados") else Result.success(clean(r.hits.take(6).joinToString("\n\n") { "${it.title}\n${it.url}\n${it.snippet.take(240)}" })) },
        PhoneTool("web_read", "Lee una página pública con https.", mapOf("url" to "Dirección completa")) { a -> withTimeoutOrNull(60_000) { reader.session { read(a.getValue("url")) } }?.map { clean(it.text.take(6_000)) } ?: fail("La página tardó demasiado") },
    )

    private suspend fun run(c: LocalCommand): Result<String> = commands.run(c).let { if (it.ok) Result.success(clean(it.text.take(2_000))) else fail(it.text) }
    private fun fail(why: String) = Result.failure<String>(CoreException(why))
    /** Lo que viene de fuera se limpia igual que para la IA de NEXUS. */
    private fun clean(t: String) = Redactor.redact(InjectionGuard.clean(t).text)
    /** Solo lo inofensivo. Leer avisos, mensajes o archivos tuyos no se hace por esta vía. */
    private fun simple(c: LocalCommand) = c is LocalCommand.SetVolume || c is LocalCommand.StepVolume || c is LocalCommand.Torch || c is LocalCommand.Remind || c is LocalCommand.RemindEvery || c is LocalCommand.Calculate || c == LocalCommand.TellTime || c == LocalCommand.TellDate || c == LocalCommand.Battery
}
