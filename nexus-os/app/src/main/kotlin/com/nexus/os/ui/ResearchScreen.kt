package com.nexus.os.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.research.Block
import com.nexus.os.core.research.Depth
import com.nexus.os.core.research.ReportFormat
import com.nexus.os.core.research.WebSafety
import com.nexus.os.data.Report
import com.nexus.os.research.ReportPdf
import com.nexus.os.research.ResearchEngine
import com.nexus.os.research.ResearchState
import kotlinx.coroutines.launch

@Composable
fun ResearchScreen(graph: AppGraph, open: Long?, onOpen: (Long?) -> Unit) {
    val scope = rememberCoroutineScope()
    val reports by remember { graph.dao.reports() }.collectAsStateWithLifecycle(emptyList())
    val state by graph.research.state.collectAsStateWithLifecycle()
    var topic by rememberSaveable { mutableStateOf("") }
    var depth by rememberSaveable { mutableStateOf(if (graph.settings.value.saver) Depth.QUICK else Depth.NORMAL) }
    var message by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Report?>(null) }

    BackHandler(enabled = open != null) { onOpen(null) }
    if (open != null) { reports.firstOrNull { it.id == open }?.let { ReportView(graph, it) }; return }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!state.running) item {
            NexusCard(highlight = true) {
                Text("¿Sobre qué quieres un informe?")
                OutlinedTextField(topic, { topic = it }, Modifier.fillMaxWidth(), placeholder = { Text("El volcán Huaynaputina") }, maxLines = 4)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Depth.entries.forEach { d -> FilterChip(d == depth, { depth = d }, { Text("${d.label} · ${d.sources} fuentes") }) }
                }
                Button(enabled = topic.isNotBlank(), onClick = { message = graph.research.start(topic, depth); if (message == null) topic = "" }) { Text("Investigar") }
                message?.let { Hint(it, Alert) }
                Hint(if (graph.secrets.hasApiKey()) "Busca y lee en tu teléfono, y redacta con OpenUncensored dentro de tus límites de gasto. Tu tema se envía al buscador."
                    else "Sin clave reúne fragmentos de cada fuente. Con tu clave redacta un informe completo.")
            }
        } else item { Progress(graph, state) }
        state.error?.takeIf { !state.running }?.let { e -> item { NexusCard { Text(e, color = Alert); TextButton(onClick = graph.research::dismiss) { Text("Cerrar") } } } }
        item { SectionTitle("Informes guardados") }
        if (reports.isEmpty()) item { Hint("También puedes pedirlo hablando: «haz un informe sobre la historia de Moquegua».") }
        items(reports, key = { it.id }) { r ->
            NexusCard(Modifier.clickable { onOpen(r.id) }, highlight = r.id == state.reportId) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title)
                        Hint("${dateTime(r.at)} · Fuentes: ${ResearchEngine.sources(r).size} · " + if (r.tokens == 0) "0 tokens" else "${r.tokens} tokens, ${AiEngine.usd(r.costUsd)}")
                    }
                    IconButton(onClick = { deleting = r }) { Icon(Icons.Rounded.Delete, "Borrar informe", tint = Mist) }
                }
            }
        }
    }
    deleting?.let { r -> ConfirmDialog("Borrar informe", "«${r.title}» se borrará del teléfono y no se puede recuperar.", "Borrar", { deleting = null }) { scope.launch { graph.dao.deleteReport(r.id) } } }
}

@Composable
private fun Progress(graph: AppGraph, s: ResearchState) = NexusCard(Modifier.animateContentSize(), highlight = true) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Orb(OrbState.THINKING, size = 56.dp)
        Column { Text(s.topic, fontWeight = FontWeight.SemiBold); Hint(s.stage, Turquoise) }
    }
    s.visits.takeLast(8).forEach { v ->
        val (mark, color) = when (v.status) { ResearchEngine.READ -> "✓" to Turquoise; ResearchEngine.READING -> "…" to Mist; else -> "–" to Mist }
        Hint("$mark ${v.domain}" + if (v.status == ResearchEngine.READ || v.status == ResearchEngine.READING) "" else ": ${v.status}", color)
    }
    OutlinedButton(onClick = { graph.research.cancel() }) { Text("Cancelar") }
    Hint("Puedes usar otras aplicaciones mientras tanto.")
}

@Composable
private fun ReportView(graph: AppGraph, r: Report) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val blocks = remember(r.id) { ReportFormat.blocks(r.markdown) }
    val sources = remember(r.id) { ResearchEngine.sources(r) }
    fun work(block: suspend () -> Unit) { scope.launch { runCatching { block() }.onFailure { message = it.message ?: "No se pudo crear el PDF" } } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri -> uri?.let { work { graph.reportPdf.save(r, it); message = "PDF guardado" } } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { work {
                    val uri = graph.reportPdf.share(r)
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, r.title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartir informe"))
                } }) { Text("Compartir PDF") }
                OutlinedButton(onClick = { save.launch(ReportPdf.fileName(r)) }) { Text("Guardar PDF") }
                OutlinedButton(onClick = { graph.speaker.speak(blocks.joinToString(". ") { b -> when (b) { is Block.Heading -> b.text; is Block.Bullet -> b.text; is Block.Paragraph -> b.text } }.replace(Regex("\\[\\d+]|⚠"), "")) }) { Text("Escuchar") }
                OutlinedButton(onClick = graph.speaker::stop) { Text("Callar") }
            }
            message?.let { Hint(it) }
        }
        items(blocks.size) { i ->
            SelectionContainer {
                when (val b = blocks[i]) {
                    is Block.Heading -> Text(b.text, Modifier.padding(top = if (i == 0) 4.dp else 12.dp), style = if (b.level == 1) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = if (b.level == 1) MaterialTheme.colorScheme.onSurface else Turquoise)
                    is Block.Bullet -> Row { Text("•  ", color = Turquoise); Rich(b.text) }
                    is Block.Paragraph -> Rich(b.text)
                }
            }
        }
        if (r.notes.isNotBlank()) item {
            NexusCard {
                Text("Comprobación automática")
                r.notes.lines().forEach { Hint("• $it") }
                Hint("NEXUS revisa que las citas existan y que las cifras estén en su fuente. No puede juzgar si todo está bien interpretado.")
            }
        }
        item { SectionTitle("Fuentes") }
        items(sources, key = { "f${it.number}" }) { s ->
            NexusCard(Modifier.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) } }) { Text("[${s.number}] ${s.title}"); Hint(WebSafety.domain(s.url), Electric) }
        }
        item { Hint((if (r.model.isEmpty()) "Sin IA" else "Redactado por ${r.model}") + " · ${r.engines} · ${r.seconds} s · ${r.tokens} tokens · ${AiEngine.usd(r.costUsd)}") }
    }
}

/** Texto con negritas y citas resaltadas. */
@Composable
private fun Rich(text: String) = Text(buildAnnotatedString {
    ReportFormat.inline(text).forEach { (part, bold) ->
        var at = 0
        fun plain(s: String) = if (bold) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s) } else append(s)
        Regex("(\\[\\d{1,2}])+|⚠").findAll(part).forEach { m ->
            plain(part.substring(at, m.range.first))
            withStyle(SpanStyle(color = if (m.value == "⚠") Alert else Electric, fontWeight = FontWeight.SemiBold)) { append(m.value) }
            at = m.range.last + 1
        }
        plain(part.substring(at))
    }
}, style = MaterialTheme.typography.bodyLarge)
