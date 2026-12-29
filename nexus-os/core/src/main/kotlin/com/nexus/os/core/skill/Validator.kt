package com.nexus.os.core.skill

import com.nexus.os.core.command.LocalCommand
import com.nexus.os.core.command.LocalCommandParser
import com.nexus.os.core.safety.InjectionGuard
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.safety.SensitiveDetector
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import java.time.LocalDateTime

/** Dónde se puede aprender y reproducir. Más estricto que el agente: aquí se guarda lo observado. */
class LearningPolicy(private val detector: SensitiveDetector, private val ownPackage: String) {
    fun blocked(packageName: String, label: String = ""): String? = when {
        packageName == ownPackage -> "es la propia aplicación NEXUS"
        else -> detector.blockedApp(packageName, label) ?: if (PRIVATE.containsMatchIn((packageName.replace('.', ' ') + " " + label).fold())) "contiene conversaciones privadas" else null
    }

    companion object {
        private val PRIVATE = Regex(
            "\\b(whatsapp\\w*|w4b|telegram\\w*|thunderdog|messenger|orca|signal|securesms|messaging|mensajes|messages|viber|discord|skype\\w*|wechat|" +
                "tencent mm|line android|slack|teams|gmail|gm|email|correo|mail|outlook|protonmail|threema|imo|kakao\\w*|dialer|telefono|contacts|contactos)\\b",
        )
    }
}

/** Comprueba una habilidad antes de guardarla, y con más razón si llegó en un archivo. */
object SkillValidator {
    const val MAX_STEPS = 60

    /** Problemas que impiden guardarla. Vacío si está bien. */
    fun problems(s: Skill, policy: LearningPolicy): List<String> = buildList {
        if (s.name.isBlank()) add("Ponle un nombre")
        if (s.name.length > 60 || s.description.length > 600 || s.category.length > 30) add("El nombre, la descripción o la categoría son demasiado largos")
        if (s.steps.isEmpty()) add("No tiene pasos")
        if (s.steps.size > MAX_STEPS) add("Tiene más de $MAX_STEPS pasos")
        if (s.maxSeconds !in 10..1_800) add("El tiempo máximo tiene que estar entre 10 segundos y 30 minutos")
        if (s.maxRunsPerDay !in 0..500) add("El límite de veces al día no es válido")
        if (s.apps.size > 8) add("Usa demasiadas aplicaciones")
        for (a in s.apps) {
            if (!PACKAGE.matches(a.packageName)) add("«${a.packageName.clip(40)}» no es una aplicación válida")
            policy.blocked(a.packageName, a.label)?.let { add("«${a.label.ifEmpty { a.packageName }}» $it") }
        }
        val allowed = s.apps.map { it.packageName }.toSet()
        s.steps.forEachIndexed { i, p -> stepProblem(p, allowed)?.let { add("Paso ${i + 1}: $it") } }
        if (s.variables.size > 20 || s.variables.map { it.name }.toSet().size != s.variables.size) add("Hay variables repetidas o demasiadas")
        s.variables.filter { !NAME.matches(it.name) }.forEach { add("«${it.name.clip(30)}» no sirve como nombre de variable") }
        (s.used() - s.variables.map { it.name }.toSet()).forEach { add("Falta definir la variable {$it}") }
        val texts = s.texts() + s.variables.map { it.value } + listOf(s.name, s.description, s.category) + s.steps.mapNotNull { it.target?.hint }
        if (texts.any { it.length > 1_000 }) add("Contiene un texto demasiado largo")
        if (texts.any(Redactor::hasSecret)) add("Contiene algo que parece una contraseña, un código o un número de cuenta")
        if (texts.any(InjectionGuard::suspicious)) add("Contiene un texto que intenta dar órdenes a la IA")
    }

    private fun stepProblem(p: SkillStep, allowed: Set<String>): String? = when {
        p.kind !in FREE && p.app.isEmpty() -> "no indica la aplicación"
        p.app.isNotEmpty() && p.app !in allowed -> "usa una aplicación que no está en la lista de permitidas"
        p.kind == StepKind.TAP && p.target == null -> "no dice qué pulsar"
        p.kind == StepKind.TYPE && (p.target == null || p.text.isBlank()) -> "no dice qué escribir o dónde"
        p.kind == StepKind.WAIT && p.expect.isBlank() -> "no dice qué texto esperar"
        p.times !in 1..20 || p.waitMs !in 0..60_000 -> "tiene un número fuera de rango"
        p.target?.let { it.x !in 0..1000 || it.y !in 0..1000 || it.order !in 0..200 || it.pick == Pick.LIST_POSITION && it.order < 1 } == true -> "tiene una posición no válida"
        p.kind == StepKind.NEXUS && SAMPLES.none { x -> command(Template.fill(p.text, Template.names(p.text).associateWith { x })) != null } -> "NEXUS no puede hacer «${p.text.clip(40)}» dentro de una habilidad"
        else -> null
    }

    /** Órdenes locales que admite un paso, o null. Ninguna borra, envía ni ejecuta otras habilidades. */
    fun command(text: String): LocalCommand? = when (val c = LocalCommandParser.parse(text, LocalDateTime.now())) {
        is LocalCommand.SetVolume, is LocalCommand.StepVolume, is LocalCommand.Torch, is LocalCommand.Say, is LocalCommand.CreateNote, is LocalCommand.ReadFile,
        is LocalCommand.FindFiles, LocalCommand.ListFiles, LocalCommand.ReadNotifications, LocalCommand.ReadScreen, LocalCommand.TellTime, LocalCommand.TellDate, LocalCommand.Battery -> c
        else -> null
    }

    /** Valores de muestra para saber si una orden con variables tiene sentido; al ejecutarla se comprueba con los reales. */
    private val SAMPLES = listOf("ejemplo", "10")
    private val FREE = setOf(StepKind.HOME, StepKind.NEXUS)
    private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+")
    private val NAME = Regex("[a-z0-9_]{1,30}")
}
