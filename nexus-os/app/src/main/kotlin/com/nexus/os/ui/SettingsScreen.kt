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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.nexus.os.core.ai.ModelNames
import com.nexus.os.data.Settings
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

    var searching by rememberSaveable { mutableStateOf(false) }; var query by rememberSaveable { mutableStateOf("") }; var detail by remember { mutableStateOf<Slot?>(null) }; val agents by graph.agentSettings.flow.collectAsStateWithLifecycle()
    BackHandler(enabled = searching) { searching = false; query = "" }

    // Cada bloque dice con qué palabras se encuentra. La lupa busca aquí, también en lo que no se ve al entrar.
    class Block(val section: String, val words: String, val content: @Composable () -> Unit)
    fun page(section: String, p: Page, words: String, icon: ImageVector, hint: String) = Block(section, "${p.title} $hint $words") { Group { NavRow(icon, p.title, hint) { onPage(p) } } }
    fun switch(section: String, title: String, hint: String, words: String = "", get: (Settings) -> Boolean, set: (Settings, Boolean) -> Settings) = Block(section, "$title $hint $words") { NexusCard { SwitchRow(title, hint, get(s)) { v -> graph.settings.update { set(it, v) } } } }
    val r = refresh
    val blocks = listOf(
        Block("Proveedor", "OpenUncensored clave api key probar conexión cambiar saldo proveedor") {
            HeroCard {
                Text("OpenUncensored", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Icon(if (hasKey) Icons.Rounded.CheckCircle else Icons.Rounded.Warning, null, Modifier.size(20.dp), tint = if (hasKey) Good else Warn); Text(if (hasKey) "Clave guardada y cifrada en este teléfono" else "Añade tu clave para usar la IA") }
                Wrap {
                    if (hasKey) Button(onClick = { scope.launch { status = "Comprobando…"; status = runCatching { "La clave funciona. Saldo: ${graph.client.remainingUsd()?.let(AiEngine::usd) ?: "no informado"}" }.getOrElse { it.message } } }) { Text("Probar conexión") }
                    if (hasKey) OutlinedButton(onClick = { keyDialog = true }) { Text("Cambiar clave") } else Button(onClick = { keyDialog = true }) { Text("Añadir clave") }
                }
                status?.let { Hint(it) }
            }
        },
        Block("Modelos de IA", "modelos catálogo actualizar ahorro extremo conversación tareas en pantalla visión precio automático sincronización gasto coste") {
            Group {
                val about: @Composable () -> Unit = { Text(if (models.isEmpty()) "Catálogo sin descargar" else models.count { it.available }.let { if (it == 1) "1 disponible" else "$it disponibles" }, fontWeight = FontWeight.Bold); if (models.isNotEmpty()) Hint("Actualizado ${dateTime(graph.catalog.updatedAt)}") }
                val refresh: @Composable () -> Unit = {TextButton(onClick = { scope.launch { status = "Descargando catálogo…"; status = runCatching { "Catálogo actualizado: ${graph.catalog.refresh().size} modelos" }.getOrElse { it.message } } }) { Text("Actualizar catálogo") }}
                if (tight()) Column(Modifier.padding(start = 16.dp, top = 8.dp)) { about(); refresh() }
                else Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f).padding(vertical = 8.dp)) { about() }; refresh() }
                Divider()
                Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { SwitchRow("Ahorro extremo", if (s.saver) "Elige siempre el más económico con buena puntuación y pide respuestas cortas" else "Puedes fijar un modelo. Puede costar más", s.saver) { v -> graph.settings.update { it.copy(saver = v) } } }
                Slot.entries.forEach { slot -> Divider(); val now = slot.now(s, models); NavRow(null, slot.label, if (now.second) "Automático" else "Elegido por ti", value = now.first?.let { ModelNames.short(it.id) } ?: "Sin catálogo") { detail = slot } }
            }
        },
        Block("Permisos", "controlar la pantalla accesibilidad pulsar leer") { Group { PermissionRow("Controlar la pantalla", "Accesibilidad: leer, pulsar y escribir cuando lo pides", service != null) { if (service == null) accessDialog = true else open(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)) } } },
        Block("Permisos", "capturar la pantalla captura imagen") { Group { PermissionRow("Capturar la pantalla", "Solo para apps sin texto accesible. Android pregunta cada vez", capture != null) {
            if (capture != null) CaptureService.stop(context) else projection.launch(context.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent()) } } },
        Block("Permisos", "micrófono dictar voz") { Group { PermissionRow("Micrófono", "Dictar órdenes", r >= 0 && context.has(Manifest.permission.RECORD_AUDIO)) { permission.launch(Manifest.permission.RECORD_AUDIO) } } },
        Block("Permisos", "mostrar avisos notificaciones recordatorios") { Group { PermissionRow("Mostrar avisos", "Recordatorios y rutinas", r >= 0 && context.has(Manifest.permission.POST_NOTIFICATIONS)) { permission.launch(Manifest.permission.POST_NOTIFICATIONS) } } },
        Block("Permisos", "leer notificaciones") { Group { PermissionRow("Leer notificaciones", "Solo cuando lo pides; no se guardan ni se envían", r >= 0 && NotificationReader.isEnabled(context)) {
            open(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(AndroidSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, NotificationReader.component(context).flattenToString())) } } },
        Block("Permisos", "termux terminal órdenes") { Group { if (graph.termux.installed()) PermissionRow("Usar Termux", "Ejecutar las órdenes que apruebes", r >= 0 && graph.termux.permitted()) { permission.launch(Termux.PERMISSION) } else Column(Modifier.padding(16.dp)) { Text("Usar Termux"); Hint("Termux no está instalado en este teléfono") } } },
        switch("Privacidad y comportamiento", "Enviar capturas a OpenUncensored", "Permite que un modelo de visión vea la imagen de la pantalla durante una tarea. Apagado, la imagen no sale del teléfono", "imagen", { it.allowImages }) { x, v -> x.copy(allowImages = v) },
        Block("Privacidad y comportamiento", "botón flotante burbuja enseñar leer resumir página") { NexusCard {
            SwitchRow("Botón flotante", "Leer o resumir la página que estés viendo", s.bubble) { v -> graph.settings.update { it.copy(bubble = v) } }
            if (s.bubble) SwitchRow("Botón ENSEÑAR", "Junto al botón flotante, para enseñar una tarea en la aplicación que estés usando", s.teachButton) { v -> graph.settings.update { it.copy(teachButton = v) } } } },
        switch("Privacidad y comportamiento", "Leer respuestas en voz alta", "También cuando escribes", "hablar", { it.speakReplies }) { x, v -> x.copy(speakReplies = v) },
        switch("Privacidad y comportamiento", "Caché de respuestas", "Repetir una pregunta idéntica no gasta tokens durante 7 días", "", { it.cacheEnabled }) { x, v -> x.copy(cacheEnabled = v) },
        switch("Privacidad y comportamiento", "Memoria automática", "Guarda datos claros que cuentas de ti, como «vivo en Moquegua», y te avisa", "recuerdos", { it.autoMemory }) { x, v -> x.copy(autoMemory = v) },
        switch("Privacidad y comportamiento", "Reducir movimiento", "Deja quietas las ondas y el radar. Con el ahorro de batería ya se paran solos", "animación animaciones núcleo", { it.calm }) { x, v -> x.copy(calm = v) },
        Block("Privacidad y comportamiento", "NEXUS Agents agentes especialistas activar desactivar") { NexusCard { SwitchRow("Agentes", if (agents.enabled) "Al apagarlo desaparece de NEXUS. Tus datos se conservan" else "Está desactivado. Tus datos siguen guardados", agents.enabled) { v -> if (!v && graph.agents.live.value.running) graph.agents.stop(); graph.agentSettings.update { it.copy(enabled = v) } } } },
        Block("Reglas del agente", "máximo de pasos por tarea límite") { NexusCard { Text("Máximo de pasos por tarea: ${s.agentMaxSteps}"); Slider(s.agentMaxSteps.toFloat(), { v -> graph.settings.update { it.copy(agentMaxSteps = v.toInt()) } }, valueRange = 5f..30f, steps = 24) } },
        Block("Reglas del agente", "reglas palabras aplicaciones preguntar simula simulación precauciones") {
            var words by rememberSaveable(s.askWords.toList()) { mutableStateOf(s.askWords.joinToString(", ")) }; var apps by rememberSaveable(s.askApps.toList()) { mutableStateOf(s.askApps.joinToString(", ")) }
            fun list(t: String) = t.split(',', '\n').map { it.trim().take(40) }.filter { it.isNotEmpty() }.take(60).toSet()
            NexusCard {
                Hint("Añaden precauciones a las que ya hay; no pueden quitar ninguna.")
                OutlinedTextField(words, { words = it }, Modifier.fillMaxWidth(), label = { Text("Preguntarme si aparece alguna de estas palabras") }, minLines = 2)
                OutlinedTextField(apps, { apps = it }, Modifier.fillMaxWidth(), label = { Text("Preguntarme todo lo que haga en estas aplicaciones") })
                Button(enabled = list(words) != s.askWords || list(apps) != s.askApps, onClick = { graph.settings.update { it.copy(askWords = list(words), askApps = list(apps)) } }) { Text("Guardar reglas") }
                Hint("Para ver qué haría sin hacerlo, escribe «simula» y la tarea: «simula abre YouTube y busca huaynos».")
            }
        },
        page("Seguridad", Page.APPS, "bancos contraseñas proteger bloquear buscador", Icons.Rounded.Shield, "Bancos y gestores de contraseñas ya lo están. Añade otras"),
        page("Seguridad", Page.BACKUP, "copia recuperar exportar importar restaurar respaldo", Icons.Rounded.Save, "Guardar o recuperar tus datos en un archivo"),
        page("Datos y diagnóstico", Page.MEMORY, "recuerdos olvidar borrar", Icons.Rounded.Psychology, "Ver y borrar lo que NEXUS recuerda"),
        page("Datos y diagnóstico", Page.DIAGNOSTICS, "probar comprobar errores funciones", Icons.Rounded.HealthAndSafety, "Prueba cada función en este teléfono"),
        Block("Datos y diagnóstico", "versión acerca de") { Hint("NEXUS OS ${BuildConfig.VERSION_NAME}") },
    )
    val asked = query.fold().split(' ').filter { it.isNotBlank() }; val found = if (asked.isEmpty()) blocks else blocks.filter { x -> val t = (x.section + " " + x.words).fold(); asked.all { it in t } }

    ScreenHeader("Ajustes") { IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Cerrar búsqueda" else "Buscar un ajuste", tint = Ink) } }
    if (searching) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), placeholder = { Text("Buscar un ajuste") }, singleLine = true)
    // Los resultados tienen su propia posición: al cerrar la búsqueda se vuelve a donde se estaba.
    val all = rememberLazyListState(); val hits = remember(query) { LazyListState() }
    LazyColumn(Modifier.fillMaxSize(), if (asked.isEmpty()) all else hits, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (found.isEmpty()) item { Hint("Ningún ajuste coincide con «$query».") }
        found.groupBy { it.section }.forEach { (section, l) -> if (section != "Proveedor") item(key = "t-$section") { SectionTitle(section) }; items(l, key = { it.words }) { it.content() } }
    }
    detail?.let { slot -> ModelDetail(slot, s, models, graph.catalog.updatedAt, { detail = null }) { detail = null; picking = slot } }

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
    /** El modelo que se usará de verdad y si lo decidió NEXUS. */
    fun now(s: Settings, models: List<ModelInfo>): Pair<ModelInfo?, Boolean> { val fixed = get(s).takeIf { !s.saver }; val m = ModelSelector.pick(models, role, 4_000, fixed); return m to (fixed == null || m?.id != fixed) }
    fun set(s: com.nexus.os.data.Settings, id: String?) = when (this) { CHAT -> s.copy(chatModel = id); AGENT -> s.copy(agentModel = id); VISION -> s.copy(visionModel = id) }
}

@Composable
private fun PermissionRow(title: String, detail: String, granted: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Column(Modifier.weight(1f)) { Text(title); Hint(detail) }
    if (granted) Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), tint = Good)
    Text(if (granted) "Activo" else "Activar", color = if (granted) Good else Accent)
}

@Composable
private fun ModelDetail(slot: Slot, s: Settings, models: List<ModelInfo>, at: Long, close: () -> Unit, change: () -> Unit) { val (m, auto) = slot.now(s, models); val fixed = slot.get(s)
    AlertDialog(onDismissRequest = close, title = { Text(slot.label) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (m == null) Hint("Todavía no hay un modelo disponible. Actualiza el catálogo.") else {
            SelectionContainer { Text(m.id, fontWeight = FontWeight.Bold) }
            Fact("Selección", if (auto) "Automática" else "Elegido por ti"); Fact("Capacidad", listOfNotNull(m.contextLength?.let { "lee hasta $it tokens" }, if (m.vision) "ve imágenes" else "solo texto").joinToString(", "))
            Fact("Precio por millón", if (m.priced) "US$${m.inputPerMTok} leídos, US$${m.outputPerMTok} escritos" else null, "No consta"); Fact("Calidad", m.quality?.let { "${it.toInt()} de 100, según OpenUncensored" }, "Sin puntuar")
            Fact("Por qué", when { !auto -> "Lo fijaste tú"; s.saver && fixed != null -> "El ahorro extremo no usa tu elección ($fixed)"; fixed != null -> "Tu elección ($fixed) no está disponible"; m.quality != null -> "El más económico con buena puntuación"; else -> "El más económico: no hay puntuaciones" })
            Hint("Catálogo del ${dateTime(at)}")
        }
        if (s.saver) Hint("Con el ahorro extremo activado NEXUS elige siempre. Desactívalo para fijar uno.")
    } }, confirmButton = { TextButton(enabled = models.isNotEmpty() && !s.saver, onClick = change) { Text("Elegir modelo") } }, dismissButton = { TextButton(onClick = close) { Text("Cerrar", color = Ink) } })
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
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) { Text(name, color = if (selected) Accent else androidx.compose.ui.graphics.Color.Unspecified); Hint(detail) }

@Composable
fun MemoryScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val memories by remember { graph.dao.memories() }.collectAsStateWithLifecycle(emptyList())
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding) {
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
