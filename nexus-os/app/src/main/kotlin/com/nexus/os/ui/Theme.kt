package com.nexus.os.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Todos los colores de NEXUS OS. No se usan los colores dinámicos de Android: la paleta no cambia con el fondo de pantalla. */
val Night = Color(0xFF050505)
val Bar = Color(0xFF0C0C0D)
val Panel = Color(0xFF131314)
val Field = Color(0xFF151516)
val PanelHigh = Color(0xFF222225)
val Line = Color(0xFF29292C)
val Ink = Color(0xFFF7F7F9)
val Mist = Color(0xFFB5B5BC)
val Neutral = Color(0xFFA4A4A9)
/** Botón principal, siempre con texto blanco. */
val Brand = Color(0xFFD81630)
/** Iconos, enlaces y lo que está activo, sobre negro. */
val Accent = Color(0xFFFF5361)
/** Segundo tono: gráficos y etiquetas que no deben competir con lo activo. */
val Rose = Color(0xFFE3A2A8)
val Chosen = Color(0xFF340C12)
val HeroTop = Color(0xFF180F11)
val HeroBottom = Color(0xFF370C12)
val HeroLine = Color(0xFF562029)
/** Los estados se distinguen además por su texto o su icono: aquí casi todo es rojo. */
val Good = Color(0xFF6FD39A)
val Warn = Color(0xFFFFC66D)
val Alert = Color(0xFFFF9A8F)

private val colors = darkColorScheme(
    primary = Accent, onPrimary = Color.White, primaryContainer = Chosen, onPrimaryContainer = Color(0xFFFFC9CE), inversePrimary = Brand,
    secondary = Rose, onSecondary = Night, secondaryContainer = Chosen, onSecondaryContainer = Color(0xFFFF8F98), tertiary = Warn, onTertiary = Night, tertiaryContainer = PanelHigh, onTertiaryContainer = Ink,
    background = Night, onBackground = Ink, surface = Night, onSurface = Ink, surfaceTint = Night, inverseSurface = Ink, inverseOnSurface = Night,
    surfaceVariant = PanelHigh, onSurfaceVariant = Mist, surfaceContainerLowest = Night, surfaceContainerLow = Panel, surfaceContainer = Panel, surfaceContainerHigh = Color(0xFF1A1A1C), surfaceContainerHighest = PanelHigh, surfaceBright = PanelHigh, surfaceDim = Night,
    outline = Color(0xFF4A4A50), outlineVariant = Line, error = Alert, onError = Night, errorContainer = Color(0xFF3A1512), onErrorContainer = Color(0xFFFFD9D4), scrim = Color.Black,
)

private fun style(size: Int, line: Int, bold: Boolean = false) = TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, letterSpacing = 0.sp)
/** Dos pesos y pocos tamaños. Crecen con la letra del sistema. */
private val type = Typography(
    displayLarge = style(29, 35, true), displayMedium = style(29, 35, true), displaySmall = style(29, 35, true), headlineLarge = style(28, 34, true), headlineMedium = style(28, 34, true), headlineSmall = style(24, 30, true),
    titleLarge = style(21, 27, true), titleMedium = style(19, 25, true), titleSmall = style(16, 22, true), bodyLarge = style(16, 23), bodyMedium = style(14, 20), bodySmall = style(13, 18),
    labelLarge = style(15, 20), labelMedium = style(13, 18), labelSmall = style(12, 16),
)

/** Verdadero si el usuario pidió menos movimiento en los Ajustes de NEXUS. El de Android se respeta aparte. */
val LocalCalm = staticCompositionLocalOf { false }

@Composable
fun NexusTheme(calm: Boolean = false, content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = colors, typography = type,
    shapes = Shapes(extraSmall = RoundedCornerShape(12.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(22.dp)),
) { androidx.compose.runtime.CompositionLocalProvider(LocalCalm provides calm, content = content) }

/** Márgenes de todas las pantallas. */
val ScreenPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)

// --- Botones ---

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, colors: ButtonColors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = Color.White, disabledContainerColor = PanelHigh, disabledContentColor = Neutral), content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.Button(onClick, modifier.heightIn(min = 48.dp), enabled, shape = RoundedCornerShape(14.dp), colors = colors, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp), content = content)

/** Acción secundaria: gris oscuro con texto claro. */
@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.Button(onClick, modifier.heightIn(min = 48.dp), enabled, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Line),
        colors = ButtonDefaults.buttonColors(containerColor = PanelHigh, contentColor = Ink, disabledContainerColor = Panel, disabledContentColor = Color(0xFF7C7C82)), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp), content = content)

/** Detener algo en marcha. Siempre igual, para reconocerlo sin leer. */
@Composable
fun StopButton(modifier: Modifier = Modifier, label: String = "DETENER", onClick: () -> Unit) = Button(onClick, modifier) { Icon(Icons.Rounded.Stop, null, Modifier.size(20.dp)); Text(label, Modifier.padding(start = 6.dp), fontWeight = FontWeight.Bold, maxLines = 1) }

// --- Superficies ---

@Composable
fun NexusCard(modifier: Modifier = Modifier, highlight: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Card(
    modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Panel, contentColor = Ink),
    border = BorderStroke(1.dp, if (highlight) HeroLine else Line),
) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }

/** La tarjeta principal de una pantalla. Solo una por pantalla. */
@Composable
fun HeroCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().background(Brush.linearGradient(listOf(HeroTop, HeroBottom)), RoundedCornerShape(22.dp)).border(1.dp, HeroLine, RoundedCornerShape(22.dp)).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Ink) { content() } }

/** Una fila que lleva a otro sitio: icono, nombre, descripción y flecha. */
@Composable
fun NavRow(icon: ImageVector?, title: String, detail: String = "", modifier: Modifier = Modifier, value: String = "", onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    if (icon != null) Icon(icon, null, Modifier.size(24.dp), tint = Accent)
    Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Bold); if (detail.isNotEmpty()) Hint(detail) }
    if (value.isNotEmpty()) Text(value, color = Mist, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), tint = Neutral)
}
/** Varias filas en una sola superficie. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth().background(Panel, RoundedCornerShape(18.dp)).border(1.dp, Line, RoundedCornerShape(18.dp)).padding(vertical = 4.dp), content = content)
@Composable
fun Divider() = Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 1.dp).background(Line))

/** Fila que se despliega. El detalle no se dibuja hasta que se pide. */
@Composable
fun Expander(title: String, value: String = "", start: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(start) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = if (open) "Ocultar" else "Ver más") { open = !open }.semantics { stateDescription = if (open) "Desplegado" else "Plegado" }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, Modifier.weight(1f)); if (value.isNotEmpty()) Text(value, Modifier.weight(1f), color = Mist, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, tint = Neutral)
        }
        if (open) Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

// --- Cabecera y pestañas ---

@Composable
fun ScreenHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (onBack == null) 20.dp else 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = Ink) }
    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
    actions()
}

/** Pestañas que nunca se cortan: si no caben en una fila, pasan a la siguiente. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Tabs(labels: List<String>, selected: Int, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, extra: (@Composable () -> Unit)? = null, pick: (Int) -> Unit) = FlowRow(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
    lead?.invoke()
    labels.forEachIndexed { i, t -> TabItem(i == selected, { pick(i) }) { Text(t, style = MaterialTheme.typography.labelLarge, fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal, color = if (i == selected) Ink else Mist, maxLines = 1, softWrap = false) } }
    extra?.invoke()
}
@Composable
fun TabItem(on: Boolean, pick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.heightIn(min = 48.dp).selectable(on, role = Role.Tab, onClick = pick).drawBehind { if (on) drawRoundRect(Accent, Offset(10.dp.toPx(), size.height - 5.dp.toPx()), Size(size.width - 20.dp.toPx(), 3.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())) }.padding(horizontal = 10.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = content,
)

/** Opciones que pasan a otra fila si no caben. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Wrap(modifier: Modifier = Modifier, content: @Composable () -> Unit) = FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** Poco sitio para dos columnas: pantalla estrecha, letra grande o las dos cosas. */
@Composable
fun tight(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / androidx.compose.ui.platform.LocalDensity.current.fontScale < 230

/** Frase de ejemplo que se puede tocar. Crece con su texto. */
@Composable
fun Suggestion(text: String, onClick: () -> Unit) = Box(Modifier.heightIn(min = 48.dp).background(PanelHigh, RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) { Text(text, style = MaterialTheme.typography.bodyMedium, color = Ink) }

/** Menú de acciones secundarias. */
class MenuItem(val label: String, val icon: ImageVector? = null, val danger: Boolean = false, val enabled: Boolean = true, val act: () -> Unit)
@Composable
fun MoreMenu(description: String, items: List<MenuItem>, modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.MoreVert) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }) { Icon(icon, description, tint = Neutral) }
        DropdownMenu(open, { open = false }, containerColor = PanelHigh) { items.forEach { x -> DropdownMenuItem({ Text(x.label, color = if (!x.enabled) Neutral else if (x.danger) Alert else Ink) }, { open = false; x.act() }, enabled = x.enabled, leadingIcon = x.icon?.let { i -> { Icon(i, null, Modifier.size(20.dp), tint = if (x.danger) Alert else Neutral) } }) } }
    }
}

// --- Textos y avisos ---

@Composable
fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp).semantics { heading() })

@Composable
fun Hint(text: String, color: Color = Mist) = Text(text, style = MaterialTheme.typography.bodyMedium, color = color)

/** Resultado de algo: icono, texto y color. Nunca solo color. */
@Composable
fun Notice(text: String, bad: Boolean, modifier: Modifier = Modifier, close: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) = Row(
    modifier.fillMaxWidth().background(if (bad) Color(0xFF2A1512) else Color(0xFF10201A), RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(if (bad) Icons.Rounded.Warning else Icons.Rounded.CheckCircle, if (bad) "Aviso" else "Hecho", Modifier.size(20.dp), tint = if (bad) Alert else Good)
    androidx.compose.foundation.text.selection.SelectionContainer(Modifier.weight(1f).padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 6.dp)) { Text(text, style = MaterialTheme.typography.bodyMedium, color = Ink) }
    action?.invoke()
    if (close != null) TextButton(onClick = close) { Text("Cerrar") }
}

@Composable
fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) { Text(title); Hint(detail) }
    Switch(checked, onCheckedChange = null)
}

@Composable
fun ConfirmDialog(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Icon(Icons.Rounded.Warning, null, tint = Alert) }, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(action, color = Alert) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar", color = Ink) } },
)
