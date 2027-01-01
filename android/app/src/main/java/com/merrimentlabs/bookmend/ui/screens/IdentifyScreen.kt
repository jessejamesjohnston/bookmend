package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.kit.opticalLabel
import com.merrimentlabs.bookmend.ui.CatalogState
import com.merrimentlabs.bookmend.ui.IdentifyResult
import com.merrimentlabs.bookmend.ui.art.RecoveryScreenLaptop
import com.merrimentlabs.bookmend.ui.isShortWindow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.RectangleShape

/**
 * Chromebooks name themselves on the recovery screen ("SPHERION C4B-K3E").
 * Typing that finds the exact model; browsing is the fallback.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IdentifyScreen(
    catalog: CatalogState,
    identify: (String) -> IdentifyResult,
    onRetry: () -> Unit,
    onFound: (String) -> Unit,
    onBrowse: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var result by rememberSaveable(stateSaver = IdentifyResultSaver) { mutableStateOf<IdentifyResult?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val ready = catalog is CatalogState.Ready

    fun submit() {
        if (!ready || input.isBlank()) return
        keyboard?.hide()
        val found = identify(input)
        result = found
        if (found is IdentifyResult.Match) onFound(found.modelName)
    }

    StepLayout(
        actions = {
            Button(
                onClick = ::submit,
                enabled = ready && input.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(56.dp).focusRing(CircleShape)
            ) {
                if (catalog is CatalogState.Loading) {
                    LoadingIndicator(Modifier.size(24.dp))
                } else {
                    Text(stringResource(R.string.identify_find), style = MaterialTheme.typography.titleMedium.opticalLabel())
                }
            }
            OutlinedButton(onClick = onBrowse, modifier = Modifier.fillMaxWidth().minButtonHeight().focusRing(CircleShape)) {
                Text(stringResource(R.string.identify_browse))
            }
        }
    ) {
        if (!isShortWindow()) RecoveryScreenLaptop(Modifier.fillMaxWidth().height(120.dp).padding(top = 8.dp))
        StepTitle(stringResource(R.string.identify_title))
        StepBody(stringResource(R.string.identify_body))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it; result = null },
            label = { Text(stringResource(R.string.identify_field)) },
            singleLine = true,
            isError = result is IdentifyResult.NoMatch,
            supportingText = if (result !is IdentifyResult.NoMatch) null else {
                { Text(stringResource(R.string.identify_no_match), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            modifier = Modifier.fillMaxWidth()
        )
        (result as? IdentifyResult.Several)?.let { several ->
            Text(
                stringResource(R.string.identify_several),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            several.modelNames.forEach { name ->
                ListItem(modifier = Modifier.fillMaxWidth().focusRing(RectangleShape, inside = true).clickable { onFound(name) }) {
                    Text(name)
                }
            }
        }
        if (catalog is CatalogState.Unavailable) {
            Text(stringResource(R.string.models_unavailable_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.models_unavailable_body), style = MaterialTheme.typography.bodyMedium)
            TextButton(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onRetry) { Text(stringResource(R.string.action_try_again)) }
        }
    }
}

/** Saves a search result as plain strings: its kind, then the names or the text it carries. */
private val IdentifyResultSaver: Saver<IdentifyResult?, Any> = listSaver(
    save = { result ->
        when (result) {
            null -> emptyList()
            is IdentifyResult.Match -> listOf("match", result.modelName)
            is IdentifyResult.Several -> listOf("several") + result.modelNames
            is IdentifyResult.NoMatch -> listOf("none", result.input)
        }
    },
    restore = { saved ->
        when (saved.firstOrNull()) {
            "match" -> IdentifyResult.Match(saved[1])
            "several" -> IdentifyResult.Several(saved.drop(1))
            "none" -> IdentifyResult.NoMatch(saved[1])
            else -> null
        }
    }
)
