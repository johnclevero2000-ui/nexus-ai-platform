package com.nexus.os.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.BuildConfig
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.ai.ModelInfo
import com.nexus.os.core.ai.ModelSelector
import com.nexus.os.core.safety.SensitiveDetector
import com.nexus.os.core.util.fold
import com.nexus.os.device.InstalledApp
import com.nexus.os.device.NotificationReader
import com.nexus.os.screen.CaptureService
import com.nexus.os.screen.NexusAccessibilityService
import com.nexus.os.terminal.Termux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

@Composable
fun SettingsScreen(graph: AppGraph, onPage: (Page) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by graph.settings.flow.collectAsStateWithLifecycle()
    val models by graph.catalog.models.collectAsStateWithLifecycle()
    val capture by CaptureService.current.collectAsStateWithLifecycle()
    val service by NexusAccessibilityService.current.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    var keyDialog by remember { mutableStateOf(false) }
    var accessDialog by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Slot?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val hasKey = remember(refresh) { graph.secrets.hasApiKey() }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.takeIf { _ -> r.resultCode == Activity.RESULT_OK }?.let { CaptureService.start(context, r.resultCode, it) }
    }
    fun open(intent: Intent) = runCatching { context.startActivity(intent) }.onFailure { status = "Tu teléfono no permite abrir ese ajuste directamente" }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SectionTitle("OpenUncensored") }
        item {
            NexusCard(highlight = !hasKey) {
                Text(if (hasKey) "Clave guardada y cifrada en este teléfono" else "Añade tu clave para usar la IA")
                Row {
                    Button(onClick = { keyDialog = true }) { Text(if (hasKey) "Cambiar clave" else "Añadir clave") }
                    if (hasKey) TextButton(onClick = { scope.launch { status = "Comprobando…"; status = runCatching { "La clave funciona. Saldo: ${graph.client.remainingUsd()?.let(AiEngine::usd) ?: "no informado"}" }.getOrElse { it.message } } }) { Text("Probar") }
                }
                status?.let { Hint(it) }
            }
        }
        item {
            NexusCard {
                Text("Modelos")
                if (s.saver) Hint("Con el ahorro extremo activado se elige siempre el más económico con buena puntuación.", Turquoise)
                Hint(if (models.isEmpty()) "Catálogo sin descargar" else "${models.count { it.available }} disponibles · actualizado ${dateTime(graph.catalog.updatedAt)}")
                Slot.entries.forEach { slot ->
                    val chosen = slot.get(s)
                    val auto = remember(models) { ModelSelector.pick(models, slot.role, 4_000)?.id }
                    Column(Modifier.fillMaxWidth().clickable(enabled = models.isNotEmpty() && !s.saver) { picking = slot }.padding(vertical = 6.dp)) { Text(slot.label); Hint(chosen?.takeIf { !s.saver } ?: "Automático: el más económico" + (if (models.any { it.quality != null }) " con buena puntuación" else "") + (auto?.let { " ($it)" } ?: "")) }
                }
                TextButton(onClick = { scope.launch { status = "Descargando catálogo…"; status = runCatching { "Catálogo actualizado: ${graph.catalog.refresh().size} modelos" }.getOrElse { it.message } } }) { Text("Actualizar catálogo") }
            }
        }

        item { SectionTitle("Permisos") }
        item {
            val r = refresh
            NexusCard {
                PermissionRow("Controlar la pantalla", "Accesibilidad: leer, pulsar y escribir cuando lo pides", service != null) { if (service == null) accessDialog = true else open(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)) }
                PermissionRow("Capturar la pantalla", "Solo para apps sin texto accesible. Android pregunta cada vez", capture != null) {
                    if (capture != null) CaptureService.stop(context) else projection.launch(context.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
                }
                PermissionRow("Micrófono", "Dictar órdenes", r >= 0 && context.has(Manifest.permission.RECORD_AUDIO)) { permission.launch(Manifest.permission.RECORD_AUDIO) }
                PermissionRow("Mostrar avisos", "Recordatorios y rutinas", r >= 0 && context.has(Manifest.permission.POST_NOTIFICATIONS)) { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                PermissionRow("Leer notificaciones", "Solo cuando lo pides; no se guardan ni se envían", r >= 0 && NotificationReader.isEnabled(context)) {
                    open(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(AndroidSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, NotificationReader.component(context).flattenToString()))
                }
                if (graph.termux.installed()) PermissionRow("Usar Termux", "Ejecutar las órdenes que apruebes", r >= 0 && graph.termux.permitted()) { permission.launch(Termux.PERMISSION) }
            }
        }

        item { SectionTitle("Privacidad y comportamiento") }
        item {
            NexusCard {
                SwitchRow("Enviar capturas a OpenUncensored", "Permite que un modelo de visión vea la imagen de la pantalla durante una tarea. Apagado, la imagen no sale del teléfono", s.allowImages) { v -> graph.settings.update { it.copy(allowImages = v) } }
                SwitchRow("Botón flotante", "Leer o resumir la página que estés viendo", s.bubble) { v -> graph.settings.update { it.copy(bubble = v) } }
                if (s.bubble) SwitchRow("Botón ENSEÑAR", "Junto al botón flotante, para enseñar una tarea en la aplicación que estés usando", s.teachButton) { v -> graph.settings.update { it.copy(teachButton = v) } }
                SwitchRow("Leer respuestas en voz alta", "También cuando escribes", s.speakReplies) { v -> graph.settings.update { it.copy(speakReplies = v) } }
                SwitchRow("Caché de respuestas", "Repetir una pregunta idéntica no gasta tokens durante 7 días", s.cacheEnabled) { v -> graph.settings.update { it.copy(cacheEnabled = v) } }
                SwitchRow("Memoria automática", "Guarda datos claros que cuentas de ti, como «vivo en Moquegua», y te avisa", s.autoMemory) { v -> graph.settings.update { it.copy(autoMemory = v) } }
                Text("Máximo de pasos por tarea: ${s.agentMaxSteps}")
                Slider(s.agentMaxSteps.toFloat(), { v -> graph.settings.update { it.copy(agentMaxSteps = v.toInt()) } }, valueRange = 5f..30f, steps = 24)
            }
        }
        item { SectionTitle("Reglas del agente") }
        item {
            var words by remember(s.askWords) { mutableStateOf(s.askWords.joinToString(", ")) }; var apps by remember(s.askApps) { mutableStateOf(s.askApps.joinToString(", ")) }
            fun list(t: String) = t.split(',', '\n').map { it.trim().take(40) }.filter { it.isNotEmpty() }.take(60).toSet()
            NexusCard {
                Hint("Añaden precauciones a las que ya hay; no pueden quitar ninguna.")
                OutlinedTextField(words, { words = it }, Modifier.fillMaxWidth(), label = { Text("Preguntarme si aparece alguna de estas palabras") }, minLines = 2)
                OutlinedTextField(apps, { apps = it }, Modifier.fillMaxWidth(), label = { Text("Preguntarme todo lo que haga en estas aplicaciones") })
                Button(enabled = list(words) != s.askWords || list(apps) != s.askApps, onClick = { graph.settings.update { it.copy(askWords = list(words), askApps = list(apps)) } }) { Text("Guardar reglas") }
                Hint("Para ver qué haría sin hacerlo, escribe «simula» y la tarea: «simula abre YouTube y busca huaynos».")
            }
        }
        item { NexusCard(Modifier.clickable { onPage(Page.DIAGNOSTICS) }, highlight = true) { Text("Diagnóstico"); Hint("Prueba cada función en este teléfono") } }
        item { NexusCard(Modifier.clickable { onPage(Page.BACKUP) }) { Text("Copia de seguridad"); Hint("Guardar o recuperar tus datos en un archivo") } }
        item { NexusCard(Modifier.clickable { onPage(Page.MEMORY) }) { Text("Memoria"); Hint("Ver y borrar lo que NEXUS recuerda") } }
        item { NexusCard(Modifier.clickable { onPage(Page.APPS) }) { Text("Aplicaciones protegidas"); Hint("Bancos y gestores de contraseñas ya lo están. Añade otras") } }
        item { Hint("NEXUS OS ${BuildConfig.VERSION_NAME}") }
    }

    if (keyDialog) KeyDialog({ keyDialog = false }) { key -> keyDialog = false; status = runCatching { graph.secrets.setApiKey(key); "Clave guardada" }.getOrElse { "No se pudo cifrar la clave: ${it.message}" }; refresh++ }
    if (accessDialog) AlertDialog(
        onDismissRequest = { accessDialog = false },
        title = { Text("Permitir control de pantalla") },
        text = { Text("NEXUS usa el servicio de accesibilidad para leer lo que se ve y pulsar, escribir o desplazarse, solo cuando le pides una tarea o tocas el botón flotante.\n\n" +
            "Durante una tarea con IA, el texto visible de la aplicación se envía a OpenUncensored. No se leen contraseñas, bancos ni códigos.\n\n" +
            "Si Android dice «Ajuste restringido»: abre Información de la aplicación → ⋮ → Permitir ajustes restringidos, y vuelve a intentarlo.") },
        confirmButton = { TextButton(onClick = { accessDialog = false; open(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Acepto, abrir ajustes") } },
        dismissButton = { TextButton(onClick = { accessDialog = false; open(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("Información de la app") } },
    )
    picking?.let { slot -> ModelPicker(slot, models, slot.get(s), { picking = null }) { id -> graph.settings.update { slot.set(it, id) }; picking = null } }
}

private enum class Slot(val label: String, val role: com.nexus.os.core.ai.Role) {
    CHAT("Conversación", com.nexus.os.core.ai.Role.CHAT), AGENT("Tareas en pantalla", com.nexus.os.core.ai.Role.AGENT), VISION("Visión", com.nexus.os.core.ai.Role.VISION);

    fun get(s: com.nexus.os.data.Settings) = when (this) { CHAT -> s.chatModel; AGENT -> s.agentModel; VISION -> s.visionModel }
    fun set(s: com.nexus.os.data.Settings, id: String?) = when (this) { CHAT -> s.copy(chatModel = id); AGENT -> s.copy(agentModel = id); VISION -> s.copy(visionModel = id) }
}

@Composable
private fun PermissionRow(title: String, detail: String, granted: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Column(Modifier.weight(1f)) { Text(title); Hint(detail) }
    Text(if (granted) "Activo" else "Activar", color = if (granted) Turquoise else Electric)
}

@Composable
private fun KeyDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("Clave de OpenUncensored") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint("Créala en openuncensored.com/credits. Se cifra con Android Keystore y solo se envía a api.openuncensored.com.")
                OutlinedTextField(key, { key = it.trim() }, label = { Text("ou-…") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            }
        },
        confirmButton = { TextButton(enabled = key.length >= 10, onClick = { onSave(key) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ModelPicker(slot: Slot, models: List<ModelInfo>, current: String?, onDismiss: () -> Unit, onPick: (String?) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(slot.label) },
    text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { ModelRow("Automático", "El más económico que sirva", current == null) { onPick(null) } }
            items(models.filter { it.available && it.priced && (slot != Slot.VISION || it.vision) }.sortedBy(ModelSelector::blended), key = { it.id }) { m ->
                ModelRow(m.id, "US$${m.inputPerMTok} / US$${m.outputPerMTok} por millón" + if (m.vision) " · visión" else "", m.id == current) { onPick(m.id) }
            }
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
)

@Composable
private fun ModelRow(name: String, detail: String, selected: Boolean, onClick: () -> Unit) =
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) { Text(name, color = if (selected) Turquoise else androidx.compose.ui.graphics.Color.Unspecified); Hint(detail) }

@Composable
fun MemoryScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val memories by remember { graph.dao.memories() }.collectAsStateWithLifecycle(emptyList())
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Hint("Se guarda en este teléfono. Cuando un recuerdo tiene que ver con tu pregunta, se incluye en la consulta a OpenUncensored. Para añadir uno di: «recuerda que…».") }
        if (memories.isEmpty()) item { Hint("Todavía no hay recuerdos.") }
        items(memories, key = { it.id }) { m ->
            NexusCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(m.text); Hint(dateTime(m.createdAt)) }
                    IconButton(onClick = { scope.launch { graph.dao.deleteMemory(m.id) } }) { Icon(Icons.Rounded.Delete, "Olvidar", tint = Mist) }
                }
            }
        }
    }
}

@Composable
fun AppsScreen(graph: AppGraph) {
    val s by graph.settings.flow.collectAsStateWithLifecycle()
    val apps by produceState(emptyList<InstalledApp>()) { value = withContext(Dispatchers.IO) { graph.device.apps() } }
    var query by remember { mutableStateOf("") }
    val builtin = remember { SensitiveDetector() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Hint("NEXUS no lee, captura ni controla las aplicaciones marcadas.") }
        item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), label = { Text("Buscar aplicación") }, singleLine = true) }
        items(apps.filter { it.label.fold().contains(query.fold()) }, key = { it.packageName }) { a ->
            val fixed = remember(a) { builtin.blockedApp(a.packageName, a.label) }
            val on = fixed != null || a.packageName in s.blockedPackages
            Row(Modifier.fillMaxWidth().clickable(enabled = fixed == null) { graph.settings.update { it.copy(blockedPackages = if (on) it.blockedPackages - a.packageName else it.blockedPackages + a.packageName) } }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(on, onCheckedChange = null, enabled = fixed == null, modifier = Modifier.padding(12.dp))
                Column { Text(a.label); if (fixed != null) Hint("Siempre protegida") }
            }
        }
    }
}
