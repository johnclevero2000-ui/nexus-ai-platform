package com.nexus.os.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class OrbState { IDLE, LISTENING, THINKING, ACTING }

/** Asistente visual. En reposo es una imagen fija: solo se anima mientras escucha, piensa o actúa, para no gastar batería. */
@Composable
fun Orb(state: OrbState, level: Float = 0f, size: Dp = 168.dp, modifier: Modifier = Modifier) {
    val loud by animateFloatAsState(level, tween(90), label = "voz")
    if (state == OrbState.IDLE) OrbFrame(24f, 0.35f, 0f, state, modifier.size(size))
    else {
        val t = rememberInfiniteTransition(label = "orbe")
        val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (state == OrbState.THINKING) 2_600 else 5_200, easing = LinearEasing)), label = "giro")
        val pulse by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1_100), RepeatMode.Reverse), label = "pulso")
        OrbFrame(angle, pulse, loud, state, modifier.size(size))
    }
}

@Composable
private fun OrbFrame(angle: Float, pulse: Float, level: Float, state: OrbState, modifier: Modifier) = Canvas(modifier) {
    val r = size.minDimension / 2
    val main = if (state == OrbState.ACTING) Electric else Turquoise
    drawCircle(Brush.radialGradient(listOf(main.copy(alpha = 0.22f + 0.12f * pulse), Color.Transparent), center, r))
    val core = r * (0.40f + 0.04f * pulse + 0.14f * level)
    drawCircle(Brush.radialGradient(listOf(Color(0xFFDFFFFB), main, Electric.copy(alpha = 0.9f), Night), center - Offset(core * 0.25f, core * 0.3f), core * 1.5f), core)
    fun ring(radius: Float, width: Float, color: Color, start: Float, sweep: Float) = drawArc(
        color, start, sweep, false, center - Offset(radius, radius), Size(radius * 2, radius * 2), style = Stroke(width, cap = StrokeCap.Round),
    )
    rotate(angle) {
        ring(r * 0.62f, r * 0.030f, Turquoise, 0f, 110f)
        ring(r * 0.62f, r * 0.030f, Electric, 180f, 70f)
    }
    rotate(-angle * 0.7f) {
        ring(r * 0.78f, r * 0.016f, Electric.copy(alpha = 0.85f), 40f, 150f)
        ring(r * 0.78f, r * 0.016f, Turquoise.copy(alpha = 0.6f), 250f, 40f)
    }
    drawCircle(Color.White.copy(alpha = 0.08f), r * 0.92f, style = Stroke(1.dp.toPx()))
}
