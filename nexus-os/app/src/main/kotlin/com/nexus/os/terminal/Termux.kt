package com.nexus.os.terminal

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.terminal.CommandReviewer
import com.nexus.os.core.terminal.Review
import com.nexus.os.data.EventLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class TerminalResult(val exitCode: Int?, val output: String)

/**
 * Ejecuta en Termux una orden ya revisada. Se pasa el programa y sus argumentos por separado, nunca una línea para un
 * intérprete. Solo la llama el botón «Ejecutar» de la pantalla Terminal.
 */
class Termux(private val context: Context, private val log: EventLog) {
    fun installed() = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess
    fun permitted() = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    suspend fun run(command: Review.Accepted, workDir: String): TerminalResult = raw(command.program, command.args.map(::expand), workDir, title = (listOf(command.program) + command.args).joinToString(" "))

    /**
     * Lanza un programa de Termux con sus argumentos separados. Solo lo llaman las órdenes que aprobaste y las copias de archivos de NEXUS CODE, que son
     * fijas. [title] es lo que queda en el registro; null para los pasos internos.
     */
    internal suspend fun raw(program: String, args: List<String>, workDir: String, stdin: String? = null, timeout: Long = TIMEOUT, title: String? = null): TerminalResult {
        check(installed()) { "Termux no está instalado" }
        check(permitted()) { "Falta el permiso para usar Termux" }
        val id = ids.incrementAndGet()
        val done = CompletableDeferred<Bundle?>()
        waiting[id] = done
        val reply = PendingIntent.getBroadcast(
            context, id, Intent(context, TermuxReceiver::class.java).putExtra(ID, id), PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_MUTABLE,
        )
        title?.let { log.add(EventLog.TERMINAL, "Ejecutado: $it") }
        try {
            ContextCompat.startForegroundService(
                context,
                Intent().setClassName(PACKAGE, "com.termux.app.RunCommandService").setAction("com.termux.RUN_COMMAND")
                    .putExtra("com.termux.RUN_COMMAND_PATH", "$PREFIX/bin/$program")
                    .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args.toTypedArray())
                    .putExtra("com.termux.RUN_COMMAND_WORKDIR", expand(workDir.ifBlank { "~" }))
                    .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                    .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", reply)
                    .apply { if (stdin != null) putExtra("com.termux.RUN_COMMAND_STDIN", stdin) },
            )
            val b = withTimeoutOrNull(timeout) { done.await() }
                ?: return TerminalResult(null, "Termux no respondió en ${maxOf(1, timeout / 60_000)} minutos. La orden puede seguir en marcha. Comprueba que allow-external-apps=true esté en ~/.termux/termux.properties")
            // Viene apagado en Termux: se explica cómo encenderlo en vez de enseñar su informe en inglés.
            if (SETTING in b.getString("errmsg").orEmpty()) return TerminalResult(null, HELP)
            val text = listOf(b.getString("stdout"), b.getString("stderr"), b.getString("errmsg")).filterNot { it.isNullOrBlank() }.joinToString("\n").trim()
            val code = b.getInt("exitCode", -1)
            title?.let { log.add(EventLog.TERMINAL, "Terminó ($code): $it") }
            // Los pasos internos comparan huellas: ahí el texto tiene que llegar intacto.
            return TerminalResult(code, if (title == null) text else Redactor.redact(text.takeLast(20_000)).ifEmpty { "(sin salida)" })
        } finally {
            waiting.remove(id)
        }
    }

    /** Sin intérprete nadie convierte «~»: se hace aquí. */
    private fun expand(a: String) = if (a == "~") CommandReviewer.HOME else if (a.startsWith("~/")) CommandReviewer.HOME + a.drop(1) else a

    companion object {
        const val PACKAGE = "com.termux"
        private const val SETTING = "allow-external-apps"
        /** Lo que hay que pegar en Termux, una sola vez. Repetirlo no hace daño. */
        const val FIX = "mkdir -p ~/.termux && printf '\\nallow-external-apps=true\\n' >> ~/.termux/termux.properties && termux-reload-settings"
        const val HELP = "Termux no deja que otras aplicaciones le den órdenes hasta que tú lo permitas. Abre Termux, pega esto y pulsa Enter:\n\n$FIX\n\nDespués vuelve aquí y repítelo."
        const val PERMISSION = "com.termux.permission.RUN_COMMAND"
        private const val PREFIX = "/data/data/com.termux/files/usr"
        private const val TIMEOUT = 5 * 60_000L
        internal const val ID = "id"
        private val ids = AtomicInteger(1_000)
        internal val waiting = ConcurrentHashMap<Int, CompletableDeferred<Bundle?>>()
    }
}

class TermuxReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Termux.waiting.remove(intent.getIntExtra(Termux.ID, -1))?.complete(intent.getBundleExtra("result") ?: Bundle())
    }
}
