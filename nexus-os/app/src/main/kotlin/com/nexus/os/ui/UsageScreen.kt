package com.nexus.os.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontWeight
import com.nexus.os.core.ai.ModelNames
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.data.UsageTotal
import kotlinx.coroutines.launch

@Composable
fun UsageScreen(graph: AppGraph, onPage: (Page) -> Unit) {
    val scope = rememberCoroutineScope(); var tab by rememberSaveable { mutableIntStateOf(0) }
    val zero = UsageTotal(0.0, 0, 0, 0)
    val today by remember { graph.dao.usageSince(AiEngine.startOfDay()) }.collectAsStateWithLifecycle(zero)
    val month by remember { graph.dao.usageSince(AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero)
    val models by remember { graph.dao.usageByModel(AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(emptyList())
    val cached by remember { graph.dao.cacheSize() }.collectAsStateWithLifecycle(0)
    val free by remember { graph.dao.freeAnswersSince(AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(0)
    val radar by remember { graph.dao.usageOf(com.nexus.os.radar.RadarSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero)
    val code by remember { graph.dao.usageOf(com.nexus.os.code.CodeSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero)
    val mine by remember { graph.dao.usageOf(com.nexus.os.agents.AgentSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero)
    val review by remember { graph.agents.dao.toReview() }.collectAsStateWithLifecycle(emptyList())
    val s by graph.settings.flow.collectAsStateWithLifecycle()
    var daily by rememberSaveable { mutableStateOf(s.dailyUsd.toString()) }
    var monthly by rememberSaveable { mutableStateOf(s.monthlyUsd.toString()) }
    var balance by rememberSaveable { mutableStateOf<String?>(null) }

    Tabs(listOf("Resumen", "Por modelo", "Límites"), tab) { tab = it }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (tab) {
            0 -> {
                item { HeroCard { Meter("Este mes", month, s.monthlyUsd) } }
                item { NexusCard { Meter("Hoy", today, s.dailyUsd) } }
                if (review.isNotEmpty()) item { Notice("${queries(review.size)} de Agentes sin coste conocido. Se cuenta hasta ${AiEngine.exact(review.sumOf { it.maxMicros } / 1e6)} hasta que las revises.", true, action = { TextButton(onClick = { onPage(Page.AGENTS) }) { Text("Revisar") } }) }
                item { SectionTitle("En qué se fue") }
                item { NexusCard {
                    // El resto es lo que no es de los tres módulos: así las partes suman el total y nada se cuenta dos veces.
                    val rest = (month.costUsd - radar.costUsd - code.costUsd - mine.costUsd).coerceAtLeast(0.0)
                    Part("Chat, tareas e informes", rest, month.costUsd, null, month.requests - radar.requests - code.requests - mine.requests); Part("Radar", radar.costUsd, month.costUsd, graph.radarSettings.value.monthlyUsd, radar.requests)
                    Part("Code", code.costUsd, month.costUsd, graph.codeSettings.value.monthlyUsd, code.requests); Part("Agentes", mine.costUsd, month.costUsd, graph.agentSettings.value.monthlyUsd, mine.requests)
                    Hint("Son partes del total del mes, no gastos aparte.")
                } }
                item { NexusCard { Text("Sin gastar", fontWeight = FontWeight.Bold); Fact("Respuestas sin tokens este mes", "$free"); Fact("Respuestas guardadas en caché", "$cached") } }
                item { NexusCard { Text("Saldo en OpenUncensored", fontWeight = FontWeight.Bold); balance?.let { Hint(it) }
                    OutlinedButton(onClick = { scope.launch { balance = "Consultando…"; balance = runCatching { graph.client.remainingUsd()?.let { "Quedan ${AiEngine.usd(it)}" } ?: "El proveedor no informó el saldo" }.getOrElse { it.message } } }) { Text("Consultar (no gasta tokens)") } } }
            }
            1 -> {
                if (models.isEmpty()) item { Hint("Todavía no hay consumo este mes.") }
                items(models, key = { it.model }) { m -> NexusCard { Text(ModelNames.short(m.model), fontWeight = FontWeight.Bold); if (ModelNames.short(m.model) != m.model) Text(m.model, style = MaterialTheme.typography.bodySmall, color = Neutral); Bar(m.costUsd, month.costUsd); Hint("${AiEngine.exact(m.costUsd)} · ${m.tokens} tokens · ${queries(m.requests)}") } }
            }
            else -> {
                item { NexusCard(highlight = s.saver) { SwitchRow("Ahorro extremo", "Usa siempre el modelo más barato que sirva, envía menos contexto, pide respuestas cortas y lee la pantalla en el teléfono antes que con visión", s.saver) { v -> graph.settings.update { it.copy(saver = v) } } } }
                item { NexusCard {
                    Text("Límites de gasto (US$)", fontWeight = FontWeight.Bold)
                    val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlinedTextField(daily, { daily = it }, Modifier.weight(1f), label = { Text("Diario") }, singleLine = true, keyboardOptions = number); OutlinedTextField(monthly, { monthly = it }, Modifier.weight(1f), label = { Text("Mensual") }, singleLine = true, keyboardOptions = number) }
                    val d = amount(daily); val m = amount(monthly)
                    Button(enabled = d != null && m != null && (d != s.dailyUsd || m != s.monthlyUsd), onClick = { graph.settings.update { it.copy(dailyUsd = d!!, monthlyUsd = m!!) } }) { Text("Guardar límites") }
                    Hint("Antes de cada consulta se calcula su coste máximo. Si pudiera pasar el límite, no se envía. Como respaldo, fija también un límite en tu cuenta de OpenUncensored.")
                } }
                item { NexusCard { Text("Límites de cada parte, al mes", fontWeight = FontWeight.Bold); Fact("Radar", AiEngine.usd(graph.radarSettings.value.monthlyUsd)); Fact("Code", AiEngine.usd(graph.codeSettings.value.monthlyUsd)); Fact("Agentes", AiEngine.usd(graph.agentSettings.value.monthlyUsd)); Fact("Chat, tareas e informes", null, "Sin límite propio: usa el general"); Hint("Están dentro del límite general. Se cambian en los ajustes de cada una.") } }
            }
        }
    }
}

private fun amount(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10_000.0 }

/** Con importes reales: por debajo del 1 % se ve una marca mínima, nunca cero. */
@Composable
private fun Bar(part: Double, total: Double, color: androidx.compose.ui.graphics.Color = Accent) = Canvas(Modifier.fillMaxWidth().height(8.dp)) {
    val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2); drawRoundRect(PanelHigh, cornerRadius = r)
    if (part > 0 && total > 0) drawRoundRect(color, size = size.copy(width = (size.width * (part / total).coerceAtMost(1.0).toFloat()).coerceAtLeast(3.dp.toPx())), cornerRadius = r)
}

@Composable
private fun Part(name: String, cost: Double, total: Double, limit: Double?, requests: Int) = Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row { Text(name, Modifier.weight(1f)); Text(AiEngine.exact(cost), fontWeight = FontWeight.Bold) }
    Bar(cost, total); Hint(queries(requests) + (limit?.let { " · tope ${AiEngine.usd(it)}" } ?: ""))
}

@Composable
private fun Meter(title: String, u: UsageTotal, limit: Double) {
    val part = if (limit > 0) u.costUsd / limit else 1.0
    Text(title, color = Mist); Text(AiEngine.exact(u.costUsd), style = MaterialTheme.typography.headlineMedium)
    if (limit > 0) { Bar(u.costUsd, limit, if (part > 0.85) Warn else Accent); Hint("Límite: ${AiEngine.usd(limit)} · ${percent(part)} usado" + if (part > 0.85) ". Cerca del tope" else "") } else Hint("Límite en cero: no se envía ninguna consulta de pago", Warn)
    Hint("${u.promptTokens} tokens leídos · ${u.completionTokens} escritos · ${queries(u.requests)}")
}
private fun percent(p: Double) = if (p <= 0) "0 %" else if (p < 0.0001) "menos de 0,01 %" else "%.${if (p < 0.01) 2 else if (p < 0.1) 1 else 0}f %%".format(java.util.Locale("es", "ES"), p * 100)

private fun queries(n: Number) = if (n.toLong() == 1L) "1 consulta" else "$n consultas"
