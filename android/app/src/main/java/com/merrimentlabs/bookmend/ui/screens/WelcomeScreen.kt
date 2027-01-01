package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.kit.opticalLabel
import com.merrimentlabs.bookmend.ui.art.MendBook
import com.merrimentlabs.bookmend.ui.isWideWindow
import com.merrimentlabs.bookmend.ui.isShortWindow
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import androidx.compose.foundation.shape.CircleShape

/**
 * The first screen: what Bookmend does, what you need, and the way in, with
 * "Use an image file" as a quieter second way. On a wide window (a laptop, a
 * phone on its side) the needs sit beside the introduction so nothing has to
 * scroll; on a short one the illustration steps aside.
 *
 * @param fileNote What became of a picked file, under the action that picked
 *   it: that it's being checked, or why it was refused. Null when there's none.
 */
@Composable
fun WelcomeScreen(onStart: () -> Unit, onUseFile: () -> Unit, fileNote: String? = null) {
    if (isWideWindow()) {
        WideWelcome(onStart, onUseFile, fileNote)
        return
    }
    // On a phone the note scrolls with the content, just above the buttons: pinned with them, a
    // long note at a large font size would squeeze the content to a sliver.
    StepLayout(actions = { WelcomeActions(onStart, onUseFile, fileNote = null) }) {
        if (!isShortWindow()) MendBook(Modifier.padding(top = 16.dp).size(112.dp))
        StepTitle(stringResource(R.string.welcome_title))
        StepBody(stringResource(R.string.welcome_body))
        NeedsCard(compact = false)
        fileNote?.let { FileNote(it) }
    }
}

/** The introduction and the actions on one side, what you need on the other. */
@Composable
private fun WideWelcome(onStart: () -> Unit, onUseFile: () -> Unit, fileNote: String?) {
    val short = isShortWindow()
    Row(
        Modifier
            .fillMaxSize()
            .wrapContentWidth(Alignment.CenterHorizontally)
            .widthIn(max = WideWelcomeMaxWidth)
            .navigationBarsPadding()
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(if (short) 24.dp else 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (short) 12.dp else 16.dp)
        ) {
            if (!short) MendBook(Modifier.size(96.dp))
            StepTitle(stringResource(R.string.welcome_title))
            if (!short) StepBody(stringResource(R.string.welcome_body))
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WelcomeActions(onStart, onUseFile, fileNote)
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = if (short) 4.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (short) 8.dp else 12.dp)
        ) {
            if (short) StepBody(stringResource(R.string.welcome_body))
            NeedsCard(compact = short)
        }
    }
}

@Composable
private fun WelcomeActions(onStart: () -> Unit, onUseFile: () -> Unit, fileNote: String?) {
    Button(onClick = onStart, modifier = Modifier.fillMaxWidth().height(56.dp).focusRing(CircleShape)) {
        Text(stringResource(R.string.welcome_start), style = MaterialTheme.typography.titleMedium.opticalLabel())
    }
    TextButton(onClick = onUseFile, modifier = Modifier.fillMaxWidth().minButtonHeight().focusRing(CircleShape)) {
        Text(stringResource(R.string.menu_use_file))
    }
    fileNote?.let { FileNote(it) }
}

/**
 * What became of a picked file: being checked, or why it was refused.
 * Announced as it changes, and scrolled into view: on a short window it sits
 * below the fold, and a pick that seems to do nothing is worse than none.
 */
@Composable
private fun FileNote(text: String) {
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(text) { inView.bringIntoView() }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(inView).semantics { liveRegion = LiveRegionMode.Polite }
    )
}

/** What you'll need: a drive, maybe an adapter, and a connection. */
@Composable
private fun NeedsCard(compact: Boolean) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(if (compact) 12.dp else 20.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 16.dp)) {
            Text(
                stringResource(R.string.welcome_need_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() }
            )
            NeedRow(Icons.Outlined.Usb, stringResource(R.string.welcome_need_drive))
            NeedRow(Icons.Outlined.Cable, stringResource(R.string.welcome_need_adapter))
            NeedRow(Icons.Outlined.Wifi, stringResource(R.string.welcome_need_network))
        }
    }
}

/** Wide enough for two readable columns, narrow enough that the eye doesn't travel far. */
private val WideWelcomeMaxWidth = 1040.dp

@Composable
private fun NeedRow(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(24.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
