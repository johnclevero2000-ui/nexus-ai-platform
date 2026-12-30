package com.nexus.os.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.radar.Ago
import com.nexus.os.core.radar.Blurb
import com.nexus.os.core.radar.Brief
import com.nexus.os.core.radar.Growth
import com.nexus.os.core.radar.Origin
import com.nexus.os.core.radar.ReviewCodec
import com.nexus.os.core.radar.RiskLevel
import com.nexus.os.core.radar.Score
import com.nexus.os.core.util.clip
import com.nexus.os.radar.AnalysisPlan
import com.nexus.os.radar.Mark
import com.nexus.os.radar.RadarAnalyst
import com.nexus.os.radar.Review
import com.nexus.os.radar.categoryList
import com.nexus.os.radar.latency
import com.nexus.os.radar.point
import com.nexus.os.radar.project
import com.nexus.os.radar.sourceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Todo lo que se sabe de un proyecto y todo lo que se puede hacer con él. */
@Composable
fun RadarDetail(graph: AppGraph, id: Long, analyze: Boolean, onAnalyzed: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = graph.radarDao
    val settings by graph.radarSettings.flow.collectAsStateWithLifecycle()
    val row by remember(id) { dao.row(id) }.collectAsStateWithLifecycle(null)
    val points by remember(id) { dao.snapshotsFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val releases by remember(id) { dao.releasesFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val assets by remember(id) { dao.assetsFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val analyses by remember(id) { dao.analyses(id) }.collectAsStateWithLifecycle(emptyList())
    var review by remember(id) { mutableStateOf<Review?>(null) }
    var plan by remember(id) { mutableStateOf<AnalysisPlan?>(null) }
    var brief by remember(id) { mutableStateOf<String?>(null) }
    var busy by remember(id) { mutableStateOf("") }
    var message by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id) { graph.radar.open(id) }
    val r = row?.repo
    val score by produceState<Score?>(null, r, points.size, releases.size) { value = r?.let { graph.radar.rating(it, points, if (it.hasApk == null) null else graph.radar.stored(it.id), if (settings.learning) dao.preferences().associate { p -> p.trait to p.weight } else emptyMap()) } }

    /** Una cosa a la vez, con su aviso de progreso y sin perder el motivo si falla. */
    fun work(what: String, f: suspend () -> Unit) { if (busy.isEmpty()) { busy = what; message = null; scope.launch { try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message ?: "No se pudo completar" } finally { busy = "" } } } }
    fun web(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { message = "No hay un navegador para abrirlo" }
    fun prepare(full: Boolean) = work("Reuniendo los datos del proyecto…") { plan = graph.radarAnalyst.plan(id, full).also { review = it.review } }
    LaunchedEffect(analyze) { if (analyze) { onAnalyzed(); prepare(false) } }

    if (r == null) { Column(Modifier.padding(16.dp)) { TextButton(onClick = onBack) { Text("Volver al radar") }; Hint("Ese proyecto ya no está guardado.") }; return }
    val p = row!!
    // La última ficha guardada se ve al entrar, sin conexión.
    val stored = analyses.firstOrNull { it.kind == RadarAnalyst.SHEET }
    val sheet = review?.data ?: remember(stored) { stored?.let { ReviewCodec.decode(it.text) } }
    val now = System.currentTimeMillis()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { TextButton(onClick = onBack) { Text("Volver al radar") } }
        item {
            NexusCard(highlight = r.score >= settings.bands.top) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(64.dp).border(3.dp, bandColor(r.score, settings.bands), CircleShape), contentAlignment = Alignment.Center) { Text("${r.score}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = bandColor(r.score, settings.bands)) }
                    Column { Text(r.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold); Hint(r.owner); Hint(settings.bands.label(r.score), bandColor(r.score, settings.bands)) }
                }
                Text(r.spanish.ifEmpty { Blurb.of(r.project(), r.hasApk == true) })
                if (r.description.isNotEmpty() && r.description != r.spanish) SelectionContainer { Hint("«${r.description}»") }
                Hint(listOfNotNull(if (r.isNew) "Recién publicado" else "Ya existía: recién descubierto", r.createdAt?.let { "creado hace ${Ago.text(now - it)}" }, r.stars?.let { "$it ★" }, r.forks?.let { "$it copias (forks)" }, r.language.takeIf { it.isNotEmpty() }, r.license.takeIf { it.isNotEmpty() }).joinToString(" · "))
                Hint("Fuente: ${r.sourceId.label}" + (if (r.alsoIn.isEmpty()) "" else " y otras") + " · detectado hace ${Ago.text(now - r.firstSeen)}" + (r.latency()?.let { ", con ${Ago.text(it)} de retraso desde su creación" } ?: ""))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { web(r.url) }) { Text("Abrir proyecto") }
                    if (r.source == "GITHUB") OutlinedButton(onClick = { web("${r.url}/releases") }) { Text("Ver versiones") }
                    if (r.homepage.isNotEmpty()) OutlinedButton(onClick = { web(r.homepage) }) { Text("Su página") }
                    if (r.spanish.isEmpty() && r.description.isNotEmpty() && settings.translate) OutlinedButton(onClick = { work("Traduciendo en el teléfono…") { graph.radarTranslator.spanish(r.description)?.let { dao.setSpanish(id, it) } ?: error("No pude traducirlo") } }) { Text("Traducir") }
                }
                if (busy.isNotEmpty()) { LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp)); Hint(busy, Turquoise) }
                message?.let { Hint(it, Alert) }
            }
        }
        item {
            NexusCard {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fun toggle(m: Mark, on: Boolean) = scope.launch { graph.radar.mark(id, m, on) }.let { }
                    FilterChip(p.favorite == true, { toggle(Mark.FAVORITE, p.favorite != true) }, { Text("Favorito") }); FilterChip(p.later == true, { toggle(Mark.LATER, p.later != true) }, { Text("Guardar para después") }); FilterChip(p.interest == 1, { toggle(Mark.LIKE, p.interest != 1) }, { Text("Me interesa") })
                    FilterChip(p.interest == -1, { toggle(Mark.DISLIKE, p.interest != -1) }, { Text("No me interesa") }); FilterChip(p.nexus == true, { toggle(Mark.NEXUS, p.nexus != true) }, { Text("Posible integración en NEXUS") }); FilterChip(p.muted == true, { toggle(Mark.MUTE, p.muted != true) }, { Text("Silenciar") })
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { work("Un momento…") { val s = dao.following(id); if (s != null) { graph.radar.unfollow(s.id); message = "Ya no lo sigues" } else message = graph.radar.followProject(id) } }) { Text(if (p.followed) "Dejar de seguir" else "Seguir actualizaciones") }
                    if (r.source == "GITHUB") OutlinedButton(onClick = { work("Comprobando…") { message = graph.radar.followUser(r.owner) } }) { Text("Seguir a ${r.owner}") }
                    OutlinedButton(onClick = { scope.launch { if (!settings.learning) message = "Activa «Aprender de mis marcas» en la configuración para que esto cambie las recomendaciones" else { graph.radar.mark(id, Mark.MORE); message = "Mostraré más como este" } } }) { Text("Mostrar más como este") }
                }
            }
        }
        item { SectionTitle("Por qué ${r.score} puntos") }
        item { NexusCard { score?.parts?.forEach { s -> Row { Column(Modifier.weight(1f)) { Text(s.name); Hint(s.why) }; Text("${s.points}/${s.max}", color = if (s.known) Turquoise else Mist) } }; score?.missing?.takeIf { it.isNotEmpty() }?.let { Hint("Faltan datos de: ${it.joinToString(", ").lowercase()}") }; Hint("Mide lo que encaja contigo, no si es seguro.") } }
        if (r.stars != null) {
            item { SectionTitle("Crecimiento medido") }
            item { NexusCard { val l = points.map { it.point() }; Growth.WINDOWS.forEach { (n, w) -> val s = Growth.stars(l, w, r.createdAt, now); val f = Growth.forks(l, w, r.createdAt, now); Row { Text(n, Modifier.weight(1f)); Hint(if (s == null) "Datos insuficientes" else "+$s ★" + (f?.let { ", +$it copias" } ?: "")) } }; Hint("${points.size} ${if (points.size == 1) "medición" else "mediciones"} desde este teléfono" + (r.pushedAt?.let { " · último cambio hace ${Ago.text(now - it)}" } ?: "")) } }
        }
        if (releases.isNotEmpty()) {
            item { SectionTitle("Versiones") }
            item { NexusCard {
                releases.take(4).forEach { v -> Column(Modifier.clickable { web(v.url) }) { Text(v.tag + (if (v.prerelease) " (preliminar)" else "") + (v.publishedAt?.let { " · hace ${Ago.text(now - it)}" } ?: ""))
                    assets.filter { it.releaseId == v.id && it.apk }.take(3).forEach { a -> Hint("APK: ${a.name}, ${a.size / 1_048_576} MB" + if (a.digest.isNotEmpty()) "\n${a.digest.clip(90)}" else "") } } }
                val dates = releases.mapNotNull { it.publishedAt }.sorted()
                if (dates.size > 2) Hint("Publica cada ${Ago.text((dates.last() - dates.first()) / (dates.size - 1))}, de media")
                Hint("NEXUS no descarga ni instala nada: toca una versión para ver la publicación original.")
            } }
        }
        item { SectionTitle("Ficha técnica") }
        if (sheet == null) item { NexusCard { Hint("Lee su README, licencia, permisos y versiones. No gasta tokens."); Button(enabled = busy.isEmpty(), onClick = { work("Leyendo el proyecto…") { review = graph.radarAnalyst.review(id) } }) { Text("Hacer la ficha") } } }
        else {
            item { NexusCard {
                sheet.facts.forEach { f -> Column(Modifier.fillMaxWidth().then(if (f.source.isNotEmpty()) Modifier.clickable { web(f.source) } else Modifier)) { Text("${f.origin.mark} ${f.label}", fontWeight = FontWeight.SemiBold); Hint(f.value, if (f.origin == Origin.MISSING) Mist.copy(alpha = 0.6f) else Mist) } }
                stored?.let { Hint("Leída hace ${Ago.text(now - it.at)}") }
                TextButton(enabled = busy.isEmpty(), onClick = { work("Leyendo el proyecto…") { review = graph.radarAnalyst.review(id, fresh = true) } }) { Text("Volver a leer") }
                Hint(Origin.entries.joinToString("   ") { "${it.mark} ${it.label}" }, Electric)
            } }
            item { SectionTitle("Revisión de riesgos") }
            item { NexusCard(highlight = false) {
                Text(sheet.risk.level.label, fontWeight = FontWeight.SemiBold, color = when (sheet.risk.level) { RiskLevel.HIGH -> Alert; RiskLevel.REVIEW -> Electric; RiskLevel.NONE -> Turquoise; RiskLevel.INSUFFICIENT -> Mist })
                sheet.risk.signals.forEach { Hint("• $it") }
                Hint("Revisado: ${sheet.risk.reviewed.joinToString(", ").lowercase()}"); Hint("Sin revisar: ${sheet.risk.pending.joinToString(", ").lowercase()}"); Hint(sheet.risk.note)
            } }
        }
        item { SectionTitle("Análisis con IA") }
        item { NexusCard {
            Hint("Usa OpenUncensored con el presupuesto del radar. Antes de gastar verás el coste máximo.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = busy.isEmpty(), onClick = { prepare(false) }) { Text("Resumen rápido") }; OutlinedButton(enabled = busy.isEmpty(), onClick = { prepare(true) }) { Text("Análisis completo") } }
        } }
        items(analyses.filter { it.kind != RadarAnalyst.SHEET }, key = { "an${it.id}" }) { a ->
            NexusCard { Text(when (a.kind) { RadarAnalyst.QUICK -> "Resumen rápido"; RadarAnalyst.FULL -> "Análisis completo"; else -> "Qué cambió" }, color = Turquoise); SelectionContainer { Text(a.text.replace(Regex("(?m)^#+ *"), "").replace("**", "")) }
                Hint("${dateTime(a.at)} · ${a.model} · ${a.tokens} tokens · ${AiEngine.usd(a.costUsd)}${if (a.version.length == 40) " · versión ${a.version.take(7)}" else ""}"); TextButton(onClick = { web(r.url) }) { Text("Ver la fuente original") } }
        }
        if (r.nexusPart.isNotEmpty() || p.nexus == true) {
            item { SectionTitle("Propuesta para NEXUS") }
            item { NexusCard(highlight = true) {
                Text("Podría mejorar: ${r.nexusPart.ifEmpty { "lo que tú decidas" }}")
                sheet?.brief?.let { b -> SelectionContainer { Hint(Brief.text(b)) } } ?: Hint("Haz la ficha para ver requisitos, licencia, dificultad y riesgos.")
                Button(enabled = busy.isEmpty(), onClick = { work("Preparando la instrucción…") { brief = graph.radarAnalyst.brief(id); review = graph.radarAnalyst.review(id) } }) { Text("GENERAR INSTRUCCIÓN PARA CLAUDE") }
                Hint("Es un texto para copiar. NEXUS no cambia su propio código ni instala nada.")
            } }
        }
    }

    plan?.let { a -> AnalysisDialog(a, settings.monthlyUsd, { plan = null }) { plan = null; work("Consultando a la IA…") { graph.radarAnalyst.run(a) } } }
    brief?.let { t ->
        AlertDialog(onDismissRequest = { brief = null }, title = { Text("Instrucción para Claude") }, text = { SelectionContainer(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { Text(t, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { Button(onClick = { copy(context, t); message = "Copiada"; brief = null }) { Text("Copiar") } }, dismissButton = { TextButton(onClick = { brief = null }) { Text("Cerrar") } })
    }
}

@Composable
private fun AnalysisDialog(a: AnalysisPlan, monthly: Double, close: () -> Unit, run: () -> Unit) {
    val e = a.estimate
    AlertDialog(onDismissRequest = close, title = { Text(if (e == null) "Ya está analizado" else "Analizar con IA") },
        text = { Text(if (e == null) "El proyecto no cambió desde el último análisis. Lo tienes más abajo y no hace falta volver a gastar." else (if (a.kind == RadarAnalyst.UPDATE) "Ya lo analizaste antes: solo se envía lo que cambió.\n\n" else "") + "Coste máximo: ${AiEngine.usd(e.worstUsd)}\nModelo: ${e.model}\nSe envían unos ${e.promptTokens} tokens y se reciben como mucho ${e.maxTokens}.\n\nSale de los ${AiEngine.usd(monthly)} mensuales del radar.") },
        confirmButton = { if (e == null) TextButton(onClick = close) { Text("Entendido") } else Button(onClick = run) { Text("Analizar") } }, dismissButton = { if (e != null) TextButton(onClick = close) { Text("Cancelar") } })
}

internal fun copy(context: Context, text: String) = context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("NEXUS", text))
