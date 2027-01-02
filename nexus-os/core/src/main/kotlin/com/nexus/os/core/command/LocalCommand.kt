package com.nexus.os.core.command

import com.nexus.os.core.util.fold
import java.time.LocalDateTime

/** Órdenes que se resuelven dentro del teléfono, sin red ni tokens. */
sealed interface LocalCommand {
    data class OpenApp(val name: String) : LocalCommand
    data class WebSearch(val query: String) : LocalCommand
    data class OpenUrl(val url: String) : LocalCommand
    data class SetVolume(val percent: Int) : LocalCommand
    data class StepVolume(val up: Boolean) : LocalCommand
    data class Torch(val on: Boolean) : LocalCommand
    data class Remind(val text: String, val at: LocalDateTime) : LocalCommand
    data class RemindWithoutTime(val text: String) : LocalCommand
    /** Aviso que se repite. [days]: bit 0 = lunes … bit 6 = domingo. */
    data class RemindEvery(val text: String, val minuteOfDay: Int, val days: Int, val first: LocalDateTime) : LocalCommand
    /** Mostrar un texto. Es lo que hace una rutina que solo avisa. */
    data class Notice(val text: String) : LocalCommand
    data class Calculate(val answer: String) : LocalCommand
    data class Remember(val fact: String) : LocalCommand
    data class Forget(val topic: String) : LocalCommand
    data class Say(val text: String) : LocalCommand
    data class CreateNote(val name: String, val text: String) : LocalCommand
    data class ReadFile(val name: String) : LocalCommand
    data class SummarizeFile(val name: String) : LocalCommand
    data class Research(val topic: String) : LocalCommand
    data class FindFiles(val name: String) : LocalCommand
    data object ListFiles : LocalCommand
    data object Diagnose : LocalCommand
    data class Scroll(val down: Boolean) : LocalCommand
    data object ReadScreen : LocalCommand
    data object ReadNotifications : LocalCommand
    data object Back : LocalCommand
    data object Home : LocalCommand
    data object Stop : LocalCommand
    data object TellTime : LocalCommand
    data object TellDate : LocalCommand
    data object Battery : LocalCommand
    data object Help : LocalCommand
    /** Repetir la última orden local. */
    data object Again : LocalCommand
    /** «Un poco más», «un poco menos»: sobre la última orden que admite grados. */
    data class More(val more: Boolean) : LocalCommand
    /** Ensayar una tarea sin ejecutarla. */
    /** Una tarea para NEXUS AGENT CORE. */
    data class Core(val task: String) : LocalCommand
    data class Simulate(val task: String) : LocalCommand
}

/** Qué significa «otra vez» o «un poco más» según lo último que se hizo. Null si no se puede repetir. */
object Followup {
    fun of(ask: LocalCommand, last: LocalCommand?): LocalCommand? = when (ask) {
        // Solo lo que es inofensivo repetir: un recordatorio, una nota o un recuerdo no se duplican por un «otra vez».
        LocalCommand.Again -> last?.takeIf { it is LocalCommand.StepVolume || it is LocalCommand.SetVolume || it is LocalCommand.Scroll || it is LocalCommand.OpenApp || it is LocalCommand.WebSearch || it is LocalCommand.OpenUrl || it is LocalCommand.Say || it is LocalCommand.Torch || it in setOf(LocalCommand.Back, LocalCommand.ReadScreen, LocalCommand.ReadNotifications, LocalCommand.TellTime, LocalCommand.Battery) }
        is LocalCommand.More -> when (last) { is LocalCommand.StepVolume -> LocalCommand.StepVolume(if (ask.more) last.up else !last.up); is LocalCommand.SetVolume -> LocalCommand.StepVolume(ask.more); is LocalCommand.Scroll -> LocalCommand.Scroll(if (ask.more) last.down else !last.down); else -> null }
        else -> ask
    }
}

object LocalCommandParser {
    private val WAKE = Regex("^(?:(?:oye|hey|hola|ok) )?nexus[,:]?\\s+")
    private val POLITE = Regex("^(?:por favor|porfa|puedes|podrias|quiero que|necesito que)[,]?\\s+|[,]?\\s+(?:por favor|porfa)$")
    private val STOP = Regex("^(?:para|parate|detente|deten(?:er|te)?(?: todo)?|alto|cancela(?:r)?(?: todo)?|stop|emergencia)$")
    private val OPEN = Regex("^(?:abre|abrir|abreme|lanza|inicia|ejecuta)\\s+(?:la app(?:licacion)? (?:de )?|la aplicacion (?:de )?|el |la )?(.+)$")
    private val SEARCH = Regex("^(?:busca|buscar|buscame|googlea)(?: en (?:internet|google|la web))?\\s+(.+?)(?: en (?:internet|google|la web))?$")
    private val URL = Regex("^(?:https?://)?(?:[a-z0-9-]+\\.)+[a-z]{2,}(?:/\\S*)?$")
    private val VOLUME_SET = Regex("^(?:pon|sube|baja|ajusta|cambia)?\\s*(?:el )?volumen (?:al|a) (\\d{1,3})\\s*(?:%|por ciento)?$")
    private val VOLUME_END = Regex("^(?:pon |sube |baja )?(?:el )?volumen (?:al|a) (maximo|tope|minimo|cero)$")
    private const val BIT = "(?: un (?:poco|poquito))?"
    private val VOLUME_UP = Regex("^(?:sube|subele|aumenta)$BIT(?: (?:el|al))? volumen$BIT$")
    private val VOLUME_DOWN = Regex("^(?:baja|bajale|reduce|disminuye)$BIT(?: (?:el|al))? volumen$BIT$")
    private val MUTE = Regex("^(?:silencio|silencia(?: (?:el )?(?:telefono|celular|volumen))?|quita el volumen)$")
    private val TORCH = Regex("^(enciende|prende|activa|apaga|desactiva) (?:la )?(?:linterna|luz|el flash|flash)$")
    private val REMIND = Regex("^(?:recuerdame|recordarme|avisame|ponme un recordatorio(?: para)?|crea un recordatorio(?: para)?)\\s+(.+)$")
    private val REMEMBER = Regex("^(?:recuerda|memoriza|guarda en (?:tu )?memoria|anota)\\s+(?:que\\s+)?(.+)$")
    /** «Recuerda llamar a mamá a las 5» pide un aviso, no guardar un dato. */
    private val REMEMBER_TO = Regex("^recuerda ((?!que )[a-z]+(?:ar|er|ir)(?:me|te|lo|la|le|los|las|les)?\\b.*)$")
    private val NOTICE = Regex("^avisa:? (.+)$")
    private val FORGET = Regex("^(?:olvida|olvidate de|borra de (?:tu )?memoria)\\s+(?:que\\s+|lo de\\s+)?(.+)$")
    private val SAY = Regex("^(?:di|lee en voz alta|anuncia)\\s+(.+)$")
    private val NOTE = Regex("^(?:crea|haz|escribe|guarda) (?:una |un )?(?:nota|archivo)(?: (?:llamad[ao]|con (?:el )?nombre) ([a-z0-9_ .-]{1,40}?))?(?: (?:que diga|con el texto|con)|:) (.+)$")
    private val RESEARCH = listOf(
        Regex("^(?:busca|buscar|buscame|investiga|averigua|consulta)(?: informacion)?(?: en (?:la red|internet|la web|google))?(?: (?:sobre|de|acerca de))? (.+?),? (?:y|para) (?:haz|hazme|hacer|hacerme|crea|creame|crear|dame|prepara|preparame|preparar|escribe|genera) (?:con eso |con ello )?(?:un |el )?(?:informe|reporte|resumen completo)(?: .{0,30})?$"),
        Regex("^(?:haz|hazme|crea|creame|prepara|preparame|genera|generame|escribe|escribeme|redacta|redactame|dame|quiero|necesito) (?:un |una )?(?:informe|reporte|investigacion)(?: (?:completo|completa|detallado|detallada|breve|corto|corta))? (?:sobre|de|del|acerca de|acerca del) (.+)$"),
        Regex("^(?:informe|reporte|investigacion) (?:sobre|de|acerca de) (.+)$"),
        Regex("^investiga(?:me)?(?: en (?:la red|internet|la web))?(?: (?:sobre|acerca de))? (.+)$"),
    )
    private val READ_FILE = Regex("^(?:lee|leeme|abre|muestra|muestrame) (?:el archivo|la nota|el documento) (.+)$")
    private val SUM_FILE = Regex("^(?:resume|resumeme) (?:el archivo|la nota|el documento) (.+)$")
    private val FIND_FILE = Regex("^(?:busca|buscar|buscame|encuentra) (?:el |la |los |las |mi |mis |un |una )?(?:archivos?|documentos?|notas?) (?:llamad[ao]s? |con (?:el )?nombre |de |del |sobre )?(.+)$")
    private val LIST_FILES = Regex("^(?:lista|listame|muestra|muestrame|que|ver)(?: mis| los| hay en mis)? (?:archivos|notas|documentos)(?: tengo)?$")
    private val DIAGNOSE = Regex("^(?:diagnostico|haz (?:un )?diagnostico|prueba (?:el )?sistema|revisa (?:el )?sistema)$")
    private val READ_SCREEN = Regex("^(?:lee|leeme|que dice|que hay en) (?:la |esta |en la )?(?:pantalla|pagina|articulo)$|^que (?:dice|hay) aqui$")
    private val READ_NOTIFICATIONS = Regex("^(?:lee|leeme|muestra|dime|que)(?: mis| las)? (?:notificaciones|avisos)(?: tengo)?$")
    private val SCROLL_DOWN = Regex("^(?:baja|desplaza(?:te)?(?: hacia)? abajo|sigue bajando|baja (?:la )?(?:pantalla|pagina))$")
    private val SCROLL_UP = Regex("^(?:sube|desplaza(?:te)?(?: hacia)? arriba|sigue subiendo|sube (?:la )?(?:pantalla|pagina))$")
    private val BACK = Regex("^(?:atras|vuelve(?: atras)?|regresa|ve atras)$")
    private val HOME = Regex("^(?:inicio|ve al inicio|pantalla de inicio|ir a inicio|ve a inicio)$")
    private val TIME = Regex("^(?:que hora (?:es|tienes)(?: ahora)?|(?:me )?(?:dime|dices|das|decirme) la hora|la hora|hora)$")
    private val DATE = Regex("^(?:que (?:fecha|dia) es(?: hoy)?|dime la fecha|fecha)$")
    private val BATTERY = Regex("^(?:(?:cuanta|que|nivel de|como esta la|a cuanto esta la|dime la) )?bateria(?: (?:tengo|me queda|queda))?$")
    private val AGAIN = Regex("^(?:otra vez|de nuevo|repite(?:lo)?|hazlo (?:otra vez|de nuevo)|repite lo ultimo)$")
    private val MORE = Regex("^(?:(?:un )?poco mas|mas|aun mas|mas todavia)$")
    private val LESS = Regex("^(?:(?:un )?poco menos|menos|aun menos)$")
    private val CORE = Regex("^(?:(?:agente|motor|hermes|agent core)[:,]|(?:pidele|dile|encargale|pide|di) (?:al? )?(?:agente|motor|agent core|hermes)(?: que|:|,)?|con el (?:motor|agent core)[:,]?) ?(.{3,})$")
    private val SIMULATE = Regex("^(?:simula(?:r)?|ensaya(?:r)?|prueba sin hacerlo|que harias si te pido|que pasaria si te pido)(?: la tarea| esta tarea)?:? (?:que )?(.+)$")
    private val HELP = Regex("^(?:ayuda|que puedes hacer|comandos|ordenes)$")

    /** «abre X y escribe…» son varios pasos: eso es trabajo del agente, no una orden sencilla. */
    private val MULTI_STEP = Regex("(?:,| y| e| luego| despues| entonces) (?:luego |despues )?(?:abr|busc|escrib|envi|mand|pulsa|toca|entr|ve |dale|pon|reproduc|llam|sub|baj|revis|le[ea]|dime|desplaz|seleccion|copi|crea|haz|activ|desactiv)")
    private val TASK_VERB = Regex("^(?:abre|abrir|entra|ve a|navega|busca|buscar|escribe|pulsa|toca|presiona|selecciona|activa|desactiva|reproduce|pon|crea|envia|manda|responde|rellena|completa|revisa|descarga|configura|haz|marca|agrega|anade|sigue)\\b")

    fun clean(input: String): String {
        var s = input.fold().trimEnd('.', '!', '?').trimStart('¡', '¿').trim()
        repeat(2) { s = s.replace(WAKE, "").replace(POLITE, "").trim() }
        return s
    }

    fun parse(input: String, now: LocalDateTime): LocalCommand? {
        val s = clean(input)
        if (s.isEmpty()) return null
        if (STOP.matches(s)) return LocalCommand.Stop
        CORE.find(s)?.let { return LocalCommand.Core(original(input, it.groupValues[1])) }
        SIMULATE.find(s)?.let { return LocalCommand.Simulate(original(input, it.groupValues[1])) }
        (REMIND.find(s) ?: REMEMBER_TO.find(s)?.takeIf { TimeParser.find(it.groupValues[1], now) != null })?.let { m ->
            val body = m.groupValues[1]
            val time = TimeParser.find(body, now)
            val text = original(input, (time?.rest ?: body).removePrefix("que ").removePrefix("de ").removePrefix("para ").trim())
            if (time != null && time.days != 0) return LocalCommand.RemindEvery(text.ifEmpty { "Recordatorio" }, time.at.hour * 60 + time.at.minute, time.days, time.at)
            return if (time == null) LocalCommand.RemindWithoutTime(text) else LocalCommand.Remind(text.ifEmpty { "Recordatorio" }, time.at)
        }
        REMEMBER.find(s)?.let { return LocalCommand.Remember(original(input, it.groupValues[1])) }
        RESEARCH.firstNotNullOfOrNull { it.find(s) }?.let { return LocalCommand.Research(original(input, it.groupValues[1])) }
        FORGET.find(s)?.let { return LocalCommand.Forget(it.groupValues[1]) }
        VOLUME_SET.find(s)?.let { return LocalCommand.SetVolume(it.groupValues[1].toInt().coerceIn(0, 100)) }
        VOLUME_END.find(s)?.let { return LocalCommand.SetVolume(when (it.groupValues[1]) { "maximo", "tope" -> 100; "minimo" -> 10; else -> 0 }) }
        NOTICE.find(s)?.let { return LocalCommand.Notice(original(input, it.groupValues[1])) }
        Calculator.answer(s)?.let { return LocalCommand.Calculate(it) }
        TORCH.find(s)?.let { return LocalCommand.Torch(it.groupValues[1] !in setOf("apaga", "desactiva")) }
        when {
            VOLUME_UP.matches(s) -> return LocalCommand.StepVolume(true)
            VOLUME_DOWN.matches(s) -> return LocalCommand.StepVolume(false)
            MUTE.matches(s) -> return LocalCommand.SetVolume(0)
            READ_SCREEN.matches(s) -> return LocalCommand.ReadScreen
            READ_NOTIFICATIONS.matches(s) -> return LocalCommand.ReadNotifications
            SCROLL_DOWN.matches(s) -> return LocalCommand.Scroll(true)
            SCROLL_UP.matches(s) -> return LocalCommand.Scroll(false)
            BACK.matches(s) -> return LocalCommand.Back
            HOME.matches(s) -> return LocalCommand.Home
            TIME.matches(s) -> return LocalCommand.TellTime
            DATE.matches(s) -> return LocalCommand.TellDate
            BATTERY.matches(s) -> return LocalCommand.Battery
            HELP.matches(s) -> return LocalCommand.Help
            AGAIN.matches(s) -> return LocalCommand.Again
            MORE.matches(s) -> return LocalCommand.More(true)
            LESS.matches(s) -> return LocalCommand.More(false)
        }
        if (LIST_FILES.matches(s)) return LocalCommand.ListFiles
        if (DIAGNOSE.matches(s)) return LocalCommand.Diagnose
        NOTE.find(s)?.let { m ->
            val text = original(input, m.groupValues[2])
            return LocalCommand.CreateNote(m.groupValues[1].trim().ifEmpty { "nota ${now.toLocalDate()} ${"%02d.%02d".format(now.hour, now.minute)}" }, text)
        }
        SUM_FILE.find(s)?.let { return LocalCommand.SummarizeFile(it.groupValues[1]) }
        READ_FILE.find(s)?.let { return LocalCommand.ReadFile(it.groupValues[1]) }
        if (!MULTI_STEP.containsMatchIn(s)) FIND_FILE.find(s)?.let { return LocalCommand.FindFiles(original(input, it.groupValues[1])) }
        SAY.find(s)?.let { return LocalCommand.Say(original(input, it.groupValues[1])) }
        if (MULTI_STEP.containsMatchIn(s)) return null
        OPEN.find(s)?.let { m ->
            val target = m.groupValues[1].trim()
            if (URL.matches(target)) return LocalCommand.OpenUrl(if (target.startsWith("http")) target else "https://$target")
            return if (target.split(' ').size <= 4) LocalCommand.OpenApp(target) else null
        }
        // «busca X en YouTube» necesita manejar esa aplicación.
        SEARCH.find(s)?.let { m -> if (!Regex(" en (?:youtube|whatsapp|spotify|facebook|instagram|tiktok|maps|play store|gmail)$").containsMatchIn(s)) return LocalCommand.WebSearch(original(input, m.groupValues[1])) }
        return null
    }

    /** Pide manejar el teléfono en varios pasos, en vez de solo conversar. */
    fun looksLikeTask(input: String): Boolean = clean(input).let { TASK_VERB.containsMatchIn(it) && it.split(' ').size > 1 }

    /** Recupera tildes y mayúsculas del texto original cuando el fragmento aparece entero en él. */
    fun original(input: String, fragment: String): String {
        val source = input.replace(Regex("\\s+"), " ").trim()
        val folded = source.fold()
        val i = folded.indexOf(fragment)
        return if (i >= 0 && folded.length == source.length && fragment.isNotEmpty()) source.substring(i, i + fragment.length) else fragment
    }
}
