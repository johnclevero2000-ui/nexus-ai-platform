package com.nexus.os.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.assistant.AssistantEngine
import com.nexus.os.assistant.Mode
import com.nexus.os.core.motion.Pulse
import com.nexus.os.core.motion.Pulses
import com.nexus.os.data.Message
import com.nexus.os.voice.ListenState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@Composable
fun NewConversationButton(graph: AppGraph) = IconButton(onClick = { graph.assistant.open(null) }) { Icon(Icons.Rounded.Add, "Nueva conversación", tint = Ink) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantScreen(graph: AppGraph, onReport: (Long) -> Unit, onSettings: () -> Unit, onPage: (Page) -> Unit, onRoutine: () -> Unit, onCode: () -> Unit) {
    val context = LocalContext.current
    val id by graph.assistant.conversation.collectAsStateWithLifecycle()
    val stored by remember(id) { (id?.let(graph.dao::messages) ?: flowOf(emptyList())).map { id to it } }.collectAsStateWithLifecycle(null)
    // Al cambiar de conversación no se enseñan ni un instante los mensajes de la anterior.
    val messages = stored?.takeIf { it.first == id }?.second.orEmpty()
    val turn by graph.assistant.turn.collectAsStateWithLifecycle()
    val agent by graph.agent.state.collectAsStateWithLifecycle()
    // El volumen cambia muchas veces por segundo: solo lo escucha el núcleo.
    val voice by remember { graph.listener.flow.map { it.copy(level = 0f) }.distinctUntilChanged() }.collectAsStateWithLifecycle(ListenState())
    val level = remember { graph.listener.flow.map { it.level } }
    var text by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(Mode.AUTO) }
    /** Último error que el usuario ya descartó. */
    var seen by rememberSaveable { mutableLongStateOf(0L) }
    val list = rememberLazyListState(); val focus = remember { FocusRequester() }

    val listen = { graph.listener.start { graph.assistant.send(it, mode, spoken = true) } }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen() }
    fun send() { if (text.isNotBlank() && !turn.busy) { graph.assistant.send(text, mode); text = "" } }
    val dictate = { if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen() else askMic.launch(Manifest.permission.RECORD_AUDIO) }

    val failed = messages.lastOrNull()?.takeIf { it.source == "error" && it.id != seen && !turn.busy }
    val pulse = Pulses.of(id, voice.error != null || failed != null, voice.listening, Pulses.Work(turn.busy, turn.chat), Pulses.Work(agent.running, agent.chat), agent.acting || agent.pausable)
    val mine = turn.busy && (turn.chat == null || turn.chat == id)
    val empty = messages.isEmpty() && !mine
    LaunchedEffect(messages.size, turn.streaming.length / 40, agent.steps.size) {
        val n = list.layoutInfo.totalItemsCount
        if (n > 0) list.animateScrollToItem(n - 1)
    }

    Column(Modifier.fillMaxSize()) {
        if (empty) Welcome(graph, pulse, level, Modifier.weight(1f), WindowInsets.isImeVisible, onSettings) { a -> when (a) { Start.RESEARCH -> onPage(Page.RESEARCH); Start.SCREEN -> { mode = Mode.TASK; runCatching { focus.requestFocus() } }; Start.ROUTINE -> onRoutine(); Start.CODE -> onCode() } }
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(messages, key = { it.id }) { Box(Modifier.animateItem()) { Bubble(it, { ids -> graph.radarGo.value = com.nexus.os.RadarGo(ids) }, onReport) } }
            if (mine && turn.streaming.isNotEmpty()) item("turno") { Bubble(Message(0, 0, "assistant", turn.streaming, 0)) }
            if (agent.running) item("agente") {
                NexusCard(highlight = true) {
                    Text(agent.task, fontWeight = FontWeight.Bold)
                    if (agent.plan.isNotEmpty()) PlanView(agent.plan, agent.stage)
                    agent.steps.takeLast(4).forEach { Hint("• $it") }
                }
            }
        }
        Status(pulse, !empty, level, agent.running, agent.alert, voice.error, failed != null, { graph.agent.stop("Detenido por ti") }, { graph.listener.clearError(); failed?.let { seen = it.id } }) {
            if (voice.error != null) { graph.listener.clearError(); dictate() } else messages.lastOrNull { it.role == "user" }?.let { m -> seen = failed?.id ?: seen; graph.assistant.send(m.text, mode) }
        }
        Composer(voice, text, { text = it }, mode, { mode = it }, turn.busy, focus, ::send, dictate, graph.listener::stop, graph.assistant::stop, onPage) { graph.assistant.send(it) }
    }
}

/** Qué está pasando, con palabras, y siempre encima del cuadro de escritura: DETENER no puede quedar tapado. */
@Composable
private fun Status(pulse: Pulse, core: Boolean, level: Flow<Float>, controlling: Boolean, alert: Boolean, voiceError: String?, failed: Boolean, onStop: () -> Unit, onDismiss: () -> Unit, onRetry: () -> Unit) {
    // En el inicio vacío ya lo dicen el núcleo grande y su título.
    if (!controlling && (pulse == Pulse.IDLE || !core && pulse == Pulse.LISTENING)) return
    val text = when {
        pulse == Pulse.ERROR -> voiceError ?: if (failed) "No salió bien. El motivo está en el último mensaje." else ""
        pulse == Pulse.LISTENING -> "Te escucho"
        controlling && alert -> "Controlando el teléfono · texto sospechoso en pantalla"
        controlling -> if (pulse == Pulse.EXECUTING) "Controlando el teléfono" else "Controlando el teléfono · decidiendo"
        else -> "Pensando…"
    }
    val bad = pulse == Pulse.ERROR && !controlling
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).background(Panel, RoundedCornerShape(16.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (core) NexusCore(pulse, Modifier.size(48.dp), compact = true, level = level)
        if (pulse == Pulse.ERROR) Icon(Icons.Rounded.Warning, "Error", Modifier.size(20.dp), tint = Alert)
        Text(text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = if (alert && controlling) Alert else Ink)
        if (controlling) StopButton(onClick = onStop)
    }
        if (bad) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = onDismiss) { Text("Cerrar", color = Ink) }; TextButton(onClick = onRetry) { Text("Reintentar") } }
    }
}

private val ModeLabel = mapOf(Mode.AUTO to "Automático", Mode.CHAT to "Conversar", Mode.TASK to "Tarea en pantalla")
private val ModeDetail = mapOf(Mode.AUTO to "NEXUS decide si conversa o actúa", Mode.CHAT to "Solo responde, no toca nada", Mode.TASK to "Usa otras aplicaciones por ti")

@Composable
private fun Composer(voice: ListenState, text: String, onText: (String) -> Unit, mode: Mode, onMode: (Mode) -> Unit, busy: Boolean, focus: FocusRequester, send: () -> Unit, dictate: () -> Unit, stopVoice: () -> Unit, stopTurn: () -> Unit, onPage: (Page) -> Unit, order: (String) -> Unit) = Column(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp).background(Field, RoundedCornerShape(23.dp)).border(1.dp, Line, RoundedCornerShape(23.dp)),
) {
    val clear = Color.Transparent
    TextField(
        value = if (voice.listening) voice.partial else text, onValueChange = onText, modifier = Modifier.fillMaxWidth().focusRequester(focus), enabled = !voice.listening,
        placeholder = { Text(if (voice.listening) "Te escucho…" else "Escribe o habla") }, maxLines = 5,
        colors = TextFieldDefaults.colors(focusedContainerColor = clear, unfocusedContainerColor = clear, disabledContainerColor = clear, focusedIndicatorColor = clear, unfocusedIndicatorColor = clear, disabledIndicatorColor = clear, disabledTextColor = Ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
    )
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        MoreMenu("Acciones y adjuntos", listOf(
            MenuItem("Leer o preguntar sobre una foto", Icons.Rounded.PhotoCamera) { onPage(Page.VISUAL) }, MenuItem("Abrir un archivo", Icons.Rounded.Folder) { onPage(Page.FILES) },
            MenuItem("Enciende la linterna", Icons.Rounded.Lightbulb, enabled = !busy) { order("Enciende la linterna") }, MenuItem("Recuérdame tomar agua en 30 minutos", Icons.Rounded.Schedule, enabled = !busy) { order("Recuérdame tomar agua en 30 minutos") },
            MenuItem("Lee mis notificaciones", Icons.Rounded.Notifications, enabled = !busy) { order("Lee mis notificaciones") }, MenuItem("Haz un informe sobre el volcán Huaynaputina", Icons.Rounded.EditNote, enabled = !busy) { order("Haz un informe sobre el volcán Huaynaputina") },
            MenuItem("¿Qué puedes hacer?", Icons.Rounded.TouchApp, enabled = !busy) { order("¿Qué puedes hacer?") },
        ), icon = Icons.Rounded.Add)
        var open by remember { mutableStateOf(false) }
        Box(Modifier.weight(1f)) {
            Row(Modifier.heightIn(min = 48.dp).clickable(role = Role.DropdownList, onClickLabel = "Cambiar el modo") { open = true }.semantics { stateDescription = "Modo actual" }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) { Text(ModeLabel.getValue(mode), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = if (mode == Mode.AUTO) Mist else Accent); Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp), tint = Neutral) }
            DropdownMenu(open, { open = false }, containerColor = PanelHigh) { ModeLabel.forEach { (m, l) -> DropdownMenuItem({ Column { Text(l); Hint(ModeDetail.getValue(m)) } }, { open = false; onMode(m) }, trailingIcon = { if (m == mode) Icon(Icons.Rounded.Check, "Elegido", tint = Accent) }) } }
        }
        val red = IconButtonDefaults.filledIconButtonColors(containerColor = Brand, contentColor = Color.White); val round = Modifier.size(48.dp)
        when {
            voice.listening -> FilledIconButton(stopVoice, round, shape = CircleShape, colors = red) { Icon(Icons.Rounded.Stop, "Dejar de escuchar") }
            busy -> FilledIconButton(stopTurn, round, shape = CircleShape, colors = red) { Icon(Icons.Rounded.Stop, "Detener respuesta") }
            text.isNotBlank() -> { IconButton(dictate) { Icon(Icons.Rounded.Mic, "Hablar", tint = Neutral) }; FilledIconButton(send, round, shape = CircleShape, colors = red) { Icon(Icons.AutoMirrored.Rounded.Send, "Enviar") } }
            else -> FilledIconButton(dictate, round, shape = CircleShape, colors = red) { Icon(Icons.Rounded.Mic, "Hablar") }
        }
    }
}

private enum class Start(val title: String, val detail: String, val icon: ImageVector) {
    RESEARCH("Investigar", "Un informe con fuentes", Icons.Rounded.TravelExplore), SCREEN("Usar pantalla", "Tareas con tu celular", Icons.Rounded.TouchApp),
    ROUTINE("Crear rutina", "Cada día, a su hora", Icons.Rounded.Repeat), CODE("Programar", "Proyectos en Code", Icons.Rounded.Code),
}

@Composable
private fun Welcome(graph: AppGraph, pulse: Pulse, level: Flow<Float>, modifier: Modifier, typing: Boolean, onSettings: () -> Unit, onPick: (Start) -> Unit) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val hasKey = remember { graph.secrets.hasApiKey() }; val scale = LocalDensity.current.fontScale
    val single = scale > 1.35f || maxWidth < 330.dp && scale > 1.1f
    // En pantallas bajas se encoge primero el dibujo; con el teclado abierto desaparece.
    val room = maxHeight - (if (single) 420.dp else 215.dp) * scale - 60.dp
    val wave: Dp = if (typing || room < 84.dp) 0.dp else minOf(room, 240.dp)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        if (wave > 0.dp) NexusCore(pulse, Modifier.widthIn(max = 280.dp).fillMaxWidth().height(wave), level = level)
        Text(if (pulse == Pulse.LISTENING) "Te escucho" else "¿Qué hacemos hoy?", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        if (!typing) Start.entries.chunked(if (single) 1 else 2).forEach { row -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { Shortcut(it, Modifier.weight(1f).fillMaxHeight()) { onPick(it) } } } }
        if (!hasKey) NexusCard(highlight = true) {
            Text("Falta tu clave de OpenUncensored", fontWeight = FontWeight.Bold)
            Hint("Las órdenes del teléfono ya funcionan. Para conversar y hacer tareas de varios pasos añade tu clave.")
            OutlinedButton(onClick = onSettings) { Text("Configurar") }
        }
    }
}

@Composable
private fun Shortcut(s: Start, modifier: Modifier, onClick: () -> Unit) = Column(modifier.background(Panel, RoundedCornerShape(18.dp)).border(1.dp, Line, RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Icon(s.icon, null, Modifier.size(24.dp), tint = Accent); Icon(Icons.Rounded.ArrowOutward, null, Modifier.size(18.dp), tint = Neutral) }
    Text(s.title, fontWeight = FontWeight.Bold); Text(s.detail, style = MaterialTheme.typography.bodySmall, color = Mist)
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
                    .background(if (mine) Chosen else Panel, RoundedCornerShape(20.dp, 20.dp, if (mine) 6.dp else 20.dp, if (mine) 20.dp else 6.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                SelectionContainer { Text(m.text, color = if (m.source == "error") Alert else MaterialTheme.colorScheme.onSurface) }
                if (report != null) Button(onClick = { onReport(report) }) { Text("Abrir informe") }
                if (radar != null) Button(onClick = { onRadar(radar) }) { Text("Ver en Radar") }
            }
            if (!mine && m.source.isNotEmpty() && report == null && radar == null) Text(
                when (m.source) { "detenido" -> "Detenido"; "local" -> "En el teléfono · 0 tokens"; "resumen" -> "OpenUncensored"; "caché" -> "Caché · 0 tokens"; "agente" -> "Agente"; "error" -> "⚠ Error"; else -> m.source },
                Modifier.padding(start = 8.dp, top = 2.dp), style = MaterialTheme.typography.labelSmall, color = Mist,
            )
        }
    }
}

/** Etapas de la tarea con la actual resaltada. */
@Composable
private fun PlanView(plan: List<String>, stage: Int) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    plan.forEachIndexed { i, step ->
        val color = when { i + 1 < stage -> Good; i + 1 == stage -> MaterialTheme.colorScheme.onSurface; else -> Mist }
        Text((if (i + 1 < stage) "✓ " else "${i + 1}. ") + step, color = color, style = MaterialTheme.typography.bodyMedium)
    }
}
