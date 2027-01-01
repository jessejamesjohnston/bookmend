package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import androidx.compose.ui.text.style.LineHeightStyle
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.usb.UsbFlasher
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** How sure the finished drive is, in a few words: Google's checksum (of the drive, or only of the download), or every byte read back. */
@Composable
fun VerificationChip(verification: UsbFlasher.Verification, sizeKnown: Boolean = true) {
    val label = when (verification) {
        UsbFlasher.Verification.AUTHENTIC -> R.string.flash_verified_chip
        // The read-back was skipped: only the download is known to match.
        UsbFlasher.Verification.CHECKSUM_ONLY -> R.string.flash_download_verified_chip
        // A file that declared no length: the drive matches what was read, which may not be all of it.
        UsbFlasher.Verification.WRITE_VERIFIED -> if (sizeKnown) R.string.flash_checked_chip else R.string.flash_checked_read_chip
        UsbFlasher.Verification.SKIPPED -> return
    }
    // A label, not a control: it shows the check that passed and does nothing when pressed.
    Row(
        Modifier
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, AssistChipDefaults.shape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(AssistChipDefaults.IconSize))
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    }
}

/** Where the recovery keys come in [AfterFlashGuide]'s steps, counted from 0. */
private const val KEYS_STEP = 2

/**
 * What to do with the drive, in order, with the right recovery keys for the
 * family. Steps follow Google's public help pages for each.
 */
@Composable
fun AfterFlashGuide(family: DeviceFamily, modifier: Modifier = Modifier) {
    val device = stringResource(if (family == DeviceFamily.GOOGLEBOOK) R.string.guide_device_googlebook else R.string.guide_device_chromebook)
    val steps = listOf(
        stringResource(R.string.guide_unplug),
        stringResource(R.string.guide_disconnect),
        stringResource(if (family == DeviceFamily.GOOGLEBOOK) R.string.guide_keys_googlebook else R.string.guide_keys_chromebook),
        stringResource(R.string.guide_insert),
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.guide_title, device),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            val tabletKeys = if (family == DeviceFamily.GOOGLEBOOK) null else stringResource(R.string.guide_keys_tablet)
            steps.forEachIndexed { i, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(24.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelLarge.copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)), color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(step, style = MaterialTheme.typography.bodyMedium)
                        // A tablet has no Esc or Refresh: its own keys, under the same step.
                        if (i == KEYS_STEP && tabletKeys != null) Text(tabletKeys, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.guide_erases), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** "8 min", "40 s", "1 h 5 min": compact and unambiguous. */
fun formatDuration(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min"
    else -> "${seconds / 3600} h" + (seconds % 3600 / 60).let { if (it > 0) " $it min" else "" }
}
