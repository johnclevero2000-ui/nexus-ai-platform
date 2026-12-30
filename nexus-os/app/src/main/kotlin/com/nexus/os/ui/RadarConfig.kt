package com.nexus.os.ui

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.core.ai.ModelSelector
import com.nexus.os.core.radar.Ago
import com.nexus.os.core.radar.Bands
import com.nexus.os.core.radar.Category
import com.nexus.os.core.radar.Channel
import com.nexus.os.core.radar.Defaults
import com.nexus.os.core.radar.Interest
import com.nexus.os.core.radar.Level
import com.nexus.os.core.radar.QuotaCodec
import com.nexus.os.core.radar.Service
import com.nexus.os.core.radar.SourceState
import com.nexus.os.core.radar.Special
import com.nexus.os.core.radar.RadarFilter
import com.nexus.os.core.radar.Tier
import com.nexus.os.core.radar.Weights
import com.nexus.os.radar.DigestKind
import com.nexus.os.radar.RadarMode
import com.nexus.os.radar.RadarSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.nexus.os.core.radar.Alert as RadarAlert

internal val icons = mapOf("radar" to Icons.Rounded.Radar, "ai" to Icons.Rounded.Psychology, "android" to Icons.Rounded.Android, "trending" to Icons.Rounded.TrendingUp, "code" to Icons.Rounded.Code, "nexus" to Icons.Rounded.AutoAwesome, "star" to Icons.Rounded.Star, "keyboard" to Icons.Rounded.Keyboard, "mic" to Icons.Rounded.Mic, "memory" to Icons.Rounded.Memory, "game" to Icons.Rounded.SportsEsports, "tool" to Icons.Rounded.Extension)

private fun list(t: String) = t.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
private fun clock(m: Int) = "%02d:%02d".format(m / 60, m % 60)
private fun minutes(t: String): Int? = Regex("(\\d{1,2})[:.h](\\d{2})").matchEntire(t.trim())?.let { m -> val (h, x) = m.destructured; if (h.toInt() < 24 && x.toInt() < 60) h.toInt() * 60 + x.toInt() else null }

@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, pick: (T) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { (v, l) -> FilterChip(v == selected, { pick(v) }, { Text(l) }) } }

@Composable
fun FilterEditor(start: RadarFilter, onSave: (RadarFilter) -> Unit, onDelete: () -> Unit, onBack: () -> Unit) {
    var f by remember(start.id) { mutableStateOf(start) }
    var words by remember(start.id) { mutableStateOf(start.keywords.joinToString(", ")) }
    var excluded by remember(start.id) { mutableStateOf(start.excluded.joinToString(", ")) }
    var error by remember { mutableStateOf<String?>(null) }
    var sure by remember { mutableStateOf(false) }
    @Composable fun Field(label: String, v: String, number: Boolean = false, lines: Int = 1, set: (String) -> Unit) = OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = lines == 1, minLines = lines, keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { TextButton(onClick = onBack) { Text("Volver sin guardar") } }
        item { Field("Nombre", f.name) { f = f.copy(name = it.take(40)) } }
        item { Row(Modifier.horizontalScroll(rememberScrollState())) { icons.forEach { (k, i) -> IconButton(onClick = { f = f.copy(icon = k) }) { Icon(i, "Icono $k", tint = if (f.icon == k) Turquoise else Mist) } } } }
        item { Field("Palabras clave, separadas por comas", words, lines = 2) { words = it } }
        item { Hint("En inglés se encuentra mucho más. Basta con que coincida una.") }
        item { Field("Palabras excluidas", excluded) { excluded = it } }
        item { Field("Lenguaje de programación (vacío = todos)", f.language) { f = f.copy(language = it.trim()) } }
        item { Column { Text("Categorías"); Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Category.entries.forEach { c -> FilterChip(c in f.categories, { f = f.copy(categories = if (c in f.categories) f.categories - c else f.categories + c) }, { Text(c.label) }) } } } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(f.minStars?.toString().orEmpty(), { f = f.copy(minStars = it.toIntOrNull()) }, Modifier.weight(1f), label = { Text("Mín. estrellas") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(f.maxStars?.toString().orEmpty(), { f = f.copy(maxStars = it.toIntOrNull()) }, Modifier.weight(1f), label = { Text("Máx. estrellas") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        } }
        item { Column { Text("Creado"); Choice(listOf(0 to "Cualquier fecha", 1 to "Hoy", 7 to "Última semana", 30 to "Último mes", 365 to "Último año"), f.maxAgeDays) { f = f.copy(maxAgeDays = it) } } }
        item { Field("Autor de GitHub", f.author) { f = f.copy(author = it.trim()) } }
        item { Field("Licencia, por ejemplo MIT", f.license) { f = f.copy(license = it.trim()) } }
        item { NexusCard { SwitchRow("Solo para Android", "Que lo mencione o publique una APK", f.androidOnly) { v -> f = f.copy(androidOnly = v) }; SwitchRow("Solo con APK", "Se comprueba en sus publicaciones", f.apkOnly) { v -> f = f.copy(apkOnly = v) } } }
        item { Column { Text("Frecuencia"); Choice(listOf(0 to "La general", 15 to "15 min", 30 to "30 min", 60 to "1 hora", 360 to "6 horas", 1440 to "1 día"), f.everyMinutes) { f = f.copy(everyMinutes = it) } } }
        item { Column { Text("Avisos"); Choice(RadarAlert.entries.map { it to it.label }, f.alert) { f = f.copy(alert = it) } } }
        item { error?.let { Hint(it, Alert) }; Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { val done = f.copy(name = f.name.trim(), keywords = list(words), excluded = list(excluded)); error = done.problem(); if (error == null) onSave(done) }) { Text("Guardar radar") }
            if (start.id != 0L && start.builtIn.isEmpty()) TextButton(onClick = { sure = true }) { Text("Eliminar", color = Alert) }
            Defaults.radars.firstOrNull { it.builtIn == start.builtIn && start.builtIn.isNotEmpty() }?.let { d -> TextButton(onClick = { f = d.copy(id = start.id, enabled = f.enabled); words = d.keywords.joinToString(", "); excluded = "" }) { Text("Valores de fábrica") } }
        } }
    }
    if (sure) ConfirmDialog("¿Eliminar este radar?", "Los proyectos que encontró se conservan.", "Eliminar", { sure = false }, onDelete)
}

@Composable
fun RadarConfig(graph: AppGraph, s: RadarSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = graph.radarDao
    val sources by remember { dao.sources() }.collectAsStateWithLifecycle(emptyList())
    val learned by remember { dao.preferencesFlow() }.collectAsStateWithLifecycle(emptyList())
    val models by graph.catalog.models.collectAsStateWithLifecycle()
    fun set(f: (RadarSettings) -> RadarSettings) = graph.radarSettings.update(f)
    fun reschedule(f: (RadarSettings) -> RadarSettings) { set(f); graph.radarSchedule.apply() }
    var feed by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var token by remember { mutableStateOf("") }
    var hasToken by remember { mutableStateOf(graph.secrets.hasGithubToken()) }
    var tokenNote by remember { mutableStateOf<String?>(null) }
    var forget by remember { mutableStateOf(false) }
    val states by remember { dao.statesFlow("quota:%") }.collectAsStateWithLifecycle(emptyList())
    fun quotas(kind: String) = Service.entries.filter { it.source.name == kind }.mapNotNull { q -> states.firstOrNull { it.key == q.key }?.let { QuotaCodec.decode(it.value) } }
    val translation by graph.radarTranslations.state.collectAsStateWithLifecycle()
    val phone = remember { graph.probe.profile() }
    var themes by remember(s.interests) { mutableStateOf(Tier.entries.associateWith { t -> s.interests.filter { it.tier == t }.joinToString(", ") { it.phrase } }) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SectionTitle("Cada cuánto busca") }
        item { NexusCard {
            Choice(RadarMode.entries.map { it to it.label }, s.mode) { m -> reschedule { it.copy(mode = m) } }; Hint(s.mode.detail)
            Text("Radar activo, con esta pantalla abierta"); Choice(listOf(0 to "Apagado", 1 to "1 min", 2 to "2 min", 5 to "5 min"), s.activeMinutes) { m -> set { it.copy(activeMinutes = m) } }
            SwitchRow("Buscar solo con Wi-Fi", "No usa datos móviles en segundo plano", s.wifiOnly) { v -> reschedule { it.copy(wifiOnly = v) } }
            Hint("Android puede retrasar el trabajo para ahorrar batería. Y GitHub tarda uno o dos minutos en mostrar un proyecto nuevo en sus búsquedas: ningún modo es instantáneo.")
        } }
        item { SectionTitle("Avisos") }
        item { NexusCard {
            SwitchRow("Avisarme", "Si lo apagas, todo queda en la pantalla y el historial", s.rules.enabled) { v -> set { it.copy(rules = it.rules.copy(enabled = v)) } }
            Number("Prioridad alta, por encima de", s.rules.high, 50f..99f) { v -> set { it.copy(rules = it.rules.copy(high = v, minScore = minOf(it.rules.minScore, v - 1))) } }
            Number("Prioridad media, desde", s.rules.minScore, 0f..98f) { v -> set { it.copy(rules = it.rules.copy(minScore = v, high = maxOf(it.rules.high, v + 1))) } }
            Hint("Por debajo es prioridad baja: se guarda para el resumen. Crítica es lo que coincide con tus temas críticos o con un radar tuyo de prioridad máxima.")
            Text("Suena desde la prioridad"); Choice(Level.entries.dropLast(1).map { it to it.label }, s.rules.sound) { v -> set { it.copy(rules = it.rules.copy(sound = v)) } }
            Number("Máximo por hora", s.rules.maxPerHour, 1f..20f) { v -> set { it.copy(rules = it.rules.copy(maxPerHour = v)) } }
            SwitchRow("Agrupar", "Varios proyectos en un solo aviso", s.rules.group) { v -> set { it.copy(rules = it.rules.copy(group = v)) } }
            SwitchRow("Avisar solo con Wi-Fi", "Con datos móviles se guardan en silencio", s.notifyWifiOnly) { v -> set { it.copy(notifyWifiOnly = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Hour("Silencio desde", s.rules.quietFrom, Modifier.weight(1f)) { v -> set { it.copy(rules = it.rules.copy(quietFrom = v)) } }; Hour("hasta", s.rules.quietTo, Modifier.weight(1f)) { v -> set { it.copy(rules = it.rules.copy(quietTo = v)) } } }
            Text("Sonido, vibración y prioridad de cada tipo"); Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Channel.entries.forEach { c -> OutlinedButton(onClick = { runCatching { context.startActivity(Intent(AndroidSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName).putExtra(AndroidSettings.EXTRA_CHANNEL_ID, c.id)) } }) { Text(c.label.removePrefix("Radar: ").replaceFirstChar(Char::uppercase)) } } }
        } }
        item { SectionTitle("Avisos especiales") }
        item { NexusCard { Special.entries.forEach { x -> SwitchRow(x.label, x.detail, x in s.rules.specials) { v -> set { it.copy(rules = it.rules.copy(specials = if (v) it.rules.specials + x else it.rules.specials - x)) } } } } }
        item { SectionTitle("Resúmenes") }
        item { NexusCard {
            DigestKind.entries.forEach { k -> val at = s.digests[k]
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(k.label, Modifier.weight(1f)); if (at != null) Hour("Hora", at, Modifier.weight(0.7f)) { v -> reschedule { it.copy(digests = it.digests + (k to v)) } }
                    Switch(at != null, { on -> reschedule { it.copy(digests = if (on) it.digests + (k to when (k) { DigestKind.MORNING -> 480; DigestKind.NIGHT -> 1260; DigestKind.DAILY -> 780; DigestKind.WEEKLY -> 600 }) else it.digests - k) } }) } }
            SwitchRow("Al volver después de muchas horas", "Un solo resumen en lugar de una lista de avisos", s.afterOffline) { v -> set { it.copy(afterOffline = v) } }
            SwitchRow("Redactados por la IA", "Gasta del presupuesto del radar. Apagado, se hacen con una plantilla", s.aiDigest) { v -> set { it.copy(aiDigest = v) } }
        } }
        item { SectionTitle("Tus temas") }
        item { NexusCard {
            Tier.entries.forEach { t -> OutlinedTextField(themes[t].orEmpty(), { themes = themes + (t to it) }, Modifier.fillMaxWidth(), label = { Text(t.label) }, minLines = 2) }
            Row { Button(onClick = { set { it.copy(interests = themes.flatMap { (t, v) -> list(v).map { p -> Interest(p.take(60), t) } }.distinctBy { i -> i.phrase.lowercase() }) }; graph.radar.rescore() }) { Text("Guardar temas") }; TextButton(onClick = { set { it.copy(interests = Defaults.interests) }; graph.radar.rescore() }) { Text("Valores iniciales") } }
            Hint("Cambian la puntuación. Lo que se busca se decide en «Mis radares».")
        } }
        item { SectionTitle("Puntuación") }
        item { var w by remember(s.weights) { mutableStateOf(s.weights) }; var b by remember(s.bands) { mutableStateOf(s.bands) }; NexusCard {
            Number("Tus intereses", w.interest, 0f..60f) { w = w.copy(interest = it) }; Number("Novedad", w.novelty, 0f..60f) { w = w.copy(novelty = it) }; Number("Utilidad práctica", w.utility, 0f..60f) { w = w.copy(utility = it) }; Number("Crecimiento", w.growth, 0f..60f) { w = w.copy(growth = it) }
            Number("Compatibilidad", w.compatibility, 0f..60f) { w = w.copy(compatibility = it) }; Number("Documentación", w.docs, 0f..60f) { w = w.copy(docs = it) }; Number("Madurez técnica", w.maturity, 0f..60f) { w = w.copy(maturity = it) }; Number("Potencial para NEXUS", w.nexus, 0f..60f) { w = w.copy(nexus = it) }
            Hint("Se reparten siempre sobre 100, sumen lo que sumen.")
            Number("Prioridad máxima desde", b.top, 1f..100f) { b = b.copy(top = it) }; Number("Muy interesante desde", b.high, 1f..100f) { b = b.copy(high = it) }; Number("Interesante desde", b.mid, 1f..100f) { b = b.copy(mid = it) }; Number("Revisión opcional desde", b.low, 0f..100f) { b = b.copy(low = it) }
            b.problem()?.let { Hint(it, Alert) }
            Row { Button(enabled = b.problem() == null && w.total > 0 && (w != s.weights || b != s.bands), onClick = { set { it.copy(weights = w, bands = b) }; graph.radar.rescore() }) { Text("Guardar puntuación") }; TextButton(onClick = { set { it.copy(weights = Weights(), bands = Bands()) }; graph.radar.rescore() }) { Text("Valores iniciales") } }
        } }
        item { SectionTitle("Aprendizaje") }
        item { NexusCard {
            SwitchRow("Aprender de mis marcas", "Usa lo que guardas, abres y descartas para ordenar mejor. Se queda en este teléfono", s.learning) { v -> set { it.copy(learning = v) }; graph.radar.rescore() }
            if (learned.isNotEmpty()) { Hint("Aprendido: " + learned.take(8).joinToString(", ") { (if (it.weight > 0) "+ " else "− ") + it.trait.substringAfter(':').let { t -> Category.entries.firstOrNull { c -> c.name == t }?.label ?: t } }); TextButton(onClick = { forget = true }) { Text("Borrar lo aprendido", color = Alert) } }
        } }
        item { SectionTitle("Fuentes") }
        item { NexusCard {
            sources.forEach { x -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.label); Hint(when { x.enabled && x.lastError.isEmpty() && x.lastRun > 0 && SourceState.of(true, x.lastRun, "", quotas(x.kind), System.currentTimeMillis()) == SourceState.LIMITED -> "Limitada por su cuota"; !x.enabled -> "Apagada"; x.lastError.isNotEmpty() -> x.lastError; x.lastRun == 0L -> "Sin consultar todavía"; else -> "Consultada hace ${Ago.text(System.currentTimeMillis() - x.lastRun)} · ${x.found} guardados" }, if (x.lastError.isNotEmpty() && x.enabled) Alert else Mist) }
                if (x.kind == "RSS") IconButton(onClick = { scope.launch { dao.deleteSource(x.key) } }) { Icon(Icons.Rounded.Delete, "Quitar ${x.label}") }; Switch(x.enabled, { on -> scope.launch { dao.save(x.copy(enabled = on)) } }) } }
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Product Hunt, por su API"); Hint("${SourceState.SETUP.label}: exige una cuenta y una clave propias, y no la uso sin tu permiso. Su canal público está en la lista de arriba.", Amber) } }
            OutlinedTextField(feed, { feed = it }, Modifier.fillMaxWidth(), label = { Text("Añadir una fuente RSS (https://…)") }, singleLine = true)
            OutlinedButton(enabled = feed.isNotBlank(), onClick = { val u = feed; scope.launch { note = "Leyendo…"; note = graph.radar.addFeed(u); if (note!!.startsWith("Fuente")) feed = "" } }) { Text("Añadir") }
            note?.let { Hint(it) }
        } }
        item { SectionTitle("IA y gasto") }
        item { var day by remember { mutableStateOf(s.dailyUsd.toString()) }; var month by remember { mutableStateOf(s.monthlyUsd.toString()) }; var picking by remember { mutableStateOf(false) }; NexusCard {
            Hint("Buscar, medir, puntuar y avisar no gasta. Solo gasta analizar, y dentro del límite general de NEXUS.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(day, { day = it }, Modifier.weight(1f), label = { Text("US$ al día") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)); OutlinedTextField(month, { month = it }, Modifier.weight(1f), label = { Text("US$ al mes") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) }
            val d = day.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..100.0 }; val m = month.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
            if (d != null && m != null && (d != s.dailyUsd || m != s.monthlyUsd)) Button(onClick = { set { it.copy(dailyUsd = d, monthlyUsd = m) } }) { Text("Guardar límites") }
            SwitchRow("Analizar solo lo mejor", "Resumen rápido automático de lo que llegue a ${s.bands.top} puntos, dos al día como mucho", s.autoAnalysis) { v -> set { it.copy(autoAnalysis = v) } }
            Text("Modelo"); Hint(s.model ?: ("El más económico" + (ModelSelector.pick(models, com.nexus.os.core.ai.Role.CHAT, 4_000)?.let { " (${it.id})" } ?: "")))
            if (models.isNotEmpty()) TextButton(onClick = { picking = !picking }) { Text(if (picking) "Cerrar lista" else "Cambiar modelo") }
            if (picking) { TextButton(onClick = { set { it.copy(model = null) }; picking = false }) { Text("El más económico") }; models.filter { it.available && it.priced && !it.thinking }.sortedBy { ModelSelector.blended(it) }.take(12).forEach { x -> TextButton(onClick = { set { it.copy(model = x.id) }; picking = false }) { Text("${x.id} · US$${"%.2f".format(ModelSelector.blended(x))}/M") } } }
        } }
        item { SectionTitle("Traducción en el teléfono") }
        item { NexusCard {
            val have by produceState(emptySet<String>(), translation) { value = graph.radarTranslator.languages() }
            SwitchRow("Traducir las descripciones al español", "Gratis y sin conexión, sin gastar tokens. Cada idioma se descarga una vez, unos 30 MB, por Wi-Fi", s.translate) { v -> set { it.copy(translate = v) }; if (v) scope.launch { graph.radarTranslations.recent(200) } }
            Fact("Idiomas en el teléfono", have.filter { it != "es" }.joinToString(", ") { com.nexus.os.core.radar.Tongue.NAMES[it] ?: it }.ifEmpty { "Ninguno todavía" })
            if (translation.downloading.isNotEmpty()) Hint("Descargando ${com.nexus.os.core.radar.Tongue.NAMES[translation.downloading] ?: translation.downloading}…", Turquoise) else if (translation.note.isNotEmpty()) Hint(translation.note)
            (translation.need + (if ("en" in have) emptySet() else setOf("en"))).forEach { l -> OutlinedButton(enabled = translation.downloading.isEmpty(), onClick = { scope.launch { if (graph.radarTranslations.fetch(l, now = true)) graph.radarTranslations.recent(200) } }) { Text("Descargar ${com.nexus.os.core.radar.Tongue.NAMES[l] ?: l} ahora") } }
        } }
        item { SectionTitle("Tu teléfono") }
        item { NexusCard {
            Fact("Modelo", phone.model); Fact("Android", "${phone.android} (API ${phone.sdk})"); Fact("Memoria", "${phone.ramText} de ${phone.ramClass} GB; libres ahora ${phone.ramFree?.let { com.nexus.os.core.radar.gb(it) } ?: "sin dato"}"); Fact("Procesador", phone.soc.ifEmpty { null }, "Android no lo dice"); Fact("Núcleos", "${phone.cores}"); Fact("Arquitecturas", phone.abis.joinToString(", ")); Fact("Espacio libre", phone.storageFree?.let { com.nexus.os.core.radar.gb(it) }, "Sin dato"); Fact("Capacidades", phone.features.joinToString(", ").ifEmpty { null }, "Sin dato")
            Hint("Con esto se calcula el semáforo de compatibilidad. No sale del teléfono.")
        } }
        item { SectionTitle("Pantalla") }
        item { NexusCard { SwitchRow("Vista compacta", "Más proyectos por pantalla", s.compact) { v -> set { it.copy(compact = v) } }; SwitchRow("Avatares de los autores", "Se descargan de GitHub una vez y se guardan", s.avatars) { v -> set { it.copy(avatars = v) } } } }
        item { SectionTitle("Cuenta de GitHub (opcional)") }
        item { NexusCard {
            Hint(if (hasToken) "Hay un permiso guardado y cifrado: 5000 consultas por hora." else "Sin cuenta funciona con 60 consultas por hora y 10 búsquedas por minuto. Suele bastar.")
            if (!hasToken) { OutlinedTextField(token, { token = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Permiso de solo lectura") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Hint("Créalo en GitHub: Settings → Developer settings → Fine-grained tokens, con «Public repositories (read-only)» y ningún permiso más.")
                Button(enabled = token.startsWith("github_pat_") || token.startsWith("ghp_"), onClick = { val t = token; token = ""; scope.launch { graph.secrets.setGithubToken(t); hasToken = true; tokenNote = try { graph.radar.checkToken() } catch (e: CancellationException) { throw e } catch (e: Exception) { graph.secrets.setGithubToken(null); hasToken = false; e.message } } }) { Text("Guardar") }
            } else OutlinedButton(onClick = { graph.secrets.setGithubToken(null); hasToken = false; tokenNote = null }) { Text("Quitar permiso") }
            tokenNote?.let { Hint(it) }
        } }
        item { SectionTitle("Almacenamiento") }
        item { NexusCard {
            Number("Guardar desde esta puntuación", s.keepFrom, 0f..80f) { v -> set { it.copy(keepFrom = v) } }; Number("Días sin verlo antes de borrarlo", s.keepDays, 7f..180f) { v -> set { it.copy(keepDays = v) } }; Number("Máximo de proyectos", s.keepMax, 500f..10_000f, 500) { v -> set { it.copy(keepMax = v) } }
            Hint("Lo que marcas, sigues o analizas nunca se borra solo.")
        } }
    }
    if (forget) ConfirmDialog("¿Borrar lo aprendido?", "Las recomendaciones vuelven a depender solo de tus temas. Tus favoritos no se tocan.", "Borrar", { forget = false }) { scope.launch { graph.radar.forget(); graph.radar.rescore() } }
}

@Composable
private fun Number(label: String, value: Int, range: ClosedFloatingPointRange<Float>, step: Int = 1, set: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    fun round() = (v / step).roundToInt() * step
    Column { Row { Text(label, Modifier.weight(1f)); Text("${round()}", color = Turquoise, fontWeight = FontWeight.SemiBold) }; Slider(v, { v = it }, valueRange = range, onValueChangeFinished = { set(round()) }) }
}

@Composable
private fun Hour(label: String, value: Int, modifier: Modifier, set: (Int) -> Unit) {
    var t by remember(value) { mutableStateOf(clock(value)) }
    OutlinedTextField(t, { t = it.take(5); minutes(it)?.let(set) }, modifier, label = { Text(label) }, singleLine = true, isError = minutes(t) == null)
}
