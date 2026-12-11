package com.merrimentlabs.bookmend.ui.settings

import com.merrimentlabs.bookmend.ui.theme.focusRing
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A settings row with two targets, as Android's own Settings draws its Wi-Fi and Bluetooth rows:
 * the row does one thing when pressed, and a switch at its far end, behind a thin vertical divider,
 * does another (Bookmend's updates: the row checks now, the switch turns on the weekly check).
 *
 * - The row: icon, [title] and [subtitle] in the normal text column; pressing it anywhere but the
 *   switch calls [onClick]. A screen reader hears it as one button, "[title], [subtitle]", and
 *   hears a new [subtitle] (an answer) when it changes.
 * - The switch: its own focus stop, labeled [switchLabel] with its state, since it has no visible
 *   label of its own; the subtitle says what it does. Its end edge lines up with other rows'
 *   trailing icons.
 * - Each target is at least 48dp each way and draws its own focus ring; the keyboard reaches the
 *   row, then the switch. The arrangement is the same at every width: only the title and subtitle
 *   wrap. Relative placement, so a right-to-left layout mirrors it.
 */
@Composable
internal fun TwoTargetSwitchRow(
    icon: ImageVector?,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchLabel: String,
    modifier: Modifier = Modifier,
    rowModifier: Modifier = Modifier,
    switchModifier: Modifier = Modifier,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth().padding(end = RowEndPadding), verticalAlignment = Alignment.CenterVertically) {
        Row(
            rowModifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .focusRing(RectangleShape, inside = true)
                .clickable(role = Role.Button, onClick = onClick)
                // One phrase for the whole row; a changed subtitle (an answer) is read out.
                .clearAndSetSemantics {
                    contentDescription = "$title, $subtitle"
                    role = Role.Button
                    liveRegion = LiveRegionMode.Polite
                }
                .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = muted, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(16.dp))
            }
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = muted)
            }
        }
        Box(Modifier.width(1.dp).height(32.dp).background(MaterialTheme.colorScheme.outlineVariant))
        Spacer(Modifier.width(12.dp))
        // The 48dp target, its ring and its label sit on the box; the switch inside only draws.
        Box(
            switchModifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .focusRing(RoundedCornerShape(24.dp))
                .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                .semantics { contentDescription = switchLabel },
            contentAlignment = Alignment.Center
        ) {
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

/**
 * Where the switch's drawn end meets the other rows' drawn trailing icons: [SettingsRow] ends its
 * 20dp open-in-browser icon 10dp in from the row's end, and the glyph's drawing stops 2.5dp inside
 * that box (3 of its 24 units), so the drawn edge is 12.5dp in. The switch's track fills its box.
 */
private val RowEndPadding = 12.5.dp
