package com.nexus.os.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexus.os.ai.AiEngine
import com.nexus.os.code.CodeEngine
import com.nexus.os.code.CodeSection
import com.nexus.os.code.CodeSettings
import com.nexus.os.code.permissionMap
import com.nexus.os.code.with
import com.nexus.os.core.code.ArtifactInfo
import com.nexus.os.core.code.Cloud
import com.nexus.os.core.code.CodeException
import com.nexus.os.core.code.CodeMode
import com.nexus.os.core.code.FileChange
import com.nexus.os.core.code.GitHub
import com.nexus.os.core.code.ModelProfile
import com.nexus.os.core.code.ModelProfiles
import com.nexus.os.core.code.Permission
import com.nexus.os.core.code.Publishing
import com.nexus.os.core.code.RepoInfo
import com.nexus.os.core.code.SafeZip
import com.nexus.os.core.code.ToolKind
import com.nexus.os.core.code.Workspace
import com.nexus.os.core.code.ZipLimits
import com.nexus.os.core.radar.License
import com.nexus.os.core.util.clip
import com.nexus.os.data.CodeProject
import com.nexus.os.data.CodeRun
import com.nexus.os.data.UsageTotal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.File

private val Amber3 = Color(0xFFFFC66D)
/** El código de NEXUS OS. Se puede cambiar por el de otra persona que lo haya copiado. */
private const val OWN = "johnclevero2000-ui/nexus-ai-platform"

// --- GitHub ---

@Composable
internal fun GitHubPane(ui: CodeUi, p: CodeProject?, s: CodeSettings) {
    val gh = ui.engine.github; var connected by remember { mutableStateOf(ui.graph.secrets.hasCodeToken()) }; var found by remember { mutableStateOf<RepoInfo?>(null) }; var branches by remember { mutableStateOf(emptyList<String>()) }; var branch by remember { mutableStateOf("") }; var mine by remember { mutableStateOf<List<RepoInfo>?>(null) }; var view by remember { mutableStateOf<Pair<String, List<Pair<String, String>>>?>(null) }; var conflict by remember { mutableStateOf<List<String>?>(null) }; var pull by remember { mutableStateOf(false) }; var license by remember { mutableStateOf<Pair<String, String>?>(null) }; var creating by remember { mutableStateOf(false) }; val context = LocalContext.current
    fun look(name: String) = ui.work("Consultando GitHub…") { val r = gh.repo(name); val b = gh.branches(r.name).map { it.first }; found = r; branches = b; branch = r.branch }
    LaunchedEffect(ui.repo) { if (ui.repo.isNotEmpty() && found?.name != ui.repo) look(ui.repo) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (p != null && p.repo.isNotEmpty()) item { val st = rememberStatus(ui, p)
            NexusCard(highlight = true) { Text(p.repo, fontWeight = FontWeight.Bold); Fact("Propietario", p.repo.substringBefore('/')); Fact("Rama", p.branch); Fact("Commit actual", p.baseCommit.take(7)); Fact("Cambios sin publicar", st?.all?.size?.toString() ?: "…"); if (p.license.isNotEmpty()) Fact("Licencia", p.license)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { ui.work("Sincronizando…") { val (_, n, c) = ui.engine.sync(p); if (c.isNotEmpty()) conflict = c else ui.say(if (n == 0) "Ya está al día" else "$n archivos actualizados") } }) { Text("Sincronizar") }
                    OutlinedButton(enabled = st?.clean == false, onClick = { ui.section = CodeSection.CHANGES }) { Text("Publicar cambios") }; OutlinedButton(enabled = connected && p.branch != p.baseBranch, onClick = { pull = true }) { Text("Crear pull request") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fun list(t: String, f: suspend () -> List<Pair<String, String>>) = ui.work("Consultando…") { view = t to f() }
                    OutlinedButton(onClick = { list("Commits") { gh.commits(p.repo, p.branch).map { "${it.sha.take(7)} ${it.message.lineSequence().first().clip(90)}" to "${it.author} · ${it.date.take(10)}" } } }) { Text("Commits") }; OutlinedButton(onClick = { list("Ramas") { gh.branches(p.repo).map { it.first to it.second.take(7) } } }) { Text("Ramas") }
                    OutlinedButton(onClick = { list("Issues") { gh.issues(p.repo).map { "#${it.number} ${it.title}" to (if (it.pull) "Pull request" else it.body.clip(200)) } } }) { Text("Issues") }; OutlinedButton(onClick = { list("Releases") { gh.releases(p.repo).map { it.tag to it.name + it.assets.joinToString("") { a -> "\n${a.first}" } } } }) { Text("Releases") }; OutlinedButton(onClick = { ui.section = CodeSection.BUILDS }) { Text("Actions") }
                } } }
        if (p != null && p.repo.isEmpty() && connected) item { NexusCard { Text("${p.name} solo está en este teléfono"); OutlinedButton(onClick = { creating = true }) { Text("Crear un repositorio privado para él") } } }
        item { NexusCard { Text("Abrir un repositorio", fontWeight = FontWeight.SemiBold); OutlinedTextField(ui.repo, { ui.repo = it }, Modifier.fillMaxWidth(), placeholder = { Text("usuario/proyecto o su dirección") }, singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = ui.repo.isNotBlank() && ui.busy.isEmpty(), onClick = { look(ui.repo) }) { Text("Consultar") }; if (connected) OutlinedButton(onClick = { ui.work("Consultando…") { mine = gh.mine() } }) { Text("Mis repositorios") } }
            mine?.let { l -> if (l.isEmpty()) Hint("Tu permiso no incluye ningún repositorio."); l.take(40).forEach { r -> Text(r.name + if (r.private) "  · privado" else "", Modifier.fillMaxWidth().clickable { ui.repo = r.name; mine = null; look(r.name) }.padding(vertical = 8.dp)) } }
            found?.let { r -> Text(r.name, color = Turquoise, fontWeight = FontWeight.SemiBold); if (r.about.isNotEmpty()) Hint(r.about); Fact("Licencia", r.license.ifEmpty { null }, "No declara ninguna: no reutilices su código"); Fact("Tamaño", "${r.sizeKb / 1024} MB"); Fact("Permiso para publicar", if (r.push) "sí" else "no: solo lectura")
                Chips { branches.take(20).forEach { b -> FilterChip(branch == b, { branch = b }, { Text(b) }) } }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = ui.busy.isEmpty(), onClick = { ui.work("Descargando ${r.name}…") { val (n, z) = ui.engine.import(r.name, branch); ui.repo = ""; found = null; ui.say("${z.files} archivos importados de ${n.repo}" + if (n.external) ". Es de otra persona: nada se ejecuta sin preguntarte" else ""); ui.section = CodeSection.HOME } }) { Text("Importar") }; OutlinedButton(onClick = { ui.work("Leyendo la licencia…") { license = try { gh.license(r.name) } catch (e: com.nexus.os.core.code.GitHubException) { if (e.status == 404) "Sin licencia" to "El proyecto no declara licencia. Puedes leerlo, pero no hay permiso para copiar su código." else throw e } } }) { Text("Revisar licencia") } } } } }
        item { Account(ui, s, connected) { connected = it } }
    }
    view?.let { (t, l) -> AlertDialog(onDismissRequest = { view = null }, title = { Text(t) }, text = { if (l.isEmpty()) Hint("Nada por aquí.") else LazyColumn(Modifier.heightIn(max = 460.dp)) { items(l) { (a, b) -> Column(Modifier.padding(vertical = 6.dp)) { Text(a); if (b.isNotEmpty()) Hint(b) } } } }, confirmButton = { TextButton(onClick = { view = null }) { Text("Cerrar") } }) }
    license?.let { (id, t) -> AlertDialog(onDismissRequest = { license = null }, title = { Text(id) }, text = { LazyColumn(Modifier.heightIn(max = 460.dp)) { item { Text(License.of(id.takeIf { it != "Sin licencia" }.orEmpty()).advice, color = Turquoise) }; item { Text(t.take(12_000), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) } } }, confirmButton = { TextButton(onClick = { license = null }) { Text("Cerrar") } }) }
    if (creating && p != null) AskText("Nuevo repositorio privado", com.nexus.os.core.code.Templates.slug(p.name), { creating = false }, "Se crea en tu cuenta. Tus archivos se publican después, cuando pulses Publicar.") { n -> ui.work("Creando en GitHub…") { val q = ui.engine.createRepo(p, n, true); ui.say("Creado ${q.repo}. Revisa los cambios y publícalos") } }
    if (pull && p != null) { var t by remember { mutableStateOf("Cambios de ${p.branch}") }; AlertDialog(onDismissRequest = { pull = false }, title = { Text("Crear pull request") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Fact("Repositorio", p.repo); Fact("Desde", p.branch); Fact("Hacia", p.baseBranch); OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), label = { Text("Título") }); Hint("NEXUS no lo fusiona: eso lo decides tú en GitHub.") } }, confirmButton = { TextButton(enabled = t.isNotBlank(), onClick = { pull = false; ui.work("Creando…") { val (n, url) = ui.engine.pull(p, t, ""); ui.say("Pull request #$n creado: $url") } }) { Text("Crear") } }, dismissButton = { TextButton(onClick = { pull = false }) { Text("Cancelar") } }) }
    conflict?.let { c -> if (p != null) AlertDialog(onDismissRequest = { conflict = null }, title = { Text("Cambiaron en los dos lados") }, text = { Column { Hint("Todavía no se tocó nada. ¿Con cuál te quedas en estos archivos?"); c.take(12).forEach { Text("• $it") } } }, confirmButton = { TextButton(onClick = { val l = c; conflict = null; ui.work("Sincronizando…") { ui.engine.sync(p, l.associateWith { true }); ui.say("Al día. Tus versiones quedan como cambios por publicar") } }) { Text("Con los míos") } }, dismissButton = { TextButton(onClick = { val l = c; conflict = null; ui.work("Sincronizando…") { ui.engine.sync(p, l.associateWith { false }); ui.say("Al día con GitHub. Lo tuyo quedó en Historial") } }) { Text("Con los de GitHub") } }) }
}

@Composable
private fun Account(ui: CodeUi, s: CodeSettings, connected: Boolean, change: (Boolean) -> Unit) {
    var token by remember { mutableStateOf("") }; var app by remember { mutableStateOf(s.githubApp) }; var code by remember { mutableStateOf<com.nexus.os.core.code.DeviceCode?>(null) }; val context = LocalContext.current; val gh = ui.engine.github
    code?.let { c -> LaunchedEffect(c) { val end = System.currentTimeMillis() + c.expires * 1000L; try { while (System.currentTimeMillis() < end) { delay(c.interval * 1000L); val t = gh.pollDevice(s.githubApp, c) ?: continue; ui.graph.secrets.setCodeToken(t); change(true); ui.say("Conectado como ${gh.me()}"); break } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { ui.message = e.message; ui.bad = true }; code = null } }
    NexusCard { Text("Tu cuenta de GitHub", fontWeight = FontWeight.SemiBold)
        if (connected) { Hint("Conectada. El permiso está cifrado en este teléfono y solo se usa en CODE.", Turquoise); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick = { ui.work("Comprobando…") { val u = gh.me(); val r = gh.mine(); ui.say("Conectado como $u. ${r.size} repositorios autorizados" + (if (r.isEmpty()) "" else ", ${r.count { it.push }} con permiso para publicar")) } }) { Text("Comprobar") }; OutlinedButton(onClick = { ui.graph.secrets.setCodeToken(null); change(false); ui.say("Permiso borrado del teléfono. Para anularlo del todo, bórralo también en GitHub") }) { Text("Desconectar", color = Alert) } }; return@NexusCard }
        Hint("Sin cuenta puedes abrir proyectos públicos. Para publicar o ver los privados, crea un permiso solo para los repositorios que elijas.")
        Hint("En GitHub: Settings → Developer settings → Fine-grained tokens. Elige «Only select repositories» y estos permisos: Contents, Pull requests y Workflows en lectura y escritura; Actions en lectura y escritura si quieres compilar.")
        OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/personal-access-tokens/new"))) } }) { Text("Abrir GitHub") }
        OutlinedTextField(token, { token = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Pega aquí el permiso") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
        Button(enabled = Regex("^(github_pat_|gho_|ghu_|ghp_)\\w{20,}$").matches(token), onClick = { val t = token; token = ""; ui.work("Comprobando con GitHub…") { ui.graph.secrets.setCodeToken(t); try { ui.say("Conectado como ${gh.me()}"); change(true) } catch (e: Exception) { ui.graph.secrets.setCodeToken(null); throw e } } }) { Text("Conectar") }
        Hint("Si tienes una GitHub App propia con «Device flow», también puedes conectar sin copiar permisos:"); OutlinedTextField(app, { app = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Client ID de tu GitHub App (opcional)") }, singleLine = true)
        if (code == null) OutlinedButton(enabled = app.length > 9 && ui.busy.isEmpty(), onClick = { ui.graph.codeSettings.update { it.copy(githubApp = app) }; ui.work("Pidiendo un código…") { code = gh.startDevice(app) } }) { Text("Conectar con código") } else { Text("Código: ${code!!.user}", color = Turquoise, style = MaterialTheme.typography.titleLarge); OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(code!!.url))) } }) { Text("Escribirlo en GitHub") } }
    }
}

/** Repositorio, propietario, rama, commit, archivos y destino, antes de publicar. */
@Composable
internal fun PublishDialog(ui: CodeUi, p: CodeProject, paths: Set<String>, close: () -> Unit) {
    val prefix = if (p.self) "nexus-mejora" else "nexus"; var branch by remember { mutableStateOf(if (p.branch == p.baseBranch) Publishing.suggest(paths.joinToString(" ") { it.substringAfterLast('/').substringBeforeLast('.') }, prefix) else p.branch) }; var message by remember { mutableStateOf("") }
    val check by produceState<Result<Pair<com.nexus.os.core.code.Publication, List<String>>>?>(null, branch, paths) { value = null; delay(300); value = try { Result.success(ui.engine.preview(p, branch, message, paths)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result.failure(e) } }
    val no = check?.exceptionOrNull()?.message?.let { listOf(it) } ?: check?.getOrNull()?.second.orEmpty()
    AlertDialog(onDismissRequest = close, title = { Text("Publicar en GitHub") }, text = { LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Fact("Repositorio", p.repo.substringAfter('/')); Fact("Propietario", p.repo.substringBefore('/')); Fact("Rama de origen", p.branch); Fact("Commit actual", p.baseCommit.take(7)); Fact("Destino", "${p.repo}, rama $branch") }
        item { OutlinedTextField(branch, { branch = it }, Modifier.fillMaxWidth(), label = { Text("Rama de trabajo") }, singleLine = true); OutlinedTextField(message, { message = it }, Modifier.fillMaxWidth(), label = { Text("Qué cambiaste") }) }
        item { Text("Archivos (${paths.size})", fontWeight = FontWeight.SemiBold); Text(paths.sorted().take(30).joinToString("\n") + if (paths.size > 30) "\n…" else "", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        val flows = paths.filter { it.startsWith(".github/") }; if (flows.isNotEmpty()) item { Hint("Incluye ${flows.joinToString()}: decide qué se ejecuta en GitHub. Revísalo.", Amber3) }
        if (check == null) item { Hint("Comprobando…") }; items(no) { Hint(it, Alert) }
    } }, confirmButton = { TextButton(enabled = check != null && no.isEmpty() && message.isNotBlank(), onClick = { close(); ui.work("Publicando…") { val sha = ui.engine.publish(p, branch, message, paths); ui.say("Publicado: commit ${sha.take(7)} en la rama $branch de ${p.repo}") } }) { Text("Publicar") } }, dismissButton = { TextButton(onClick = close) { Text("Cancelar") } })
}

// --- Compilaciones ---

@Composable
internal fun BuildsPane(ui: CodeUi, p: CodeProject) {
    val runs by remember(p.id) { ui.graph.codeDao.runs(p.id) }.collectAsStateWithLifecycle(emptyList()); var flow by remember { mutableStateOf<Cloud?>(null) }; var ask by remember { mutableStateOf(false) }; var files by remember { mutableStateOf<Pair<Long, List<ArtifactInfo>>?>(null) }; val context = LocalContext.current; val st = rememberStatus(ui, p)
    val suggested = remember(p.id, runs.size) { Cloud.suggest(ui.projects.of(p.id).index.files().map { it.path }) }; val has = remember(p.id, st) { Cloud.entries.any { ui.projects.of(p.id).workspace.exists(it.path) } || runCatching { ui.projects.of(p.id).workspace.list(".github/workflows").isNotEmpty() }.getOrDefault(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard(highlight = true) { Text("Compilar en GitHub Actions", fontWeight = FontWeight.SemiBold)
            Hint(when { p.repo.isEmpty() -> "Este proyecto todavía no está en GitHub. Súbelo desde la pestaña GitHub."; st?.clean == false -> "Hay cambios sin publicar: GitHub compila lo publicado."; else -> "Compila la rama ${p.branch} de ${p.repo}, commit ${p.baseCommit.take(7)}." })
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = p.repo.isNotEmpty() && st?.clean == true, onClick = { ask = true }) { Text("Compilar") }; if (p.repo.isNotEmpty()) OutlinedButton(onClick = { ui.work("Consultando…") { val r = ui.engine.github.runs(p.repo, p.branch, 1).firstOrNull() ?: throw CodeException("No hay compilaciones en esta rama"); ui.engine.follow(p, r) { ui.busy = it } } }) { Text("Ver la última") }; OutlinedButton(onClick = { flow = suggested ?: Cloud.WEB }) { Text(if (has) "Cambiar el flujo" else "Preparar flujo") } }
            Hint("En un repositorio público no gasta minutos. En uno privado se descuentan de los gratuitos de tu cuenta: unos 2 a 6 por APK.") } }
        items(runs.filter { it.kind == CodeEngine.BUILD }, key = { it.id }) { r -> RunCard(ui, p, r) { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (r.url.isNotEmpty()) OutlinedButton(onClick = { context.web(r.url) }) { Text("Ver en GitHub") }; if (r.ok == true) OutlinedButton(onClick = { ui.work("Consultando…") { files = r.id to ui.engine.github.artifacts(p.repo, r.remoteId) } }) { Text("Archivos generados") } }
            files?.takeIf { it.first == r.id }?.let { (_, l) -> if (l.isEmpty()) Hint("No generó archivos."); l.forEach { a -> TextButton(enabled = !a.expired && ui.busy.isEmpty(), onClick = { ui.work("Descargando ${a.name}…") { val f = download(ui, context.cacheDir, p, a); ui.say("Descargado: ${f.name} (${f.length() / 1024} KB). Compártelo o guárdalo; instalarlo lo decides tú"); share(context, f) } }) { Text("${a.name} · ${a.size / 1024} KB" + if (a.expired) " · caducado" else "") } } } } }
    }
    if (ask) ConfirmDialog("Compilar", "Se ejecuta el flujo de ${p.repo} en los servidores de GitHub, sin claves de firma ni publicación si es uno de NEXUS CODE." + if (p.external) "\n\nEs código de otra persona." else "", "Compilar", { ask = false }) { ui.say("Compilación pedida"); ui.engine.buildInBackground(p) { val t = it; ui.scope.launch { ui.say(t) } } }
    flow?.let { f -> AlertDialog(onDismissRequest = { flow = null }, title = { Text("Flujo de compilación") }, text = { LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { item { Chips { Cloud.entries.forEach { c -> FilterChip(f == c, { flow = c }, { Text(c.label) }) } } }; item { Hint("De prueba: permiso de solo lectura, sin secretos. Una versión oficial firmada se hace aparte.") }; item { DiffCard(FileChange(f.path, ui.projects.of(p.id).workspace.textOrNull(f.path), f.content)) } } }, confirmButton = { TextButton(onClick = { flow = null; ui.work("Guardando…") { ui.projects.apply(p, listOf(FileChange(f.path, ui.projects.of(p.id).workspace.textOrNull(f.path), f.content)), "Flujo ${f.label}"); ui.say("Añadido. Publícalo para que GitHub lo vea") } }) { Text("Añadir") } }, dismissButton = { TextButton(onClick = { flow = null }) { Text("Cancelar") } }) }
}


/** Baja el ZIP del artefacto y saca lo que trae a la carpeta de archivos para compartir. No instala nada. */
private suspend fun download(ui: CodeUi, cache: File, p: CodeProject, a: ArtifactInfo): File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val zip = ui.engine.github.artifact(p.repo, a.id); val dir = File(cache, "compilados/${a.id}").also { it.deleteRecursively() }; val w = Workspace(dir); SafeZip.extract(ByteArrayInputStream(zip), w, ZipLimits(files = 2_000, each = 250L * 1024 * 1024, ratio = 1_000)); val all = w.files(null)
    all.firstOrNull { it.name.endsWith(".apk") }?.let { w.file(it.path) } ?: if (all.size == 1) w.file(all[0].path) else File(dir, "${a.name}.zip").also { it.writeBytes(zip) }
}
private fun share(context: android.content.Context, f: File) { val u = FileProvider.getUriForFile(context, "${context.packageName}.files", f); runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(if (f.name.endsWith(".apk")) "application/vnd.android.package-archive" else "application/octet-stream").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Guardar o compartir ${f.name}")) } }

// --- Mejorar NEXUS OS ---

@Composable
internal fun SelfPane(ui: CodeUi, all: List<CodeProject>, active: CodeProject?) {
    val own = all.firstOrNull { it.self }; var repo by rememberSaveable { mutableStateOf(OWN) }; var branch by rememberSaveable { mutableStateOf("") }; val found by produceState(emptyList<com.nexus.os.data.RadarRow>()) { value = runCatching { ui.graph.radarDao.listOnce(com.nexus.os.data.RadarList(nexus = true, limit = 12).sql()) }.getOrDefault(emptyList()) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard(highlight = true) { Text("NEXUS SELF DEVELOPMENT", fontWeight = FontWeight.Bold); Hint("Pide mejoras para esta aplicación. Se trabaja sobre una copia de su código y en una rama aparte. La APK instalada no se modifica a sí misma, la firma no está al alcance del agente y la versión oficial la publicas tú.")
            if (own == null) { OutlinedTextField(repo, { repo = it }, Modifier.fillMaxWidth(), label = { Text("Repositorio de NEXUS OS") }, singleLine = true); OutlinedTextField(branch, { branch = it }, Modifier.fillMaxWidth(), label = { Text("Rama") }, placeholder = { Text("nexus-code") }, singleLine = true); Button(enabled = ui.busy.isEmpty(), onClick = { ui.work("Descargando el código de NEXUS OS…") { val g = ui.goal; val (n, z) = ui.engine.import(repo, branch.ifBlank { "nexus-code" }, self = true); ui.say("${z.files} archivos. ${if (n.external) "Tu permiso no deja publicar en ese repositorio" else "Listo"}"); delay(80); ui.goal = g; ui.section = CodeSection.SELF } }) { Text("Traer el código") } }
            else { Fact("Repositorio", own.repo); Fact("Rama", own.branch); Fact("Commit", own.baseCommit.take(7)); if (active?.id != own.id) Button(onClick = { ui.work("Abriendo…") { val g = ui.goal; ui.projects.activate(own.id); delay(80); ui.goal = g; ui.section = CodeSection.SELF } }) { Text("Abrir ese proyecto") } } } }
        if (own != null && active?.id == own.id) item { NexusCard { Text("Qué quieres mejorar"); OutlinedTextField(ui.goal, { ui.goal = it }, Modifier.fillMaxWidth(), placeholder = { Text("Mejora el consumo de batería") }, minLines = 2); Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = ui.goal.isNotBlank(), onClick = { ui.mode = CodeMode.PLAN; ui.section = CodeSection.AGENT }) { Text("Ver un plan primero") }; OutlinedButton(enabled = ui.goal.isNotBlank(), onClick = { ui.mode = CodeMode.AGENT; ui.section = CodeSection.AGENT }) { Text("Preparar los cambios") } }
            Hint("Después: revisa los cambios, publícalos en una rama «nexus-mejora/…» y GitHub prepara una APK de prueba que se instala junto a esta, con otro nombre, sin tocar tus datos.") } }
        item { SectionTitle("Lo que encontró tu radar") }; if (found.isEmpty()) item { Hint("Nada por ahora.") }
        items(found, key = { it.repo.id }) { r -> NexusCard { Text(r.repo.fullName, color = Turquoise); Text(r.repo.spanish.ifEmpty { r.repo.description }.clip(200)); Hint("Mejoraría: ${r.repo.nexusPart.ifEmpty { "lo que tú decidas" }} · licencia ${r.repo.license.ifEmpty { "sin declarar" }}"); OutlinedButton(onClick = { ui.goal = improvement(r.repo); if (own != null && active?.id == own.id) { ui.mode = CodeMode.PLAN; ui.section = CodeSection.AGENT } else ui.say(if (own == null) "Primero trae el código de NEXUS OS" else "Abre antes el proyecto de NEXUS OS") }) { Text("Preparar propuesta") } } }
    }
}
internal fun improvement(r: com.nexus.os.data.RadarRepository) = "Evalúa si la idea de ${r.fullName} (${r.description.clip(200)}; licencia ${r.license.ifEmpty { "sin declarar" }}) serviría para ${r.nexusPart.ifEmpty { "mejorar esta aplicación" }}. Di qué cambiarías, qué riesgos tiene y cómo se probaría. No copies su código."

// --- Diagnóstico ---

@Composable
internal fun CodeDiagnostics(ui: CodeUi, p: CodeProject?, s: CodeSettings) {
    var rows by remember { mutableStateOf<List<Triple<String, Boolean?, String>>>(emptyList()) }
    fun go() = ui.work("Comprobando…") { rows = emptyList(); val out = ArrayList<Triple<String, Boolean?, String>>(); suspend fun one(n: String, f: suspend () -> Pair<Boolean?, String>) { val (ok, t) = try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false to (e.message ?: "falló") }; out += Triple(n, ok, com.nexus.os.core.code.CodeRedactor.redact(t)); rows = out.toList() }
        val g = ui.graph
        one("OpenUncensored") { if (!g.secrets.hasApiKey()) null to "Falta la clave: Ajustes → Clave de OpenUncensored. Lo demás funciona sin ella" else true to (g.client.remainingUsd()?.let { "Responde. Saldo: ${AiEngine.usd(it)}" } ?: "Responde") }
        one("Modelos disponibles") { val l = g.catalog.current(); val ok = l.filter { it.available && it.priced }; ok.isNotEmpty() to "${ok.size} con precio conocido, de ${l.size}. Para programar: ${runCatching { ui.engine.model().id }.getOrElse { "ninguno" }}" }
        one("Compatibilidad de herramientas") { null to "El catálogo no dice qué modelos admiten herramientas o JSON. CODE usa un formato propio que valida siempre. Probados por ti: ${s.verified.size} bien, ${s.failed.size} mal. Prueba uno en Configuración" }
        one("GitHub") { if (!ui.engine.github.connected) null to "Sin conectar: solo proyectos públicos y pocas consultas por hora" else true to "Conectado como ${ui.engine.github.me()}" }
        one("Permisos del repositorio") { if (p == null || p.repo.isEmpty()) null to "El proyecto activo no está en GitHub" else ui.engine.github.repo(p.repo).let { it.push to if (it.push) "Puedes publicar en ${it.name}" else "Solo lectura en ${it.name}: revisa los permisos del token" } }
        one("Termux") { ui.engine.termux.ready()?.let { null to it } ?: (true to "Instalado y con permiso") }
        if (ui.engine.termux.ready() == null) one("Herramientas en Termux") { ui.engine.termux.tools().let { t -> true to t.entries.joinToString("\n") { "${it.key}: ${it.value ?: "no instalado"}" } } }
        one("Almacenamiento") { val f = ui.projects.freeBytes() / 1_048_576; (f > 500) to "$f MB libres" + if (f > 500) "" else ". Borra proyectos o archivos que no uses" }
        one("Índice del proyecto") { if (p == null) null to "Sin proyecto activo" else ui.projects.reindex(p).let { true to "${it.total} archivos, ${it.updated} actualizados en ${it.millis} ms" } }
        one("Vista previa y JavaScript") { val r = ui.engine.sandbox.run("p.js", Workspace(File(ui.graph.projects.of(p?.id ?: 0).dir, "prueba").also { it.mkdirs() }).also { it.write("p.js", "console.log(6*7)") }); (r.ok && r.output == "42") to if (r.output == "42") "Funciona" else r.output }
        one("Consumo de CODE") { val m = g.dao.costOf(CodeSettings.ROLE, AiEngine.startOfMonth()); (m < s.monthlyUsd) to "${AiEngine.usd(m)} de ${AiEngine.usd(s.monthlyUsd)} este mes" }
        one("Última tarea") { val t = ui.engine.lastTask(); null to (t?.let { x -> com.nexus.os.core.code.TaskCodec.decode(x.json)?.let { "${it.status.label}${if (it.problem.isEmpty()) "" else ": ${it.problem}"}" } } ?: "Ninguna") } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { item { NexusCard { Text("DIAGNÓSTICO DE NEXUS CODE", fontWeight = FontWeight.Bold); Hint("No gasta tokens ni enseña claves."); Button(enabled = ui.busy.isEmpty(), onClick = { go() }) { Text("Comprobar") } } }; items(rows) { (n, ok, t) -> NexusCard { Text((when (ok) { true -> "✓ "; false -> "✗ "; null -> "– " }) + n, color = when (ok) { true -> Turquoise; false -> Alert; null -> Mist }); Hint(t) } } }
}

// --- Configuración ---

@Composable
internal fun CodeSettingsPane(ui: CodeUi, p: CodeProject?, s: CodeSettings) {
    val store = ui.graph.codeSettings; val zero = UsageTotal(0.0, 0, 0, 0); val day by remember { ui.graph.dao.usageOf(CodeSettings.ROLE, AiEngine.startOfDay()) }.collectAsStateWithLifecycle(zero); val month by remember { ui.graph.dao.usageOf(CodeSettings.ROLE, AiEngine.startOfMonth()) }.collectAsStateWithLifecycle(zero); val last by produceState<com.nexus.os.data.CodeTask?>(null, day) { value = ui.engine.lastTask() }; val global by ui.graph.settings.flow.collectAsStateWithLifecycle(); val models by ui.graph.catalog.models.collectAsStateWithLifecycle(); var picking by remember { mutableStateOf<ModelProfile?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { NexusCard(highlight = true) { Text("Consumo de CODE", fontWeight = FontWeight.SemiBold); Fact("Tokens de entrada", "${month.promptTokens} este mes"); Fact("Tokens de salida", "${month.completionTokens} este mes"); Fact("Coste de hoy", AiEngine.usd(day.costUsd)); Fact("Coste del mes", "${AiEngine.usd(month.costUsd)} de ${AiEngine.usd(s.monthlyUsd)}"); Fact("Queda", AiEngine.usd(maxOf(0.0, s.monthlyUsd - month.costUsd))); Fact("Última tarea", last?.let { AiEngine.usd(it.costUsd) }, "ninguna"); Fact("Ahorro de contexto", last?.savedPercent?.let { "$it % frente a enviar todo" }, "sin medir"); Hint("Dentro del límite general: ${AiEngine.usd(global.dailyUsd)} al día y ${AiEngine.usd(global.monthlyUsd)} al mes, en Consumo.") } }
        item { NexusCard { Text("Límites", fontWeight = FontWeight.SemiBold)
            Pick("Al mes, para CODE", listOf(0.5, 1.0, 2.0, 5.0), s.monthlyUsd, { AiEngine.usd(it) }) { v -> store.update { it.copy(monthlyUsd = v) } }; Pick("Por tarea", listOf(0.02, 0.05, 0.10, 0.25, 0.5), s.taskUsd, { AiEngine.usd(it) }) { v -> store.update { it.copy(taskUsd = v) } }; Pick("Pasos por tarea", listOf(8, 15, 25, 40), s.steps, { "$it" }) { v -> store.update { it.copy(steps = v) } }; Pick("Intentos por error", listOf(1, 2, 3, 5), s.retries, { "$it" }) { v -> store.update { it.copy(retries = v) } }
            Pick("Contexto inicial, en tokens", listOf(3_000, 6_000, 12_000, 24_000), s.contextTokens, { "$it" }) { v -> store.update { it.copy(contextTokens = v) } }; Pick("Respuesta máxima, en tokens", listOf(1_500, 3_000, 6_000, 12_000), s.answerTokens, { "$it" }) { v -> store.update { it.copy(answerTokens = v) } } } }
        item { NexusCard { Text("Modelo", fontWeight = FontWeight.SemiBold); Chips { ModelProfile.entries.filter { it != ModelProfile.VISION }.forEach { m -> FilterChip(s.profile == m, { store.update { it.copy(profile = m) } }, { Text(m.label) }) } }; Hint(s.profile.detail); ModelProfile.entries.forEach { m -> Row(Modifier.fillMaxWidth().clickable { picking = m }.padding(vertical = 4.dp)) { Text(m.label, Modifier.weight(0.4f), color = Mist); Text(s.models[m] ?: ModelProfiles.pick(models, m, 20_000, s.verified, s.failed)?.id?.let { "$it (automático)" } ?: "ninguno", Modifier.weight(0.6f)) } }; SwitchRow("Equipo de agentes", "En tareas grandes añade un arquitecto y un revisor. Gasta más; las sencillas siguen con uno", s.team) { v -> store.update { it.copy(team = v) } } } }
        if (p != null) item { NexusCard { Text("Permisos en ${p.name}", fontWeight = FontWeight.SemiBold); if (p.external) Hint("Es código de otra persona: ejecutar siempre pregunta.", Amber3); val m = p.permissionMap(); ToolKind.entries.forEach { k -> Text(k.label); Hint(k.detail); Chips { Permission.entries.filter { !(k == ToolKind.PUBLISH && it == Permission.AUTO) }.forEach { x -> FilterChip(m[k] == x, { ui.work("Guardando…") { ui.projects.update(p.with(k, x)) } }, { Text(x.label) }) } } }; Hint("Aunque permitas escribir, se pregunta por flujos de GitHub, permisos de Android, dependencias y al borrar.") } }
        if (p != null) item { var t by remember(p.id, p.exclusions) { mutableStateOf(p.exclusions) }; NexusCard { Text("No mirar en ${p.name}", fontWeight = FontWeight.SemiBold); OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), placeholder = { Text("*.csv\ndatos/\nsrc/**/generado") }, minLines = 2); OutlinedButton(enabled = t != p.exclusions, onClick = { ui.work("Actualizando el índice…") { ui.projects.update(p.copy(exclusions = t)); ui.projects.reindex(p.copy(exclusions = t)) } }) { Text("Guardar") }; Hint("Ya se dejan fuera dependencias, compilados, multimedia y, siempre, claves y firmas.") } }
        item { NexusCard { Text("Editor", fontWeight = FontWeight.SemiBold); SwitchRow("Completar con IA", "Añade la opción en el menú del editor. Gasta tokens cada vez que la uses", s.aiComplete) { v -> store.update { it.copy(aiComplete = v) } }; SwitchRow("Minimapa", "Una vista reducida al lado del código", s.minimap) { v -> store.update { it.copy(minimap = v) } }; SwitchRow("Ajustar líneas largas", "Sin desplazamiento horizontal", s.wordWrap) { v -> store.update { it.copy(wordWrap = v) } }; Pick("Tamaño máximo al importar", listOf(50, 120, 300), s.maxZipMb, { "$it MB" }) { v -> store.update { it.copy(maxZipMb = v) } } } }
        item { NexusCard { Text("Qué puede hacer con cada lenguaje", fontWeight = FontWeight.SemiBold); com.nexus.os.core.code.Lang.entries.filter { it != com.nexus.os.core.code.Lang.TEXT }.forEach { l -> Text(l.label, color = Turquoise); Hint("Editar: sí · Análisis: ${l.check.label.lowercase()} · ${if (l.run == setOf(com.nexus.os.core.code.RunWhere.NONE)) "No se ejecuta" else "Ejecutar o compilar: " + l.run.joinToString("; ") { it.label }}") } } }
        item { Hint("El editor de código es Sora Editor 0.23.6, de Rosemoe, con licencia LGPL 2.1.") }
    }
    picking?.let { m -> var note by remember { mutableStateOf("") }; AlertDialog(onDismissRequest = { picking = null }, title = { Text("Modelo para ${m.label}") }, text = { LazyColumn(Modifier.heightIn(max = 460.dp)) { item { Hint("El proveedor solo publica precio, contexto y visión. «Probar» hace una consulta muy corta y comprueba si sigue el formato."); if (note.isNotEmpty()) Hint(note, Turquoise); TextButton(onClick = { store.update { it.copy(models = it.models - m) }; picking = null }) { Text("Elegir automáticamente") } }
        items(models.filter { it.available && it.priced && (m != ModelProfile.VISION || it.vision) }.sortedBy { com.nexus.os.core.ai.ModelSelector.blended(it) }, key = { it.id }) { x -> Column(Modifier.fillMaxWidth().clickable { store.update { it.copy(models = it.models + (m to x.id)) }; picking = null }.padding(vertical = 6.dp)) { Text(x.id + if (x.id in s.verified) "  ✓" else if (x.id in s.failed) "  ✗" else ""); Hint("US$${x.inputPerMTok} / US$${x.outputPerMTok} por millón · contexto ${x.contextLength ?: "?"} · ${ModelProfiles.hint(x.id)}"); TextButton(enabled = ui.busy.isEmpty(), onClick = { ui.work("Probando ${x.id}…") { note = "${x.id}: ${ui.engine.verify(x.id).second}" } }) { Text("Probar (gasta muy poco)") } } } } }, confirmButton = { TextButton(onClick = { picking = null }) { Text("Cerrar") } }) }
}

@Composable
private fun <T> Pick(title: String, all: List<T>, now: T, show: (T) -> String, set: (T) -> Unit) { Text(title, color = Mist, style = MaterialTheme.typography.bodyMedium); Chips { (if (now in all) all else listOf(now) + all).forEach { x -> FilterChip(x == now, { set(x) }, { Text(show(x)) }) } } }

/** Comparación local, sin IA: qué comparten el proyecto del radar y el que tienes abierto. */
internal suspend fun compareWithActive(graph: com.nexus.os.AppGraph, r: com.nexus.os.data.RadarRepository): String {
    val mine = graph.codeDao.project(graph.codeSettings.value.active) ?: throw CodeException("Abre antes un proyecto tuyo en CODE"); if (mine.repo.equals(r.fullName, true)) throw CodeException("El proyecto abierto es este mismo. Abre antes el tuyo")
    val other = graph.codeDao.allProjects().firstOrNull { it.repo.equals(r.fullName, true) } ?: graph.code.import(r.fullName).first.also { graph.projects.activate(mine.id) }
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { fun langs(p: CodeProject) = graph.projects.of(p.id).index.files().groupBy { it.lang }.mapValues { e -> e.value.sumOf { it.lines } }.entries.sortedByDescending { it.value }.take(3).joinToString { "${it.key.label} ${it.value}" }
        fun deps(p: CodeProject) = graph.projects.of(p.id).let { o -> o.index.files().filter { it.path.substringAfterLast('/').lowercase() in com.nexus.os.core.code.Dependencies.FILES }.flatMap { f -> com.nexus.os.core.code.Dependencies.of(f.path, o.workspace.text(f.path)) }.map { it.name }.toSet() }
        val a = deps(mine); val b = deps(other); "${mine.name}: ${langs(mine)} líneas. ${r.name}: ${langs(other)} líneas.\nDependencias en común: ${(a intersect b).take(8).joinToString().ifEmpty { "ninguna" }}.\nSolo en ${r.name}: ${(b - a).take(8).joinToString().ifEmpty { "ninguna" }}.\nLicencia: ${r.license.ifEmpty { "no declara" }}" }
}
