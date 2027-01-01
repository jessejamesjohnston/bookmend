package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.ui.theme.takesFocus
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.rememberPageMotion
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import com.merrimentlabs.bookmend.ui.settings.FinePrint
import com.merrimentlabs.bookmend.ui.settings.RowDivider
import com.merrimentlabs.bookmend.ui.settings.RowGoes
import com.merrimentlabs.bookmend.ui.settings.RowsCard
import com.merrimentlabs.bookmend.ui.settings.SettingsFrame
import com.merrimentlabs.bookmend.ui.settings.SettingsRow
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A license text as paragraphs that wrap to the window: license files are
 * hard-wrapped near 80 columns and indented, which on a phone breaks every
 * line twice. Blank lines still separate paragraphs; within one, the lines
 * join with single spaces.
 */
internal fun reflow(text: String): String =
    text.replace("\r\n", "\n")
        .split(Regex("\n[ \t]*\n"))
        .map { paragraph -> paragraph.lines().joinToString(" ") { it.trim() }.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n\n")

/**
 * "Open-source notices", in the shape every Merriment Labs app gives it: Bookmend's own row first,
 * then the intro, then one row per component (name over "version · license"). A row opens a page of
 * its notice and license text, which can be selected; Back returns to the list.
 */
@Composable
fun LicensesScreen() {
    val resources = LocalResources.current
    val notices = remember(resources) { OpenSourceNotices.all(resources) }
    var reading by rememberSaveable { mutableStateOf<String?>(null) }
    val open = notices.firstOrNull { it.id == reading }
    // The row a notice was opened from: on Back the keyboard returns to it.
    var returnTo by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = open != null) { returnTo = reading; reading = null }
    // The list keeps its place while a notice is read; each notice opens at its top.
    val listPlace = rememberScrollState()
    // A few more rows each frame: all of them at once hold up the page as it slides in. Kept here, so Back finds them all.
    var rows by rememberSaveable { mutableIntStateOf(FIRST_ROWS) }
    LaunchedEffect(notices) { while (rows < notices.size) withFrameNanos { rows += ROWS_A_FRAME } }
    val motion = rememberPageMotion()
    AnimatedContent(
        open,
        transitionSpec = {
            if (targetState != null) ContentTransform(motion.open, motion.openUnder, sizeTransform = null)
            else ContentTransform(motion.back, motion.backOver, sizeTransform = null)
        },
        contentKey = { it?.id },
    ) { shown ->
        if (shown == null) NoticeList(notices, rows, listPlace, returnTo, onOpen = { reading = it }) else NoticePage(shown)
    }
}

/** One component's notice and license text, which can be selected. */
@Composable
private fun NoticePage(open: Notice) {
    SettingsFrame(stringResource(R.string.licenses_title)) {
        Text(open.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp).semantics { heading() })
        val text = remember(open) { reflow(open.page) }
        SelectionContainer {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

/** What a tall phone shows of the list, drawn with the page. */
private const val FIRST_ROWS = 12
private const val ROWS_A_FRAME = 3

@Composable
private fun NoticeList(notices: List<Notice>, rows: Int, place: ScrollState, returnTo: String?, onOpen: (String) -> Unit) {
    SettingsFrame(stringResource(R.string.licenses_title), scroll = place) {
        val (own, components) = notices.partition { it.id == OpenSourceNotices.OWN }
        RowsCard {
            own.forEach { SettingsRow(null, it.name, it.summary, RowGoes.IN_APP, Modifier.takesFocus(returnTo == it.id)) { onOpen(it.id) } }
        }
        Text(
            stringResource(R.string.licenses_intro),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 8.dp)
        )
        RowsCard {
            components.take(rows).forEachIndexed { i, notice ->
                if (i > 0) RowDivider()
                SettingsRow(null, notice.name, notice.summary, RowGoes.IN_APP, Modifier.takesFocus(returnTo == notice.id)) { onOpen(notice.id) }
            }
        }
        FinePrint(stringResource(R.string.licenses_footer))
    }
}
