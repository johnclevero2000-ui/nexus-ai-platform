package com.nexus.os.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.core.motion.Pulse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import nexus.motion.NexusWaveView

/**
 * El núcleo de ondas. Una sola implementación para todos los tamaños. Se mueve solo en la pantalla visible y se para con el ahorro de batería,
 * sin animaciones en Android o con «Reducir movimiento». [level] es el volumen que ya mide el dictado: aquí no se abre ningún micrófono.
 */
@Composable
fun NexusCore(pulse: Pulse, modifier: Modifier = Modifier, compact: Boolean = false, level: Flow<Float>? = null) {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val calm = LocalCalm.current; val resumed = state.isAtLeast(Lifecycle.State.RESUMED)
    // Solo se escucha el volumen mientras se dicta, y cada muestra actualiza esta vista, no la pantalla.
    val loud = remember(level, pulse == Pulse.LISTENING) { if (pulse == Pulse.LISTENING && level != null) level else emptyFlow() }.collectAsStateWithLifecycle(0f)
    AndroidView(factory = { c -> if (compact) NexusWaveView(c, 36, 80) else NexusWaveView(c) }, modifier = modifier) { wave ->
        wave.setActive(resumed); wave.setReducedMotion(calm)
        wave.setMode(when (pulse) { Pulse.ERROR -> NexusWaveView.Mode.ERROR; Pulse.LISTENING -> NexusWaveView.Mode.LISTENING; Pulse.EXECUTING -> NexusWaveView.Mode.EXECUTING; Pulse.THINKING -> NexusWaveView.Mode.THINKING; Pulse.IDLE -> NexusWaveView.Mode.IDLE })
        if (pulse == Pulse.LISTENING) wave.setVoiceLevel(loud.value)
        // Al volver de los ajustes de Android pudo cambiar la escala de animación.
        if (resumed) wave.refreshMotion()
    }
}

/** La N de NEXUS, de doble trazo. */
@Composable
fun NexusMark(size: Dp = 26.dp) = Canvas(Modifier.size(size)) {
    val w = this.size.width; val h = this.size.height
    fun n(dx: Float) = Path().apply { moveTo(w * (0.12f + dx), h * 0.88f); lineTo(w * (0.12f + dx), h * 0.12f); lineTo(w * (0.68f + dx), h * 0.88f); lineTo(w * (0.68f + dx), h * 0.12f) }
    drawPath(n(0f), Brand, style = Stroke(w * 0.115f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(n(0.2f), Accent, style = Stroke(w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
