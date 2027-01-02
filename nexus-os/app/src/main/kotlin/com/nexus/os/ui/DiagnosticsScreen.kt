package com.nexus.os.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.diagnostics.Check
import com.nexus.os.diagnostics.Diagnostics
import com.nexus.os.diagnostics.Level
import com.nexus.os.diagnostics.Outcome
import com.nexus.os.terminal.Termux
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate


@Composable
fun DiagnosticsScreen(graph: AppGraph) {
    val context = LocalContext.current
    val d = graph.diagnostics
    val results by d.results.collectAsStateWithLifecycle()
    val busy = results.values.any { it.level == Level.RUNNING }
    val automatic = Diagnostics.AUTOMATIC
    val good = automatic.count { results[it]?.level == Level.OK }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            NexusCard(highlight = true) {
                Text("Pruebas reales en este teléfono")
                Hint("NEXUS abrirá los ajustes de Android y el navegador un momento, y volverá solo. No envía tu pantalla a ningún sitio.")
                if (results.isNotEmpty()) Text("$good de ${automatic.size} automáticas correctas", color = Accent)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (busy) Button(onClick = d::cancel) { Text("Cancelar") } else Button(onClick = { d.start(automatic) }) { Text("Probar todo") }
                    if (results.isNotEmpty() && !busy) OutlinedButton(onClick = {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, d.report()), "Compartir informe"))
                    }) { Text("Compartir informe") }
                }
            }
        }
        section("Automáticas, sin gasto", automatic, results, busy, d)
        section("Con tu clave · gastan unos céntimos como mucho", Diagnostics.WITH_AI, results, busy, d)
        section("Con tu ayuda", listOf(Check.LISTEN, Check.HEAR), results, busy, d)
        item { TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("Abrir información de la aplicación") } }
    }
}

private fun LazyListScope.section(title: String, checks: List<Check>, results: Map<Check, Outcome>, busy: Boolean, d: Diagnostics) {
    item(title) { SectionTitle(title) }
    items(checks, key = { it.name }) { c -> CheckCard(c, results[c], busy, d) }
}

@Composable
private fun CheckCard(c: Check, r: Outcome?, busy: Boolean, d: Diagnostics) = NexusCard(Modifier.animateContentSize()) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when (r?.level) {
            Level.RUNNING -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            else -> Text(r?.level?.mark ?: "–", Modifier.size(22.dp), style = MaterialTheme.typography.titleLarge, color = when (r?.level) { Level.OK -> Accent; Level.WARN -> Amber; Level.FAIL -> Alert; else -> Mist })
        }
        Column(Modifier.weight(1f)) { Text(c.title); if (r == null) Hint(c.about) }
        TextButton(enabled = !busy, onClick = { d.start(listOf(c)) }) { Text(if (r == null) "Probar" else "Repetir") }
    }
    if (c == Check.LISTEN && (r == null || r.level == Level.RUNNING)) Text("«${Diagnostics.PHRASE}»", color = Accent)
    r?.let { Hint(it.detail) }
    if (c == Check.TERMUX && r != null && Termux.FIX in r.detail) { val context = LocalContext.current; OutlinedButton(onClick = { copy(context, Termux.FIX); context.packageManager.getLaunchIntentForPackage(Termux.PACKAGE)?.let(context::startActivity) }) { Text("Copiar y abrir Termux") } }
    if (c == Check.HEAR && r?.level == Level.WARN) Row { TextButton(onClick = { d.heard(true) }) { Text("Sí, se escucha") }; TextButton(onClick = { d.heard(false) }) { Text("No") } }
}

@Composable
fun BackupScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    fun work(block: suspend () -> String) { scope.launch { message = "Trabajando…"; message = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "No se pudo completar" } } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let { work { graph.backup.export(it) } } }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { work { graph.backup.import(it) } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            NexusCard {
                Text("Guardar")
                Hint("Recuerdos, conversaciones, rutinas, habilidades, recordatorios y ajustes. Tu clave de OpenUncensored no se incluye. El archivo no va cifrado: guárdalo en un lugar privado.")
                Button(onClick = { save.launch("nexus-copia-${LocalDate.now()}.json") }) { Text("Crear copia") }
            }
        }
        item {
            NexusCard {
                Text("Recuperar")
                Hint("Añade lo que falte sin borrar lo que ya tienes.")
                Button(onClick = { load.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) { Text("Elegir archivo") }
            }
        }
        message?.let { item { Text(it) } }
    }
}
