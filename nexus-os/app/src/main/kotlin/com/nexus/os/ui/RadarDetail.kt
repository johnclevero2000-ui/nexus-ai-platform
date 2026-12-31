package com.nexus.os.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nexus.os.core.radar.gb
import com.nexus.os.radar.info
import com.nexus.os.radar.shown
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
    val model by remember(id) { dao.modelFlow(id) }.collectAsStateWithLifecycle(null)
    val apks by remember(id) { dao.apksFlow(id) }.collectAsStateWithLifecycle(emptyList())
    val score by produceState<Score?>(null, r, points.size, releases.size) { value = r?.let { graph.radar.rating(it) } }
    var context_ by remember(id) { mutableIntStateOf(com.nexus.os.core.radar.ModelFit.CONTEXT) }
    val fit by produceState<Pair<com.nexus.os.core.radar.ModelFile?, com.nexus.os.core.radar.Fit>?>(null, r, model, apks.size, analyses.size, context_) { value = r?.let { x -> model?.let { m -> com.nexus.os.core.radar.ModelFit.best(graph.probe.profile(), m.info(x.fullName), context_) } ?: (null to graph.radar.fit(x)) } }
    var original by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) { graph.radarTranslations.see(listOf(id)); graph.radar.see(listOf(id)) }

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
                Text(Blurb.of(r.project(), r.hasApk == true), color = Turquoise)
                if (r.description.isNotEmpty()) SelectionContainer { Text(if (original) r.description else r.shown()) }
                // El botón solo aparece si lo que se lee es una traducción.
                if (r.spanish.isNotEmpty() && r.spanish != r.description) TextButton(onClick = { original = !original }) { Text(if (original) "Ver en español" else "Ver texto original (${com.nexus.os.core.radar.Tongue.NAMES[r.lang] ?: "otro idioma"})") }
                Hint(listOfNotNull(if (r.isNew) "Recién publicado" else "Ya existía: recién descubierto", r.createdAt?.let { "creado hace ${Ago.text(now - it)}" }, r.stars?.let { "$it ★" }, r.forks?.let { "$it copias (forks)" }, r.language.takeIf { it.isNotEmpty() }, r.license.takeIf { it.isNotEmpty() }).joinToString(" · "))
                Hint("Fuente: ${r.sourceId.label}" + (if (r.alsoIn.isEmpty()) "" else " y otras") + " · detectado hace ${Ago.text(now - r.firstSeen)}" + (r.latency()?.let { ", con ${Ago.text(it)} de retraso desde su creación" } ?: ""))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { web(r.url) }) { Text("Abrir proyecto") }
                    if (r.source == "GITHUB") OutlinedButton(onClick = { web("${r.url}/releases") }) { Text("Ver versiones") }
                    if (r.homepage.isNotEmpty()) OutlinedButton(onClick = { web(r.homepage) }) { Text("Su página") }
                    if (r.spanish.isEmpty() && r.description.isNotEmpty() && settings.translate) OutlinedButton(onClick = { work("Traduciendo en el teléfono…") { val lang = r.lang.ifEmpty { graph.radarTranslator.detect(r.description) }; if (!graph.radarTranslations.fetch(lang, now = true)) error(graph.radarTranslations.state.value.note.ifEmpty { "No pude descargar el traductor" }); graph.radarTranslations.run(listOf(id)); if (dao.repo(id)?.spanish.isNullOrEmpty()) error("No pude traducirlo") } }) { Text("Traducir") }
                }
                if (busy.isNotEmpty()) { LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp)); Hint(busy, Turquoise) }
                message?.let { Hint(it, Alert) }
            }
        }
        item {
            NexusCard {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fun toggle(m: Mark, on: Boolean) = scope.launch { graph.radar.mark(id, m, on) }.let { }
                    FilterChip(p.favorite == true, { toggle(Mark.FAVORITE, p.favorite != true) }, { Text("Favorito") }); FilterChip(p.later == true, { toggle(Mark.LATER, p.later != true) }, { Text("Analizar después") }); FilterChip(p.interest == 1, { toggle(Mark.LIKE, p.interest != 1) }, { Text("Me interesa") })
                    FilterChip(p.interest == -1, { toggle(Mark.DISLIKE, p.interest != -1) }, { Text("No me interesa") }); FilterChip(p.nexus == true, { toggle(Mark.NEXUS, p.nexus != true) }, { Text("Candidato para NEXUS") }); FilterChip(p.muted == true, { toggle(Mark.MUTE, p.muted != true) }, { Text("No volver a mostrar") })
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { work("Un momento…") { val s = dao.following(id); if (s != null) { graph.radar.unfollow(s.id); message = "Ya no lo sigues" } else message = graph.radar.followProject(id) } }) { Text(if (p.followed) "Dejar de seguir" else "Seguir actualizaciones") }
                    if (r.source == "GITHUB") OutlinedButton(onClick = { work("Comprobando…") { message = graph.radar.followUser(r.owner) } }) { Text("Seguir a ${r.owner}") }
                    OutlinedButton(onClick = { scope.launch { if (!settings.learning) message = "Activa «Aprender de mis marcas» en la configuración para que esto cambie las recomendaciones" else { graph.radar.mark(id, Mark.MORE); message = "Mostraré más como este" } } }) { Text("Mostrar más como este") }
                }
            }
        }
        if (graph.agentSettings.value.enabled) item { NexusCard {
            Text("Consultar a un especialista", fontWeight = FontWeight.SemiBold); Hint("Prepara la consulta con estos datos: fechas, APK y crecimiento medido. No envía nada hasta que lo autorices.")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((id, label, ask) in listOf(Triple("radar", "Explorador de proyectos", "¿Para qué me serviría ${r.fullName} y qué debería comprobar antes de usarlo?"), Triple("seguridad", "Seguridad", "¿Qué riesgos debería revisar antes de usar ${r.fullName}?")))
                OutlinedButton(enabled = busy.isEmpty(), onClick = { work("Preparando…") { graph.agents.form.value = com.nexus.os.agents.AgentForm(ask, id); if (id == "radar") graph.agentTools.projects(listOf(r.id)); graph.openAgents() } }) { Text(label) } }
        } }
        if (r.source == "GITHUB") item { NexusCard {
            Text("En NEXUS CODE", fontWeight = FontWeight.SemiBold); Hint("Se descarga una copia para leerla. Nada de lo que traiga se ejecuta sin preguntarte.")
            fun go(section: com.nexus.os.code.CodeSection, goal: String = "", mode: com.nexus.os.core.code.CodeMode? = null) = work("Abriendo ${r.fullName} en CODE…") {
                val known = graph.codeDao.allProjects().firstOrNull { it.repo.equals(r.fullName, true) }
                if (known != null) graph.projects.activate(known.id) else graph.code.import(r.fullName)
                graph.codeGo.value = com.nexus.os.code.CodeGo(section, goal, mode)
            }
            fun own(goal: String) { graph.codeGo.value = com.nexus.os.code.CodeGo(com.nexus.os.code.CodeSection.SELF, goal) }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = busy.isEmpty(), onClick = { go(com.nexus.os.code.CodeSection.HOME) }) { Text("Abrir en NEXUS CODE") }; OutlinedButton(enabled = busy.isEmpty(), onClick = { go(com.nexus.os.code.CodeSection.AGENT, "Explica la arquitectura de este proyecto, sus partes principales y sus puntos débiles", com.nexus.os.core.code.CodeMode.REVIEW) }) { Text("Analizar arquitectura") }
                OutlinedButton(enabled = busy.isEmpty(), onClick = { go(com.nexus.os.code.CodeSection.FILES) }) { Text("Explorar código") }; OutlinedButton(onClick = { graph.codeGo.value = com.nexus.os.code.CodeGo(com.nexus.os.code.CodeSection.GITHUB, repo = r.fullName) }) { Text("Revisar licencia") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = busy.isEmpty(), onClick = { work("Comparando sin gastar…") { message = compareWithActive(graph, r) } }) { Text("Comparar con mi proyecto") }; OutlinedButton(onClick = { own(improvement(r)) }) { Text("Evaluar integración") }
                OutlinedButton(enabled = busy.isEmpty(), onClick = { work("Comprobando la licencia…") { val why = com.nexus.os.core.radar.License.of(r.license); if (!why.open) error("${why.advice}. No creo una copia para modificar"); val base = graph.codeDao.allProjects().firstOrNull { it.repo.equals(r.fullName, true) } ?: graph.code.import(r.fullName).first; val copy = graph.projects.duplicate(base); graph.projects.note(copy, com.nexus.os.core.code.NoteKind.CONVENTION, "Derivado de ${r.fullName}, licencia ${r.license}. ${why.advice}. Conservar su LICENSE y la atribución"); graph.codeGo.value = com.nexus.os.code.CodeGo(com.nexus.os.code.CodeSection.HOME) } }) { Text("Crear proyecto derivado") }
                OutlinedButton(onClick = { own("Prepara una propuesta de mejora de NEXUS OS inspirada en ${r.fullName}, para ${r.nexusPart.ifEmpty { "lo que mejor encaje" }}, sin copiar su código.") }) { Text("Preparar propuesta de mejora") }
            }
        } }
        item { SectionTitle("Por qué ${r.score} puntos") }
        item { NexusCard { score?.let { x -> ScoreLines(x); x.parts.forEach { d -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text(d.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(progress = { (d.value ?: 0) / 100f }, Modifier.weight(1f).height(5.dp)); Text(d.value?.toString() ?: "?", Modifier.width(30.dp), style = MaterialTheme.typography.bodySmall, color = if (d.known) Turquoise else Mist) } } } } }
        item { SectionTitle("En tu teléfono") }
        fit?.let { (file, f) -> item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (model != null && file != null) { Hint("Con el archivo ${file.name.substringAfterLast('/')}. Contexto, en tokens:"); Chips { listOf(2_048, 4_096, 8_192, 16_384, 32_768).forEach { n -> FilterChip(context_ == n, { context_ = n }, { Text("$n") }) } } }
            FitCard(f)
        } } }
        model?.let { m -> val i = m.info(r.fullName)
            item { SectionTitle("Archivos del modelo") }
            item { NexusCard {
                Text(i.lineage.label, color = Turquoise, fontWeight = FontWeight.SemiBold); if (i.base.isNotEmpty()) Hint("Sale de ${i.base}")
                Hint(listOfNotNull(i.paramsText?.let { "$it de parámetros" + if (i.paramsMeasured) "" else ", según su nombre" }, i.architecture.takeIf { it.isNotEmpty() }?.let { "arquitectura $it" }, i.context?.let { "contexto máximo $it" }, if (i.gated) "hay que aceptar sus condiciones para descargarlo" else "descarga abierta").joinToString(" · "))
                if (m.filesAt == null) OutlinedButton(enabled = busy.isEmpty(), onClick = { work("Consultando los archivos…") { graph.radar.size(id) } }) { Text("Consultar tamaños reales") }
                val phone = remember { graph.probe.profile() }
                i.files.forEach { x -> val l = if (x.projector) null else com.nexus.os.core.radar.ModelFit.of(phone, i, x, context_).light
                    Row(Modifier.fillMaxWidth().clickable { web("${r.url}/blob/main/${x.name}") }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box(Modifier.size(9.dp).background(lightColor(l), CircleShape)); Column(Modifier.weight(1f)) { Text(x.name.substringAfterLast('/'), style = MaterialTheme.typography.bodySmall); Hint(listOf(x.quant, x.format, if (x.parts > 1) "${x.parts} partes" else "", if (x.projector) "pieza para ver imágenes" else "").filter { it.isNotEmpty() }.joinToString(" · ")) }; Text(x.size?.let(::gb) ?: "sin dato", style = MaterialTheme.typography.bodySmall, color = Turquoise) } }
                if (i.files.isEmpty()) Hint("No publica archivos de modelo conocidos.")
                Hint("NEXUS no descarga modelos. Toca un archivo para verlo en Hugging Face.")
            } }
        }
        if (r.stars != null && model == null) {
            item { SectionTitle("Crecimiento medido") }
            item { NexusCard {
                val g = Growth.report(points.map { it.point() }, r.createdAt, now)
                GrowthChart(points.map { it.point() }); g.rows().forEach { (l, v) -> Fact(l, v) }
                Hint("${points.size} ${if (points.size == 1) "medición" else "mediciones"} desde este teléfono, con su fecha y hora" + (r.pushedAt?.let { " · último cambio hace ${Ago.text(now - it)}" } ?: "") + ". Solo hay porcentaje si partía de diez estrellas o más.")
            } }
        }
        if (r.source == "GITHUB" || releases.isNotEmpty()) {
            item { SectionTitle("Versiones y APK") }
            item { NexusCard {
                Hint(com.nexus.os.core.radar.ApkState.entries.firstOrNull { it.name == r.apkState }?.label ?: "Publicaciones sin revisar", if (r.hasApk == true) Turquoise else Mist)
                releases.take(4).forEach { v -> Column(Modifier.clickable { web(v.url) }) { Text(v.tag + (if (v.prerelease) " (preliminar)" else "") + (v.publishedAt?.let { " · hace ${Ago.text(now - it)}" } ?: ""))
                    assets.filter { it.releaseId == v.id && it.apk }.take(3).forEach { a -> Hint("APK: ${a.name}, ${gb(a.size)}" + if (a.digest.isNotEmpty()) "\n${a.digest.clip(90)}" else "") } } }
                apks.firstOrNull()?.info()?.let { x -> Text("Leído de la propia APK", fontWeight = FontWeight.SemiBold); Fact("Paquete", x.packageName); Fact("Versión", x.versionName); Fact("Android mínimo", x.minSdk?.let { "Android ${com.nexus.os.core.radar.Facts.version(it)}" }); Fact("Arquitectura", x.abis.joinToString(", ").ifEmpty { "Todas" }); Fact("Firmante", listOf(x.signerName, x.scheme).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { "Sin datos" }); SelectionContainer { Hint("Huella del certificado: ${x.signerText.ifEmpty { "no disponible" }}") }; Hint("El certificado identifica a quien firmó. No demuestra que la aplicación sea segura.") }
                val dates = releases.mapNotNull { it.publishedAt }.sorted()
                if (dates.size > 2) Hint("Publica cada ${Ago.text((dates.last() - dates.first()) / (dates.size - 1))}, de media")
                Chips { if (r.source == "GITHUB") OutlinedButton(enabled = busy.isEmpty(), onClick = { work("Mirando sus publicaciones…") { graph.radar.releases(id) } }) { Text("Revisar ahora") }; if (r.hasApk == true) OutlinedButton(enabled = busy.isEmpty(), onClick = { work("Leyendo la APK por partes…") { graph.radar.probe(id).let { message = "Leí ${gb(it.read)} de ${gb(it.size)}" } } }) { Text("Analizar APK") } }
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
                Button(enabled = busy.isEmpty(), onClick = { work("Preparando la instrucción…") { brief = graph.radarAnalyst.brief(id); review = graph.radarAnalyst.review(id) } }) { Text("GENERAR INSTRUCCIÓN PARA CLAUDE CODE") }
                Hint("Es un texto para copiar. NEXUS no cambia su propio código ni instala nada.")
            } }
        }
    }

    plan?.let { a -> AnalysisDialog(a, settings.monthlyUsd, { plan = null }) { plan = null; work("Consultando a la IA…") { graph.radarAnalyst.run(a) } } }
    brief?.let { t -> BriefDialog(t) { brief = null } }
}

/** Estrellas medidas, con su fecha. Se toca o se arrastra para leer cada punto. */
@Composable
internal fun GrowthChart(points: List<com.nexus.os.core.radar.Snapshot>) {
    if (points.size < 2) { Hint("El gráfico aparecerá cuando haya al menos dos mediciones."); return }
    var at by remember(points.size) { mutableIntStateOf(points.lastIndex) }
    val first = points.first().at; val span = (points.last().at - first).coerceAtLeast(1); val low = points.minOf { it.stars }; val high = points.maxOf { it.stars }.coerceAtLeast(low + 1)
    fun nearest(x: Float, width: Int) { val t = first + (x / width).coerceIn(0f, 1f).toDouble() * span; at = points.indices.minBy { kotlin.math.abs(points[it].at - t) } }
    val p = points[at.coerceIn(points.indices)]
    Text("${p.stars} ★ · ${dateTime(p.at)}", color = Turquoise, fontWeight = FontWeight.SemiBold)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "Gráfico de estrellas: de ${points.first().stars} a ${points.last().stars} en ${Ago.text(span)}" }
        .pointerInput(points.size) { detectTapGestures { nearest(it.x, size.width) } }.pointerInput(points.size) { detectHorizontalDragGestures { c, _ -> c.consume(); nearest(c.position.x, size.width) } }) {
        fun x(t: Long) = ((t - first).toDouble() / span * size.width).toFloat()
        fun y(v: Int) = (size.height - 8.dp.toPx()) * (1 - (v - low).toFloat() / (high - low)) + 4.dp.toPx()
        for (i in 0..2) drawLine(Mist.copy(alpha = 0.15f), Offset(0f, y(low + (high - low) * i / 2)), Offset(size.width, y(low + (high - low) * i / 2)))
        val line = Path().apply { points.forEachIndexed { i, s -> if (i == 0) moveTo(x(s.at), y(s.stars)) else lineTo(x(s.at), y(s.stars)) } }
        drawPath(line, Turquoise, style = Stroke(2.dp.toPx())); if (points.size < 60) points.forEach { drawCircle(Turquoise, 2.5.dp.toPx(), Offset(x(it.at), y(it.stars))) }
        drawLine(Electric, Offset(x(p.at), 0f), Offset(x(p.at), size.height)); drawCircle(Electric, 5.dp.toPx(), Offset(x(p.at), y(p.stars)))
    }
    Row { Hint(dateTime(points.first().at)); Box(Modifier.weight(1f)); Hint("$low a $high ★") }
}

@Composable
private fun AnalysisDialog(a: AnalysisPlan, monthly: Double, close: () -> Unit, run: () -> Unit) {
    val e = a.estimate
    AlertDialog(onDismissRequest = close, title = { Text(if (e == null) "Ya está analizado" else "Analizar con IA") },
        text = { Text(if (e == null) "El proyecto no cambió desde el último análisis. Lo tienes más abajo y no hace falta volver a gastar." else (if (a.kind == RadarAnalyst.UPDATE) "Ya lo analizaste antes: solo se envía lo que cambió.\n\n" else "") + "Coste máximo: ${AiEngine.usd(e.worstUsd)}\nModelo: ${e.model}\nSe envían unos ${e.promptTokens} tokens y se reciben como mucho ${e.maxTokens}.\n\nSale de los ${AiEngine.usd(monthly)} mensuales del radar.") },
        confirmButton = { if (e == null) TextButton(onClick = close) { Text("Entendido") } else Button(onClick = run) { Text("Analizar") } }, dismissButton = { if (e != null) TextButton(onClick = close) { Text("Cancelar") } })
}

internal fun copy(context: Context, text: String) = context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("NEXUS", text))
