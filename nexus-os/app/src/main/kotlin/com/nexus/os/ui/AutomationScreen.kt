package com.nexus.os.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.automation.Routines
import com.nexus.os.data.Routine
import kotlinx.coroutines.launch

private const val WEEK = "LMXJVSD"

@Composable
fun AutomationScreen(graph: AppGraph, onPage: (Page) -> Unit) {
    val scope = rememberCoroutineScope()
    val reminders by remember { graph.dao.pendingReminders() }.collectAsStateWithLifecycle(emptyList())
    val routines by remember { graph.dao.routines() }.collectAsStateWithLifecycle(emptyList())
    var editing by remember { mutableStateOf<Routine?>(null) }
    var deleting by remember { mutableStateOf<Routine?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NexusCard(Modifier.weight(1f).clickable { onPage(Page.FILES) }) { Icon(Icons.Rounded.Folder, null, tint = Turquoise); Text("Archivos") }
                NexusCard(Modifier.weight(1f).clickable { onPage(Page.TERMINAL) }) { Icon(Icons.Rounded.Terminal, null, tint = Turquoise); Text("Terminal") }
            }
        }
        item { NexusCard(Modifier.clickable { onPage(Page.RESEARCH) }, highlight = true) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Rounded.TravelExplore, null, tint = Turquoise); Column { Text("Investigar"); Hint("Busca en internet y prepara un informe con fuentes") } } } }
        item { NexusCard(Modifier.clickable { onPage(Page.SKILLS) }, highlight = true) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Rounded.School, null, tint = Turquoise); Column { Text("Mis habilidades"); Hint("Enséñame una tarea una vez y la repito sin gastar") } } } }
        item { NexusCard(Modifier.clickable { onPage(Page.VISUAL) }) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Rounded.PhotoCamera, null, tint = Turquoise); Column { Text("Asistente visual"); Hint("Lee, traduce o pregunta sobre una foto") } } } }
        item { NexusCard(Modifier.clickable { onPage(Page.AGENTS) }) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(Icons.Rounded.Groups, null, tint = Turquoise); Column { Text("NEXUS AGENTS"); Hint("42 especialistas para consultar, solos o en equipo") } } } }
        item { SectionTitle("Rutinas") }
        items(routines, key = { "r${it.id}" }) { r ->
            NexusCard(Modifier.clickable { editing = r }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name)
                        Hint("%02d:%02d · ".format(r.minuteOfDay / 60, r.minuteOfDay % 60) + if (r.days == 127) "todos los días" else WEEK.filterIndexed { i, _ -> r.days shr i and 1 == 1 }.toList().joinToString(" "))
                    }
                    Switch(r.enabled, onCheckedChange = { on -> scope.launch { graph.routines.save(r.copy(enabled = on)) } })
                    IconButton(onClick = { deleting = r }) { Icon(Icons.Rounded.Delete, "Borrar rutina", tint = Mist) }
                }
                r.lastRun?.let { Hint("Última vez: ${dateTime(it)}\n${r.lastResult.orEmpty()}") }
            }
        }
        item { Button(onClick = { editing = Routine(name = "", minuteOfDay = 7 * 60, days = 127, commands = "") }) { Text("Nueva rutina") } }
        item { SectionTitle("Recordatorios pendientes") }
        if (reminders.isEmpty()) item { Hint("Créalos hablando: «recuérdame regar las plantas mañana a las 7».") }
        items(reminders, key = { "a${it.id}" }) { r ->
            NexusCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(r.text); Hint(dateTime(r.at)) }
                    IconButton(onClick = { scope.launch { graph.reminders.cancel(r.id) } }) { Icon(Icons.Rounded.Delete, "Cancelar recordatorio", tint = Mist) }
                }
            }
        }
    }
    editing?.let { r -> RoutineEditor(r, { editing = null }) { saved -> editing = null; scope.launch { graph.routines.save(saved) } } }
    deleting?.let { r -> ConfirmDialog("Borrar rutina", "«${r.name}» dejará de ejecutarse.", "Borrar", { deleting = null }) { scope.launch { graph.routines.delete(r.id) } } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoutineEditor(r: Routine, onDismiss: () -> Unit, onSave: (Routine) -> Unit) {
    var name by remember { mutableStateOf(r.name) }
    var commands by remember { mutableStateOf(r.commands) }
    var days by remember { mutableIntStateOf(r.days) }
    var error by remember { mutableStateOf<String?>(null) }
    val time = rememberTimePickerState(r.minuteOfDay / 60, r.minuteOfDay % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (r.id == 0L) "Nueva rutina" else "Editar rutina") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TimeInput(time)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    WEEK.forEachIndexed { i, c -> FilterChip(days shr i and 1 == 1, { days = days xor (1 shl i) }, { Text(c.toString()) }) }
                }
                OutlinedTextField(commands, { commands = it }, label = { Text("Una orden por línea") }, placeholder = { Text("volumen al 60\ndi Buenos días\nlee mis notificaciones") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Hint("Admite volumen, linterna, decir algo, hora, fecha, batería, notificaciones, abrir aplicaciones y buscar. Android puede retrasarla unos minutos para ahorrar batería.")
                error?.let { Hint(it, Alert) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val bad = Routines.invalidLine(commands)
                error = when {
                    name.isBlank() -> "Ponle un nombre"
                    commands.isBlank() -> "Escribe al menos una orden"
                    days == 0 -> "Elige al menos un día"
                    bad != null -> "Una rutina no puede hacer: «$bad»"
                    else -> null
                }
                if (error == null) onSave(r.copy(name = name.trim(), minuteOfDay = time.hour * 60 + time.minute, days = days, commands = commands.trim(), enabled = true))
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
