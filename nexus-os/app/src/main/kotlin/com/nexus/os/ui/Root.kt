package com.nexus.os.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph

enum class Tab(val label: String, val title: String, val icon: ImageVector) {
    ASSISTANT("NEXUS", "NEXUS", Icons.Rounded.AutoAwesome),
    RADAR("Radar", "NEXUS Radar", Icons.Rounded.Radar),
    CODE("CODE", "NEXUS CODE", Icons.Rounded.Code),
    HISTORY("Historial", "Historial", Icons.Rounded.History),
    AUTOMATION("Rutinas", "Automatizaciones", Icons.Rounded.Bolt),
    USAGE("Consumo", "Consumo", Icons.Rounded.DataUsage),
    SETTINGS("Ajustes", "Configuración", Icons.Rounded.Tune),
}

enum class Page(val title: String) { FILES("Archivos"), TERMINAL("Terminal"), MEMORY("Memoria"), APPS("Aplicaciones protegidas"), DIAGNOSTICS("Diagnóstico"), BACKUP("Copia de seguridad"), RESEARCH("Investigar"), SKILLS("Mis habilidades"), VISUAL("Asistente visual"), AGENTS("NEXUS AGENTS") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NexusRoot(graph: AppGraph) {
    var tab by rememberSaveable { mutableStateOf(Tab.ASSISTANT) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    var report by rememberSaveable { mutableStateOf<Long?>(null) }
    val goTo by graph.goTo.collectAsStateWithLifecycle()
    LaunchedEffect(goTo) { goTo?.let { page = it; if (it != Page.AGENTS) tab = Tab.AUTOMATION; graph.goTo.value = null } }
    val radarGo by graph.radarGo.collectAsStateWithLifecycle()
    LaunchedEffect(radarGo) { if (radarGo != null) { page = null; tab = Tab.RADAR } }
    val codeGo by graph.codeGo.collectAsStateWithLifecycle()
    LaunchedEffect(codeGo) { if (codeGo != null) { page = null; tab = Tab.CODE } }
    val scope = rememberCoroutineScope(); val code = remember { CodeUi(graph, scope) }
    BackHandler(enabled = page != null || tab != Tab.ASSISTANT) { if (page != null) page = null else tab = Tab.ASSISTANT }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page?.title ?: tab.title) },
                navigationIcon = { if (page != null) IconButton(onClick = { if (page == Page.RESEARCH && report != null) report = null else page = null }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") } },
                actions = { if (page == null && tab == Tab.ASSISTANT) { val a by graph.agentSettings.flow.collectAsStateWithLifecycle(); if (a.enabled) TextButton(onClick = { page = Page.AGENTS }) { Icon(Icons.Rounded.Groups, null); Text(" Agentes") }; NewConversationButton(graph) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night),
            )
        },
        bottomBar = {
            // Son siete: en pantallas estrechas o con la letra del sistema grande, los nombres se cortarían.
            val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 420
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale; val base = androidx.compose.material3.MaterialTheme.typography.labelSmall
            val small = if (scale > 1f || narrow) base.copy(fontSize = base.fontSize * ((if (narrow) 0.9f else 1f) / maxOf(scale, 1f)), letterSpacing = 0.sp) else base
            NavigationBar(containerColor = Panel) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = t == tab, onClick = { tab = t; page = null; report = null },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label, maxLines = 1, softWrap = false, style = small) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            AnimatedContent(page to tab, transitionSpec = { (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 24 }) togetherWith fadeOut(tween(120)) }, label = "pantalla") { (p, t) ->
                when (p) {
                    Page.FILES -> FilesScreen(graph)
                    Page.TERMINAL -> TerminalScreen(graph)
                    Page.MEMORY -> MemoryScreen(graph)
                    Page.APPS -> AppsScreen(graph)
                    Page.DIAGNOSTICS -> DiagnosticsScreen(graph)
                    Page.BACKUP -> BackupScreen(graph)
                    Page.RESEARCH -> ResearchScreen(graph, report) { report = it }
                    Page.SKILLS -> SkillsScreen(graph)
                    Page.VISUAL -> VisualScreen(graph)
                    Page.AGENTS -> AgentsScreen(graph)
                    null -> when (t) {
                        Tab.ASSISTANT -> AssistantScreen(graph, onReport = { report = it; page = Page.RESEARCH }) { tab = Tab.SETTINGS }
                        Tab.RADAR -> RadarScreen(graph)
                        Tab.CODE -> CodeScreen(code)
                        Tab.HISTORY -> HistoryScreen(graph) { graph.assistant.open(it); tab = Tab.ASSISTANT }
                        Tab.AUTOMATION -> AutomationScreen(graph) { page = it }
                        Tab.USAGE -> UsageScreen(graph)
                        Tab.SETTINGS -> SettingsScreen(graph) { page = it }
                    }
                }
            }
        }
    }
}
