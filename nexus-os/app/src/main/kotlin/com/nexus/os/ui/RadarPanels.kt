@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nexus.os.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.ai.Estimate
import com.nexus.os.core.ai.ChatMessage
import com.nexus.os.core.radar.Ago
import com.nexus.os.core.radar.Ask
import com.nexus.os.core.radar.Category
import com.nexus.os.core.radar.Comparison
import com.nexus.os.core.radar.Contender
import com.nexus.os.core.radar.Fit
import com.nexus.os.core.radar.Gain
import com.nexus.os.core.radar.GrowthReport
import com.nexus.os.core.radar.Lab
import com.nexus.os.core.radar.Light
import com.nexus.os.core.radar.Lineage
import com.nexus.os.core.radar.ModelInfo
import com.nexus.os.core.radar.ModelPick
import com.nexus.os.core.radar.Models
import com.nexus.os.core.radar.RadarFilter
import com.nexus.os.core.radar.Risk
import com.nexus.os.core.radar.SourceId
import com.nexus.os.core.radar.Stage
import com.nexus.os.core.radar.TopKind
import com.nexus.os.core.radar.gb
import com.nexus.os.core.util.clip
import com.nexus.os.core.util.fold
import com.nexus.os.core.util.lower
import com.nexus.os.data.ApkRow
import com.nexus.os.data.ModelRow
import com.nexus.os.data.RadarList
import com.nexus.os.data.RadarRepository
import com.nexus.os.data.RadarRow
import com.nexus.os.data.RadarSort
import com.nexus.os.radar.Mark
import com.nexus.os.radar.RadarSettings
import com.nexus.os.radar.info
import com.nexus.os.radar.latency
import com.nexus.os.radar.lightOf
import com.nexus.os.radar.project
import com.nexus.os.radar.sourceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun Context.web(url: String): Boolean = url.startsWith("https://") && runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isSuccess
private fun why(e: Exception) = e.message ?: "No se pudo completar"
/** Lo guardado de la última medición, para clasificar miles de proyectos sin leer su historial. */
private fun RadarRepository.report(now: Long) = GrowthReport(stars, null, null, null, gained, null, createdAt?.let { Gain(stars ?: 0, (now - it).coerceAtLeast(1)) }, speed, "", percent, accel, sustained, 0)

// --- Emergentes ---

@Composable
internal fun Emerging(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit) {
    var age by rememberSaveable { mutableLongStateOf(7 * RadarFilter.DAY) }
    var custom by rememberSaveable { mutableStateOf("") }; var unit by rememberSaveable { mutableIntStateOf(1) }
    var stage by rememberSaveable { mutableStateOf<Stage?>(null) }
    var newest by rememberSaveable { mutableStateOf(false) }
    // Se redondea para no repetir la consulta en cada redibujado.
    val now = remember(age, custom, unit) { System.currentTimeMillis() }
    val rows by remember(age, newest, now) { graph.radarDao.list(RadarList(bornAfter = now - age, sort = if (newest) RadarSort.NEWEST else RadarSort.EMERGING).sql()) }.collectAsStateWithLifecycle(null)
    val staged = remember(rows, settings.bands) { rows.orEmpty().map { it to Stage.of(it.repo.score, settings.bands.high, it.repo.createdAt, it.repo.report(now), now) } }
    val list = rememberLazyListState(); WatchVisible(graph, list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(if (settings.compact) 4.dp else 10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("EMERGENTES", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Hint("Antes de que se vuelvan populares. No hace falta que tengan estrellas.")
                Hint("Creados hace menos de")
                Chips { Stage.AGES.forEach { (l, ms) -> FilterChip(age == ms && custom.isEmpty(), { age = ms; custom = "" }, { Text(l) }) } }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(custom, { v -> custom = v.filter(Char::isDigit).take(4); custom.toLongOrNull()?.takeIf { it > 0 }?.let { age = it * UNITS[unit].second } }, Modifier.width(96.dp), label = { Text("Otra") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Chips { UNITS.forEachIndexed { i, (l, ms) -> FilterChip(unit == i && custom.isNotEmpty(), { unit = i; custom.toLongOrNull()?.takeIf { it > 0 }?.let { age = it * ms } }, { Text(l) }) } }
                }
                Chips { Stage.entries.forEach { s -> FilterChip(stage == s, { stage = if (stage == s) null else s }, { Text("${s.label} · ${staged.count { it.second == s }}") }) } }
                stage?.let { Hint(it.detail) }
                Chips { FilterChip(!newest, { newest = false }, { Text("Más prometedores") }); FilterChip(newest, { newest = true }, { Text("Recién publicados") }) }
            }
        }
        val l = staged.filter { stage == null || it.second == stage }
        if (rows != null && l.isEmpty()) item { Hint("Nada creado en ese tiempo todavía. GitHub tarda uno o dos minutos en mostrar lo nuevo; pulsa «Buscar ahora» en Inicio.") }
        items(l, key = { it.first.repo.id }) { (row, s) ->
            val r = row.repo; val t = System.currentTimeMillis()
            ProjectCard(graph, row, settings, show) { Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Tag(s.label.uppercase(), if (s == Stage.TREND || s == Stage.FAST) Turquoise else Electric)
                Hint(listOfNotNull(r.createdAt?.let { "Creado hace ${Ago.text(t - it)}" }, "detectado hace ${Ago.text(t - r.firstSeen)}", r.pushedAt?.let { "actualizado hace ${Ago.text(t - it)}" }).joinToString(" · "))
                r.latency()?.takeIf { it >= 0 }?.let { Hint("NEXUS tardó ${Ago.text(it)} en descubrirlo") }
            } }
        }
        if (l.isNotEmpty()) item { Hint(if (l.size == 1) "1 proyecto." else "${l.size} proyectos.") }
    }
}
private val UNITS = listOf("minutos" to 60_000L, "horas" to 3_600_000L, "días" to RadarFilter.DAY)

// --- Lo mejor para ti ---

@Composable
internal fun Best(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(TopKind.DAY) }
    val last by remember { graph.radarDao.statesFlow(com.nexus.os.radar.RadarEngine.LAST) }.collectAsStateWithLifecycle(emptyList())
    val top by produceState<List<Pair<RadarRepository, String>>?>(null, kind, last, settings.interests) { value = null; value = graph.radar.top(kind) }
    val list = rememberLazyListState(); WatchVisible(graph, list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Text("LO MEJOR PARA TI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Chips { TopKind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) } }; Hint(kind.rule + ". Se elige en tu teléfono, sin IA, y no repite siempre los mismos.") } }
        if (top == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) } else if (top!!.isEmpty()) item { Hint("Todavía no hay nada para esta lista. Se llena con las próximas búsquedas.") }
        items(top.orEmpty().withIndex().toList(), key = { it.value.first.id }) { (i, x) ->
            val row by remember(x.first.id) { graph.radarDao.row(x.first.id) }.collectAsStateWithLifecycle(RadarRow(x.first, null, null, null, null, null, false))
            row?.let { ProjectCard(graph, it, settings, show, "${i + 1}. ${x.second}") }
        }
    }
}

// --- Modelos ---

private enum class ModelSort(val label: String) { NEW("Más nuevos"), UPDATED("Actualizados"), LIKES("Me gusta"), DOWNLOADS("Descargas"), SMALL("Más pequeños"), SCORE("Relevancia") }

@Composable
internal fun ModelList(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }; var pick by remember { mutableStateOf(ModelPick()) }; var sort by rememberSaveable { mutableStateOf(ModelSort.NEW) }; var more by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope(); var busy by remember { mutableStateOf(false) }; var note by remember { mutableStateOf<String?>(null) }
    val rows by remember(q) { graph.radarDao.modelRows(q.trim().fold()) }.collectAsStateWithLifecycle(null)
    val phone = remember { graph.probe.profile() }
    // Se filtra fuera del hilo de la pantalla: cada modelo trae su lista de archivos.
    val all by produceState<List<Pair<ModelRow, ModelInfo>>?>(null, rows) { value = rows?.let { l -> withContext(Dispatchers.Default) { l.map { it to it.model.info(it.repo.fullName) } } } }
    val shown by produceState<List<Pair<ModelRow, ModelInfo>>?>(null, all, pick, sort) { value = all?.let { l -> withContext(Dispatchers.Default) {
        val now = System.currentTimeMillis(); val f = l.filter { (r, m) -> pick.ok(m, r.repo.project(), r.repo.lightOf, now) }
        when (sort) { ModelSort.NEW -> f; ModelSort.UPDATED -> f.sortedByDescending { it.first.repo.pushedAt ?: 0 }; ModelSort.LIKES -> f.sortedByDescending { it.first.repo.stars ?: 0 }; ModelSort.DOWNLOADS -> f.sortedByDescending { it.second.downloads ?: 0 }; ModelSort.SMALL -> f.sortedBy { it.second.params ?: Long.MAX_VALUE }; ModelSort.SCORE -> f.sortedByDescending { it.first.repo.score } }
    } } }
    val list = rememberLazyListState(); WatchVisible(graph, list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("MODELOS IA", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Hint("De Hugging Face. NEXUS no descarga ninguno: te dice si cabría en tu ${phone.model} (${phone.ramClass} GB).")
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar un modelo") }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) })
                if (q.trim().length > 2) OutlinedButton(enabled = !busy, onClick = { scope.launch { busy = true; note = try { val r = graph.radar.search(Ask(q, q.trim().fold().split(' '), models = true)); "Hugging Face: ${r.counts[SourceId.HUGGING_FACE] ?: 0} modelos" + r.notes.joinToString("") { ". $it" } } catch (e: CancellationException) { throw e } catch (e: Exception) { why(e) }; busy = false } }) { Text(if (busy) "Buscando…" else "Buscar «${q.trim()}» en Hugging Face") }
                note?.let { Hint(it, Turquoise) }
                fun <T> flip(now: T, v: T, off: T) = if (now == v) off else v
                Chips { FilterChip(pick.light == Light.GREEN, { pick = pick.copy(light = flip(pick.light, Light.GREEN, null)) }, { Text("Caben bien") }); FilterChip(pick.light == Light.YELLOW, { pick = pick.copy(light = flip(pick.light, Light.YELLOW, null)) }, { Text("Muy justos") }); FilterChip(pick.official, { pick = pick.copy(official = !pick.official) }, { Text("Oficiales") }); FilterChip(pick.open, { pick = pick.copy(open = !pick.open) }, { Text("Sin pedir permiso") }) }
                Chips { listOf("DeepSeek", "Qwen", "Gemma", "Llama", "Mistral", "Phi").forEach { f -> FilterChip(pick.family == f, { pick = pick.copy(family = flip(pick.family, f, "")) }, { Text(f) }) } }
                Chips { listOf("Heretic" to "heretic", "Abliterated" to "abliterated", "Uncensored" to "uncensored", "Agentes" to "agent", "Android" to "(?:android|mobile|litert)").forEach { (l, v) -> FilterChip(pick.style == v, { pick = pick.copy(style = flip(pick.style, v, "")) }, { Text(l) }) } }
                TextButton(onClick = { more = !more }) { Text(if (more) "Menos filtros" else "Más filtros" + if (pick.active > 0) " (${pick.active})" else "") }
                if (more) {
                    Hint("Formato y cuantización"); Chips { listOf("GGUF", "ONNX", "LiteRT", "Safetensors").forEach { f -> FilterChip(pick.format == f, { pick = pick.copy(format = flip(pick.format, f, "")) }, { Text(f) }) } }
                    Chips { listOf("Q2_K", "Q3_K_M", "Q4_K_M", "Q5_K_M", "Q6_K", "Q8_0").forEach { f -> FilterChip(pick.quant == f, { pick = pick.copy(quant = flip(pick.quant, f, "")) }, { Text(f) }) } }
                    Hint("Parámetros y tamaño del archivo"); Chips { listOf(1L, 2L, 4L, 8L, 14L).forEach { b -> FilterChip(pick.maxParams == b * 1_000_000_000, { pick = pick.copy(maxParams = flip(pick.maxParams, b * 1_000_000_000, null)) }, { Text("≤ $b mil M") }) } }
                    Chips { listOf(1L, 2L, 4L, 6L).forEach { g -> FilterChip(pick.maxFile == g * 1_000_000_000, { pick = pick.copy(maxFile = flip(pick.maxFile, g * 1_000_000_000, null)) }, { Text("≤ $g GB") }) } }
                    Hint("Para qué sirve"); Chips { all.orEmpty().groupingBy { it.second.modality }.eachCount().filterKeys { it.isNotEmpty() }.entries.sortedByDescending { it.value }.take(10).forEach { (t, _) -> FilterChip(pick.modality == t, { pick = pick.copy(modality = flip(pick.modality, t, "")) }, { Text(Models.task(t)) }) } }
                    Hint("Arquitectura"); Chips { all.orEmpty().groupingBy { it.second.architecture }.eachCount().filterKeys { it.isNotEmpty() }.entries.sortedByDescending { it.value }.take(10).forEach { (t, _) -> FilterChip(pick.architecture == t, { pick = pick.copy(architecture = flip(pick.architecture, t, "")) }, { Text(t) }) } }
                    Hint("Licencia, descargas y me gusta"); Chips { listOf("apache", "mit", "gemma", "llama").forEach { x -> FilterChip(pick.license == x, { pick = pick.copy(license = flip(pick.license, x, "")) }, { Text(x) }) }; listOf(100, 1_000, 10_000).forEach { n -> FilterChip(pick.minDownloads == n, { pick = pick.copy(minDownloads = flip(pick.minDownloads, n, 0)) }, { Text("≥ $n descargas") }) }; listOf(5, 50).forEach { n -> FilterChip(pick.minLikes == n, { pick = pick.copy(minLikes = flip(pick.minLikes, n, 0)) }, { Text("≥ $n me gusta") }) } }
                    Hint("Publicado y actualizado"); Chips { listOf(1 to "hoy", 7 to "7 días", 30 to "30 días").forEach { (d, l) -> FilterChip(pick.maxAgeDays == d, { pick = pick.copy(maxAgeDays = flip(pick.maxAgeDays, d, 0)) }, { Text("Publicado: $l") }); FilterChip(pick.maxUpdatedDays == d, { pick = pick.copy(maxUpdatedDays = flip(pick.maxUpdatedDays, d, 0)) }, { Text("Actualizado: $l") }) } }
                    TextButton(onClick = { pick = ModelPick() }) { Text("Quitar todos los filtros") }
                }
                Chips { ModelSort.entries.forEach { s -> FilterChip(sort == s, { sort = s }, { Text(s.label) }) } }
            }
        }
        if (shown != null && shown!!.isEmpty()) item { Hint(if (pick.active > 0 || q.isNotEmpty()) "Ningún modelo guardado cumple esos filtros. Los que no dicen un dato no se dan por buenos." else "Todavía no hay modelos. Pulsa «Buscar ahora» en Inicio.") }
        items(shown.orEmpty(), key = { it.first.repo.id }) { (r, m) ->
            ProjectCard(graph, RadarRow(r.repo, r.favorite, null, null, null, null, r.followed), settings, show) { Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Tag(m.lineage.label, if (m.lineage == Lineage.OFFICIAL || m.lineage == Lineage.OFFICIAL_QUANT) Turquoise else Electric)
                if (m.base.isNotEmpty()) Hint("Sale de ${m.base}")
                Hint(listOfNotNull(m.paramsText?.let { "$it de parámetros" + if (m.paramsMeasured) "" else " (según su nombre)" }, m.architecture.takeIf { it.isNotEmpty() }, m.context?.let { "contexto de $it" }, m.downloads?.let { "$it descargas" }, "pide aceptar condiciones".takeIf { m.gated }).joinToString(" · "))
                val files = m.files.filter { !it.projector && it.quant.isNotEmpty() }
                if (files.isNotEmpty()) Hint(files.take(6).joinToString(" · ") { it.quant + (it.size?.let { s -> " ${gb(s)}" } ?: "") } + if (files.size > 6) " y ${files.size - 6} más" else "")
            } }
        }
        shown?.size?.takeIf { it > 0 }?.let { item { Hint("$it modelos.") } }
    }
}

// --- APK ---

@Composable
internal fun Apks(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit, compare: () -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }; var which by rememberSaveable { mutableIntStateOf(0) }
    val rows by remember(q) { graph.radarDao.apkRows(q.trim().fold()) }.collectAsStateWithLifecycle(null)
    val last by remember { graph.radarDao.statesFlow(com.nexus.os.radar.RadarEngine.LAST) }.collectAsStateWithLifecycle(emptyList())
    val chosen by graph.radarCompare.collectAsStateWithLifecycle()
    var busy by remember { mutableLongStateOf(0L) }; var note by remember { mutableStateOf<Pair<Long, String>?>(null) }; var leaving by remember { mutableStateOf<ApkRow?>(null) }
    val today = remember { AiEngine.startOfDay() }
    fun fresh(a: ApkRow) = a.seenAt >= today && (a.born ?: 0) >= today
    val kinds = listOf<Pair<String, (ApkRow) -> Boolean>>("Todas" to { _ -> true }, "Nuevas hoy" to ::fresh, "Vistas hoy, ya publicadas" to { a -> a.seenAt >= today && (a.born ?: 0) < today }, "Preliminares" to { a -> a.prerelease }, "Comprobadas" to { a -> a.minSdk != null }, "De lo que sigues" to { a -> a.followed })
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("APK ENCONTRADAS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar una aplicación") }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) })
            Chips { kinds.forEachIndexed { i, (l, f) -> FilterChip(which == i, { which = i }, { Text("$l · ${rows.orEmpty().count(f)}") }) } }
            Hint("Archivos que existen de verdad en las publicaciones de cada proyecto. Que exista una APK no significa que sea segura."); last.firstOrNull()?.let { Hint("Última búsqueda hace ${Ago.text(System.currentTimeMillis() - it.at)}. Reviso primero lo que guardas, lo que ves y lo que más te interesa.") }
        } }
        val l = rows.orEmpty().filter(kinds[which].second)
        if (rows != null && l.isEmpty()) item { Hint("Ninguna por ahora.") }
        items(l, key = { it.assetId }) { a ->
            val r = a.repo; val t = System.currentTimeMillis()
            NexusCard {
                Row(Modifier.clickable { show(r.id) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Picture(graph, r, 40.dp); Column(Modifier.weight(1f)) { Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Hint("${r.owner} · ${a.tag}" + if (a.prerelease) " (preliminar)" else "") }; Text("${r.score}", color = bandColor(r.score, settings.bands), fontWeight = FontWeight.Bold) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { if (fresh(a)) Tag("NUEVA HOY", Turquoise) else if (a.seenAt >= today) Tag("Ya estaba publicada"); if (a.minSdk != null) Tag("Leída por dentro", Turquoise) }
                SelectionContainer { Text(a.file, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace) }
                Fact("Tamaño", gb(a.size)); Fact("Publicada", a.born?.let { "Hace ${Ago.text(t - it)}" }, "La fuente no lo dice")
                Fact("Arquitectura", a.abis?.let { x -> if (x.isEmpty()) "Sirve para todas (comprobado)" else x.replace(",", ", ") + " (comprobado)" }, if (a.file.contains("arm64", true)) "ARM64, según su nombre" else "Sin comprobar")
                a.minSdk?.let { Fact("Android mínimo", "Android ${com.nexus.os.core.radar.Facts.version(it)} (comprobado)") }
                Fact("SHA-256", a.digest.removePrefix("sha256:").takeIf { it.isNotEmpty() }?.chunked(16)?.joinToString(" "), "El autor no lo publica"); Fact("Firma", a.signer?.takeIf { it.isNotEmpty() }?.let { "${a.signerName.orEmpty().ifEmpty { "Sin nombre" }}, ${a.scheme}. Huella ${it.take(16)}…" }, "Sin comprobar: pulsa Analizar")
                a.downloads?.let { Fact("Descargas", "$it") }
                note?.takeIf { it.first == a.assetId }?.let { Hint(it.second, Turquoise) }
                if (busy == a.assetId) LinearProgressIndicator(Modifier.fillMaxWidth())
                Chips {
                    Button(enabled = busy == 0L, onClick = { scope.launch { busy = a.assetId; note = a.assetId to try { val x = graph.radar.probe(r.id); val special = x.permissions.mapNotNull(Risk::meaning); "Leí ${gb(x.read)} de ${gb(x.size)}, sin descargarla. " + (graph.radarDao.repo(r.id)?.let { "${it.lightOf?.label}: ${it.lightWhy.lower()}. " } ?: "") + (if (special.isEmpty()) "No pide permisos sensibles." else "Pide permisos sensibles: ${special.take(6).joinToString(", ")}.") } catch (e: CancellationException) { throw e } catch (e: Exception) { "No pude leerla: ${why(e)}" }; busy = 0 } }) { Text("Analizar") }
                    OutlinedButton(onClick = { context.web(a.releaseUrl.ifEmpty { r.url }) }) { Text("Ver publicación") }; OutlinedButton(onClick = { leaving = a }) { Text("Descargar desde la fuente original") }
                    OutlinedButton(onClick = { scope.launch { note = a.assetId to graph.radar.followProject(r.id) } }) { Text(if (a.followed) "Siguiendo" else "Seguir actualizaciones") }; OutlinedButton(onClick = { scope.launch { graph.radar.mark(r.id, Mark.FAVORITE, a.favorite != true) } }) { Text(if (a.favorite == true) "Guardada" else "Guardar") }
                    OutlinedButton(onClick = { graph.radarCompare.value = if (r.id in chosen) chosen - r.id else (chosen + r.id).takeLast(Comparison.MAX) }) { Text(if (r.id in chosen) "Quitar de comparar" else "Comparar") }
                }
            }
        }
    }
    leaving?.let { a -> AlertDialog(onDismissRequest = { leaving = null }, title = { Text("Descargar ${a.file}") }, text = { Text("Se abrirá el enlace del autor en tu navegador, que hará la descarga (${gb(a.size)}). NEXUS no la descarga ni la instala.\n\nUna APK puede contener cualquier cosa. " + (if (a.digest.isEmpty()) "El autor no publica su huella, así que no podrás comprobar que no se alteró. " else "") + "Revisa quién la publica y qué permisos pide.") },
        confirmButton = { Button(onClick = { context.web(a.assetUrl.ifEmpty { a.releaseUrl }); leaving = null }) { Text("Abrir en el navegador") } }, dismissButton = { TextButton(onClick = { leaving = null }) { Text("Cancelar") } }) }
}

// --- NEXUS LAB ---

@Composable
internal fun LabScreen(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit) {
    val scope = rememberCoroutineScope(); var area by rememberSaveable { mutableStateOf("") }; var busy by remember { mutableLongStateOf(0L) }; var error by remember { mutableStateOf<String?>(null) }; var brief by remember { mutableStateOf<String?>(null) }
    val rows by remember { graph.radarDao.list(RadarList(nexus = true, limit = 600).sql()) }.collectAsStateWithLifecycle(null)
    val by by produceState<List<Pair<RadarRow, List<com.nexus.os.core.radar.LabArea>>>?>(null, rows) { value = rows?.let { l -> withContext(Dispatchers.Default) { l.map { it to Lab.areas(it.repo.project()) } } } }
    val list = rememberLazyListState(); WatchVisible(graph, list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("NEXUS LAB", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Hint("Tecnologías que podrían mejorar esta aplicación. NEXUS no cambia su propio código ni ejecuta nada de internet: prepara la instrucción y decides tú.")
            Chips { FilterChip(area.isEmpty(), { area = "" }, { Text("Todas") }); Lab.AREAS.map { a -> a to by.orEmpty().count { x -> x.second.any { it.key == a.key } } }.sortedByDescending { it.second }.forEach { (a, n) -> FilterChip(area == a.key, { area = if (area == a.key) "" else a.key }, { Text("${a.label} · $n") }) } }
            Lab.area(area)?.let { a -> NexusCard { Fact("Qué mejoraría", a.part); Fact("Problema actual", a.problem); Fact("Beneficio esperado", a.benefit) } }
            error?.let { Hint(it, Alert) }
        } }
        val l = by.orEmpty().filter { area.isEmpty() || it.second.any { a -> a.key == area } }
        if (by != null && l.isEmpty()) item { Hint("Todavía no encontré nada para esa área.") }
        items(l.take(200), key = { it.first.repo.id }) { (row, areas) ->
            ProjectCard(graph, row, settings, show) { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (areas.isNotEmpty()) Chips { areas.forEach { Tag(it.label, Turquoise) } }
                if (busy == row.repo.id) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(enabled = busy == 0L, onClick = { scope.launch { busy = row.repo.id; error = null; try { brief = graph.radarAnalyst.brief(row.repo.id) } catch (e: CancellationException) { throw e } catch (e: Exception) { error = why(e) } finally { busy = 0 } } }) { Text("GENERAR INSTRUCCIÓN PARA CLAUDE CODE") }
            } }
        }
    }
    brief?.let { BriefDialog(it) { brief = null } }
}

@Composable
internal fun BriefDialog(t: String, close: () -> Unit) { val context = LocalContext.current
    AlertDialog(onDismissRequest = close, title = { Text("Instrucción para Claude Code") }, text = { SelectionContainer(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { Text(t, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } },
        confirmButton = { Button(onClick = { copy(context, t); close() }) { Text("Copiar") } }, dismissButton = { TextButton(onClick = close) { Text("Cerrar") } }) }

// --- Buscador ---

private val EXAMPLES = listOf("Aplicaciones Android con IA sin root", "Modelos GGUF para 8 GB de RAM", "Agentes que controlan Android", "Alternativas gratuitas a aplicaciones de pago", "Proyectos publicados hace menos de una hora", "Herramientas para ahorrar tokens", "Aplicaciones Android con APK disponible", "Teclados con inteligencia artificial")

@Composable
internal fun SearchAll(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit) {
    val scope = rememberCoroutineScope(); val phase by graph.radar.state.collectAsStateWithLifecycle()
    var q by rememberSaveable { mutableStateOf("") }; var asked by remember { mutableStateOf<Ask?>(null) }; var online by rememberSaveable { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<RadarRow>?>(null) }; var info by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    fun go(web: Boolean) { val a = Ask.parse(q); if (q.isBlank() || busy) return; asked = a; online = web; rows = null; info = ""; busy = true
        scope.launch {
            try {
                if (!web) { rows = graph.radar.local(a); info = "En tu teléfono" }
                else { val r = graph.radar.search(a); val t = System.currentTimeMillis(); rows = graph.radarDao.repos(r.ids.take(900)).map { RadarRow(it, null, null, null, null, null, false) }.filter { x -> !(a.apk && x.repo.hasApk == false) && !(a.noRoot && com.nexus.os.core.radar.AppFit.needsRoot(x.repo.project().text)) && !(a.ramGb != null && x.repo.light == Light.RED.name) && (a.maxAge == null || t - (x.repo.createdAt ?: 0) <= a.maxAge!! * 11 / 10) }.sortedByDescending { it.repo.score }
                    info = r.counts.entries.joinToString(" · ") { "${it.key.label}: ${it.value}" }.ifEmpty { "Ninguna fuente respondió" } + r.notes.joinToString("") { "\n$it" } }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { rows = emptyList(); info = why(e) } finally { busy = false }
        } }
    val list = rememberLazyListState(); WatchVisible(graph, list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(if (settings.compact) 4.dp else 10.dp)) {
        item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("¿Qué buscas? Escríbelo con tus palabras") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, maxLines = 3)
            Button(enabled = q.isNotBlank() && !busy, onClick = { go(false) }, modifier = Modifier.fillMaxWidth()) { Text("BUSCAR EN MI RADAR") }; OutlinedButton(enabled = q.isNotBlank() && !busy, onClick = { go(true) }, modifier = Modifier.fillMaxWidth()) { Text("BUSCAR EN INTERNET") }
            Hint("En tu radar está lo que ya guarda el teléfono, al instante. En internet pregunto ahora a tus fuentes activadas. Ninguna de las dos usa la IA.")
            asked?.let { a -> if (!a.empty) Hint("Entendí: ${a.notes.joinToString(" · ")}", Turquoise) else Hint("No entendí ningún filtro: busco el texto tal cual.") }
            if (busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); if (online) Hint(phase.phase, Turquoise) }
            if (info.isNotEmpty()) Hint((if (online) "Buscado en internet. " else "") + info + rows?.let { ". ${it.size} resultados" }.orEmpty())
            if (rows == null && !busy) { Hint("Por ejemplo:"); EXAMPLES.forEach { e -> Text(e, Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).clickable { q = e }.padding(12.dp), style = MaterialTheme.typography.bodyMedium) } }
        } }
        items(rows.orEmpty(), key = { it.repo.id }) { r -> ProjectCard(graph, r, settings, show, "Fuente: ${r.repo.sourceId.label}" + if (r.repo.alsoIn.isEmpty()) "" else " y " + r.repo.alsoIn.split(',').mapNotNull { n -> SourceId.entries.firstOrNull { it.name == n }?.label }.joinToString(", ")) }
    }
}

// --- Comparador ---

@Composable
internal fun CompareScreen(graph: AppGraph, show: (Long) -> Unit) {
    val ids by graph.radarCompare.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope(); val settings by graph.radarSettings.flow.collectAsStateWithLifecycle()
    var items by remember { mutableStateOf<List<Contender>?>(null) }; var error by remember { mutableStateOf<String?>(null) }; var advice by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<Pair<List<ChatMessage>, Estimate>?>(null) }; var opinion by remember { mutableStateOf<String?>(null) }; var asking by remember { mutableStateOf(false) }
    LaunchedEffect(ids) { items = null; error = null; advice = false; opinion = null; if (ids.size > 1) try { items = graph.radarAnalyst.contenders(ids) } catch (e: CancellationException) { throw e } catch (e: Exception) { error = why(e) } }
    if (ids.size < 2) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("Elige entre dos y cinco proyectos", style = MaterialTheme.typography.titleMedium); Hint("Mantén pulsada una tarjeta, o toca el icono de las dos flechas, en cualquier lista. Después vuelve aquí.") }; return }
    val side = rememberScrollState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = items != null, onClick = { advice = true }) { Text("¿CUÁL ME CONVIENE?") }; TextButton(onClick = { graph.radarCompare.value = emptyList() }) { Text("Vaciar") } } }
        if (items == null && error == null) item { Column(Modifier.padding(horizontal = 16.dp)) { LinearProgressIndicator(Modifier.fillMaxWidth()); Hint("Leyendo la ficha de cada proyecto…") } }
        error?.let { item { Hint(it, Alert) } }
        val l = items ?: return@LazyColumn
        if (l.size < 2) { item { Hint("No pude reunir los datos de al menos dos proyectos. Inténtalo de nuevo en unos minutos.") }; return@LazyColumn }
        val now = System.currentTimeMillis()
        if (advice) item { val v = Comparison.advise(l); NexusCard(Modifier.padding(horizontal = 16.dp), highlight = true) {
            Text(v.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Turquoise); v.reasons.forEach { Hint("• $it") }; v.cautions.forEach { Hint("⚠ $it", Amber) }; Hint("Es una recomendación por reglas, con los datos de la tabla. No gasta nada.")
            opinion?.let { SelectionContainer { Text(it) } } ?: OutlinedButton(enabled = !asking, onClick = { scope.launch { asking = true; error = null; try { plan = graph.radarAnalyst.planCompare(l) } catch (e: CancellationException) { throw e } catch (e: Exception) { opinion = why(e) } finally { asking = false } } }) { Text(if (asking) "Consultando…" else "Pedir también la opinión de la IA") }
        } }
        // La columna de la izquierda se queda quieta; las demás se deslizan juntas.
        item { Row { Box(Modifier.width(104.dp)); Row(Modifier.horizontalScroll(side)) { l.forEachIndexed { i, c -> Column(Modifier.width(184.dp).clickable { ids.getOrNull(i)?.let(show) }.padding(8.dp)) { Text(c.project.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Turquoise); Hint(c.project.owner) } } } } }
        items(Comparison.table(l, now), key = { it.label }) { row -> Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row { Text(row.label, Modifier.width(104.dp).padding(8.dp), style = MaterialTheme.typography.bodySmall, color = Mist, fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(side)) { row.cells.forEach { c -> Row(Modifier.width(184.dp).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { c.light?.let { Box(Modifier.padding(top = 5.dp).size(9.dp).background(lightColor(it), CircleShape)) }; Text(c.text, style = MaterialTheme.typography.bodySmall) } } } }
        } }
        item { Hint("  Desliza la tabla hacia los lados. La puntuación no mide si algo es seguro.") }
    }
    plan?.let { (m, e) -> AlertDialog(onDismissRequest = { plan = null }, title = { Text("Opinión de la IA") }, text = { Text("Coste máximo: ${AiEngine.usd(e.worstUsd)}\nModelo: ${e.model}\nSe envían unos ${e.promptTokens} tokens y se reciben como mucho ${e.maxTokens}.\n\nSale de los ${AiEngine.usd(settings.monthlyUsd)} mensuales del radar.") },
        confirmButton = { Button(onClick = { plan = null; scope.launch { asking = true; opinion = try { graph.radarAnalyst.runCompare(m).let { it.text + "\n(Costó ${AiEngine.usd(it.costUsd)})" } } catch (x: CancellationException) { throw x } catch (x: Exception) { why(x) }; asking = false } }) { Text("Consultar") } }, dismissButton = { TextButton(onClick = { plan = null }) { Text("Cancelar") } }) }
}

// --- Perfil ---

@Composable
internal fun Profile(graph: AppGraph, settings: RadarSettings) {
    val context = LocalContext.current; val scope = rememberCoroutineScope(); val dao = graph.radarDao
    val learned by remember { dao.preferencesFlow() }.collectAsStateWithLifecycle(emptyList()); val marks by remember { dao.marked("", true) }.collectAsStateWithLifecycle(emptyList()); val subs by remember { dao.subscriptions() }.collectAsStateWithLifecycle(emptyList())
    var erase by remember { mutableStateOf(false) }
    fun name(t: String) = t.substringAfter(':').let { v -> when (t.substringBefore(':')) { "cat" -> Category.entries.firstOrNull { it.name == v }?.label ?: v; "lang" -> "Lenguaje: $v"; "owner" -> "Autor: $v"; else -> "Tema: $v" } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard {
            SwitchRow("Aprender de lo que hago", "Lo que guardas, descartas, abres, comparas y visitas. Se queda en este teléfono y no se envía a nadie", settings.learning) { v -> graph.radarSettings.update { it.copy(learning = v) }; graph.radar.rescore() }
            Fact("Favoritos", "${marks.count { it.favorite == true }}"); Fact("Te interesan", "${marks.count { it.interest == 1 }}"); Fact("Descartados", "${marks.count { it.interest == -1 || it.muted == true }}"); Fact("Para NEXUS", "${marks.count { it.nexus == true }}"); Fact("Desarrolladores seguidos", "${subs.count { it.type == com.nexus.os.radar.RadarEngine.USER }}"); Fact("Temas configurados", "${settings.interests.size}")
            Chips { OutlinedButton(onClick = { scope.launch { val t = graph.radarProfile(); context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_TEXT, t).putExtra(Intent.EXTRA_SUBJECT, "Perfil de intereses de NEXUS Radar"), "Exportar perfil")) } }) { Text("Exportar") }; OutlinedButton(onClick = { scope.launch { copy(context, graph.radarProfile()) } }) { Text("Copiar") }; TextButton(onClick = { erase = true }) { Text("Borrar perfil", color = Alert) } }
        } }
        item { SectionTitle("Temas críticos") }
        item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Hint("Los que marques aquí te avisan siempre, aunque puntúen bajo. Toca para marcar o quitar."); FlowChips(settings.interests.map { it.phrase }, settings.critical) { p -> graph.radarSettings.update { it.copy(critical = if (p in it.critical) it.critical - p else it.critical + p) } } } }
        item { SectionTitle("Lo aprendido") }
        if (learned.isEmpty()) item { Hint(if (settings.learning) "Todavía nada. Usa los botones de las tarjetas." else "Está apagado: no se guarda nada.") }
        items(learned, key = { it.trait }) { p -> NexusCard {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(name(p.trait), Modifier.weight(1f)); Text(if (p.weight > 0.02) "te interesa" else if (p.weight < -0.02) "lo evitas" else "neutro", color = if (p.weight >= 0) Turquoise else Alert, style = MaterialTheme.typography.bodySmall); IconButton(onClick = { scope.launch { dao.deletePreference(p.trait); graph.radar.rescore() } }) { Icon(Icons.Rounded.Delete, "Olvidar ${name(p.trait)}", tint = Mist) } }
            var w by remember(p.weight) { mutableFloatStateOf(p.weight.toFloat()) }
            Slider(w, { w = it }, valueRange = -1f..1f, onValueChangeFinished = { scope.launch { dao.save(p.copy(weight = w.toDouble(), updatedAt = System.currentTimeMillis())); graph.radar.rescore() } })
        } }
    }
    if (erase) ConfirmDialog("¿Borrar tu perfil?", "Se olvida lo aprendido y los temas críticos. Tus favoritos, radares y seguimientos no se tocan.", "Borrar", { erase = false }) { scope.launch { graph.radar.forget(); graph.radarSettings.update { it.copy(critical = emptySet()) }; graph.radar.rescore() } }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun FlowChips(all: List<String>, on: Set<String>, flip: (String) -> Unit) = androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { all.forEach { p -> FilterChip(p in on, { flip(p) }, { Text(p.clip(40)) }) } }

/** El semáforo con sus comprobaciones, una a una. */
@Composable
internal fun FitCard(f: Fit) = NexusCard {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box(Modifier.size(14.dp).background(lightColor(f.light), CircleShape)); Text(f.light.label, fontWeight = FontWeight.SemiBold, color = lightColor(f.light)) }
    Hint(f.why)
    f.checks.forEach { c -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box(Modifier.padding(top = 6.dp).size(8.dp).background(lightColor(c.light), CircleShape)); Column(Modifier.weight(1f)) { Text(c.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold); Hint(c.value + if (c.origin == com.nexus.os.core.radar.Origin.ESTIMATED) " (estimación)" else if (c.origin == com.nexus.os.core.radar.Origin.DECLARED) " (según su texto)" else "") } } }
    Hint("Compatible no significa seguro.")
}
