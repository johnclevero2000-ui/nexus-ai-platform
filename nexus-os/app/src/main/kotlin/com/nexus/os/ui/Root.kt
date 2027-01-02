package com.nexus.os.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph

/** Las siete secciones de siempre. Cuatro están en la barra; las demás, en «Más». Los nombres internos no cambian: los usan los avisos y las órdenes. */
enum class Tab(val label: String, val title: String, val icon: ImageVector, val detail: String = "") {
    ASSISTANT("Inicio", "NEXUS", Icons.Rounded.Home),
    RADAR("Radar", "Radar", Icons.Rounded.Radar),
    CODE("Code", "Code", Icons.Rounded.Code),
    SETTINGS("Ajustes", "Ajustes", Icons.Rounded.Tune),
    HISTORY("Historial", "Historial", Icons.Rounded.History, "Chats, tareas y actividad"),
    AUTOMATION("Rutinas", "Automatizaciones", Icons.Rounded.Bolt, "Rutinas, recordatorios y herramientas"),
    USAGE("Consumo", "Consumo", Icons.Rounded.DataUsage, "Gasto, modelos y límites"),
}

enum class Page(val title: String, val home: Tab = Tab.AUTOMATION) {
    FILES("Archivos"), TERMINAL("Terminal"), MEMORY("Memoria", Tab.SETTINGS), APPS("Aplicaciones protegidas", Tab.SETTINGS), DIAGNOSTICS("Diagnóstico", Tab.SETTINGS), BACKUP("Copia de seguridad", Tab.SETTINGS),
    RESEARCH("Investigar"), SKILLS("Mis habilidades"), VISUAL("Asistente visual"), AGENTS("Agentes"), CORE("Agent Core"),
}

private val Fixed = listOf(Tab.ASSISTANT, Tab.RADAR, Tab.CODE, Tab.SETTINGS)
private val Hidden = listOf(Tab.HISTORY, Tab.AUTOMATION, Tab.USAGE)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NexusRoot(graph: AppGraph) {
    // El recorrido: lo último es lo que se ve. Atrás quita lo último, y así siempre vuelve de donde venías.
    var trail by rememberSaveable { mutableStateOf(listOf(Tab.ASSISTANT.name)) }
    var report by rememberSaveable { mutableStateOf<Long?>(null) }; var direct by rememberSaveable { mutableStateOf(false) }
    var routine by rememberSaveable { mutableStateOf(false) }; var more by rememberSaveable { mutableStateOf(false) }
    val now = trail.last(); val page = Page.entries.firstOrNull { it.name == now }; val tab = page?.home ?: Tab.valueOf(now)
    fun root(t: Tab) { trail = if (t == Tab.ASSISTANT) listOf(t.name) else listOf(Tab.ASSISTANT.name, t.name); report = null }
    fun open(name: String) { if (name != trail.last()) trail = trail.filter { it != name } + name }
    fun back() { if (page == Page.RESEARCH && report != null && !direct) report = null else { if (trail.size > 1) trail = trail.dropLast(1); report = null; direct = false } }

    val goTo by graph.goTo.collectAsStateWithLifecycle()
    LaunchedEffect(goTo) { goTo?.let { open(it.name); more = false; graph.goTo.value = null } }
    val radarGo by graph.radarGo.collectAsStateWithLifecycle()
    LaunchedEffect(radarGo) { if (radarGo != null) { more = false; root(Tab.RADAR) } }
    val codeGo by graph.codeGo.collectAsStateWithLifecycle()
    LaunchedEffect(codeGo) { if (codeGo != null) { more = false; root(Tab.CODE) } }
    val scope = rememberCoroutineScope(); val code = remember { CodeUi(graph, scope) }; val agents by graph.agentSettings.flow.collectAsStateWithLifecycle()
    BackHandler(enabled = trail.size > 1) { back() }

    Scaffold(
        containerColor = Night, contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
        bottomBar = { BottomBar(if (page == Page.AGENTS || page == Page.CORE || tab in Hidden) null else tab, { more = true }) { root(it) } },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            val holder = rememberSaveableStateHolder()
            AnimatedContent(now, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(90)) }, label = "pantalla") { at ->
                val p = Page.entries.firstOrNull { it.name == at }; val t = if (p == null) Tab.valueOf(at) else null
                // Título y contenido van juntos: al cambiar deprisa nunca se ve uno con el otro.
                holder.SaveableStateProvider(at) {
                    Column(Modifier.fillMaxSize()) {
                        when {
                            t == Tab.ASSISTANT -> HomeHeader(graph, agents.enabled) { open(Page.AGENTS.name) }
                            p == Page.AGENTS || p == Page.CORE || t == Tab.RADAR || t == Tab.SETTINGS || t == Tab.CODE || t == Tab.HISTORY -> Unit
                            else -> ScreenHeader(p?.title ?: t!!.title, ::back)
                        }
                        when (p) {
                            Page.FILES -> FilesScreen(graph)
                            Page.TERMINAL -> TerminalScreen(graph)
                            Page.MEMORY -> MemoryScreen(graph)
                            Page.APPS -> AppsScreen(graph)
                            Page.DIAGNOSTICS -> DiagnosticsScreen(graph)
                            Page.BACKUP -> BackupScreen(graph)
                            Page.RESEARCH -> ResearchScreen(graph, report) { report = it; direct = false }
                            Page.SKILLS -> SkillsScreen(graph)
                            Page.VISUAL -> VisualScreen(graph)
                            Page.AGENTS -> AgentsScreen(graph, ::back)
                            Page.CORE -> CoreScreen(graph, ::back) { root(Tab.CODE) }
                            null -> when (t!!) {
                                Tab.ASSISTANT -> AssistantScreen(graph, onReport = { report = it; direct = true; open(Page.RESEARCH.name) }, onSettings = { root(Tab.SETTINGS) }, onPage = { open(it.name) }, onRoutine = { routine = true; open(Tab.AUTOMATION.name) }, onCode = { root(Tab.CODE) })
                                Tab.RADAR -> RadarScreen(graph)
                                Tab.CODE -> CodeScreen(code)
                                Tab.HISTORY -> HistoryScreen(graph, ::back) { graph.assistant.open(it); root(Tab.ASSISTANT) }
                                Tab.AUTOMATION -> AutomationScreen(graph, routine, { routine = false }) { open(it.name) }
                                Tab.USAGE -> UsageScreen(graph) { open(it.name) }
                                Tab.SETTINGS -> SettingsScreen(graph) { open(it.name) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (more) ModalBottomSheet(onDismissRequest = { more = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Panel, contentColor = Ink) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, bottom = 24.dp)) {
            Text("Más secciones", Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Hidden.forEach { t -> NavRow(t.icon, t.label, t.detail) { more = false; open(t.name) } }
            NavRow(Icons.Rounded.Hub, "Agent Core", "Agente autónomo con Hermes: programa, recuerda y aprende") { more = false; open(Page.CORE.name) }
            if (agents.enabled) NavRow(Icons.Rounded.Groups, "Agentes", "42 especialistas, solos o en equipo") { more = false; open(Page.AGENTS.name) }
            else Hint("  Agentes está desactivado. Se activa en Ajustes.")
        }
    }
}

@Composable
private fun HomeHeader(graph: AppGraph, agents: Boolean, onAgents: () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    NexusMark(); Text("NEXUS", Modifier.weight(1f).padding(start = 10.dp).semantics { heading() }, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    if (agents) if (tight()) IconButton(onClick = onAgents) { Icon(Icons.Rounded.Groups, "Agentes", tint = Accent) } else TextButton(onClick = onAgents) { Icon(Icons.Rounded.Groups, null, Modifier.size(20.dp)); Text(" Agentes", maxLines = 1) }
    NewConversationButton(graph)
}

@Composable
private fun BottomBar(selected: Tab?, onMore: () -> Unit, pick: (Tab) -> Unit) = Column(Modifier.fillMaxWidth().background(Bar)) {
    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(Line))
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)) {
        Fixed.forEach { t -> Destination(t.label, t.icon, t == selected, Modifier.weight(1f)) { pick(t) } }
        Destination("Más", Icons.Rounded.MoreHoriz, selected == null, Modifier.weight(1f), onMore)
    }
}

@Composable
private fun Destination(label: String, icon: ImageVector, on: Boolean, modifier: Modifier, pick: () -> Unit) = Column(
    modifier.selectable(on, role = Role.Tab, onClick = pick).padding(top = 7.dp, bottom = 7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
) {
    Box(Modifier.size(50.dp, 31.dp).background(if (on) Chosen else Color.Transparent, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(23.dp), tint = if (on) Accent else Neutral) }
    // Crece con la letra del sistema hasta donde caben cinco en la pantalla más estrecha.
    val scale = LocalDensity.current.fontScale
    Text(label, fontSize = 12.sp * (minOf(scale, 1.3f) / scale), lineHeight = 16.sp * (minOf(scale, 1.3f) / scale), maxLines = 1, softWrap = false, color = if (on) Accent else Neutral, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
}
