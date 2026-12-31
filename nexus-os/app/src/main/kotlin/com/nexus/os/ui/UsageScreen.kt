package com.nexus.os.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
fun UsageScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val zero = UsageTotal(0.0, 0, 0, 0)
    val today by remember { graph.dao.usageSince(AiEngine.startOfDay()) }.collectAsStateWithLifecycle(zero)
    val month by remember { graph.dao.usageSince(AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero)
    val models by remember { graph.dao.usageByModel(AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(emptyList())
    val cached by remember { graph.dao.cacheSize() }.collectAsStateWithLifecycle(0)
    val free by remember { graph.dao.freeAnswersSince(AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(0)
    val s by graph.settings.flow.collectAsStateWithLifecycle()
    var daily by remember { mutableStateOf(s.dailyUsd.toString()) }
    var monthly by remember { mutableStateOf(s.monthlyUsd.toString()) }
    var balance by remember { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Meter("Hoy", today, s.dailyUsd) }
        item { Meter("Este mes", month, s.monthlyUsd) }
        item {
            NexusCard(highlight = s.saver) {
                SwitchRow("Ahorro extremo", "Usa siempre el modelo más barato que sirva, envía menos contexto, pide respuestas cortas y lee la pantalla en el teléfono antes que con visión", s.saver) { v -> graph.settings.update { it.copy(saver = v) } }
                Hint("Respuestas sin gastar tokens este mes: $free")
            }
        }
        item {
            NexusCard {
                Text("Límites de gasto (US$)")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    OutlinedTextField(daily, { daily = it }, Modifier.weight(1f), label = { Text("Diario") }, singleLine = true, keyboardOptions = number)
                    OutlinedTextField(monthly, { monthly = it }, Modifier.weight(1f), label = { Text("Mensual") }, singleLine = true, keyboardOptions = number)
                }
                val d = amount(daily); val m = amount(monthly)
                Button(enabled = d != null && m != null && (d != s.dailyUsd || m != s.monthlyUsd), onClick = { graph.settings.update { it.copy(dailyUsd = d!!, monthlyUsd = m!!) } }) { Text("Guardar límites") }
                Hint("Antes de cada consulta se calcula su coste máximo. Si pudiera pasar el límite, no se envía. Como respaldo, fija también un límite en tu cuenta de OpenUncensored.")
            }
        }
        item {
            NexusCard {
                Text("Saldo en OpenUncensored")
                balance?.let { Hint(it) }
                TextButton(onClick = { scope.launch { balance = "Consultando…"; balance = runCatching { graph.client.remainingUsd()?.let { "Quedan ${AiEngine.usd(it)}" } ?: "El proveedor no informó el saldo" }.getOrElse { it.message } } }) { Text("Consultar (no gasta tokens)") }
            }
        }
        item {
            val radar by remember { graph.dao.usageOf(com.nexus.os.radar.RadarSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero)
            NexusCard { Text("De eso, el Radar"); Hint("${AiEngine.usd(radar.costUsd)} de ${AiEngine.usd(graph.radarSettings.value.monthlyUsd)} · ${radar.requests} análisis. Buscar, medir y avisar no gasta.") }
        }
        item {
            val code by remember { graph.dao.usageOf(com.nexus.os.code.CodeSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero)
            NexusCard { Text("De eso, CODE"); Hint("${AiEngine.usd(code.costUsd)} de ${AiEngine.usd(graph.codeSettings.value.monthlyUsd)} · ${code.requests} consultas. Editar, buscar, comparar y compilar no gasta tokens.") }
        }
        item {
            val mine by remember { graph.dao.usageOf(com.nexus.os.agents.AgentSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero); val review by remember { graph.agents.dao.toReview() }.collectAsStateWithLifecycle(emptyList())
            NexusCard { Text("De eso, AGENTS"); Hint("${AiEngine.usd(mine.costUsd)} de ${AiEngine.usd(graph.agentSettings.value.monthlyUsd)} · ${mine.requests} consultas. Elegir especialista no gasta."); if (review.isNotEmpty()) Hint("${review.size} por revisar: hasta ${AiEngine.usd(review.sumOf { it.maxMicros } / 1e6)} reservados. Se cierran en NEXUS AGENTS → Ajustes.", Alert) }
        }
        item { SectionTitle("Por modelo, este mes") }
        if (models.isEmpty()) item { Hint("Todavía no hay consumo.") }
        items(models, key = { it.model }) { m -> NexusCard { Text(m.model); Hint("${AiEngine.usd(m.costUsd)} · ${m.tokens} tokens · ${m.requests} consultas") } }
        item { Hint("Respuestas en caché: $cached") }
    }
}

private fun amount(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10_000.0 }

@Composable
private fun Meter(title: String, u: UsageTotal, limit: Double) = NexusCard {
    val part = if (limit > 0) (u.costUsd / limit).coerceIn(0.0, 1.0).toFloat() else 1f
    Text(title, color = Mist)
    Text(AiEngine.usd(u.costUsd), style = MaterialTheme.typography.headlineMedium)
    LinearProgressIndicator({ part }, Modifier.fillMaxWidth().height(8.dp), color = if (part > 0.85f) Alert else Turquoise, trackColor = PanelHigh)
    Column { Hint("Límite: ${AiEngine.usd(limit)}"); Hint("${u.promptTokens} tokens leídos · ${u.completionTokens} escritos · ${u.requests} consultas") }
}
