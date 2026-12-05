package org.lineageos.pcprint.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val FIELD_SHAPE = RoundedCornerShape(14.dp)
private val DIALOG_SHAPE = RoundedCornerShape(28.dp)

/** A menu row; [label] is already text. A null entry in a list is a divider. */
data class MenuEntry(
    val label: String,
    val icon: ImageVector? = null,
    val shortcut: String? = null,
    val enabled: Boolean = true,
    val checked: Boolean? = null,
    val onClick: () -> Unit,
)

@Composable
fun MenuRows(entries: List<MenuEntry?>, onDone: () -> Unit) {
    entries.dropWhile { it == null }.dropLastWhile { it == null }.forEach { entry ->
        if (entry == null) return@forEach HorizontalDivider(Modifier.padding(vertical = 4.dp))
        DropdownMenuItem(
            text = { Text(entry.label) },
            onClick = {
                onDone()
                entry.onClick()
            },
            enabled = entry.enabled,
            leadingIcon = (entry.icon ?: Icons.Filled.Check.takeIf { entry.checked == true })?.let { icon ->
                { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) }
            },
            trailingIcon = entry.shortcut?.let { keys ->
                { Text(keys, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            },
        )
    }
}

/** An icon button with a tooltip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolButton(icon: ImageVector, label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    val text = stringResource(label)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(text) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, enabled = enabled) { Icon(icon, contentDescription = text) }
    }
}

/** A titled card of a page: the title with its icon tile, then the content. */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Accent = Accent.PRIMARY,
    trailing: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    ContentCard(modifier, title = title, icon = icon, accent = accent, actions = trailing) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** A label and its value, as a tonal row of a card. */
@Composable
fun FactRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().clip(TILE_SHAPE).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(150.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
    }
}

/** A field that opens a menu of choices: label above, the current value inside. */
@Composable
fun <T> ChoiceField(label: String, value: T, options: List<T>, nameOf: @Composable (T) -> String, enabled: Boolean = true, onChoose: (T) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Box {
            val interaction = remember { MutableInteractionSource() }
            val isHovered by interaction.collectIsHoveredAsState()
            val background by animateColorAsState(
                colors.surfaceContainerHighest.takeIf { isHovered && enabled } ?: colors.surfaceContainerLow,
                label = "field",
            )
            Row(
                Modifier.fillMaxWidth().height(48.dp).clip(FIELD_SHAPE)
                    .background(background)
                    .hoverable(interaction)
                    .clickable(enabled = enabled && options.size > 1) { isOpen = true }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    nameOf(value),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface.takeIf { enabled } ?: colors.onSurface.copy(alpha = 0.38f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (options.size > 1) Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.onSurfaceVariant)
            }
            DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(nameOf(option)) },
                        onClick = {
                            isOpen = false
                            onChoose(option)
                        },
                        leadingIcon = {
                            if (option == value) Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(20.dp)) else Spacer(Modifier.size(20.dp))
                        },
                    )
                }
            }
        }
    }
}

/** A small round state light. */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    Box(modifier.size(size).clip(CircleShape).background(color))
}

/** The dot on the corner of a device icon, with a ring in the color the icon sits on. */
@Composable
fun StatusBadge(color: Color, ring: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(16.dp).clip(CircleShape).background(ring), contentAlignment = Alignment.Center) {
        StatusDot(color, size = 10.dp)
    }
}

/** A key of a shortcut, drawn as a small keycap. */
@Composable
fun KeyCap(text: String) {
    Text(
        text,
        Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 10.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

/** The button that confirms a dialog: the error colors when it removes or cancels something. */
@Composable
fun DialogButton(text: String, isDanger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val buttonColors = androidx.compose.material3.ButtonDefaults.buttonColors(
        containerColor = colors.error.takeIf { isDanger } ?: colors.primary,
        contentColor = colors.onError.takeIf { isDanger } ?: colors.onPrimary,
    )
    Button(onClick = onClick, enabled = enabled, colors = buttonColors) { Text(text) }
}

/** The frame of every dialog: a round tonal icon, the centered title, the content and the buttons. */
@Composable
fun DialogFrame(
    onDismiss: () -> Unit,
    icon: ImageVector,
    title: String,
    confirm: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    accent: Accent = Accent.PRIMARY,
    dismiss: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        shape = DIALOG_SHAPE,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = { IconTile(icon, accent, size = 56.dp, shape = CircleShape) },
        title = { Text(title, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) },
        text = { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp), content = content) },
        confirmButton = confirm,
        dismissButton = dismiss,
    )
}

/** The button of a [Banner], in the colors the banner is drawn with. */
@Composable
fun BannerAction(text: String, accent: Accent = Accent.ERROR, onClick: () -> Unit) {
    val colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = accent.colors().onContainer)
    TextButton(onClick = onClick, colors = colors) { Text(text, fontWeight = FontWeight.SemiBold) }
}
