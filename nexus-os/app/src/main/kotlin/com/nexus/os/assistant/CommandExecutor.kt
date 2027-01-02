package com.nexus.os.assistant

import android.content.Context
import com.nexus.os.automation.Reminders
import com.nexus.os.core.agent.AgentAction
import com.nexus.os.core.command.Followup
import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.ai.AiException
import com.nexus.os.core.memory.MemoryExtractor
import com.nexus.os.core.memory.MemoryRanker
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import com.nexus.os.data.Memory
import com.nexus.os.data.NexusDao
import com.nexus.os.device.DeviceControls
import com.nexus.os.device.NotificationReader
import com.nexus.os.files.DocumentReader
import com.nexus.os.files.FileItem
import com.nexus.os.files.FileStore
import com.nexus.os.screen.NexusAccessibilityService
import com.nexus.os.screen.PageReader
import com.nexus.os.screen.ScreenReader
import com.nexus.os.screen.Summarizer
import com.nexus.os.voice.Speaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class Outcome(val ok: Boolean, val text: String, val speak: Boolean = false, val source: String = "local")

/** Ejecuta las órdenes locales. Informa de lo que realmente ocurrió, no de lo que se intentó. */
class CommandExecutor(
    private val context: Context,
    private val device: DeviceControls,
    private val dao: NexusDao,
    private val reminders: Reminders,
    private val routines: com.nexus.os.automation.Routines,
    private val speaker: Speaker,
    private val screen: ScreenReader,
    private val pages: PageReader,
    private val files: FileStore,
    private val documents: DocumentReader,
    private val summarizer: Summarizer,
    private val diagnose: suspend () -> String, private val core: (String) -> Result<String>,
    private val stop: () -> Boolean,
    /** Ensayo de una tarea, sin ejecutarla. */
    private val simulate: (String) -> String,
    /** Actividad visible, o null si NEXUS está en segundo plano. */
    private val foreground: () -> Context?,
) {
    private val spanish = Locale("es", "PE")
    private val clock = DateTimeFormatter.ofPattern("h:mm a", spanish)
    private val day = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", spanish)

    /** Última orden hecha, para «otra vez» y «un poco más». */
    private var last: LocalCommand? = null

    suspend fun run(asked: LocalCommand, background: Boolean = false): Outcome = withContext(Dispatchers.Main) {
        val c = Followup.of(asked, last) ?: return@withContext fail(if (asked == LocalCommand.Again) "No hay nada reciente que pueda repetir sin riesgo." else "Eso sirve después de cambiar el volumen o desplazar la pantalla.")
        if (asked !is LocalCommand.More) last = c
        when (c) {
            LocalCommand.Stop -> { speaker.stop(); if (stop()) ok("Detenido.") else ok("No había ninguna tarea en marcha.") }
            is LocalCommand.SetVolume -> device.setVolume(c.percent).let { ok("Volumen al $it %.") }
            is LocalCommand.StepVolume -> device.stepVolume(c.up).let { ok("Volumen al $it %.") }
            is LocalCommand.Torch -> if (device.torch(c.on)) ok(if (c.on) "Linterna encendida." else "Linterna apagada.") else fail("No pude usar la linterna: no hay o la cámara está ocupada.")
            is LocalCommand.OpenApp -> openApp(c.name)
            is LocalCommand.OpenUrl -> launch("Abriendo ${c.url}.") { device.openUrl(c.url, it) }
            is LocalCommand.WebSearch -> launch("Buscando «${c.query}».") { device.search(c.query, it) }
            is LocalCommand.Remind -> {
                val r = reminders.add(c.text, c.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
                ok("Te recordaré «${r.text}» ${whenText(c.at).trimEnd('.')}." + muted(com.nexus.os.Channels.REMINDERS))
            }
            is LocalCommand.RemindEvery -> {
                val name = c.text.replaceFirstChar(Char::uppercase)
                if (dao.allRoutines().any { it.name == name && it.minuteOfDay == c.minuteOfDay && it.days == c.days && it.enabled }) ok("Ya lo tenías programado: «$name», ${daysText(c.days)} a las ${c.first.format(clock).trimEnd('.')}.")
                else { routines.save(com.nexus.os.data.Routine(name = name, minuteOfDay = c.minuteOfDay, days = c.days, commands = "avisa: ${c.text}"))
                    ok("Te avisaré de «${c.text}» ${daysText(c.days)} a las ${c.first.format(clock).trimEnd('.')}. La próxima vez, ${whenText(c.first).trimEnd('.')}. Está en Rutinas, por si quieres cambiarlo. Con el teléfono en reposo, Android puede retrasarlo unos minutos." + muted(com.nexus.os.Channels.ROUTINES)) }
            }
            is LocalCommand.Notice -> ok(c.text)
            is LocalCommand.Calculate -> ok(c.answer, speak = true)
            is LocalCommand.RemindWithoutTime -> fail("¿A qué hora te aviso? Dímelo completo, por ejemplo: «recuérdame ${c.text} a las 8 de la mañana».")
            is LocalCommand.Remember -> when {
                Redactor.hasSecret(c.fact) -> fail("Eso parece una contraseña, un código o un número de cuenta. No lo guardo en la memoria.")
                else -> {
                    val all = dao.allMemories()
                    val old = MemoryExtractor.replaced(c.fact, all.map { it.text }).map { all[it] }
                    old.forEach { dao.deleteMemory(it.id) }
                    dao.insert(Memory(text = c.fact, createdAt = System.currentTimeMillis()))
                    ok("Lo recordaré: ${c.fact}" + if (old.any { !it.text.equals(c.fact, true) }) "\nSustituye a: ${old.joinToString("; ") { it.text }}" else "")
                }
            }
            is LocalCommand.Forget -> forget(c.topic)
            is LocalCommand.Say -> { speaker.speak(c.text); ok(c.text) }
            LocalCommand.TellTime -> ok("Son las ${LocalDateTime.now().format(clock).trimEnd('.')}.", speak = true)
            LocalCommand.TellDate -> ok("Hoy es ${LocalDateTime.now().format(day)}.", speak = true)
            LocalCommand.Battery -> device.battery().let { (p, charging) -> ok("Batería al $p %" + if (charging) ", cargando." else ".", speak = true) }
            LocalCommand.ReadNotifications -> notifications()
            LocalCommand.ReadScreen -> if (background || foreground() == null) pages.read().fold({ ok(it, speak = true) }, { fail(it.message.orEmpty()) })
                else fail("Ahora mismo estás viendo NEXUS. Abre la página que quieras y toca el botón flotante → Leer.")
            is LocalCommand.Scroll -> service()?.let { if (it.scroll(c.down)) ok("Listo.") else fail("No hay nada que desplazar.") } ?: needsAccess()
            LocalCommand.Back -> service()?.let { global(it, android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) } ?: needsAccess()
            LocalCommand.Home -> service()?.let { global(it, android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) } ?: needsAccess()
            LocalCommand.Help -> ok(HELP)
            is LocalCommand.Simulate -> ok(simulate(c.task))
            is LocalCommand.Core -> core(c.task).fold({ ok(it) }, { fail(it.message ?: "El motor no está listo") })
            LocalCommand.Again, is LocalCommand.More -> fail("No hay nada que repetir.")
            LocalCommand.Diagnose -> ok(diagnose())
            // Lo atiende AssistantEngine; una rutina no puede lanzarlo.
            is LocalCommand.Research -> fail("Pídelo desde la conversación o en Rutinas → Investigar.")
            LocalCommand.ListFiles -> withFolders { f -> files.search("", f, 40).let { l -> if (l.isEmpty()) ok("Tus carpetas autorizadas están vacías.") else ok(l.joinToString("\n") { "• ${it.name}" }) } }
            is LocalCommand.FindFiles -> withFolders { f -> files.search(c.name, f, 20).let { l -> if (l.isEmpty()) fail("No encontré «${c.name}» en tus carpetas autorizadas.") else ok("Encontré ${l.size}:\n" + l.joinToString("\n") { "• ${it.name}" }) } }
            is LocalCommand.CreateNote -> withFolders { f ->
                val name = c.name.let { if ('.' in it.takeLast(5)) it else "$it.txt" }
                val file = files.createText(f.first().uri, name)
                files.writeText(file.uri, c.text)
                ok("Nota «$name» guardada en ${f.first().name}.")
            }
            is LocalCommand.ReadFile -> file(c.name) { f -> ok(documents.text(f).clip(6_000), speak = true) }
            is LocalCommand.SummarizeFile -> file(c.name) { f -> Outcome(true, summarizer.summarize("el documento ${f.name}", documents.text(f)), speak = true, source = "resumen") }
        }
    }

    private suspend fun withFolders(block: suspend (List<FileItem>) -> Outcome): Outcome {
        val folders = files.ready()
        if (folders.isEmpty() && files.authorized()) return fail("Tu carpeta autorizada no responde ahora. Prueba otra vez o vuelve a elegirla en Rutinas → Archivos.")
        if (folders.isEmpty()) return fail("Primero autoriza una carpeta en Rutinas → Archivos. NEXUS solo ve las que elijas.")
        return try { block(folders) } catch (e: CancellationException) { throw e } catch (e: AiException) { throw e } catch (e: Exception) { fail(e.message ?: "No se pudo completar.") }
    }

    private suspend fun file(name: String, block: suspend (FileItem) -> Outcome): Outcome = withFolders { folders ->
        val found = files.search(name, folders, 6)
        val exact = found.filter { it.name.substringBeforeLast('.').fold() == name.fold() || it.name.fold() == name.fold() }
        when {
            found.isEmpty() -> fail("No encontré «$name» en tus carpetas autorizadas.")
            exact.size == 1 -> block(exact[0])
            found.size == 1 -> block(found[0])
            else -> fail("Encontré varios. Dime el nombre completo:\n" + found.joinToString("\n") { "• ${it.name}" })
        }
    }

    /** Acciones del agente que no dependen de un elemento concreto de la pantalla. */
    fun open(action: AgentAction, from: Context): String? = when (action) {
        is AgentAction.OpenApp -> {
            val app = device.findApp(action.name)
            val blocked = app?.let { screen.detector().blockedApp(it.packageName, it.label) }
            when {
                app == null -> "no hay ninguna aplicación llamada «${action.name}»"
                blocked != null -> "${app.label} $blocked"
                device.open(app, from) -> null
                else -> "Android no permitió abrir ${app.label}"
            }
        }
        is AgentAction.WebSearch -> if (device.search(action.query, from)) null else "no hay navegador"
        is AgentAction.OpenUrl -> if (device.openUrl(action.url, from)) null else "no hay navegador"
        else -> "acción no admitida"
    }

    private fun service() = NexusAccessibilityService.current.value
    private fun global(s: NexusAccessibilityService, action: Int) = if (s.performGlobalAction(action)) ok("Listo.") else fail("Android rechazó la acción.")

    private fun openApp(name: String): Outcome {
        val app = device.findApp(name) ?: return fail("No encontré ninguna aplicación llamada «$name».")
        return launch("Abriendo ${app.label}.") { device.open(app, it) }
    }

    private fun launch(message: String, block: (Context) -> Boolean): Outcome {
        val from = foreground() ?: service() ?: return fail("Android no deja abrir aplicaciones en segundo plano si el servicio de accesibilidad está apagado.")
        return if (block(from)) ok(message) else fail("Android no pudo abrirlo.")
    }

    private suspend fun forget(topic: String): Outcome {
        val all = dao.allMemories()
        val exact = all.filter { it.text.fold().contains(topic) }
        val hits = exact.ifEmpty { MemoryRanker.rank(topic, all.map { it.text }, 5).map { all[it] } }
        return when {
            hits.isEmpty() -> fail("No tengo nada guardado sobre eso.")
            hits.size > 1 -> fail("Encontré ${hits.size} recuerdos parecidos. Elige cuál borrar en Ajustes → Memoria.")
            else -> { dao.deleteMemory(hits[0].id); ok("Olvidado: ${hits[0].text}") }
        }
    }

    private fun notifications(): Outcome {
        if (!NotificationReader.isEnabled(context)) return fail("Falta autorizar la lectura de notificaciones en Ajustes → Permisos.")
        val reader = NotificationReader.current ?: return fail("Android todavía no conectó el lector de notificaciones. Inténtalo en unos segundos.")
        val list = reader.read(screen.detector())
        return if (list.isEmpty()) ok("No tienes notificaciones.", speak = true)
        else ok(list.joinToString("\n") { "• ${it.app}: " + listOf(it.title, it.text).filter(String::isNotBlank).joinToString(" — ") }, speak = true)
    }

    private fun muted(channel: String) = if (reminders.visible(channel)) "" else "\n⚠ Los avisos de NEXUS están apagados en Android y no lo verás. Enciéndelos en Ajustes → Permisos."
    private fun daysText(days: Int) = when (days) { 127 -> "todos los días"; 31 -> "de lunes a viernes"; 96 -> "los sábados y domingos"
        else -> "cada " + com.nexus.os.automation.Routines.days(days).sortedBy { it.value }.map { it.getDisplayName(java.time.format.TextStyle.FULL, spanish) }.let { l -> if (l.size == 1) l[0] else l.dropLast(1).joinToString(", ") + " y " + l.last() } }

    private fun whenText(at: LocalDateTime): String {
        val today = LocalDateTime.now().toLocalDate()
        val hour = "a las " + at.format(clock)
        return when (at.toLocalDate()) { today -> "hoy $hour"; today.plusDays(1) -> "mañana $hour"; else -> "el ${at.format(day)} $hour" }
    }

    private fun ok(text: String, speak: Boolean = false) = Outcome(true, text, speak)
    private fun fail(text: String) = Outcome(false, text)
    private fun needsAccess() = fail("Activa el servicio de accesibilidad de NEXUS en Ajustes → Permisos.")

    companion object {
        const val HELP = "Sin gastar tokens puedo: abrir aplicaciones, buscar en internet, cambiar el volumen, usar la linterna, crear recordatorios " +
            "(«recuérdame llamar a mamá el lunes a las 8», «recuérdame todos los días a las 9 tomar agua»), hacer cuentas («15 % de 230»), guardar recuerdos («recuerda que…»), leer notificaciones, decir la hora o la batería, crear y leer notas («crea una nota que diga…»), bajar, " +
            "subir, volver atrás, ir al inicio y hacer tareas claras de varios pasos («abre YouTube y busca huaynos»).\n\n" +
            "También entiendo «otra vez», «un poco más» y «simula…» para ver los pasos de una tarea sin hacerla.\n\n" +
            "Puedes enseñarme tareas con el botón ENSEÑAR y repetirlas sin gastar («ejecuta la habilidad…»).\n\n" +
            "También busco en internet y preparo informes con sus fuentes («haz un informe sobre el volcán Huaynaputina»).\n\n" +
            "El radar busca proyectos nuevos en GitHub y otras fuentes («busca proyectos de IA publicados hoy», «avísame cuando aparezca un teclado con IA»).\n\n" +
            "AGENTS tiene 42 especialistas («qué especialista necesito para revisar planos», «pregunta al especialista de Excel: …», «equipo de agentes: …»).\n\n" +
            "CODE crea y edita programas, los prueba y los sube a GitHub («crea una página web», «abre mi proyecto», «muéstrame los cambios», «ejecuta las pruebas»).\n\n" +
            "Con OpenUncensored puedo conversar, resumir pantallas y documentos, y hacer tareas más complejas."
    }
}
