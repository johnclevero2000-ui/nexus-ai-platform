package com.nexus.os.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.assistant.AssistantEngine
import com.nexus.os.assistant.Mode
import com.nexus.os.data.Message
import kotlinx.coroutines.flow.flowOf

@Composable
fun NewConversationButton(graph: AppGraph) = IconButton(onClick = { graph.assistant.open(null) }) { Icon(Icons.Rounded.Add, "Nueva conversación") }

@Composable
fun AssistantScreen(graph: AppGraph, onReport: (Long) -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val id by graph.assistant.conversation.collectAsStateWithLifecycle()
    val messages by remember(id) { id?.let(graph.dao::messages) ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    val turn by graph.assistant.turn.collectAsStateWithLifecycle()
    val agent by graph.agent.state.collectAsStateWithLifecycle()
    val voice by graph.listener.flow.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(Mode.AUTO) }
    val list = rememberLazyListState()

    val listen = { graph.listener.start { graph.assistant.send(it, mode, spoken = true) } }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen() }
    fun send() { if (text.isNotBlank() && !turn.busy) { graph.assistant.send(text, mode); text = "" } }

    val state = when {
        voice.listening -> OrbState.LISTENING
        agent.running -> OrbState.ACTING
        turn.busy -> OrbState.THINKING
        else -> OrbState.IDLE
    }
    LaunchedEffect(messages.size, turn.streaming.length / 40, agent.steps.size) {
        val n = list.layoutInfo.totalItemsCount
        if (n > 0) list.animateScrollToItem(n - 1)
    }

    Column(Modifier.fillMaxSize()) {
        if (messages.isEmpty() && !turn.busy) Welcome(graph, state, voice.level, Modifier.weight(1f), onSettings) { graph.assistant.send(it) }
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(messages, key = { it.id }) { Box(Modifier.animateItem()) { Bubble(it, { ids -> graph.radarGo.value = com.nexus.os.RadarGo(ids) }, onReport) } }
            if (turn.busy) item("turno") {
                if (turn.streaming.isNotEmpty()) Bubble(Message(0, 0, "assistant", turn.streaming, 0))
                else Row(verticalAlignment = Alignment.CenterVertically) { Orb(OrbState.THINKING, size = 44.dp); Hint("Pensando…") }
            }
            if (agent.running) item("agente") {
                NexusCard(highlight = true) {
                    Text(if (agent.alert) "Controlando el teléfono · texto sospechoso en pantalla" else "Controlando el teléfono", color = if (agent.alert) Alert else Turquoise)
                    Text(agent.task)
                    if (agent.plan.isNotEmpty()) PlanView(agent.plan, agent.stage)
                    agent.steps.takeLast(4).forEach { Hint("• $it") }
                    Button(onClick = { graph.agent.stop("Detenido por ti") }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("DETENER") }
                }
            }
        }

        voice.error?.let {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, Modifier.weight(1f), color = Alert); TextButton(onClick = graph.listener::clearError) { Text("Cerrar") }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((m, label) in listOf(Mode.AUTO to "Automático", Mode.CHAT to "Conversar", Mode.TASK to "Tarea en pantalla")) {
                FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(label) })
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = if (voice.listening) voice.partial else text, onValueChange = { text = it }, modifier = Modifier.weight(1f), enabled = !voice.listening,
                placeholder = { Text(if (voice.listening) "Te escucho…" else "Escribe o habla") }, maxLines = 5, shape = RoundedCornerShape(24.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            )
            when {
                voice.listening -> FilledIconButton(onClick = graph.listener::stop) { Icon(Icons.Rounded.Stop, "Dejar de escuchar") }
                turn.busy -> FilledIconButton(onClick = graph.assistant::stop) { Icon(Icons.Rounded.Stop, "Detener respuesta") }
                text.isNotBlank() -> FilledIconButton(onClick = ::send) { Icon(Icons.AutoMirrored.Rounded.Send, "Enviar") }
                else -> FilledIconButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen()
                    else askMic.launch(Manifest.permission.RECORD_AUDIO)
                }) { Icon(Icons.Rounded.Mic, "Hablar") }
            }
        }
    }
}

@Composable
private fun Welcome(graph: AppGraph, state: OrbState, level: Float, modifier: Modifier, onSettings: () -> Unit, onPick: (String) -> Unit) {
    val hasKey = remember { graph.secrets.hasApiKey() }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        item { Orb(state, level) }
        item { Text(if (state == OrbState.LISTENING) "Te escucho" else "¿Qué hacemos?", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center) }
        if (!hasKey) item {
            NexusCard(highlight = true) {
                Text("Falta tu clave de OpenUncensored")
                Hint("Las órdenes del teléfono ya funcionan. Para conversar y hacer tareas de varios pasos añade tu clave.")
                Button(onClick = onSettings) { Text("Configurar") }
            }
        }
        items(listOf("Haz un informe sobre el volcán Huaynaputina", "Enciende la linterna", "Recuérdame tomar agua en 30 minutos", "Lee mis notificaciones", "¿Qué puedes hacer?")) { s ->
            SuggestionChip(onClick = { onPick(s) }, label = { Text(s) })
        }
    }
}

@Composable
private fun Bubble(m: Message, onRadar: (List<Long>) -> Unit = {}, onReport: (Long) -> Unit = {}) {
    val radar = m.source.takeIf { it.startsWith(AssistantEngine.RADAR) }?.removePrefix(AssistantEngine.RADAR)?.split(',')?.mapNotNull { it.toLongOrNull() }
    val report = m.source.takeIf { it.startsWith(AssistantEngine.REPORT) }?.removePrefix(AssistantEngine.REPORT)?.toLongOrNull()
    val mine = m.role == "user"
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Column(
                Modifier.widthIn(max = 320.dp)
                    .background(if (mine) MaterialTheme.colorScheme.secondaryContainer else Panel, RoundedCornerShape(20.dp, 20.dp, if (mine) 6.dp else 20.dp, if (mine) 20.dp else 6.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                SelectionContainer { Text(m.text, color = if (m.source == "error") Alert else MaterialTheme.colorScheme.onSurface) }
                if (report != null) Button(onClick = { onReport(report) }) { Text("Abrir informe") }
                if (radar != null) Button(onClick = { onRadar(radar) }) { Text("Ver en Radar") }
            }
            if (!mine && m.source.isNotEmpty() && report == null && radar == null) Text(
                when (m.source) { "local" -> "En el teléfono · 0 tokens"; "resumen" -> "OpenUncensored"; "caché" -> "Caché · 0 tokens"; "agente" -> "Agente"; "error" -> "Error"; else -> m.source },
                Modifier.padding(start = 8.dp, top = 2.dp), style = MaterialTheme.typography.labelSmall, color = Mist,
            )
        }
    }
}

/** Etapas de la tarea con la actual resaltada. */
@Composable
private fun PlanView(plan: List<String>, stage: Int) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    plan.forEachIndexed { i, step ->
        val color = when { i + 1 < stage -> Turquoise; i + 1 == stage -> MaterialTheme.colorScheme.onSurface; else -> Mist }
        Text((if (i + 1 < stage) "✓ " else "${i + 1}. ") + step, color = color, style = MaterialTheme.typography.bodyMedium)
    }
}
