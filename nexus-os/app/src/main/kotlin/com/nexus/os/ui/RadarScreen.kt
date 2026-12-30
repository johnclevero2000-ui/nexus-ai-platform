@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nexus.os.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.radar.Ago
import com.nexus.os.core.radar.Bands
import com.nexus.os.core.radar.Blurb
import com.nexus.os.core.radar.Growth
import com.nexus.os.core.radar.NewsType
import com.nexus.os.core.radar.QuotaCodec
import com.nexus.os.core.radar.RadarFilter
import com.nexus.os.core.radar.Service
import com.nexus.os.core.radar.SourceId
import com.nexus.os.core.util.fold
import com.nexus.os.data.RadarRow
import com.nexus.os.data.UsageTotal
import com.nexus.os.radar.RadarEngine
import com.nexus.os.radar.RadarSettings
import com.nexus.os.radar.RadarMode
import com.nexus.os.radar.Trigger
import com.nexus.os.radar.categoryList
import com.nexus.os.radar.filter
import com.nexus.os.radar.point
import com.nexus.os.radar.project
import com.nexus.os.radar.sourceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private enum class Section(val label: String) {
    HOME("Inicio"), NEW("Recién publicados"), TREND("Tendencias"), AI("Inteligencia artificial"), ANDROID("Android"), PEOPLE("Desarrolladores"), FOLLOWED("Seguimientos"), SAVED("Favoritos"), RADARS("Mis radares"), NEXUS("Mejoras para NEXUS"), HISTORY("Historial"), CONFIG("Configuración"),
}

enum class Sort(val label: String) { SCORE("Relevancia"), NEWEST("Más nuevos"), STARS("Estrellas"), GROWTH("Crecimiento"), UPDATED("Actualizados") }

/** Filtros combinables de las listas. */
private data class Pick(val apk: Boolean = false, val android: Boolean = false, val fresh: Boolean = false, val good: Boolean = false, val licensed: Boolean = false, val source: SourceId? = null, val language: String = "", val radar: Long = 0) {
    val active get() = listOf(apk, android, fresh, good, licensed, source != null, language.isNotEmpty(), radar != 0L).count { it }
    fun ok(r: RadarRow, bands: Bands) = (!apk || r.repo.hasApk == true) && (!android || r.repo.compat == "YES") && (!fresh || r.repo.isNew) && (!good || r.repo.score >= bands.high) && (!licensed || r.repo.license.isNotEmpty() && r.repo.license != "NOASSERTION") &&
        (source == null || r.repo.source == source.name || source.name in r.repo.alsoIn) && (language.isEmpty() || r.repo.language == language) && (radar == 0L || ",$radar," in r.repo.radars)
}

internal fun bandColor(score: Int, b: Bands) = when { score >= b.high -> Turquoise; score >= b.mid -> Electric; else -> Mist }

@Composable
fun RadarScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val settings by graph.radarSettings.flow.collectAsStateWithLifecycle()
    val go by graph.radarGo.collectAsStateWithLifecycle()
    var section by rememberSaveable { mutableStateOf(Section.HOME) }
    var open by rememberSaveable { mutableLongStateOf(0L) }
    var analyze by rememberSaveable { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf<LongArray?>(null) }
    var editing by remember { mutableStateOf<RadarFilter?>(null) }

    LaunchedEffect(Unit) { graph.scope.launch { graph.radar.seed() } }
    LaunchedEffect(go) { go?.let { g -> editing = null; analyze = g.analyze; shown = null; open = 0; when (g.ids.size) { 0 -> section = Section.HOME; 1 -> open = g.ids[0]; else -> shown = g.ids.toLongArray() }; graph.radarGo.value = null } }
    // Radar activo: solo mientras esta pantalla está delante. Al salir o apagar la pantalla, se para.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(settings.activeMinutes) {
        if (settings.activeMinutes > 0) owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { graph.radar.start(Trigger.ACTIVE); delay(settings.activeMinutes * 60_000L) } }
    }

    editing?.let { f -> BackHandler { editing = null }; FilterEditor(f, onSave = { scope.launch { graph.radar.saveFilter(it); editing = null } }, onDelete = { scope.launch { graph.radarDao.deleteFilter(f.id); editing = null } }) { editing = null }; return }
    if (open != 0L) { BackHandler { open = 0; analyze = false }; RadarDetail(graph, open, analyze, onAnalyzed = { analyze = false }) { open = 0; analyze = false }; return }
    val show: (Long) -> Unit = { open = it }
    shown?.let { ids ->
        BackHandler { shown = null }
        val rows by produceState(emptyList<RadarRow>(), ids) { value = graph.radarDao.repos(ids.toList()).map { RadarRow(it, null, null, null, null, null, false) } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { item { TextButton(onClick = { shown = null }) { Text("Ver todo el radar") } }; items(rows, key = { it.repo.id }) { ProjectCard(it, settings, emptySet(), show) {} } }
        return
    }

    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(section.ordinal, containerColor = Night, contentColor = Turquoise, edgePadding = 12.dp) { Section.entries.forEach { s -> Tab(s == section, { section = s }, text = { Text(s.label, maxLines = 1) }, unselectedContentColor = Mist) } }
        val dao = graph.radarDao
        when (section) {
            Section.HOME -> Home(graph, settings, show) { section = it }
            Section.NEW -> Projects(graph, settings, "nuevos", show, Sort.NEWEST) { dao.rows(it, "%", true, false, false, true) }
            Section.TREND -> Projects(graph, settings, "tendencias", show, Sort.GROWTH, note = "El crecimiento sale solo de mediciones hechas en tu teléfono. Donde faltan, lo digo.") { dao.trending(it) }
            Section.AI -> Projects(graph, settings, "ia", show, Sort.SCORE) { dao.rows(it, "%,AI,%", false, false, false, false) }
            Section.ANDROID -> Projects(graph, settings, "android", show, Sort.SCORE) { dao.rows(it, "%", false, false, true, false) }
            Section.PEOPLE -> People(graph, show)
            Section.FOLLOWED -> Followed(graph, settings, show)
            Section.SAVED -> Projects(graph, settings, "guardados", show, Sort.NEWEST, keepOrder = true, note = "Lo que marcas aquí nunca se borra en la limpieza automática.") { dao.marked(it, false) }
            Section.RADARS -> Radars(graph) { editing = it }
            Section.NEXUS -> Projects(graph, settings, "nexus", show, Sort.SCORE, note = "Proyectos que podrían mejorar esta aplicación. Abre uno para ver la propuesta y la instrucción para Claude. Nada se instala ni se cambia solo.") { dao.rows(it, "%", false, true, false, false) }
            Section.HISTORY -> Past(graph, show)
            Section.CONFIG -> RadarConfig(graph, settings)
        }
    }
}

/** El haz solo gira mientras hay consultas en marcha. */
@Composable
fun Sweep(running: Boolean, modifier: Modifier = Modifier) {
    val angle = if (running) rememberInfiniteTransition(label = "radar").animateFloat(0f, 360f, infiniteRepeatable(tween(2_200, easing = LinearEasing)), label = "haz").value else 0f
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2 - 2.dp.toPx()
            for (i in 1..3) drawCircle(Electric.copy(alpha = 0.45f - 0.1f * i + 0.1f), r * i / 3, style = Stroke(1.dp.toPx()))
            val line = Electric.copy(alpha = 0.25f)
            drawLine(line, Offset(center.x - r, center.y), Offset(center.x + r, center.y)); drawLine(line, Offset(center.x, center.y - r), Offset(center.x, center.y + r))
            drawCircle(if (running) Turquoise else Mist.copy(alpha = 0.6f), 3.dp.toPx())
        }
        if (running) Canvas(Modifier.fillMaxSize().rotate(angle)) {
            val r = size.minDimension / 2 - 2.dp.toPx()
            drawCircle(Brush.sweepGradient(0f to Color.Transparent, 0.7f to Color.Transparent, 1f to Turquoise.copy(alpha = 0.55f), center = center), r)
            drawLine(Turquoise, center, Offset(center.x + r, center.y), 2.dp.toPx())
        }
    }
}

@Composable
private fun Home(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit, goTo: (Section) -> Unit) {
    val dao = graph.radarDao
    val state by graph.radar.state.collectAsStateWithLifecycle()
    val today = remember { AiEngine.startOfDay() }
    val found by remember { dao.foundSince(today) }.collectAsStateWithLifecycle(0)
    val good by remember(settings.bands.high) { dao.goodSince(today, settings.bands.high) }.collectAsStateWithLifecycle(0)
    val news by remember { dao.newsCount(today) }.collectAsStateWithLifecycle(emptyList())
    val use by remember { dao.usage(today) }.collectAsStateWithLifecycle(emptyList())
    val quotas by remember { dao.statesFlow("quota:%") }.collectAsStateWithLifecycle(emptyList())
    val last by remember { dao.statesFlow(RadarEngine.LAST) }.collectAsStateWithLifecycle(emptyList())
    val next by remember { graph.radarSchedule.next() }.collectAsStateWithLifecycle(null)
    val spent by remember { graph.dao.usageOf(RadarSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(UsageTotal(0.0, 0, 0, 0))
    val best by remember { dao.rows("", "%", true, false, false, false) }.collectAsStateWithLifecycle(emptyList())
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); clock = System.currentTimeMillis() } }
    val latency by produceState<Long?>(null, last) { value = graph.radar.latency() }
    var allowed by remember { mutableStateOf(graph.radarNotifier.allowed()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = graph.radarNotifier.allowed() }
    val count = { t: List<NewsType> -> news.filter { n -> t.any { it.name == n.type } }.sumOf { it.n } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            NexusCard(highlight = state.running) {
                Column(Modifier.fillMaxWidth().animateContentSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Sweep(state.running, Modifier.size(170.dp))
                    Text(if (state.running) "Buscando" else if (state.offline) "Sin conexión" else if (last.isEmpty()) "Listo para la primera búsqueda" else "En espera", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Hint(if (state.running) state.phase else last.firstOrNull()?.let { "Última búsqueda hace ${Ago.text(clock - it.at)}" } ?: "La primera vez guarda lo reciente sin avisarte de cada cosa")
                    if (!state.running) Hint(if (settings.mode == RadarMode.MANUAL) "Modo manual: solo busca cuando pulsas" else "Próxima: " + (next?.let { if (it <= clock) "en cuanto Android lo permita" else "en unos ${Ago.text(it - clock)}" } ?: "pendiente de Android") + " · modo ${settings.mode.label.lowercase()}")
                    if (state.running) OutlinedButton(onClick = graph.radar::cancel) { Text("Cancelar") } else Button(onClick = { graph.radar.start() }) { Text("Buscar ahora") }
                    state.notes.forEach { Hint(it, Alert) }
                }
            }
        }
        if (!allowed) item { NexusCard(highlight = true) { Text("Los avisos están desactivados"); Hint("El radar sigue buscando y lo guarda todo aquí, pero no puede avisarte."); Button(onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Permitir avisos") } } }
        item {
            val asked = use.sumOf { it.total }
            fun quota(s: Service) = quotas.firstOrNull { it.key == s.key }?.let { QuotaCodec.decode(it.value) }?.let { q -> if (q.remaining == null) null else if ((q.resetAt ?: 0) < clock) "${q.limit} de ${q.limit}" else "${q.remaining} de ${q.limit}" } ?: "sin datos"
            Stats(listOf(
                "$found" to "encontrados hoy", "$good" to "muy interesantes", "${count(listOf(NewsType.NEW_RELEASE, NewsType.PRERELEASE, NewsType.NEW_APK))}" to "versiones nuevas", "${count(listOf(NewsType.NEW_APK))}" to "APK nuevas",
                "$asked" to "consultas hoy", quota(Service.GITHUB_CORE) to "cuota de GitHub (hora)", quota(Service.GITHUB_SEARCH) to "búsquedas (minuto)", (latency?.let { Ago.text(it) } ?: "sin datos") to "retraso típico",
                "${spent.promptTokens + spent.completionTokens}" to "tokens este mes", AiEngine.usd(spent.costUsd) to "de ${AiEngine.usd(settings.monthlyUsd)} al mes",
            ))
        }
        item { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(Section.NEW, Section.TREND, Section.NEXUS, Section.RADARS, Section.CONFIG).forEach { s -> OutlinedButton(onClick = { goTo(s) }) { Text(s.label) } } } }
        item { SectionTitle("Lo mejor de los últimos días") }
        if (best.isEmpty()) item { Hint("Todavía no hay nada. Pulsa «Buscar ahora».") }
        items(best.take(8), key = { it.repo.id }) { ProjectCard(it, settings, emptySet(), show) {} }
    }
}

@Composable
private fun Stats(items: List<Pair<String, String>>) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    items.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { (v, l) ->
        Column(Modifier.weight(1f).background(Panel, RoundedCornerShape(16.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)).padding(12.dp)) { Text(v, style = MaterialTheme.typography.titleLarge, color = Turquoise, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(l, style = MaterialTheme.typography.bodySmall, color = Mist) }
    } } }
}

/** Lista con búsqueda instantánea en lo guardado, filtros, orden y comparación. */
@Composable
private fun Projects(graph: AppGraph, settings: RadarSettings, name: String, show: (Long) -> Unit, first: Sort, note: String = "", keepOrder: Boolean = false, source: (String) -> Flow<List<RadarRow>>) {
    val scope = rememberCoroutineScope()
    var q by rememberSaveable(name) { mutableStateOf("") }
    var pick by remember(name) { mutableStateOf(Pick()) }
    var sort by rememberSaveable(name) { mutableStateOf(if (keepOrder) null else first) }
    var filters by rememberSaveable(name) { mutableStateOf(false) }
    var chosen by remember(name) { mutableStateOf(emptySet<Long>()) }
    var message by remember(name) { mutableStateOf<String?>(null) }
    var busy by remember(name) { mutableStateOf(false) }
    val all by remember(name, q) { source(q.trim().fold()) }.collectAsStateWithLifecycle(null)
    val growth by remember(name) { graph.radarDao.recentSnapshots(System.currentTimeMillis() - 8 * RadarFilter.DAY) }.let { f -> if (first == Sort.GROWTH) f.collectAsStateWithLifecycle(emptyList()) else remember { mutableStateOf(emptyList()) } }
    val points = remember(growth) { growth.groupBy { it.repoId } }
    val radars by remember { graph.radarDao.filters() }.collectAsStateWithLifecycle(emptyList())
    val rows = remember(all, pick, sort, settings.bands) {
        val l = all.orEmpty().filter { pick.ok(it, settings.bands) }
        when (sort) { null -> l; Sort.SCORE -> l.sortedByDescending { it.repo.score }; Sort.NEWEST -> l.sortedByDescending { it.repo.createdAt ?: it.repo.firstSeen }; Sort.STARS -> l.sortedByDescending { it.repo.stars ?: -1 }; Sort.GROWTH -> l.sortedByDescending { it.repo.momentum ?: -1 }; Sort.UPDATED -> l.sortedByDescending { it.repo.pushedAt ?: 0 } }
    }
    fun online() = scope.launch { busy = true; message = try { "GitHub: ${graph.radar.search(q.trim().split(Regex("\\s+")).take(5)).size} proyectos añadidos a tu lista" } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message }; busy = false }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(if (settings.compact) 6.dp else 10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(q, { q = it; message = null }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar en lo guardado") }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = { Row { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Rounded.Close, "Borrar búsqueda") }; IconButton(onClick = { filters = !filters }) { Icon(Icons.Rounded.Tune, "Filtros", tint = if (pick.active > 0) Turquoise else Mist) } } })
                if (q.trim().length > 2) OutlinedButton(enabled = !busy, onClick = { online() }) { Text(if (busy) "Buscando en GitHub…" else "Buscar «${q.trim()}» en GitHub") }
                message?.let { Hint(it, Turquoise) }
                if (filters) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(pick.fresh, { pick = pick.copy(fresh = !pick.fresh) }, { Text("Recién creados") }); FilterChip(pick.apk, { pick = pick.copy(apk = !pick.apk) }, { Text("Con APK") }); FilterChip(pick.android, { pick = pick.copy(android = !pick.android) }, { Text("Para Android") })
                        FilterChip(pick.good, { pick = pick.copy(good = !pick.good) }, { Text("${settings.bands.high} o más") }); FilterChip(pick.licensed, { pick = pick.copy(licensed = !pick.licensed) }, { Text("Con licencia") })
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { SourceId.entries.filter { s -> all.orEmpty().any { it.repo.source == s.name } }.forEach { s -> FilterChip(pick.source == s, { pick = pick.copy(source = if (pick.source == s) null else s) }, { Text(s.label) }) }
                        all.orEmpty().groupingBy { it.repo.language }.eachCount().filterKeys { it.isNotEmpty() }.entries.sortedByDescending { it.value }.take(8).forEach { (l, _) -> FilterChip(pick.language == l, { pick = pick.copy(language = if (pick.language == l) "" else l) }, { Text(l) }) } }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { radars.mapNotNull { it.filter() }.forEach { r -> FilterChip(pick.radar == r.id, { pick = pick.copy(radar = if (pick.radar == r.id) 0 else r.id) }, { Text(r.name) }) } }
                    Hint("Ordenar por")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Sort.entries.forEach { s -> FilterChip(sort == s, { sort = s }, { Text(s.label) }) }; FilterChip(settings.compact, { graph.radarSettings.update { it.copy(compact = !it.compact) } }, { Text("Vista compacta") }) }
                }
                if (note.isNotEmpty()) Hint(note)
                if (chosen.isNotEmpty()) Row { Button(enabled = chosen.size > 1 && !busy, onClick = { scope.launch { busy = true; message = "Comparando…"; message = try { graph.radarAnalyst.compare(chosen.take(4)) } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message }; busy = false; chosen = emptySet() } }) { Text("Comparar ${chosen.size}") }; TextButton(onClick = { chosen = emptySet() }) { Text("Quitar selección") } }
            }
        }
        if (all != null && rows.isEmpty()) item { Hint(if (q.isNotEmpty() || pick.active > 0) "Nada coincide con esa búsqueda." else "Todavía no hay nada aquí.") }
        items(rows, key = { it.repo.id }) { r -> ProjectCard(r, settings, chosen, { id -> if (chosen.isEmpty()) show(id) else chosen = if (id in chosen) chosen - id else chosen + id }, if (first == Sort.GROWTH) growthText(r, points[r.repo.id].orEmpty().map { it.point() }) else null) { id -> chosen = if (id in chosen) chosen - id else chosen + id } }
        if (rows.isNotEmpty()) item { Hint("${rows.size} proyectos. Mantén pulsado para elegir y comparar.") }
    }
}

private fun growthText(r: RadarRow, points: List<com.nexus.os.core.radar.Snapshot>): String {
    val now = System.currentTimeMillis()
    val known = Growth.WINDOWS.map { (n, w) -> n to Growth.stars(points, w, r.repo.createdAt, now) }
    return if (known.all { it.second == null }) "Datos insuficientes: ${points.size} ${if (points.size == 1) "medición" else "mediciones"}" else known.joinToString(" · ") { (n, v) -> "$n: ${v?.let { if (it >= 0) "+$it" else "$it" } ?: "sin datos"}" }
}

@Composable
internal fun ProjectCard(row: RadarRow, settings: RadarSettings, chosen: Set<Long>, show: (Long) -> Unit, extra: String? = null, hold: (Long) -> Unit) {
    val r = row.repo
    NexusCard(Modifier.combinedClickable(onLongClick = { hold(r.id) }, onClick = { show(r.id) }), highlight = r.id in chosen || r.score >= settings.bands.top) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(if (settings.compact) 36.dp else 46.dp).border(2.dp, bandColor(r.score, settings.bands), CircleShape), contentAlignment = Alignment.Center) { Text("${r.score}", fontWeight = FontWeight.Bold, color = bandColor(r.score, settings.bands)) }
            Column(Modifier.weight(1f)) {
                Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Hint(listOfNotNull(r.owner, r.stars?.let { "$it ★" }, r.createdAt?.let { (if (r.isNew) "creado hace " else "de hace ") + Ago.text(System.currentTimeMillis() - it) }).joinToString(" · "))
            }
            if (row.favorite == true) Text("★", color = Turquoise)
        }
        if (!settings.compact) {
            Text(r.spanish.ifEmpty { r.description.ifEmpty { Blurb.of(r.project(), r.hasApk == true) } }, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Hint(listOfNotNull(r.categoryList.firstOrNull()?.label, r.language.takeIf { it.isNotEmpty() }, "APK".takeIf { r.hasApk == true }, r.sourceId.label, "Recién descubierto".takeIf { !r.isNew && r.createdAt != null }, "Siguiendo".takeIf { row.followed }).joinToString(" · "), Electric)
        }
        extra?.let { Hint(it, Turquoise) }
    }
}

@Composable
private fun People(graph: AppGraph, show: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val subs by remember { graph.radarDao.subscriptions() }.collectAsStateWithLifecycle(emptyList())
    val news by remember { graph.radarDao.news() }.collectAsStateWithLifecycle(emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            NexusCard {
                Text("Seguir a un desarrollador u organización")
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = { Text("Usuario o enlace de GitHub") }, singleLine = true)
                Button(enabled = name.isNotBlank(), onClick = { val n = name; name = ""; scope.launch { message = "Comprobando…"; message = try { graph.radar.followUser(n) } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message } } }) { Text("Seguir") }
                message?.let { Hint(it) }
                Hint("Aviso de repositorios públicos nuevos, versiones, APK y cambios en la wiki.")
            }
        }
        items(subs.filter { it.type == RadarEngine.USER }, key = { it.id }) { s ->
            NexusCard { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(s.target, fontWeight = FontWeight.SemiBold); Hint(listOf(s.note, if (s.organization) "organización" else "", if (s.lastCheck == 0L) "sin revisar todavía" else "revisado hace ${Ago.text(System.currentTimeMillis() - s.lastCheck)}").filter { it.isNotEmpty() }.joinToString(" · ")) }
                IconButton(onClick = { scope.launch { graph.radar.unfollow(s.id) } }) { Icon(Icons.Rounded.Delete, "Dejar de seguir a ${s.target}") } } }
        }
        item { SectionTitle("Su actividad") }
        newsItems(news.filter { it.followed }, show, "Todavía no hay novedades de quienes sigues.")
    }
}

@Composable
private fun Followed(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val rows by remember { graph.radarDao.followedRows() }.collectAsStateWithLifecycle(emptyList())
    var ref by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard { Text("Seguir un proyecto"); OutlinedTextField(ref, { ref = it }, Modifier.fillMaxWidth(), placeholder = { Text("Enlace o dueño/proyecto") }, singleLine = true)
            Button(enabled = ref.isNotBlank(), onClick = { val n = ref; ref = ""; scope.launch { message = "Buscando…"; message = try { graph.radar.followProject(graph.radar.fetch(n).id) } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message } } }) { Text("Seguir") }; message?.let { Hint(it) } } }
        if (rows.isEmpty()) item { Hint("No sigues ningún proyecto. Al seguirlo te aviso de sus versiones y APK.") }
        items(rows, key = { it.repo.id }) { r -> ProjectCard(r, settings, emptySet(), show, if (r.repo.latestTag.isEmpty()) "Sin versiones publicadas" else "Última: ${r.repo.latestTag}" + (r.repo.latestAt?.let { ", hace ${Ago.text(System.currentTimeMillis() - it)}" } ?: "") + if (r.repo.hasApk == true) ", con APK" else "") {} }
    }
}

@Composable
private fun Radars(graph: AppGraph, edit: (RadarFilter) -> Unit) {
    val scope = rememberCoroutineScope()
    val rows by remember { graph.radarDao.filters() }.collectAsStateWithLifecycle(emptyList())
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Button(onClick = { edit(RadarFilter(name = "", icon = "star")) }) { Icon(Icons.Rounded.Add, null); Text("Crear radar") } }
        items(rows, key = { it.id }) { row ->
            val f = row.filter() ?: return@items
            NexusCard(Modifier.combinedClickable { edit(f) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(icons[f.icon] ?: icons.getValue("radar"), null, tint = if (row.enabled) Turquoise else Mist)
                    Column(Modifier.weight(1f)) { Text(f.name, fontWeight = FontWeight.SemiBold); Hint(listOfNotNull("${f.keywords.size} temas", f.language.takeIf { it.isNotEmpty() }, "solo Android".takeIf { f.androidOnly }, "con APK".takeIf { f.apkOnly }, f.alert.label.lowercase(), if (f.everyMinutes > 0) "cada ${f.everyMinutes} min" else null).joinToString(" · ")) }
                    Switch(row.enabled, { on -> scope.launch { graph.radarDao.update(row.copy(enabled = on)) } })
                }
            }
        }
        item { Hint("Los cinco primeros vienen de fábrica y también se pueden editar. Al Creator Radar se llega en Desarrolladores.") }
    }
}

@Composable
private fun Past(graph: AppGraph, show: (Long) -> Unit) {
    val news by remember { graph.radarDao.news() }.collectAsStateWithLifecycle(emptyList())
    val done by remember { graph.radarDao.allAnalyses() }.collectAsStateWithLifecycle(emptyList())
    val use by remember { graph.radarDao.usage(System.currentTimeMillis() - 7 * RadarFilter.DAY) }.collectAsStateWithLifecycle(emptyList())
    var kind by rememberSaveable { mutableIntStateOf(0) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Novedades", "Análisis", "Consultas").forEachIndexed { i, t -> FilterChip(kind == i, { kind = i }, { Text(t) }) } } }
        when (kind) {
            0 -> newsItems(news, show, "Todavía no hay novedades.")
            1 -> { if (done.isEmpty()) item { Hint("Todavía no analizaste ningún proyecto con IA.") }; items(done, key = { "a${it.id}" }) { a -> NexusCard(Modifier.combinedClickable { show(a.repoId) }) { Text(a.text, maxLines = 3, overflow = TextOverflow.Ellipsis); Hint("${dateTime(a.at)} · ${a.tokens} tokens · ${AiEngine.usd(a.costUsd)}") } } }
            else -> { item { Hint("Consultas a internet de los últimos 7 días. Ninguna gasta tokens.") }; items(use, key = { it.service }) { u -> NexusCard { Text(Service.entries.firstOrNull { it.name == u.service }?.label ?: u.service); Hint("${u.total} consultas · ${u.failed} sin respuesta útil · ${if (u.total == 0) 0 else u.ms / u.total} ms de media") } } }
        }
    }
}

private fun LazyListScope.newsItems(news: List<com.nexus.os.data.RadarNotification>, show: (Long) -> Unit, empty: String) {
    if (news.isEmpty()) item { Hint(empty) }
    items(news, key = { "n${it.id}" }) { n ->
        Column(Modifier.fillMaxWidth().combinedClickable { show(n.repoId) }.padding(vertical = 6.dp)) {
            Text(n.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Hint(listOfNotNull(NewsType.entries.firstOrNull { it.name == n.type }?.label, "${n.score}/100", "detectado hace ${Ago.text(System.currentTimeMillis() - n.at)}", n.eventAt?.takeIf { n.at - it in 0..3 * RadarFilter.DAY }?.let { "con ${Ago.text(n.at - it)} de retraso" }, when (n.state) { "sola" -> "avisado"; "grupo" -> "avisado en grupo"; "sin permiso" -> "sin aviso: falta el permiso"; else -> null }).joinToString(" · "))
        }
    }
}
