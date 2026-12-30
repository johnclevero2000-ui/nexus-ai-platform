package com.nexus.os.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.AppGraph
import com.nexus.os.ai.AiEngine
import com.nexus.os.core.radar.gb
import com.nexus.os.visual.Picture
import com.nexus.os.visual.VisualPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Asistente visual: leer, traducir o preguntar sobre una foto. Nada sale del teléfono sin confirmarlo. */
@Composable
fun VisualScreen(graph: AppGraph) {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    var picture by remember { mutableStateOf<Picture?>(null) }; var result by remember { mutableStateOf("") }; var busy by remember { mutableStateOf("") }; var question by remember { mutableStateOf("") }; var plan by remember { mutableStateOf<VisualPlan?>(null) }; var shot by remember { mutableStateOf<Uri?>(null) }
    val voice by graph.listener.flow.collectAsStateWithLifecycle()
    fun work(what: String, f: suspend () -> Unit) { if (busy.isEmpty()) { busy = what; scope.launch { try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { result = e.message ?: "No se pudo completar" } finally { busy = "" } } } }
    fun open(uri: Uri?) { if (uri != null) work("Leyendo la imagen en el teléfono…") { result = ""; picture = graph.visual.open(uri) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { open(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) open(shot) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard {
            Hint("Elige una imagen o haz una foto con tu cámara. NEXUS no pide permiso de cámara ni guarda la foto.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = busy.isEmpty(), onClick = { shot = graph.visual.target(); runCatching { camera.launch(shot!!) }.onFailure { result = "No encontré una aplicación de cámara" } }) { Text("Hacer foto") }; OutlinedButton(enabled = busy.isEmpty(), onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Elegir imagen") } }
            if (busy.isNotEmpty()) { LinearProgressIndicator(Modifier.fillMaxWidth()); Hint(busy, Turquoise) }
        } }
        picture?.let { p ->
            item { Image(p.bitmap.asImageBitmap(), "Imagen elegida", Modifier.fillMaxWidth().heightIn(max = 260.dp)) }
            item { NexusCard {
                Text("Gratis, en el teléfono")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = busy.isEmpty(), onClick = { result = p.text.ifBlank { "No encontré texto en la imagen." } }) { Text("Leer texto") }; OutlinedButton(enabled = busy.isEmpty() && p.text.isNotBlank(), onClick = { work("Traduciendo en el teléfono…") { result = graph.visual.translate(p.text) } }) { Text("Traducir al español") } }
                Text("Con la IA, pidiéndote permiso antes")
                OutlinedTextField(question, { question = it }, Modifier.fillMaxWidth(), label = { Text("Tu pregunta") }, placeholder = { Text("¿Qué es esto? ¿Cómo se usa?") }, maxLines = 3)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextButton(onClick = { if (voice.listening) graph.listener.stop() else graph.listener.start { question = it } }) { Text(if (voice.listening) voice.partial.ifEmpty { "Escuchando…" } else "Dictar") }; OutlinedButton(enabled = busy.isEmpty(), onClick = { work("Calculando el coste…") { plan = graph.visual.plan(p, question, image = true) } }) { Text(if (question.isBlank()) "Describir" else "Preguntar") } }
                if (p.text.length > 80) OutlinedButton(enabled = busy.isEmpty() && question.isNotBlank(), onClick = { work("Calculando el coste…") { plan = graph.visual.plan(p, question, image = false) } }) { Text("Preguntar solo con el texto (más barato)") }
                voice.error?.let { Hint(it, Alert) }
            } }
        }
        if (result.isNotEmpty()) item { NexusCard(highlight = true) { SelectionContainer { Text(result) }; Row { TextButton(onClick = { copy(context, result) }) { Text("Copiar") }; TextButton(onClick = { graph.speaker.speak(result) }) { Text("Escuchar") }; TextButton(onClick = { graph.speaker.stop() }) { Text("Callar") } } } }
    }
    plan?.let { a -> AlertDialog(onDismissRequest = { plan = null }, title = { Text(if (a.image) "Enviar la imagen" else "Enviar el texto") },
        text = { Text((if (a.image) "Se enviará una copia reducida (${gb(a.bytes.toLong())}), sin ubicación ni datos ocultos, a OpenUncensored." else "Se enviará solo el texto leído, sin la imagen, a OpenUncensored.") + "\n\nCoste máximo: ${AiEngine.usd(a.estimate.worstUsd)}\nModelo: ${a.estimate.model}\n\nNo envíes documentos de identidad, tarjetas ni contraseñas.") },
        confirmButton = { Button(onClick = { plan = null; work("Preguntando a la IA…") { result = graph.visual.ask(a).let { it.text + "\n\n(${if (it.fromCache) "Sin gasto" else "Costó ${AiEngine.usd(it.costUsd)}"})" } } }) { Text("Enviar") } }, dismissButton = { TextButton(onClick = { plan = null }) { Text("Cancelar") } }) }
}
