package com.nexus.os.core.skill

import com.nexus.os.core.agent.AgentAction
import com.nexus.os.core.agent.AgentEnvironment
import com.nexus.os.core.agent.AgentResult
import com.nexus.os.core.agent.ScreenNode
import com.nexus.os.core.agent.ScreenSerializer
import com.nexus.os.core.agent.ScreenSnapshot
import com.nexus.os.core.agent.Supervisor
import com.nexus.os.core.safety.ActionPolicy
import com.nexus.os.core.safety.Redactor
import com.nexus.os.core.safety.SensitiveDetector
import com.nexus.os.core.safety.Verdict
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

interface SkillEnvironment : AgentEnvironment {
    /** Abre la aplicación desde su pantalla principal. Null si Android la aceptó. */
    suspend fun launch(packageName: String): String?
    /** Señala el objetivo con el cursor antes de actuar. */
    suspend fun point(node: ScreenNode, description: String)
    /** Ejecuta una orden local ya validada. Devuelve si salió bien y su respuesta. */
    suspend fun command(text: String): Pair<Boolean, String>
}

/** Lo que el usuario decide cuando la reproducción se para. */
sealed interface Help {
    /** Volver a mirar, o seguir con el paso siguiente si este ya se había ejecutado. */
    data object Continue : Help
    data object Skip : Help
    data object Stop : Help
    /** El usuario hizo él mismo estos pasos: sustituyen al que falló y no se repiten. */
    data class Demonstrated(val steps: List<SkillStep>, val variables: List<Variable> = emptyList(), val apps: List<AppRef> = emptyList()) : Help
    /** Un elemento equivalente, elegido por el usuario o por la IA a petición suya. */
    data class Retarget(val target: Target) : Help
}

interface Coach {
    /** Se consulta antes de cada paso: si el usuario pidió pausa, espera aquí. Null para seguir. */
    suspend fun checkpoint(number: Int, step: SkillStep): Help? = null
    /** [done]: la acción ya se ejecutó y lo que falla es el resultado. */
    suspend fun help(number: Int, step: SkillStep, reason: String, done: Boolean): Help
}

data class SkillOutcome(
    val result: AgentResult,
    /** Paso en el que se quedó, desde 1. Cero si terminó. */
    val failedStep: Int = 0,
    val reason: String = "",
    /** Cambios menores que se resolvieron solos. */
    val adapted: List<String> = emptyList(),
    /** Habilidad corregida, para que el usuario decida si la guarda. Null si no hubo cambios. */
    val proposal: Skill? = null,
    val answer: String = "",
)

/**
 * Reproduce una habilidad aprobada sin IA ni red. En cada paso: localizar → revisar → señalar → actuar una sola vez → comprobar.
 * Si algo no encaja pregunta. Nunca repite una acción ya ejecutada: solo vuelve a mirar.
 */
class SkillRunner(
    private val env: SkillEnvironment,
    private val policy: ActionPolicy,
    private val detector: SensitiveDetector,
    private val supervisor: Supervisor,
    private val coach: Coach,
    private val learning: LearningPolicy,
    private val now: () -> Long = System::currentTimeMillis,
    private val pollMillis: Long = 500,
    private val patienceMillis: Long = 7_000,
) {
    private class Halt(val result: AgentResult, val reason: String) : Exception()

    /** Paso en curso, desde 1, y último tropiezo. Permiten saber dónde se quedó aunque se cancele. */
    @Volatile var position = 0; private set
    @Volatile var problem = ""; private set

    private lateinit var skill: Skill
    private lateinit var values: Map<String, String>
    /** Los valores tal como se enseñan y se registran: los privados, ocultos. */
    private lateinit var visible: Map<String, String>
    private lateinit var steps: MutableList<SkillStep>
    private var spoken = ""
    private var alert = false
    private var paused = 0L
    private var started = 0L
    private var corrected = false
    private val adapted = mutableListOf<String>()
    private val extraVariables = mutableListOf<Variable>()
    private val extraApps = mutableListOf<AppRef>()
    private val answers = mutableListOf<String>()

    suspend fun run(s: Skill, given: Map<String, String>): SkillOutcome {
        skill = s
        values = given
        visible = given.mapValues { (k, v) -> if (s.variables.any { it.name == k && !it.remember }) "•••" else v }
        steps = s.steps.toMutableList()
        // Lo que el usuario escribió en la habilidad o acaba de dar como variable es suyo, no de la pantalla.
        spoken = (listOf(s.name) + s.steps.map { Template.fill(it.text, given) } + given.values).joinToString(" ")
        started = now()
        var i = 0
        try {
            while (i < steps.size) {
                currentCoroutineContext().ensureActive()
                position = i + 1; problem = ""
                if ((now() - started - paused) / 1000 > s.maxSeconds) throw Halt(AgentResult.Stopped("Llegué al límite de ${s.maxSeconds} segundos"), "límite de tiempo")
                waiting { coach.checkpoint(i + 1, steps[i]) }?.let { h -> i = apply(h, i, done = false) } ?: run { i = step(i) }
            }
        } catch (h: Halt) {
            return SkillOutcome(h.result, i + 1, h.reason, adapted, proposal(), answers.joinToString("\n"))
        }
        val end = Template.fill(s.expect, values)
        val verified = if (end.isNotEmpty()) await { it.shows(end) } != null else proofs == steps.size - skipped && steps.isNotEmpty()
        return SkillOutcome(AgentResult.Completed("«${s.name}» terminó: ${steps.size - skipped} pasos." + answers.joinToString("") { "\n$it" }, verified), adapted = adapted, proposal = proposal(), answer = answers.joinToString("\n"))
    }

    private var proofs = 0
    private var skipped = 0

    /** Solo se propone lo que cambió de verdad; guardar es decisión del usuario. */
    private fun proposal(): Skill? = if (!corrected && adapted.isEmpty()) null else skill.copy(
        steps = steps.toList(), variables = (skill.variables + extraVariables).distinctBy { it.name }, apps = (skill.apps + extraApps).distinctBy { it.packageName },
    ).takeIf { it != skill }

    /** Aplica la decisión del usuario y devuelve el índice por el que seguir. */
    private fun apply(h: Help, i: Int, done: Boolean): Int = when (h) {
        Help.Continue -> if (done) i + 1 else i
        Help.Skip -> { skipped++; supervisor.onStep(i + 1, "Saltado: ${steps[i].describe()}"); i + 1 }
        Help.Stop -> throw Halt(AgentResult.Stopped("Detenido por ti en el paso ${i + 1}"), "lo detuviste")
        is Help.Retarget -> { steps[i] = steps[i].copy(target = h.target); corrected = true; i }
        is Help.Demonstrated -> {
            if (h.steps.isEmpty()) if (done) i + 1 else i else {
                if (!done) steps.removeAt(i)
                val at = if (done) i + 1 else i
                steps.addAll(at, h.steps)
                extraVariables += h.variables; extraApps += h.apps
                corrected = true
                proofs += h.steps.size
                supervisor.onStep(i + 1, "Aprendido de ti: " + h.steps.joinToString(", ") { it.describe() })
                at + h.steps.size
            }
        }
    }

    private suspend fun step(i: Int): Int {
        val p = steps[i]
        val n = i + 1
        if (p.onlyIf.isNotEmpty() || p.unless.isNotEmpty()) {
            val yes = Template.fill(p.onlyIf, values)
            val no = Template.fill(p.unless, values)
            val s = (if (yes.isNotEmpty()) await(patienceMillis / 2) { it.shows(yes) } else null) ?: look()
            if (yes.isNotEmpty() && s?.shows(yes) != true || no.isNotEmpty() && s?.shows(no) == true) {
                skipped++
                supervisor.onStep(n, "Saltado por su condición: ${p.describe()}")
                return i + 1
            }
        }
        return when (p.kind) {
            StepKind.OPEN_APP -> open(p, i)
            StepKind.TAP, StepKind.TYPE -> act(p, i)
            StepKind.SCROLL -> scroll(p, i)
            StepKind.WAIT -> {
                supervisor.onStep(n, shown(p))
                if (await(patience(p)) { it.shows(Template.fill(p.expect, values)) } != null) { proofs++; i + 1 } else trouble(i, "no aparece «${Template.fill(p.expect, values)}»", done = true)
            }
            StepKind.BACK, StepKind.HOME -> {
                supervisor.onStep(n, shown(p))
                val s = look() ?: return trouble(i, "no puedo leer la pantalla", done = false)
                val error = env.perform(if (p.kind == StepKind.BACK) AgentAction.Back else AgentAction.Home, s)
                if (error != null) trouble(i, error, done = false) else if (p.kind == StepKind.HOME) { proofs++; delay(pollMillis); i + 1 } else check(p, i, s)
            }
            StepKind.NEXUS -> {
                val text = Template.fill(p.text, values)
                supervisor.onStep(n, shown(p))
                if (SkillValidator.command(text) == null || Redactor.hasSecret(text)) return trouble(i, "no puedo hacer «${text.clip(60)}» dentro de una habilidad", done = false)
                val (ok, answer) = env.command(text)
                if (!ok) trouble(i, answer, done = false)
                else { answers += answer; if (p.expect.isEmpty() || answer.fold().contains(Template.fill(p.expect, values).fold())) { proofs++; i + 1 } else trouble(i, "la respuesta no contiene «${Template.fill(p.expect, values)}»", done = true) }
            }
        }
    }

    private suspend fun open(p: SkillStep, i: Int): Int {
        val label = skill.label(p.app)
        (learning.blocked(p.app, label))?.let { throw Halt(AgentResult.NeedsUser("No puedo abrir $label: $it."), it) }
        supervisor.onStep(i + 1, "Abrir $label")
        env.launch(p.app)?.let { return trouble(i, it, done = false) }
        val want = Template.fill(p.expect, values)
        val s = await(patience(p)) { it.packageName == p.app && (want.isEmpty() || it.shows(want)) }
        if (s != null) { proofs++; return i + 1 }
        // La pantalla inicial de una aplicación cambia a menudo: basta con que esté abierta.
        return if (look()?.packageName == p.app) i + 1 else trouble(i, "$label no se abrió", done = false)
    }

    private suspend fun act(p: SkillStep, i: Int): Int {
        val n = i + 1
        val target = p.target!!.let { it.copy(label = Template.fill(it.label, values)) }
        val editable = p.kind == StepKind.TYPE
        var found: Pair<ScreenSnapshot, Match.Found>? = null
        var why = "no encuentro ${target.name()}"
        fun check(s: ScreenSnapshot): Boolean {
            if (s.packageName != p.app) { why = "se abrió ${s.appLabel} en lugar de ${skill.label(p.app)}"; return false }
            return when (val m = Locator.find(target, s, editable)) {
                is Match.Found -> { found = s to m; true }
                is Match.Doubt -> { why = "no encuentro ${target.name()}: ${m.reason}"; false }
                Match.Missing -> { why = "no encuentro ${target.name()}"; false }
            }
        }
        var here = await(patience(p)) { check(it) }
        // Puede haber quedado más abajo. Desplazarse no cambia nada, así que se puede probar sin preguntar.
        var turns = 0
        while (here == null && turns++ < 4) {
            val s = look()?.takeIf { it.packageName == p.app && it.nodes.any { n -> n.scrollable } } ?: break
            if (env.perform(AgentAction.Scroll(true), s) != null) break
            delay(pollMillis)
            val after = look() ?: break
            if (check(after)) here = after else if (after.fingerprint == s.fingerprint) break
        }
        if (found == null && p.kind == StepKind.TAP) {
            // Tocar un campo solo servía para llegar al siguiente, donde se escribe. Si ese ya está a la vista, sobra.
            val next = steps.getOrNull(i + 1)?.takeIf { it.kind == StepKind.TYPE && it.app == p.app }
                ?.takeIf { target.role == "campo" || Locator.similarity(target.label, it.target!!.hint) >= 0.5 }
            val s = look()
            if (next != null && s != null && s.packageName == p.app && Locator.find(next.target!!, s, editable = true) is Match.Found) {
                supervisor.onStep(n, "Me adapto: ${target.name()} no hace falta, el campo ya está a la vista")
                skipped++
                return i + 1
            }
        }
        var (screen, match) = found ?: return trouble(i, why, done = false)

        val text = if (editable) Template.fill(p.text, values) else ""
        fun action(node: ScreenNode) = if (editable) AgentAction.TypeText(node.id, text, p.submit) else AgentAction.Tap(node.id)
        fun words(shown: String) = if (editable) "Escribir «${shown.clip(60)}» en ${target.name()}" + (if (p.submit) " y pulsar Intro" else "") else "Pulsar ${if (match.node.label.isNotEmpty()) "«${match.node.label.clip(50)}»" else target.name()}"
        val what = words(Template.fill(p.text, visible))
        if (match.note.isNotEmpty()) supervisor.onStep(n, "Me adapto: ${match.note}")
        when (val v = policy.judge(action(match.node), named(screen, match.node), spoken, alert)) {
            Verdict.Allow -> Unit
            is Verdict.Block -> { if (v.mistake) return trouble(i, v.reason, done = false); throw Halt(AgentResult.NeedsUser("No puedo hacer «$what»: ${v.reason}."), v.reason) }
            is Verdict.Confirm -> {
                supervisor.onStep(n, "Esperando tu permiso: $what")
                if (!waiting { supervisor.confirm(words(text), v.reason) }) throw Halt(AgentResult.Stopped("No autorizaste: $what"), "no lo autorizaste")
                // Mientras decidías, la pantalla pudo cambiar: se vuelve a localizar exactamente lo mismo.
                val again = look()
                if (again == null || !check(again) || found!!.second.node.label != match.node.label) return trouble(i, "la pantalla cambió mientras esperaba tu permiso", done = false)
                screen = found!!.first; match = found!!.second
                (policy.judge(action(match.node), named(screen, match.node), spoken, alert) as? Verdict.Block)?.let { throw Halt(AgentResult.NeedsUser("No puedo hacer «$what»: ${it.reason}."), it.reason) }
            }
        }
        env.point(match.node, what)
        supervisor.onStep(n, what)
        currentCoroutineContext().ensureActive()
        val on = if (screen.node(match.node.id) == null) screen.copy(nodes = screen.nodes + match.node) else screen
        env.perform(action(match.node), on)?.let { return trouble(i, it, done = false) }
        if (match.note.isNotEmpty()) {
            adapted += "Paso $n: ${match.note}"
            val fresh = Locator.target(match.node, screen)
            // Se conserva la variable si el texto venía de ella.
            steps[i] = p.copy(target = if (Template.names(p.target.label).isEmpty()) fresh.copy(pick = p.target.pick, order = p.target.order) else p.target.copy(viewId = fresh.viewId, x = fresh.x, y = fresh.y))
        }
        return check(p, i, screen)
    }

    private suspend fun scroll(p: SkillStep, i: Int): Int {
        val next = steps.getOrNull(i + 1)?.takeIf { it.kind == StepKind.TAP || it.kind == StepKind.TYPE }
        fun ready(s: ScreenSnapshot) = next != null && s.packageName == next.app && Locator.find(next.target!!.let { it.copy(label = Template.fill(it.label, values)) }, s, next.kind == StepKind.TYPE) is Match.Found && !next.target.onlyPosition
        for (turn in 1..p.times) {
            val s = await(patience(p)) { it.packageName == p.app } ?: return trouble(i, "no estoy en ${skill.label(p.app)}", done = false)
            // Lo que se buscaba ya está a la vista.
            if (ready(s)) break
            supervisor.onStep(i + 1, shown(p))
            if (env.perform(AgentAction.Scroll(p.down), s) != null) break
            delay(pollMillis)
        }
        proofs++
        return i + 1
    }

    /** La acción ya se hizo: se espera su efecto, y si no llega se pregunta. Nunca se hace otra vez. */
    private suspend fun check(p: SkillStep, i: Int, before: ScreenSnapshot): Int {
        val want = Template.fill(p.expect, values)
        val typed = if (p.kind == StepKind.TYPE && !p.submit) Template.fill(p.text, values) else ""
        // Una búsqueda depende de la red, no solo del teléfono. En cuanto aparece lo esperado se sigue, así que esperar más no retrasa nada.
        val ok = await(patience(p) * if (p.submit) 4 else 1) { s -> if (want.isNotEmpty()) s.shows(want) else if (typed.isNotEmpty()) s.shows(typed) else s.fingerprint != before.fingerprint }
        // Que algo haya cambiado basta para seguir, pero no demuestra que saliera como se quería.
        if (ok != null) { if (want.isNotEmpty() || typed.isNotEmpty()) proofs++; return i + 1 }
        val after = look()
        // No apareció el texto esperado, pero el siguiente paso ya se puede hacer: era un detalle, no un fallo.
        val next = steps.getOrNull(i + 1)
        if (after != null && after.fingerprint != before.fingerprint && next?.target != null && !next.target.onlyPosition && after.packageName == next.app &&
            Locator.find(next.target.let { it.copy(label = Template.fill(it.label, values)) }, after, next.kind == StepKind.TYPE) is Match.Found) return i + 1
        val reason = when {
            after != null && after.packageName != p.app && p.kind != StepKind.BACK && skill.apps.none { it.packageName == after.packageName } -> "se abrió ${after.appLabel}, que no forma parte de esta habilidad"
            want.isNotEmpty() -> "lo hice, pero no aparece «$want»"
            else -> "lo hice, pero la pantalla no cambió"
        }
        return trouble(i, reason, done = true)
    }

    private suspend fun trouble(i: Int, reason: String, done: Boolean): Int {
        val p = steps[i]
        problem = reason
        supervisor.onStep(i + 1, "Problema: $reason")
        return when (p.onFail) {
            OnFail.SKIP -> { if (!done) skipped++; i + 1 }
            OnFail.STOP -> throw Halt(AgentResult.Stopped("Paso ${i + 1}: $reason"), reason)
            OnFail.ASK -> {
                val h = waiting { coach.help(i + 1, p.copy(target = p.target?.let { it.copy(label = Template.fill(it.label, values)) }), reason, done) }
                if (h == Help.Stop) throw Halt(AgentResult.Stopped("Paso ${i + 1}: $reason"), reason)
                apply(h, i, done)
            }
        }
    }

    private suspend fun <T> waiting(block: suspend () -> T): T { val t = now(); return block().also { paused += now() - t } }

    /** Mira hasta que se cumpla la condición o se acabe la paciencia. */
    private suspend fun await(millis: Long = patienceMillis, ok: (ScreenSnapshot) -> Boolean): ScreenSnapshot? {
        val end = now() + millis
        while (true) {
            look()?.let { if (ok(it)) return it }
            if (now() >= end) return null
            delay(pollMillis)
        }
    }

    private suspend fun look(): ScreenSnapshot? {
        val (s, suspicious) = ScreenSerializer.sanitize(env.observe() ?: return null)
        if (suspicious && !alert) { alert = true; supervisor.onAlert() }
        detector.blockedScreen(s)?.let { throw Halt(AgentResult.NeedsUser("Me detuve porque $it. Haz ese paso tú y vuelve a pedirme el resto."), it) }
        return s
    }

    /** Para la revisión de seguridad, un botón sin texto se juzga por su identificador («send_button»). */
    private fun named(s: ScreenSnapshot, n: ScreenNode): ScreenSnapshot {
        val judged = if (n.label.isEmpty() && n.viewId.isNotEmpty()) n.copy(label = n.viewId.replace('_', ' ')) else n
        return s.copy(nodes = s.nodes.filter { it.id != n.id } + judged)
    }

    private fun patience(p: SkillStep) = maxOf(patienceMillis, minOf(p.waitMs * 3L, 25_000L))
    private fun shown(p: SkillStep) = Template.fill(p.describe(), visible)
}
