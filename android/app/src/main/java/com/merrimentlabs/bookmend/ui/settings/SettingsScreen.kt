package com.merrimentlabs.bookmend.ui.settings

import com.merrimentlabs.bookmend.ui.theme.takesFocus
import com.merrimentlabs.bookmend.ui.screens.OpenSourceNotices
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.BarMessage
import com.merrimentlabs.bookmend.ui.ExternalLinks
import com.merrimentlabs.bookmend.ui.BarFocusOrder
import com.merrimentlabs.bookmend.ui.MessageBar
import com.merrimentlabs.bookmend.ui.Links
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Settings: Bookmend has nothing to set, so the page is the About block alone, in the family's
 * order for a Merriment Labs app: the app and its version, the studio, the source, privacy, the
 * open-source notices, its license, the updates row, help, and the studio's address.
 */
@Composable
fun SettingsScreen(onLicenses: () -> Unit) {
    val context = LocalContext.current
    // Back from the notices, the keyboard returns to their row. Asked once, as the page comes back.
    var wentToNotices by rememberSaveable { mutableStateOf(false) }
    val fromNotices = remember { wentToNotices }
    LaunchedEffect(Unit) { wentToNotices = false }
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val resources = LocalResources.current
    LaunchedEffect(resources) { withContext(Dispatchers.IO) { OpenSourceNotices.all(resources) } }
    // The bottom message bar: the answer of a check for updates, or a page or an email nothing here opens, one at a time.
    var message by remember { mutableStateOf<BarMessage?>(null) }
    @Composable
    fun WebRow(icon: ImageVector, title: Int, summary: Int, url: String) {
        val row = remember { FocusRequester() }
        SettingsRow(icon, stringResource(title), stringResource(summary), RowGoes.BROWSER, Modifier.focusRequester(row)) {
            if (!ExternalLinks.open(context, url)) message = BarMessage(resources.getString(R.string.about_no_browser, url), from = row)
        }
    }
    val contactRow = remember { FocusRequester() }
    // The bar's buttons come right after the updates row in the keyboard's order.
    val order = remember { BarFocusOrder() }
    SettingsFrame(stringResource(R.string.settings_title), bar = { MessageBar(message, onDismiss = { message = null }, order = order) }, barShowing = message != null) {
        SectionLabel(stringResource(R.string.about_section))
        RowsCard {
            AboutHeader(version)
            RowDivider()
            WebRow(Icons.Outlined.Person, R.string.about_maker, R.string.about_maker_summary, Links.MAKER)
            RowDivider()
            WebRow(Icons.Outlined.Code, R.string.about_source, R.string.about_source_summary, Links.REPO)
            RowDivider()
            WebRow(Icons.Outlined.Shield, R.string.about_privacy, R.string.about_privacy_summary, Links.PRIVACY)
            RowDivider()
            SettingsRow(Icons.Outlined.Description, stringResource(R.string.licenses_title), stringResource(R.string.about_licenses_summary), RowGoes.IN_APP, Modifier.takesFocus(fromNotices)) {
                wentToNotices = true
                onLicenses()
            }
            RowDivider()
            WebRow(Icons.Outlined.Gavel, R.string.about_license, R.string.about_license_summary, Links.LICENSE)
            RowDivider()
            UpdatesRow(version, onAnswer = { message = it }, order = order, barShowing = message != null)
            RowDivider()
            WebRow(Icons.AutoMirrored.Outlined.HelpOutline, R.string.about_help, R.string.about_help_summary, Links.HELP)
            RowDivider()
            val subject = stringResource(R.string.about_header, version)
            SettingsRow(Icons.Outlined.MailOutline, stringResource(R.string.about_contact), Links.CONTACT, RowGoes.EMAIL, Modifier.focusRequester(contactRow)) {
                if (!ExternalLinks.email(context, Links.CONTACT, subject)) message = BarMessage(resources.getString(R.string.about_contact_copied), long = true, from = contactRow)
            }
        }
        FinePrint(stringResource(R.string.about_copyright))
    }
}

/** The app's icon tile, then "Bookmend <version>" over the tagline. */
@Composable
private fun AboutHeader(version: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))) {
            // The launcher shows the middle 72 of each layer's 108 units; scaling by 1.5 shows the same.
            for (layer in listOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground)) {
                Image(painterResource(layer), contentDescription = null, modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = 1.5f, scaleY = 1.5f))
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(stringResource(R.string.about_header, version), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.about_description), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
