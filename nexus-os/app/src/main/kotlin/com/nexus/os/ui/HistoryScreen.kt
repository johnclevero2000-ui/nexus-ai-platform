package com.nexus.os.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Help
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.util.fold
import com.nexus.os.data.Conversation
import com.nexus.os.data.EventLog
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

internal fun dateTime(t: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t))
private fun hour(t: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))
private fun day(t: Long): String { val d = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate(); val now = LocalDate.now(); return when (d) { now -> "Hoy"; now.minusDays(1) -> "Ayer"; else -> DateFormat.getDateInstance(DateFormat.LONG).format(Date(t)) } }

/** Cómo acabó una tarea: palabra, icono y color. */
private class End(val label: String, val icon: ImageVector, val color: Color)
private fun end(status: String) = when (status) {
    "completada" -> End("Completada", Icons.Rounded.CheckCircle, Good); "error" -> End("Error", Icons.Rounded.Error, Alert); "detenida" -> End("Detenida", Icons.Rounded.PauseCircle, Neutral)
    "necesita ayuda" -> End("Necesita ayuda", Icons.Rounded.Help, Warn); else -> End(status.replaceFirstChar(Char::uppercase), Icons.Rounded.Help, Warn)
}

/** Una lista agrupada por día, de lo más reciente a lo más antiguo. */
private fun <T> LazyListScope.byDay(all: List<T>, at: (T) -> Long, key: (T) -> Any, row: @Composable (T) -> Unit) = all.sortedByDescending(at).groupBy { day(at(it)) }.forEach { (d, l) -> item(key = "dia-$d") { SectionTitle(d) }; items(l, key = { key(it) }) { row(it) } }

@Composable
fun HistoryScreen(graph: AppGraph, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }; var searching by rememberSaveable { mutableStateOf(false) }; var query by rememberSaveable { mutableStateOf("") }; var kind by rememberSaveable(tab) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val conversations by graph.dao.conversations().let { f -> remember { f } }.collectAsStateWithLifecycle(null)
    val log by remember { graph.dao.log() }.collectAsStateWithLifecycle(null)
    val tasks by remember { graph.dao.tasks() }.collectAsStateWithLifecycle(null)
    val agent by graph.agent.state.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by remember { mutableStateOf<Conversation?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val q = query.trim().fold(); fun hit(vararg t: String) = q.isEmpty() || t.any { q in it.fold() }
    BackHandler(enabled = searching) { searching = false; query = "" }

    ScreenHeader("Historial", onBack) {
        IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Cerrar búsqueda" else "Buscar en el historial", tint = Ink) }
        if (tab == 2 && !log.isNullOrEmpty()) MoreMenu("Más opciones", listOf(MenuItem("Vaciar registro", Icons.Rounded.Delete, danger = true) { clearing = true }))
    }
    if (searching) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), placeholder = { Text("Buscar en esta lista") }, singleLine = true)
    Tabs(listOf("Tareas", "Actividad"), tab - 1, lead = { TabItem(tab == 0, { tab = 0 }, Modifier.semantics { contentDescription = "Conversaciones" }) { Text("Chats", style = MaterialTheme.typography.labelLarge, fontWeight = if (tab == 0) FontWeight.Bold else FontWeight.Normal, color = if (tab == 0) Ink else Mist) } }) { tab = it + 1 }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (tab) {
            0 -> { val l = conversations.orEmpty().filter { hit(it.title, it.summary.orEmpty()) }
                if (conversations != null && l.isEmpty()) item { Hint(if (q.isEmpty()) "Tus conversaciones aparecerán aquí." else "Ninguna conversación coincide.") }
                byDay(l, { it.updatedAt }, { "c${it.id}" }) { c ->
                    NexusCard(Modifier.clickable { onOpen(c.id) }) { Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(c.title, fontWeight = FontWeight.Bold); Hint(hour(c.updatedAt) + if (c.summary != null) " · comprimida" else "") }
                        MoreMenu("Opciones de la conversación", listOf(MenuItem("Borrar conversación", Icons.Rounded.Delete, danger = true) { deleting = c }))
                    } }
                } }
            1 -> { val kinds = tasks.orEmpty().map { it.status }.distinct(); val l = tasks.orEmpty().filter { (kind.isEmpty() || it.status == kind) && hit(it.task, it.result) }
                if (kinds.size > 1) item { Wrap { kinds.forEach { k -> FilterChip(kind == k, { kind = if (kind == k) "" else k }, { Text(end(k).label) }) } } }
                if (agent.running) item { NexusCard(highlight = true) { Text(agent.task, fontWeight = FontWeight.Bold); Ended(End("En curso", Icons.Rounded.PlayCircle, Accent)); Hint("${agent.steps.size} pasos"); StopButton { graph.agent.stop("Detenido por ti") } } }
                if (tasks != null && l.isEmpty() && !agent.running) item { Hint(if (q.isEmpty() && kind.isEmpty()) "Las tareas que NEXUS haga en pantalla aparecerán aquí, con su resultado y lo que costaron." else "Ninguna tarea coincide.") }
                byDay(l, { it.at }, { "t${it.id}" }) { t ->
                    NexusCard(Modifier.animateContentSize().clickable(onClickLabel = if (expanded == t.id) "Ocultar los pasos" else "Ver los pasos") { expanded = if (expanded == t.id) null else t.id }) {
                        Text(t.task, fontWeight = FontWeight.Bold); Ended(end(t.status))
                        Hint(listOfNotNull(hour(t.at), "${t.seconds} s", if (t.tokens == 0) "0 tokens" else "${t.tokens} tokens", if (t.costUsd > 0) AiEngine.exact(t.costUsd) else null, t.batteryMah?.let { "%.1f mAh".format(it) }).joinToString(" · "))
                        if (expanded == t.id) { Text(t.result, style = MaterialTheme.typography.bodyMedium); t.steps.lines().filter { it.isNotBlank() }.forEach { Hint("• $it") } }
                    }
                } }
            else -> { val kinds = log.orEmpty().map { it.kind }.distinct(); val l = log.orEmpty().filter { (kind.isEmpty() || it.kind == kind) && hit(it.text, it.kind) }
                if (kinds.size > 1) item { Wrap { kinds.forEach { k -> FilterChip(kind == k, { kind = if (kind == k) "" else k }, { Text(k.replaceFirstChar(Char::uppercase)) }) } } }
                if (log != null && l.isEmpty()) item { Hint(if (q.isEmpty()) "Aquí verás cada acción del agente, las rutinas y los errores." else "Nada coincide.") }
                byDay(l, { it.at }, { "log${it.id}" }) { e -> val bad = e.kind == EventLog.ERROR; var open by rememberSaveable(e.id) { mutableStateOf(false) }; val long = e.text.length > 160 || '\n' in e.text
                    Column(Modifier.fillMaxWidth().clickable(enabled = long, onClickLabel = "Ver el detalle") { open = !open }.padding(vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { if (bad) Icon(Icons.Rounded.Error, null, Modifier.size(16.dp), tint = Alert); Text("${e.kind.replaceFirstChar(Char::uppercase)} · ${hour(e.at)}", style = MaterialTheme.typography.labelMedium, color = if (bad) Alert else Mist) }
                        if (open) SelectionContainer { Text(e.text, style = MaterialTheme.typography.bodyMedium) } else Text(e.text.lineSequence().first().take(160) + if (long) "…" else "", style = MaterialTheme.typography.bodyMedium)
                        if (long && !open) Text("Ver detalle", style = MaterialTheme.typography.labelMedium, color = Accent)
                    }
                } }
        }
    }
    deleting?.let { c -> ConfirmDialog("Borrar conversación", "«${c.title}» se borrará del teléfono y no se puede recuperar.", "Borrar", { deleting = null }) {
        if (graph.assistant.conversation.value == c.id) graph.assistant.open(null)
        scope.launch { graph.dao.deleteConversation(c.id) }
    } }
    if (clearing) ConfirmDialog("Vaciar registro", "Se borrará todo el registro de actividad y errores.", "Vaciar", { clearing = false }) { scope.launch { graph.dao.clearLog() } }
}

@Composable
private fun Ended(e: End) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Icon(e.icon, null, Modifier.size(18.dp), tint = e.color); Text(e.label, color = e.color, style = MaterialTheme.typography.labelLarge) }
