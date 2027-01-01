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
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import com.nexus.os.core.radar.Category
import com.nexus.os.core.radar.Comparison
import com.nexus.os.core.radar.GrowthReport
import com.nexus.os.core.radar.Light
import com.nexus.os.core.radar.Quota
import com.nexus.os.core.radar.Score
import com.nexus.os.core.radar.SourceState
import com.nexus.os.core.radar.TopKind
import com.nexus.os.core.util.lower
import com.nexus.os.data.RadarList
import com.nexus.os.data.RadarSort
import com.nexus.os.radar.Mark
import com.nexus.os.radar.lightOf
import com.nexus.os.radar.shown
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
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
import kotlinx.coroutines.launch

/** Las nueve primeras están siempre a la vista; el resto, en «Más». */
internal enum class Section(val label: String, val icon: ImageVector, val detail: String = "") {
    HOME("Resumen", Icons.Rounded.Radar), BEST("Para ti", Icons.Rounded.EmojiEvents), TREND("Tendencias", Icons.Rounded.TrendingUp), MORE("Más", Icons.Rounded.GridView),
    NEW("Recién publicados", Icons.Rounded.NewReleases, "Lo último que se ha creado"), EMERGING("Emergentes", Icons.Rounded.RocketLaunch, "Crecen deprisa y todavía son poco conocidos"), MODELS("Modelos IA", Icons.Rounded.Psychology, "Para tu teléfono y para descargar"), APK("APK", Icons.Rounded.Android, "Aplicaciones con instalador publicado"),
    LAB("NEXUS LAB", Icons.Rounded.Science, "Tecnologías que podrían servir a NEXUS"), SAVED("Favoritos", Icons.Rounded.Star, "Lo que guardaste o marcaste"), SEARCH("Buscar", Icons.Rounded.Search, "En tu teléfono o en internet"),
    AI("Inteligencia artificial", Icons.Rounded.AutoAwesome, "Agentes, modelos y herramientas"), ANDROID("Android", Icons.Rounded.PhoneAndroid, "Aplicaciones y utilidades"), COMPARE("Comparar", Icons.Rounded.CompareArrows, "Hasta cinco proyectos, lado a lado"),
    PEOPLE("Desarrolladores", Icons.Rounded.Groups, "A quién sigues y qué publica"), FOLLOWED("Seguimientos", Icons.Rounded.NotificationsActive, "Proyectos de los que quieres avisos"), RADARS("Mis radares", Icons.Rounded.TrackChanges, "Qué se busca y cómo"), HISTORY("Historial", Icons.Rounded.History, "Novedades, análisis y consultas"), PROFILE("Mi perfil de intereses", Icons.Rounded.Person, "Lo aprendido: verlo, cambiarlo, exportarlo o borrarlo"), CONFIG("Configuración", Icons.Rounded.Tune, "Frecuencia, avisos, fuentes, traducción y gasto");

    /** Se llega desde la cuadrícula «Más secciones de Radar». */
    val nested get() = ordinal > MORE.ordinal
    val listed get() = this in setOf(TREND, NEW, AI, ANDROID)
}

internal fun bandColor(score: Int, b: Bands) = when { score >= b.high -> Accent; score >= b.mid -> Rose; else -> Mist }
internal val Amber = Warn
internal fun lightColor(l: Light?) = when (l) { Light.GREEN -> Good; Light.YELLOW -> Amber; Light.RED -> Alert; else -> Mist.copy(alpha = 0.6f) }

@Composable
fun RadarScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val settings by graph.radarSettings.flow.collectAsStateWithLifecycle()
    val go by graph.radarGo.collectAsStateWithLifecycle()
    val chosen by graph.radarCompare.collectAsStateWithLifecycle()
    var section by rememberSaveable { mutableStateOf(Section.HOME) }
    var open by rememberSaveable { mutableLongStateOf(0L) }
    var analyze by rememberSaveable { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf<LongArray?>(null) }
    var editing by remember { mutableStateOf<RadarFilter?>(null) }
    var filters by rememberSaveable { mutableStateOf(false) }
    // Vive por encima de las fichas: al cerrar una se vuelve a la misma altura de la lista.
    val state = rememberSaveableStateHolder()

    LaunchedEffect(Unit) { graph.scope.launch { graph.radar.seed() } }
    LaunchedEffect(go) { go?.let { g -> editing = null; analyze = g.analyze; shown = null; open = 0; when (g.ids.size) { 0 -> section = Section.HOME; 1 -> open = g.ids[0]; else -> shown = g.ids.toLongArray() }; graph.radarGo.value = null } }
    // Radar activo: solo mientras esta pantalla está delante. Al salir o apagar la pantalla, se para.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(settings.activeMinutes) {
        if (settings.activeMinutes > 0) owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { graph.radar.start(Trigger.ACTIVE); delay(settings.activeMinutes * 60_000L) } }
    }
    LaunchedEffect(section) { when (section) { Section.AI -> graph.radar.visited(Category.AI); Section.ANDROID, Section.APK -> graph.radar.visited(Category.ANDROID); Section.MODELS -> graph.radar.visited(Category.MODEL); else -> Unit } }

    editing?.let { f -> BackHandler { editing = null }; ScreenHeader(if (f.name.isEmpty()) "Nuevo radar" else "Editar radar", { editing = null }); FilterEditor(f, onSave = { scope.launch { graph.radar.saveFilter(it); editing = null } }, onDelete = { scope.launch { graph.radarDao.deleteFilter(f.id); editing = null } }) { editing = null }; return }
    if (open != 0L) { BackHandler { open = 0; analyze = false }; ScreenHeader("Proyecto", { open = 0; analyze = false }); RadarDetail(graph, open, analyze, onAnalyzed = { analyze = false }) { open = 0; analyze = false }; return }
    val show: (Long) -> Unit = { open = it }
    shown?.let { ids ->
        BackHandler { shown = null }; ScreenHeader("Radar", { shown = null })
        val rows by produceState(emptyList<RadarRow>(), ids) { value = graph.radarDao.repos(ids.toList()).map { RadarRow(it, null, null, null, null, null, false) } }
        val list = rememberLazyListState(); WatchVisible(graph, list)
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) { item { TextButton(onClick = { shown = null }) { Text("Ver todo el radar") } }; items(rows, key = { it.repo.id }) { ProjectCard(graph, it, settings, show) } }
        return
    }
    fun back() { section = if (section.nested) Section.MORE else Section.HOME }
    BackHandler(enabled = section != Section.HOME) { back() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (section.nested) section.label else "Radar", if (section.nested) ::back else null) {
            IconButton(onClick = { section = Section.SEARCH }) { Icon(Icons.Rounded.Search, "Buscar en Radar", tint = Ink) }
            IconButton(onClick = { if (section.listed) filters = !filters else { section = Section.NEW; filters = true } }) { Icon(Icons.Rounded.FilterList, "Filtrar proyectos", tint = if (filters && section.listed) Accent else Ink) }
        }
        val main = Section.entries.filter { !it.nested }; val current = if (section.nested) Section.MORE else section
        Tabs(main.dropLast(1).map { it.label }, main.indexOf(current), extra = {
            TabItem(current == Section.MORE, { section = Section.MORE }, Modifier.clearAndSetSemantics { contentDescription = "Más secciones de Radar"; role = Role.Tab; selected = current == Section.MORE; onClick { section = Section.MORE; true } }) { Icon(Icons.Rounded.GridView, null, Modifier.size(20.dp), tint = if (current == Section.MORE) Accent else Neutral); Text("Más", style = MaterialTheme.typography.labelLarge, color = if (current == Section.MORE) Ink else Mist, maxLines = 1) }
        }) { section = main[it] }
        Box(Modifier.weight(1f)) {
            // Cada sección recuerda por dónde ibas.
            state.SaveableStateProvider(section.name) {
                when (section) {
                    Section.HOME -> Home(graph, settings, show) { section = it }
                    Section.BEST -> Best(graph, settings, show)
                    Section.EMERGING -> Emerging(graph, settings, show)
                    Section.TREND -> Projects(graph, settings, "tendencias", filters, { filters = it }, show, RadarList(sort = RadarSort.SPEED, minStars = 1, source = "GITHUB"), listOf(RadarSort.SPEED, RadarSort.ABSOLUTE, RadarSort.PERCENT, RadarSort.ACCEL, RadarSort.EMERGING, RadarSort.NEWEST), "El crecimiento sale solo de mediciones hechas en tu teléfono. Donde faltan, lo digo.")
                    Section.MODELS -> ModelList(graph, settings, show)
                    Section.APK -> Apks(graph, settings, show) { section = Section.COMPARE }
                    Section.LAB -> LabScreen(graph, settings, show)
                    Section.SAVED -> Saved(graph, settings, show)
                    Section.SEARCH -> SearchAll(graph, settings, show)
                    Section.MORE -> More { section = it }
                    Section.NEW -> Projects(graph, settings, "nuevos", filters, { filters = it }, show, RadarList(sort = RadarSort.NEWEST), RadarSort.entries.filter { !it.growth })
                    Section.AI -> Projects(graph, settings, "ia", filters, { filters = it }, show, RadarList(category = "AI"), RadarSort.entries.filter { !it.growth })
                    Section.ANDROID -> Projects(graph, settings, "android", filters, { filters = it }, show, RadarList(android = true), RadarSort.entries.filter { !it.growth })
                    Section.COMPARE -> CompareScreen(graph, show)
                    Section.PEOPLE -> People(graph, show)
                    Section.FOLLOWED -> Followed(graph, settings, show)
                    Section.RADARS -> Radars(graph) { editing = it }
                    Section.HISTORY -> Past(graph, show)
                    Section.PROFILE -> Profile(graph, settings)
                    Section.CONFIG -> RadarConfig(graph, settings)
                }
            }
        }
        if (chosen.isNotEmpty() && section != Section.COMPARE) Row(Modifier.fillMaxWidth().background(PanelHigh).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${chosen.size} de ${Comparison.MAX} para comparar", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { graph.radarCompare.value = emptyList() }) { Text("Quitar") }; Button(enabled = chosen.size > 1, onClick = { section = Section.COMPARE }) { Text("Comparar") }
        }
    }
}

@Composable
private fun More(goTo: (Section) -> Unit) = LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding) {
    item { Group { Section.entries.filter { it.nested }.forEachIndexed { i, s -> if (i > 0) Divider(); NavRow(s.icon, s.label, s.detail) { goTo(s) } } } }
}

/** Lo que se ve primero se traduce y se revisa primero. Al pasar deprisa no se pide nada. */
@Composable
internal fun WatchVisible(graph: AppGraph, list: LazyListState) = LaunchedEffect(list) {
    snapshotFlow { list.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long } }.distinctUntilChanged().collectLatest { ids ->
        delay(250); if (ids.isEmpty()) return@collectLatest
        graph.radarTranslations.see(ids); delay(1_600); graph.scope.launch { graph.radar.see(ids) }
    }
}

private val Dots = listOf(Triple(-0.42f, -0.30f, 1f), Triple(0.28f, -0.52f, 0.7f), Triple(0.55f, 0.18f, 0.9f), Triple(-0.20f, 0.48f, 0.8f), Triple(-0.68f, 0.22f, 0.6f), Triple(0.10f, 0.12f, 0.7f))

/** Dibujo decorativo: los puntos no son proyectos. El haz solo gira mientras hay consultas en marcha. */
@Composable
fun Sweep(running: Boolean, modifier: Modifier = Modifier) {
    val move = running && !LocalCalm.current
    val angle = if (move) rememberInfiniteTransition(label = "radar").animateFloat(0f, 360f, infiniteRepeatable(tween(2_600, easing = LinearEasing)), label = "haz").value else 300f
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2 - 2.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(Brand.copy(alpha = 0.30f), Color.Transparent), center, r * 1.1f), r * 1.1f)
            for (i in -3..3) { val d = r * i / 4; val h = kotlin.math.sqrt(r * r - d * d); val c = Accent.copy(alpha = 0.08f); drawLine(c, Offset(center.x + d, center.y - h), Offset(center.x + d, center.y + h)); drawLine(c, Offset(center.x - h, center.y + d), Offset(center.x + h, center.y + d)) }
            for (i in 1..5) drawCircle(Accent.copy(alpha = 0.14f + 0.05f * i), r * i / 5, style = Stroke(1.dp.toPx()))
            Dots.forEach { (x, y, a) -> val at = Offset(center.x + x * r, center.y + y * r); drawCircle(Brush.radialGradient(listOf(Accent.copy(alpha = 0.55f * a), Color.Transparent), at, 9.dp.toPx()), 9.dp.toPx(), at); drawCircle(Color(0xFFFFD6D9).copy(alpha = a), 2.dp.toPx(), at) }
        }
        Canvas(Modifier.fillMaxSize().rotate(angle)) {
            val r = size.minDimension / 2 - 2.dp.toPx()
            drawCircle(Brush.sweepGradient(0f to Color.Transparent, 0.78f to Color.Transparent, 1f to Accent.copy(alpha = if (running) 0.55f else 0.22f), center = center), r)
            if (running) drawLine(Accent, center, Offset(center.x + r, center.y), 2.dp.toPx())
        }
    }
}

@Composable
private fun Home(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit, goTo: (Section) -> Unit) {
    val dao = graph.radarDao
    val state by graph.radar.state.collectAsStateWithLifecycle()
    val today = remember { AiEngine.startOfDay() }
    val found by remember { dao.foundSince(today) }.collectAsStateWithLifecycle(0)
    val born by remember { dao.bornSince(today) }.collectAsStateWithLifecycle(0)
    val emerging by remember(settings.bands.high) { dao.emergingCount(System.currentTimeMillis() - 7 * RadarFilter.DAY, settings.bands.high) }.collectAsStateWithLifecycle(0)
    val good by remember(settings.rules.minScore) { dao.goodSince(today, settings.rules.minScore) }.collectAsStateWithLifecycle(0)
    val apks by remember { dao.apkRepos() }.collectAsStateWithLifecycle(0)
    val fresh by remember { dao.freshApks(today) }.collectAsStateWithLifecycle(0)
    val old by remember { dao.oldApks(today) }.collectAsStateWithLifecycle(0)
    val models by remember { dao.modelsSince(today) }.collectAsStateWithLifecycle(0)
    val trends by remember { dao.trendCount(System.currentTimeMillis() - 2 * RadarFilter.DAY) }.collectAsStateWithLifecycle(0)
    val use by remember { dao.usage(today) }.collectAsStateWithLifecycle(emptyList())
    val quotas by remember { dao.statesFlow("quota:%") }.collectAsStateWithLifecycle(emptyList())
    val sources by remember { dao.sources() }.collectAsStateWithLifecycle(emptyList())
    val last by remember { dao.statesFlow(RadarEngine.LAST) }.collectAsStateWithLifecycle(emptyList()); val tried by remember { dao.statesFlow(RadarEngine.TRY) }.collectAsStateWithLifecycle(emptyList())
    val next by remember { graph.radarSchedule.next() }.collectAsStateWithLifecycle(null)
    val spent by remember { graph.dao.usageOf(RadarSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(UsageTotal(0.0, 0, 0, 0))
    val translation by graph.radarTranslations.state.collectAsStateWithLifecycle()
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); clock = System.currentTimeMillis() } }
    val latency by produceState<Long?>(null, last) { value = graph.radar.latency() }
    val best by produceState(emptyList<Pair<com.nexus.os.data.RadarRepository, String>>(), last, settings.interests) { value = graph.radar.top(TopKind.DAY).ifEmpty { graph.radar.top(TopKind.WEEK) }.take(5) }
    var allowed by remember { mutableStateOf(graph.radarNotifier.allowed()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = graph.radarNotifier.allowed() }
    val scope = rememberCoroutineScope(); var all by rememberSaveable { mutableStateOf(false) }

    val list = rememberLazyListState(); WatchVisible(graph, list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            HeroCard(Modifier.heightIn(min = 180.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (state.running) "Buscando" else if (state.offline) "Sin conexión" else if (last.isEmpty()) "Listo para la primera búsqueda" else "En espera", style = MaterialTheme.typography.titleLarge)
                        if (state.running) Hint(state.phase) else {
                            Hint(if (settings.mode == RadarMode.MANUAL) "Sin programar: solo busca cuando pulsas" else next?.let { if (it <= clock) "En cuanto Android lo permita" else "En unos ${Ago.text(it - clock)}" } ?: "Sin programar")
                            val good = last.firstOrNull()?.at; val attempt = tried.firstOrNull()?.at
                            Hint(good?.let { "Última actualización correcta: hace ${Ago.text(clock - it)}" } ?: "La primera vez guarda lo reciente sin avisarte de cada cosa")
                            if (attempt != null && attempt > (good ?: 0) + 1_000) Hint("Último intento: hace ${Ago.text(clock - attempt)}", Warn)
                        }
                    }
                    if (!tight()) Sweep(state.running, Modifier.weight(1f).aspectRatio(1f))
                }
                if (state.running) OutlinedButton(onClick = graph.radar::cancel, Modifier.fillMaxWidth()) { Text("Cancelar") } else Button(onClick = { graph.radar.start() }, Modifier.fillMaxWidth()) { Text("Buscar ahora") }
            }
        }
        // Una fuente que falla no borra nada: lo de abajo es lo último que sí llegó.
        if (!state.running) {
            val by = quotas.associate { it.key to QuotaCodec.decode(it.value) }
            val broken = sources.filter { it.enabled && it.lastError.isNotEmpty() }
            items(broken, key = { "fallo-${it.key}" }) { x ->
                val wait = Service.entries.filter { it.source.name == x.kind }.mapNotNull { by[it.key] }.filter { it.remaining == 0 }.mapNotNull { it.resetAt }.maxOrNull()?.takeIf { it > clock }
                Notice("${x.label}: ${x.lastError}" + (wait?.let { ". Disponible en ${Ago.text(it - clock)}" } ?: "") + ". Los resultados anteriores siguen aquí.", true, action = if (wait == null) { { TextButton(onClick = { graph.radar.start() }) { Text("Reintentar") } } } else null)
            }
            val said = broken.map { it.lastError }; val others = state.notes.filter { n -> n !in said }
            if (others.isNotEmpty()) item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { others.forEach { Notice(it, true) } } }
        }
        if (!allowed) item { NexusCard(highlight = true) { Text("Los avisos están desactivados"); Hint("El radar sigue buscando y lo guarda todo aquí, pero no puede avisarte."); Button(onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Permitir avisos") } } }
        if (settings.translate && "en" in translation.need) item { NexusCard { Text("Falta el traductor"); Hint(translation.note.ifEmpty { "Se descarga una vez, unos 30 MB, y después funciona sin internet." }); OutlinedButton(enabled = translation.downloading.isEmpty(), onClick = { scope.launch { if (graph.radarTranslations.fetch("en", now = true)) graph.radarTranslations.recent(200) } }) { Text(if (translation.downloading.isEmpty()) "Descargar ahora" else "Descargando…") } } }
        item { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { SectionTitle("Hoy en Radar") }; TextButton(onClick = { all = !all }) { Text(if (all) "Ver menos" else "Ver todo") } } }
        item { Stats(listOf(Stat("$found", "Detectados") { goTo(Section.NEW) }, Stat("$emerging", "Emergentes") { goTo(Section.EMERGING) }, Stat("$fresh", "APK nuevas") { goTo(Section.APK) }), 3) }
        if (all) { item { Stats(listOf(
            Stat("$born", "creados hoy, por su fecha de creación") { goTo(Section.EMERGING) }, Stat("$good", "prioritarios, detectados hoy") { goTo(Section.BEST) }, Stat("$old", "APK detectadas hoy que ya estaban publicadas") { goTo(Section.APK) }, Stat("$apks", "proyectos con APK en total") { goTo(Section.APK) },
            Stat("$models", "modelos de IA detectados hoy") { goTo(Section.MODELS) }, Stat("$trends", "en tendencia, últimos dos días") { goTo(Section.TREND) },
        ), 2) }
            item { Hint("Detectado es cuando lo encontró tu teléfono. Creado y publicado son las fechas del proyecto.") } }
        item { SectionTitle("Para ti") }
        if (best.isEmpty()) item { Hint("Todavía no hay nada. Pulsa «Buscar ahora».") }
        items(best, key = { it.first.id }) { (r, why) -> val row by remember(r.id) { dao.row(r.id) }.collectAsStateWithLifecycle(RadarRow(r, null, null, null, null, null, false)); row?.let { ProjectCard(graph, it, settings, show, why) } }
        item { OutlinedButton(onClick = { goTo(Section.BEST) }) { Text("Ver todas las listas") } }
        item { SectionTitle("Fuentes y cuotas") }
        item {
            fun quota(s: Service) = quotas.firstOrNull { it.key == s.key }?.let { QuotaCodec.decode(it.value) }
            NexusCard {
                fun line(q: Quota?, per: String): String = when { q?.limit == null -> "Sin datos todavía"; (q.resetAt ?: 0) < clock -> "${q.limit} de ${q.limit} por $per"; else -> "${q.remaining} de ${q.limit} por $per, se renueva en ${Ago.text((q.resetAt ?: clock) - clock)}" }
                Fact("GitHub, consultas generales", line(quota(Service.GITHUB_CORE), "hora")); Fact("GitHub, búsquedas", line(quota(Service.GITHUB_SEARCH), "minuto"))
                Fact("Cuenta de GitHub", if (graph.secrets.hasGithubToken()) "Conectada, solo lectura" else "Sin cuenta: funciona con menos consultas")
                Fact("Consultas a internet hoy", "${use.sumOf { it.total }}, ninguna de pago"); Fact("Retraso típico", latency?.let { "${Ago.text(it)} desde que se crea hasta que lo encuentro" } ?: "Sin datos todavía")
                Fact("IA este mes", "${AiEngine.usd(spent.costUsd)} de ${AiEngine.usd(settings.monthlyUsd)}, ${spent.promptTokens + spent.completionTokens} tokens")
                val by = quotas.associate { it.key to QuotaCodec.decode(it.value) }
                sources.filter { it.enabled }.forEach { x -> val st = SourceState.of(true, x.lastRun, x.lastError, Service.entries.filter { it.source.name == x.kind }.mapNotNull { by[it.key] }, clock); Row(verticalAlignment = Alignment.CenterVertically) { Icon(stateIcon(st), null, Modifier.size(16.dp), tint = stateColor(st)); Text("  ${x.label}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Hint(st.label) } }
            }
        }
    }
}

internal fun stateIcon(s: SourceState) = when (s) { SourceState.ACTIVE -> Icons.Rounded.CheckCircle; SourceState.FAILING, SourceState.OFFLINE -> Icons.Rounded.Warning; else -> Icons.Rounded.Schedule }
internal fun stateColor(s: SourceState) = when (s) { SourceState.ACTIVE -> Good; SourceState.LIMITED, SourceState.OFFLINE, SourceState.SETUP -> Amber; SourceState.FAILING -> Alert; else -> Mist.copy(alpha = 0.5f) }
@Composable internal fun Fact(label: String, value: String?, none: String = "Datos insuficientes") = if (tight()) Column { Text(label, style = MaterialTheme.typography.bodyMedium); Hint(value ?: none, if (value == null) Mist.copy(alpha = 0.6f) else Mist) } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(value ?: none, Modifier.weight(1.1f), style = MaterialTheme.typography.bodyMedium, color = if (value == null) Mist.copy(alpha = 0.6f) else Mist) }

private class Stat(val value: String, val label: String, val go: () -> Unit)
@Composable
private fun Stats(items: List<Stat>, columns: Int) { val scale = LocalDensity.current.fontScale; val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / scale
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(if (narrow < 230) 1 else if (narrow < 310) minOf(columns, 2) else columns).forEach { row -> Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { s ->
            Column(Modifier.weight(1f).fillMaxHeight().background(Panel, RoundedCornerShape(18.dp)).border(1.dp, Line, RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = s.go).padding(14.dp)) { Text(s.value, style = MaterialTheme.typography.titleLarge, color = Accent, maxLines = 1); Text(s.label, style = MaterialTheme.typography.bodySmall, color = Mist) }
        } } }
    }
}

@Composable
internal fun Chips(content: @Composable () -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }

/** Lista con búsqueda instantánea en lo guardado, filtros y orden. La base de datos hace el trabajo: con diez mil proyectos va igual de rápido. */
@Composable
private fun Projects(graph: AppGraph, settings: RadarSettings, name: String, filters: Boolean, setFilters: (Boolean) -> Unit, show: (Long) -> Unit, base: RadarList, sorts: List<RadarSort>, note: String = "") {
    var q by rememberSaveable { mutableStateOf("") }
    var pick by remember { mutableStateOf(base) }
    val spec = remember(pick, q) { pick.copy(q = q.trim().fold().split(' ').filter { it.isNotEmpty() }, measuredAfter = if (pick.sort.growth) System.currentTimeMillis() - 2 * RadarFilter.DAY else 0) }
    val all by remember(spec) { graph.radarDao.list(spec.sql()) }.collectAsStateWithLifecycle(null)
    val radars by remember { graph.radarDao.filters() }.collectAsStateWithLifecycle(emptyList())
    val active = listOf(pick.apk != base.apk, pick.android != base.android, pick.light.isNotEmpty(), pick.minScore > 0, pick.licensed, pick.source != base.source, pick.language.isNotEmpty(), pick.radar != 0L).count { it }
    val list = rememberLazyListState(); WatchVisible(graph, list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(if (settings.compact) 4.dp else 10.dp)) {
        item(name) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Buscar en esta lista") }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = { Row { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Rounded.Close, "Borrar búsqueda") }; IconButton(onClick = { setFilters(!filters) }) { Icon(Icons.Rounded.Tune, "Filtros", tint = if (active > 0) Accent else Mist) } } })
                Chips { sorts.forEach { s -> FilterChip(pick.sort == s, { pick = pick.copy(sort = s) }, { Text(s.label) }) } }
                if (filters) {
                    Chips { FilterChip(pick.apk, { pick = pick.copy(apk = !pick.apk) }, { Text("Con APK") }); FilterChip(pick.android, { pick = pick.copy(android = !pick.android) }, { Text("Para Android") }); FilterChip(pick.minScore > 0, { pick = pick.copy(minScore = if (pick.minScore > 0) 0 else settings.rules.minScore) }, { Text("${settings.rules.minScore} o más") }); FilterChip(pick.licensed, { pick = pick.copy(licensed = !pick.licensed) }, { Text("Con licencia") }); FilterChip(settings.compact, { graph.radarSettings.update { it.copy(compact = !it.compact) } }, { Text("Vista compacta") }) }
                    Chips { Light.entries.forEach { l -> FilterChip(pick.light == l.name, { pick = pick.copy(light = if (pick.light == l.name) "" else l.name) }, { Text(l.label) }, leadingIcon = { Box(Modifier.size(9.dp).background(lightColor(l), CircleShape)) }) } }
                    Chips { SourceId.entries.filter { it != SourceId.RSS }.forEach { s -> FilterChip(pick.source == s.name, { pick = pick.copy(source = if (pick.source == s.name) "" else s.name) }, { Text(s.label) }) } }
                    Chips { (all.orEmpty().groupingBy { it.repo.language }.eachCount().filterKeys { it.isNotEmpty() }.entries.sortedByDescending { it.value }.take(8).map { it.key } + listOfNotNull(pick.language.ifEmpty { null })).distinct().forEach { l -> FilterChip(pick.language == l, { pick = pick.copy(language = if (pick.language == l) "" else l) }, { Text(l) }) } }
                    Chips { radars.mapNotNull { it.filter() }.forEach { r -> FilterChip(pick.radar == r.id, { pick = pick.copy(radar = if (pick.radar == r.id) 0 else r.id) }, { Text(r.name) }) } }
                }
                if (note.isNotEmpty()) Hint(note)
            }
        }
        if (all != null && all!!.isEmpty()) item { Hint(if (pick.sort.growth) "Todavía no hay mediciones suficientes para ordenar así. Hacen falta varias búsquedas a lo largo del día." else if (q.isNotEmpty() || active > 0) "Nada coincide con esa búsqueda." else "Todavía no hay nada aquí.") }
        items(all.orEmpty(), key = { it.repo.id }, contentType = { settings.compact }) { r -> ProjectCard(graph, r, settings, show) }
        all?.size?.takeIf { it > 0 }?.let { n -> item { Hint(if (n >= spec.limit) "Los $n primeros. Usa la búsqueda o los filtros para afinar." else "$n proyectos. Mantén pulsado para elegir y comparar.") } }
    }
}

@Composable
private fun Saved(graph: AppGraph, settings: RadarSettings, show: (Long) -> Unit) {
    var which by rememberSaveable { mutableIntStateOf(0) }
    val rows by remember { graph.radarDao.marked("", true) }.collectAsStateWithLifecycle(null)
    val kinds = listOf<Pair<String, (RadarRow) -> Boolean>>("Todo" to { it.muted != true && it.interest != -1 }, "Favoritos" to { it.favorite == true }, "Analizar después" to { it.later == true }, "Me interesa" to { it.interest == 1 }, "Para NEXUS" to { it.nexus == true }, "Descartados" to { it.muted == true || it.interest == -1 })
    val list = rememberLazyListState(); WatchVisible(graph, list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(if (settings.compact) 4.dp else 10.dp)) {
        item { Chips { kinds.forEachIndexed { i, (l, _) -> FilterChip(which == i, { which = i }, { Text(l) }) } } }
        item { Hint(if (which == 5) "No vuelven a salir en las listas ni en los avisos." else "Lo que marcas aquí nunca se borra en la limpieza automática.") }
        val l = rows.orEmpty().filter(kinds[which].second)
        if (rows != null && l.isEmpty()) item { Hint("Todavía no hay nada aquí.") }
        items(l, key = { it.repo.id }) { ProjectCard(graph, it, settings, show) }
    }
}

/** Avatar del autor o, si no hay, la inicial. */
@Composable
internal fun Picture(graph: AppGraph, r: com.nexus.os.data.RadarRepository, size: Dp) {
    val image by produceState(graph.radarPictures.quick(r), r.id) { if (value == null) value = graph.radarPictures.load(r) }
    val shape = RoundedCornerShape(size / 4)
    image?.let { Image(it.asImageBitmap(), null, Modifier.size(size).clip(shape)) } ?: Box(Modifier.size(size).background(listOf(Color(0xFF4A1019), Color(0xFF2C2C31), Color(0xFF5A2A12), Color(0xFF3B1530))[(r.owner.hashCode() and 0x7fffffff) % 4], shape), contentAlignment = Alignment.Center) { Text(r.name.take(1).uppercase(), fontWeight = FontWeight.Bold, color = Color.White) }
}

@Composable
internal fun ProjectCard(graph: AppGraph, row: RadarRow, settings: RadarSettings, show: (Long) -> Unit, extra: String? = null, footer: (@Composable () -> Unit)? = null) {
    val r = row.repo; val scope = rememberCoroutineScope()
    val chosen by graph.radarCompare.collectAsStateWithLifecycle()
    val on = r.id in chosen
    val hold = { graph.radarCompare.value = if (on) chosen - r.id else (chosen + r.id).takeLast(Comparison.MAX) }
    var why by remember(r.id) { mutableStateOf(false) }
    if (why) ScoreDialog(graph, r) { why = false }
    val age = r.createdAt?.let { (if (r.isNew) "hace " else "de hace ") + Ago.text(System.currentTimeMillis() - it) }
    if (settings.compact) {
        Row(Modifier.fillMaxWidth().background(if (on) PanelHigh else Panel, RoundedCornerShape(12.dp)).combinedClickable(onLongClick = hold, onClick = { show(r.id) }).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${r.score}", Modifier.width(28.dp).clickable { why = true }, fontWeight = FontWeight.Bold, color = bandColor(r.score, settings.bands))
            Column(Modifier.weight(1f)) { Text(r.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(r.spanish.ifEmpty { Blurb.of(r.project(), r.hasApk == true) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Mist) }
            Column(horizontalAlignment = Alignment.End) { Row(verticalAlignment = Alignment.CenterVertically) { if (row.favorite == true) Text("★ ", color = Accent); Box(Modifier.size(9.dp).background(lightColor(r.lightOf), CircleShape)) }; Text(listOfNotNull(r.stars?.let { "$it ★" }, r.createdAt?.let { Ago.brief(System.currentTimeMillis() - it) }).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = Mist) }
        }
        return
    }
    NexusCard(Modifier.combinedClickable(onLongClick = hold, onClick = { show(r.id) }), highlight = on || r.score >= settings.bands.top) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Picture(graph, r, 44.dp)
            Column(Modifier.weight(1f)) {
                Text(r.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Blurb.of(r.project(), r.hasApk == true), style = MaterialTheme.typography.bodySmall, color = Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(r.owner, r.stars?.let { "$it ★" }, age).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(48.dp).border(2.dp, bandColor(r.score, settings.bands), CircleShape).clip(CircleShape).clickable(onClickLabel = "Por qué esta puntuación") { why = true }, contentAlignment = Alignment.Center) { Text("${r.score}", fontWeight = FontWeight.Bold, color = bandColor(r.score, settings.bands)) }
        }
        val text = r.shown()
        if (text.isNotEmpty()) Text(text, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        if (r.stars != null && r.source != SourceId.HUGGING_FACE.name) { val g by produceState<GrowthReport?>(null, r.id, r.lastSeen) { value = Growth.report(graph.radarDao.snapshots(r.id).map { it.point() }, r.createdAt, System.currentTimeMillis()) }; g?.let { Hint(it.short(), if (it.measured || it.created != null && it.created!!.stars > 0) Accent else Mist) } }
        extra?.let { Hint(it, Accent) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Box(Modifier.size(10.dp).background(lightColor(r.lightOf), CircleShape)); Text((r.lightOf ?: Light.GRAY).label + (if (r.lightWhy.isEmpty()) "" else ": " + r.lightWhy.lower()), style = MaterialTheme.typography.bodySmall, color = Mist, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        Chips { (listOfNotNull(r.language.takeIf { it.isNotEmpty() }, "APK comprobada".takeIf { r.hasApk == true }, "Recién descubierto".takeIf { !r.isNew && r.createdAt != null }, "Siguiendo".takeIf { row.followed }) + r.categoryList.take(3).map { it.label } + r.sourceId.label).forEach { Tag(it) } }
        footer?.invoke()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            fun mark(m: Mark, v: Boolean) = scope.launch { graph.radar.mark(r.id, m, v) }.let { }
            val fav = row.favorite == true
            TextButton(onClick = { show(r.id) }) { Text("Ver detalle") }; Spacer(Modifier.weight(1f))
            IconButton(onClick = { mark(Mark.FAVORITE, !fav) }) { Icon(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (fav) "Quitar de favoritos" else "Favorito", tint = if (fav) Accent else Neutral) }
            MoreMenu("Acciones de ${r.name}", listOf(
                MenuItem(if (row.interest == 1) "✓ Me interesa" else "Me interesa", Icons.Rounded.ThumbUp) { mark(Mark.LIKE, row.interest != 1) }, MenuItem(if (row.interest == -1) "✓ No me interesa" else "No me interesa", Icons.Rounded.ThumbDown) { mark(Mark.DISLIKE, row.interest != -1) },
                MenuItem(if (row.later == true) "✓ Analizar después" else "Analizar después", Icons.Rounded.Schedule) { mark(Mark.LATER, row.later != true) }, MenuItem(if (on) "Quitar de la comparación" else "Comparar", Icons.Rounded.CompareArrows) { hold() },
                MenuItem("Por qué esta puntuación", Icons.Rounded.Psychology) { why = true }, MenuItem("No volver a mostrar", Icons.Rounded.VisibilityOff) { mark(Mark.MUTE, true) },
            ))
        }
    }
}
@Composable internal fun Tag(t: String, color: Color = Rose) = Text(t, Modifier.background(color.copy(alpha = 0.16f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, color = Ink, maxLines = 1)

/** «+30 Coincide con…»: solo lo comprobado, y suma exactamente la puntuación. */
@Composable
internal fun ScoreDialog(graph: AppGraph, r: com.nexus.os.data.RadarRepository, close: () -> Unit) {
    val s by produceState<Score?>(null, r.id, r.score) { value = graph.radar.rating(r) }
    AlertDialog(onDismissRequest = close, title = { Text("${s?.total ?: r.score} de 100") }, confirmButton = { TextButton(onClick = close) { Text("Cerrar") } }, text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { s?.let { ScoreLines(it) } } })
}
@Composable
internal fun ScoreLines(s: Score) {
    s.lines.forEach { (n, t) -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text(if (n > 0) "+$n" else "−${-n}", Modifier.width(36.dp), fontWeight = FontWeight.Bold, color = if (n > 0) Good else Alert); Text(t, style = MaterialTheme.typography.bodyMedium) } }
    if (s.missing.isNotEmpty()) Hint("Sin datos, y por eso no cuenta: ${s.missing.joinToString(", ").lowercase()}.")
    Hint("Mide lo que encaja contigo. No dice nada sobre si es seguro.")
}

@Composable
private fun People(graph: AppGraph, show: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val subs by remember { graph.radarDao.subscriptions() }.collectAsStateWithLifecycle(emptyList())
    val news by remember { graph.radarDao.news() }.collectAsStateWithLifecycle(emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            NexusCard { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(s.target, fontWeight = FontWeight.Bold); Hint(listOf(s.note, if (s.organization) "organización" else "", if (s.lastCheck == 0L) "sin revisar todavía" else "revisado hace ${Ago.text(System.currentTimeMillis() - s.lastCheck)}").filter { it.isNotEmpty() }.joinToString(" · ")) }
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard { Text("Seguir un proyecto"); OutlinedTextField(ref, { ref = it }, Modifier.fillMaxWidth(), placeholder = { Text("Enlace o dueño/proyecto") }, singleLine = true)
            Button(enabled = ref.isNotBlank(), onClick = { val n = ref; ref = ""; scope.launch { message = "Buscando…"; message = try { graph.radar.followProject(graph.radar.fetch(n).id) } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message } } }) { Text("Seguir") }; message?.let { Hint(it) } } }
        if (rows.isEmpty()) item { Hint("No sigues ningún proyecto. Al seguirlo te aviso de sus versiones y APK.") }
        items(rows, key = { it.repo.id }) { r -> ProjectCard(graph, r, settings, show, if (r.repo.latestTag.isEmpty()) "Sin versiones publicadas" else "Última: ${r.repo.latestTag}" + (r.repo.latestAt?.let { ", hace ${Ago.text(System.currentTimeMillis() - it)}" } ?: "") + if (r.repo.hasApk == true) ", con APK" else "") }
    }
}

@Composable
private fun Radars(graph: AppGraph, edit: (RadarFilter) -> Unit) {
    val scope = rememberCoroutineScope()
    val rows by remember { graph.radarDao.filters() }.collectAsStateWithLifecycle(emptyList())
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Button(onClick = { edit(RadarFilter(name = "", icon = "star")) }) { Icon(Icons.Rounded.Add, null); Text("Crear radar") } }
        items(rows, key = { it.id }) { row ->
            val f = row.filter() ?: return@items
            NexusCard(Modifier.combinedClickable { edit(f) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(icons[f.icon] ?: icons.getValue("radar"), null, tint = if (row.enabled) Accent else Mist)
                    Column(Modifier.weight(1f)) { Text(f.name, fontWeight = FontWeight.Bold); Hint(listOfNotNull("${f.keywords.size} temas", f.language.takeIf { it.isNotEmpty() }, "solo Android".takeIf { f.androidOnly }, "con APK".takeIf { f.apkOnly }, f.alert.label.lowercase(), if (f.everyMinutes > 0) "cada ${f.everyMinutes} min" else null).joinToString(" · ")) }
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
