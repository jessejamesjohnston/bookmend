package com.merrimentlabs.bookmend.ui.settings

import com.merrimentlabs.bookmend.ui.Tip
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.theme.focusRing
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/*
 * The Settings page as every Merriment Labs app lays it out: one centered column at most 720dp
 * wide including its side padding, with its own top bar, section labels above cards of rows, and
 * rows with an icon, a title and subtitle, and a sign of where they go.
 */

/** The column's widest, its side padding included. */
private val ColumnMaxWidth = 720.dp

/** Below this window width the side padding is 16dp, not 24dp. */
private val NarrowWindow = 600.dp

/**
 * A page of the Settings kind: a 48dp back button and [title] as a heading at the window's edge,
 * where every screen's bar has them, then [content] in one centered column; all of it scrolls. Back goes through the system's back, so a page's own back
 * handling (the notices page's text) comes first. [bar] (the message bar) sits at the bottom,
 * above the system bars, inside the same column's width; while [barShowing], the page leaves room
 * under its last row. [scroll] is the page's place, for a page that is come back to.
 */
@Composable
internal fun SettingsFrame(title: String, bar: @Composable () -> Unit = {}, barShowing: Boolean = false, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = if (maxWidth < NarrowWindow) 16.dp else 24.dp
        Column(Modifier.fillMaxSize().verticalScroll(scroll).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            // As tall as Material's bar, so that the arrow keeps its place from a screen that has one.
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Tip(stringResource(R.string.action_back), key = R.string.key_escape) {
                    IconButton(modifier = Modifier.size(48.dp).focusRing(CircleShape, inside = true), onClick = { back?.onBackPressed() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
                Spacer(Modifier.width(4.dp))
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            // While a bar shows, the page can scroll its last row clear of it.
            Column(
                Modifier.widthIn(max = ColumnMaxWidth).fillMaxWidth().padding(start = side, end = side, bottom = if (barShowing) 96.dp else 24.dp),
                content = content
            )
        }
        Box(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().widthIn(max = ColumnMaxWidth).fillMaxWidth()
                .padding(start = side, end = side, bottom = 16.dp)
        ) { bar() }
    }
}

/** A section's label: above its card, in the accent color, as a heading. */
@Composable
internal fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }
    )
}

/** A card of rows: 16dp corners, the card color, no border; the rows pad themselves. */
@Composable
internal fun RowsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer), content = content)
}

/** Where a row goes: a web page or an email (an arrow out of the app), or a screen inside it (a chevron). */
internal enum class RowGoes { BROWSER, EMAIL, IN_APP }

/**
 * A row: a leading outline icon, title and subtitle, and a trailing sign of where it goes. TalkBack
 * reads "title, subtitle, opens in browser" for a web page, "title, subtitle, opens email" for an
 * address, or "title, subtitle" as a button for a screen inside the app.
 */
@Composable
internal fun SettingsRow(icon: ImageVector?, title: String, subtitle: String, goes: RowGoes, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val said = when (goes) {
        RowGoes.BROWSER -> stringResource(R.string.about_opens_browser, title, subtitle)
        RowGoes.EMAIL -> stringResource(R.string.about_opens_email, title, subtitle)
        RowGoes.IN_APP -> stringResource(R.string.about_row, title, subtitle)
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .focusRing(RectangleShape, inside = true)
            .clickable(role = if (goes == RowGoes.IN_APP) Role.Button else null, onClick = onClick)
            // The row's own words are replaced by one phrase; the click and role stay on the row.
            .clearAndSetSemantics { contentDescription = said; if (goes == RowGoes.IN_APP) role = Role.Button }
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = muted, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = muted)
        }
        Spacer(Modifier.width(8.dp))
        when (goes) {
            RowGoes.IN_APP -> Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = muted, modifier = Modifier.size(24.dp))
            RowGoes.BROWSER, RowGoes.EMAIL -> {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = muted, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(2.dp))
            }
        }
    }
}

/** A hairline between rows, inset 16dp on both sides. */
@Composable
internal fun RowDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** Fine print below a card: the copyright, or a footnote. */
@Composable
internal fun FinePrint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 12.dp))
}
