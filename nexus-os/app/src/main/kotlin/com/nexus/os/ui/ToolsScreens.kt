package com.nexus.os.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.nexus.os.AppGraph
import com.nexus.os.core.terminal.CommandReviewer
import com.nexus.os.core.terminal.Review
import com.nexus.os.core.terminal.Risk
import com.nexus.os.files.FileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun FilesScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf(listOf<FileItem>()) }
    var items by remember { mutableStateOf(listOf<FileItem>()) }
    var version by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<FileItem, String>?>(null) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    var deleting by remember { mutableStateOf<FileItem?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? -> if (uri != null) { runCatching { graph.files.authorize(uri) }.onFailure { message = it.message }; version++ } }

    fun run(block: suspend () -> Unit) { scope.launch { message = null; try { block(); version++ } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message ?: "No se pudo completar" } } }
    LaunchedEffect(path, version) {
        try { items = path.lastOrNull()?.let { graph.files.list(it.uri) } ?: graph.files.folders() }
        catch (e: CancellationException) { throw e } catch (e: Exception) { items = emptyList(); message = e.message }
    }
    BackHandler(enabled = path.isNotEmpty()) { path = path.dropLast(1) }

    editing?.let { (file, text) -> TextEditor(file.name, text, { editing = null }) { new -> run { graph.files.writeText(file.uri, new); editing = null } }; return }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            val here = path.lastOrNull()
            if (here == null) {
                Hint("NEXUS solo ve las carpetas que elijas aquí.")
                Spacer(Modifier.height(10.dp))
                Button(onClick = { pick.launch(null) }) { Text("Autorizar una carpeta") }
            } else {
                Hint(path.joinToString(" / ") { it.name })
                Row {
                    TextButton(onClick = { path = path.dropLast(1) }) { Text("Subir") }
                    TextButton(onClick = { naming = Naming("Nuevo archivo de texto", "nota.txt") { n -> run { graph.files.createText(here.uri, n) } } }) { Text("Nuevo archivo") }
                    TextButton(onClick = { naming = Naming("Nueva carpeta", "") { n -> run { graph.files.createFolder(here.uri, n) } } }) { Text("Nueva carpeta") }
                }
            }
            message?.let { Hint(it, Alert) }
        }
        if (items.isEmpty() && path.isNotEmpty()) item { Hint("La carpeta está vacía.") }
        items(items, key = { it.uri.toString() }) { f ->
            Row(Modifier.fillMaxWidth().clickable { if (f.folder) path = path + f else run { editing = f to graph.files.readText(f.uri) } }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(if (f.folder) Icons.Rounded.Folder else Icons.Rounded.Description, null, tint = if (f.folder) Accent else Mist)
                Column(Modifier.weight(1f)) { Text(f.name); if (!f.folder) Hint(size(f.size)) }
                if (path.isEmpty()) TextButton(onClick = { run { graph.files.revoke(f.uri) } }) { Text("Quitar acceso") }
                else {
                    IconButton(onClick = { naming = Naming("Cambiar nombre", f.name) { n -> run { graph.files.rename(f.uri, n) } } }) { Icon(Icons.Rounded.DriveFileRenameOutline, "Cambiar nombre", tint = Mist) }
                    IconButton(onClick = { deleting = f }) { Icon(Icons.Rounded.Delete, "Borrar", tint = Mist) }
                }
            }
        }
    }
    naming?.let { n ->
        var name by remember(n) { mutableStateOf(n.initial) }
        AlertDialog(onDismissRequest = { naming = null }, title = { Text(n.title) }, text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { naming = null; n.action(name) }) { Text("Aceptar") } }, dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancelar") } })
    }
    deleting?.let { f -> ConfirmDialog("Borrar ${f.name}", if (f.folder) "Se borrará la carpeta con todo su contenido. No se puede deshacer." else "El archivo no se puede recuperar.", "Borrar", { deleting = null }) { run { graph.files.delete(f.uri) } } }
}

private class Naming(val title: String, val initial: String, val action: (String) -> Unit)
private fun size(b: Long) = when { b < 1024 -> "$b B"; b < 1024 * 1024 -> "${b / 1024} KB"; else -> "%.1f MB".format(b / 1048576.0) }

@Composable
private fun TextEditor(name: String, initial: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    var leaving by remember { mutableStateOf(false) }
    val close = { if (text == initial) onClose() else leaving = true }
    BackHandler { close() }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(name, Modifier.weight(1f)); TextButton(onClick = close) { Text("Cerrar") }; Button(enabled = text != initial, onClick = { onSave(text) }) { Text("Guardar") } }
        OutlinedTextField(text, { text = it }, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
    }
    if (leaving) ConfirmDialog("Salir sin guardar", "Perderás los cambios de $name.", "Salir", { leaving = false }, onClose)
}

@Composable
fun TerminalScreen(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    var goal by remember { mutableStateOf("") }
    var line by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("~") }
    var output by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf<Review.Accepted?>(null) }
    val review = remember(line) { if (line.isBlank()) null else CommandReviewer.review(line) }

    fun work(label: String, block: suspend () -> Unit) { busy = label; scope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { output = e.message ?: "Falló" } finally { busy = null } } }
    fun execute(r: Review.Accepted) = work("Ejecutando en Termux…") { val t = graph.termux.run(r, folder); output = (t.exitCode?.let { if (it == 0) "Terminó bien\n\n" else "Terminó con error $it\n\n" } ?: "") + t.output }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            if (!graph.termux.installed()) NexusCard(highlight = true) { Text("Termux no está instalado"); Hint("Instálalo desde F-Droid o su página de GitHub (la versión de Play Store no siempre admite esta función). Los pasos están en el manual de instalación.") }
            else if (!graph.termux.permitted()) NexusCard(highlight = true) { Text("Falta el permiso"); Hint("Actívalo en Ajustes → Permisos → Usar Termux, y permite en Termux las órdenes de otras aplicaciones: Diagnóstico → Termux te da la línea que hay que pegar.") }
        }
        item {
            NexusCard {
                Text("Pedir una orden a la IA")
                OutlinedTextField(goal, { goal = it }, Modifier.fillMaxWidth(), placeholder = { Text("Ver los últimos cambios del repositorio") })
                Button(enabled = goal.isNotBlank() && busy == null, onClick = { work("Preparando la orden…") { line = graph.proposer.propose(goal) } }) { Text("Preparar") }
            }
        }
        item {
            NexusCard {
                Text("Revisar y ejecutar")
                val mono = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)
                OutlinedTextField(line, { line = it }, Modifier.fillMaxWidth(), label = { Text("Orden") }, textStyle = mono, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                OutlinedTextField(folder, { folder = it }, Modifier.fillMaxWidth(), label = { Text("Carpeta de trabajo") }, textStyle = mono, singleLine = true)
                when (review) {
                    is Review.Rejected -> Hint("No se puede ejecutar: ${review.reason}", Alert)
                    is Review.Accepted -> {
                        Hint("Riesgo ${review.risk.label.lowercase()}: ${review.explanation}", if (review.risk == Risk.HIGH) Alert else Accent)
                        Button(enabled = busy == null && graph.termux.installed() && graph.termux.permitted(), onClick = { if (review.risk == Risk.HIGH) confirming = review else execute(review) }) { Text("Ejecutar") }
                    }
                    null -> Hint("Nada se ejecuta hasta que pulses Ejecutar.")
                }
                busy?.let { Hint(it) }
            }
        }
        output?.let { item { NexusCard { SelectionContainer { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } } } }
    }
    confirming?.let { r -> ConfirmDialog("Orden de riesgo alto", "${(listOf(r.program) + r.args).joinToString(" ")}\n\n${r.explanation}.", "Ejecutar", { confirming = null }) { execute(r) } }
}
