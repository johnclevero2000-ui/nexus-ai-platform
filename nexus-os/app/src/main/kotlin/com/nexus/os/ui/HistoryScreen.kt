package com.nexus.os.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab as MaterialTab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.data.Conversation
import com.nexus.os.data.EventLog
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

internal fun dateTime(t: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t))

@Composable
fun HistoryScreen(graph: AppGraph, onOpen: (Long) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val conversations by graph.dao.conversations().let { f -> remember { f } }.collectAsStateWithLifecycle(emptyList())
    val log by remember { graph.dao.log() }.collectAsStateWithLifecycle(emptyList())
    val tasks by remember { graph.dao.tasks() }.collectAsStateWithLifecycle(emptyList())
    var expanded by remember { mutableStateOf<Long?>(null) }
    var deleting by remember { mutableStateOf<Conversation?>(null) }
    var clearing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TabRow(tab, containerColor = Night) {
            listOf("Conversaciones", "Tareas", "Actividad").forEachIndexed { i, t -> MaterialTab(tab == i, { tab = i }, text = { Text(t) }) }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (tab == 0) {
                if (conversations.isEmpty()) item { Hint("Tus conversaciones aparecerán aquí.") }
                items(conversations, key = { it.id }) { c ->
                    NexusCard(Modifier.clickable { onOpen(c.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(c.title); Hint(dateTime(c.updatedAt) + if (c.summary != null) " · comprimida" else "") }
                            IconButton(onClick = { deleting = c }) { Icon(Icons.Rounded.Delete, "Borrar conversación", tint = Mist) }
                        }
                    }
                }
            } else if (tab == 1) {
                if (tasks.isEmpty()) item { Hint("Las tareas que NEXUS haga en pantalla aparecerán aquí, con su resultado y lo que costaron.") }
                items(tasks, key = { "t${it.id}" }) { t ->
                    NexusCard(Modifier.animateContentSize().clickable { expanded = if (expanded == t.id) null else t.id }) {
                        Text(t.task)
                        Text(t.status.replaceFirstChar(Char::uppercase), color = when (t.status) { "completada" -> Turquoise; "detenida" -> Alert; else -> Mist }, style = MaterialTheme.typography.labelLarge)
                        Hint("${dateTime(t.at)} · ${t.seconds} s · " + (if (t.tokens == 0) "0 tokens" else "${t.tokens} tokens · ${AiEngine.usd(t.costUsd)}") + (t.batteryMah?.let { " · %.1f mAh".format(it) } ?: ""))
                        if (expanded == t.id) { Text(t.result, style = MaterialTheme.typography.bodyMedium); t.steps.lines().filter { it.isNotBlank() }.forEach { Hint("• $it") } }
                    }
                }
            } else {
                if (log.isEmpty()) item { Hint("Aquí verás cada acción del agente, las rutinas y los errores.") }
                else item { TextButton(onClick = { clearing = true }) { Text("Vaciar registro") } }
                items(log, key = { "log${it.id}" }) { e ->
                    Column {
                        Text("${e.kind.uppercase()} · ${dateTime(e.at)}", style = MaterialTheme.typography.labelSmall, color = if (e.kind == EventLog.ERROR) Alert else Turquoise)
                        Text(e.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
    deleting?.let { c -> ConfirmDialog("Borrar conversación", "«${c.title}» se borrará del teléfono y no se puede recuperar.", "Borrar", { deleting = null }) {
        if (graph.assistant.conversation.value == c.id) graph.assistant.open(null)
        scope.launch { graph.dao.deleteConversation(c.id) }
    } }
    if (clearing) ConfirmDialog("Vaciar registro", "Se borrará todo el registro de actividad y errores.", "Vaciar", { clearing = false }) { scope.launch { graph.dao.clearLog() } }
}
