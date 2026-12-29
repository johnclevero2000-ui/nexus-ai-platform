package com.nexus.os.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val Night = Color(0xFF05080F)
val Panel = Color(0xFF0C1424)
val PanelHigh = Color(0xFF14203A)
val Electric = Color(0xFF2F7BFF)
val Turquoise = Color(0xFF1FE5D0)
val Mist = Color(0xFFA9B8D3)
val Alert = Color(0xFFFF6B7E)

private val colors = darkColorScheme(
    primary = Turquoise, onPrimary = Night, primaryContainer = Color(0xFF0B3A44), onPrimaryContainer = Color(0xFFB9FFF6),
    secondary = Electric, onSecondary = Color.White, secondaryContainer = Color(0xFF12305F), onSecondaryContainer = Color(0xFFD6E4FF),
    background = Night, onBackground = Color(0xFFEAF1FF), surface = Night, onSurface = Color(0xFFEAF1FF),
    surfaceVariant = PanelHigh, onSurfaceVariant = Mist, surfaceContainer = Panel, surfaceContainerHigh = PanelHigh, surfaceContainerHighest = PanelHigh,
    surfaceContainerLow = Panel, outline = Color(0xFF34466B), outlineVariant = Color(0xFF1E2C49), error = Alert, onError = Night,
)

@Composable
fun NexusTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = colors,
    shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(26.dp)),
    content = content,
)

@Composable
fun NexusCard(modifier: Modifier = Modifier, highlight: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Card(
    modifier = modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = Panel),
    border = BorderStroke(1.dp, if (highlight) Turquoise else MaterialTheme.colorScheme.outlineVariant),
) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }

@Composable
fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))

@Composable
fun Hint(text: String, color: Color = Mist) = Text(text, style = MaterialTheme.typography.bodyMedium, color = color)

@Composable
fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) { Text(title); Hint(detail) }
    Switch(checked, onCheckedChange = null)
}

@Composable
fun ConfirmDialog(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(action, color = Alert) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
)
