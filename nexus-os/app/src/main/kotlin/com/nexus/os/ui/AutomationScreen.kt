package com.nexus.os.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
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
fun AutomationScreen(graph: AppGraph, create: Boolean, onCreated: () -> Unit, onPage: (Page) -> Unit) {
    val scope = rememberCoroutineScope()
    val reminders by remember { graph.dao.pendingReminders() }.collectAsStateWithLifecycle(emptyList())
    val routines by remember { graph.dao.routines() }.collectAsStateWithLifecycle(emptyList())
    val agents by graph.agentSettings.flow.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Routine?>(null) }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    val fresh = { editing = Routine(name = "", minuteOfDay = 7 * 60, days = 127, commands = "") }
    LaunchedEffect(create) { if (create) { fresh(); onCreated() } }
    // Lo próximo de verdad: el primer recordatorio o la primera rutina encendida.
    val next = remember(routines, reminders) { val zone = java.time.ZoneId.systemDefault()
        (routines.filter { it.enabled }.mapNotNull { r -> Routines.next(r, java.time.LocalDateTime.now())?.let { r.name to it.atZone(zone).toInstant().toEpochMilli() } } + reminders.map { it.text to it.at }).minByOrNull { it.second } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { HeroCard {
            Text(if (next == null) "Nada programado" else "Lo próximo", color = Mist, style = MaterialTheme.typography.bodyMedium)
            if (next != null) { Text(next.first, style = MaterialTheme.typography.titleMedium); Hint(dateTime(next.second)) } else Text("Programa órdenes para cada día", style = MaterialTheme.typography.titleMedium)
            Button(onClick = fresh, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Add, null); Text("Nueva rutina", Modifier.padding(start = 6.dp)) }
            Hint("${reminders.size} recordatorios pendientes · ${routines.count { it.enabled }} rutinas activas")
        } }
        item { SectionTitle("Herramientas") }
        item { Group {
            NavRow(Icons.Rounded.Folder, "Archivos", "Ver, crear y buscar en las carpetas que autorices") { onPage(Page.FILES) }; Divider()
            NavRow(Icons.Rounded.Terminal, "Terminal", "Órdenes de Termux que tú apruebas") { onPage(Page.TERMINAL) }; Divider()
            NavRow(Icons.Rounded.TravelExplore, "Investigar", "Busca en internet y prepara un informe con fuentes") { onPage(Page.RESEARCH) }; Divider()
            NavRow(Icons.Rounded.School, "Mis habilidades", "Enséñame una tarea una vez y la repito sin gastar") { onPage(Page.SKILLS) }; Divider()
            NavRow(Icons.Rounded.PhotoCamera, "Asistente visual", "Lee, traduce o pregunta sobre una foto") { onPage(Page.VISUAL) }
            if (agents.enabled) { Divider(); NavRow(Icons.Rounded.Groups, "NEXUS Agents", "42 especialistas para consultar, solos o en equipo") { onPage(Page.AGENTS) } }
        } }
        item { SectionTitle("Rutinas") }
        if (routines.isEmpty()) item { Hint("Todavía no hay rutinas. También puedes crear recordatorios hablando.") }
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
        item { SectionTitle("Recordatorios pendientes") }
        if (reminders.isEmpty()) item { Hint("Créalos hablando: «recuérdame regar las plantas el lunes a las 7». Los que se repiten («todos los días a las 8») quedan en Rutinas.") }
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
    // El campo de la hora pide el foco él solo y el teclado taparía Guardar y Cancelar antes de tocar nada.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current; val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(250); focus.clearFocus(true); keys?.hide() }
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
