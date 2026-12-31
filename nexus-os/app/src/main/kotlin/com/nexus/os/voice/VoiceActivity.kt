package com.nexus.os.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.graph
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import kotlinx.coroutines.flow.map
import com.nexus.os.ui.NexusTheme
import com.nexus.os.core.motion.Pulse
import com.nexus.os.ui.NexusCore
import com.nexus.os.ui.Panel

/** Dictado sobre la aplicación que estés usando: al terminar se cierra y la orden actúa ahí mismo. */
class VoiceActivity : ComponentActivity() {
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen() else finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NexusTheme(graph.settings.value.calm) {
                val voice by graph.listener.flow.collectAsStateWithLifecycle()
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(remember { MutableInteractionSource() }, null) { finish() }, contentAlignment = Alignment.BottomCenter) {
                    Column(
                        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).navigationBarsPadding().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        NexusCore(if (voice.error != null) Pulse.ERROR else if (voice.listening) Pulse.LISTENING else Pulse.IDLE, Modifier.width(180.dp).height(150.dp), level = remember { graph.listener.flow.map { it.level } })
                        Text(voice.error ?: voice.partial.ifEmpty { if (voice.listening) "Te escucho" else "Preparando el micrófono…" }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Row {
                            if (voice.error != null) TextButton(onClick = ::listen) { Text("Reintentar") }
                            TextButton(onClick = ::finish) { Text("Cancelar") }
                        }
                    }
                }
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun listen() = graph.listener.start { text -> finish(); graph.assistant.send(text, spoken = true, fromOverlay = true) }

    override fun onStop() { super.onStop(); graph.listener.stop(); if (!isFinishing) finish() }
}
