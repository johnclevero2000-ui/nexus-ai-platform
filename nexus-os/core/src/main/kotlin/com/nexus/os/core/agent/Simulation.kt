package com.nexus.os.core.agent

import com.nexus.os.core.safety.ActionPolicy
import com.nexus.os.core.safety.Verdict

/**
 * Ensayo de una tarea sin tocar el teléfono: qué pasos daría, cuáles pedirían permiso y cuáles están prohibidos. Pasa por la misma revisión de
 * seguridad que la ejecución real. La idea del modo de ensayo viene de mm-freefall (MIT); el código es propio.
 */
object Simulation {
    data class Line(val step: String, val verdict: Verdict)

    /** Null si la tarea no se entiende sin IA: entonces no hay forma honesta de saber los pasos por adelantado. */
    fun of(task: String, policy: ActionPolicy): List<Line>? {
        val steps = LocalPlanner.forTask(task, null)?.route ?: return null
        var app = "la aplicación actual"
        return steps.map { s ->
            fun on(node: ScreenNode) = ScreenSnapshot("ensayo", app, listOf(node))
            val box = Box(0, 0, 10, 10)
            val verdict = when (s) {
                is LocalPlanner.Step.Open -> policy.judge(AgentAction.OpenApp(s.app), on(ScreenNode(1, "boton", s.app, box, clickable = true)), task).also { app = s.app }
                is LocalPlanner.Step.Search -> policy.judge(AgentAction.TypeText(1, s.query, true), on(ScreenNode(1, "campo", "Buscar", box, editable = true)), task)
                is LocalPlanner.Step.Press -> policy.judge(AgentAction.Tap(1), on(ScreenNode(1, "boton", s.label, box, clickable = true)), task)
                is LocalPlanner.Step.Write -> policy.judge(AgentAction.TypeText(1, s.text, false), on(ScreenNode(1, "campo", "Texto", box, editable = true)), task)
                is LocalPlanner.Step.Scroll -> Verdict.Allow
                LocalPlanner.Step.Back, LocalPlanner.Step.Home -> Verdict.Allow
            }
            Line(LocalPlanner.describe(s).replaceFirstChar(Char::uppercase), verdict)
        }
    }

    fun text(lines: List<Line>): String = lines.mapIndexed { i, l -> "${i + 1}. ${l.step}" + when (val v = l.verdict) { Verdict.Allow -> ""; is Verdict.Confirm -> "\n   ✋ Te pediría permiso: ${v.reason}"; is Verdict.Block -> "\n   ⛔ No lo haría: ${v.reason}" } }.joinToString("\n") +
        (if (lines.any { it.verdict is Verdict.Block }) "\n\nSe detendría en el paso prohibido." else "") + "\n\nEs un ensayo: no toqué nada y no gasté tokens. En la pantalla real puede faltar algún botón, y entonces me detendría."
}
