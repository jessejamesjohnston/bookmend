package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.usb.DriveRequirement
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.kit.opticalLabel
import com.merrimentlabs.bookmend.data.CatalogImage
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.sortedByChannel
import com.merrimentlabs.bookmend.data.HardwareId
import com.merrimentlabs.bookmend.ui.CatalogState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.RectangleShape

/**
 * Pick a model, then a version. One adaptive layout for every window: on a
 * phone the list and the model's versions are separate panes with back
 * between them; on a tablet, unfolded foldable or Googlebook window they sit
 * side by side. Resizing moves between the two without losing the choice.
 *
 * @param initialQuery Prefills the search (from a hardware-ID lookup); an
 *   exact model name opens that model directly.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ModelBrowserScreen(
    family: DeviceFamily,
    catalog: CatalogState,
    initialQuery: String?,
    selected: CatalogImage?,
    onRetry: () -> Unit,
    onChoose: (CatalogImage) -> Unit,
) {
    when (catalog) {
        CatalogState.Loading, CatalogState.Unavailable -> CatalogWait(catalog, onRetry)
        is CatalogState.Ready -> {
            val navigator = rememberListDetailPaneScaffoldNavigator<String>()
            val scope = rememberCoroutineScope()
            val images = remember(catalog, family) { catalog.images.filter { it.family == family } }

            // Once: after Back to the list, a rotation or a visit to Settings must not open it again.
            var opened by rememberSaveable(initialQuery) { mutableStateOf(false) }
            LaunchedEffect(initialQuery, images) {
                val exact = images.firstOrNull { it.name.equals(initialQuery, ignoreCase = true) }
                if (!opened && exact != null && navigator.currentDestination?.contentKey == null) {
                    opened = true
                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, exact.name)
                }
            }

            // The open model may be gone from a catalog loaded after Android closed the app: back to the list.
            LaunchedEffect(images) {
                val name = navigator.currentDestination?.contentKey
                if (name != null && images.none { it.name == name }) navigator.navigateBack()
            }

            NavigableListDetailPaneScaffold(
                navigator = navigator,
                listPane = {
                    AnimatedPane {
                        ModelList(
                            family = family,
                            images = images,
                            initialQuery = initialQuery,
                            openModel = navigator.currentDestination?.contentKey,
                            onOpen = { name -> scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, name) } }
                        )
                    }
                },
                detailPane = {
                    AnimatedPane {
                        val name = navigator.currentDestination?.contentKey
                        if (name == null) {
                            CenteredState {
                                Text(
                                    stringResource(R.string.models_pick_prompt),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            ModelDetail(
                                images = images.filter { it.name == name }.sortedByChannel(),
                                selected = selected,
                                onChoose = onChoose
                            )
                        }
                    }
                }
            )
        }
    }
}

/** While the catalog loads, and when it can't be reached, with a way to try again. */
@Composable
internal fun CatalogWait(catalog: CatalogState, onRetry: () -> Unit) {
    if (catalog == CatalogState.Unavailable) UnavailableState(onRetry) else LoadingState()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LoadingState() {
    CenteredState {
        LoadingIndicator()
        Text(stringResource(R.string.models_loading), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun UnavailableState(onRetry: () -> Unit) {
    CenteredState {
        Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.models_unavailable_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.models_unavailable_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onRetry) { Text(stringResource(R.string.action_try_again)) }
    }
}

/** One row per model, grouped under sticky manufacturer headers, filtered as you type. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModelList(
    family: DeviceFamily,
    images: List<CatalogImage>,
    initialQuery: String?,
    openModel: String?,
    onOpen: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(initialQuery.orEmpty()) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val groups = remember(images, query) { groupModels(images, query) }
    // A model picked from the search puts the keyboard away: beside the list (a foldable, a tablet)
    // the field stays on screen, and its keyboard would cover "Use this version".
    val open = { name: String -> keyboard?.hide(); focus.clearFocus(); onOpen(name) }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StepTitle(stringResource(if (family == DeviceFamily.GOOGLEBOOK) R.string.models_title_googlebook else R.string.models_title_chromebook))
            // A search that came with the page is always shown, or it would hide models with no sign of why.
            if (images.size > 12 || !initialQuery.isNullOrBlank()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    label = { Text(stringResource(R.string.models_search)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (family == DeviceFamily.GOOGLEBOOK) {
                item(key = "note") {
                    Row(
                        Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.models_googlebook_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (groups.isEmpty()) {
                item(key = "none") {
                    Text(
                        stringResource(R.string.models_none_found),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
            groups.forEach { (manufacturer, models) ->
                stickyHeader(key = "h:$manufacturer") {
                    Text(
                        manufacturer,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 24.dp, vertical = 8.dp)
                            .semantics { heading() }
                    )
                }
                items(models, key = { "m:${it.name}" }) { model ->
                    ListItem(
                        supportingContent = if (model.isFlex) { { Text(stringResource(R.string.models_flex_label)) } } else null,
                        colors = ListItemDefaults.colors(
                            containerColor = if (model.name == openModel) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
                        ),
                        modifier = Modifier
                            .focusRing(RectangleShape, inside = true)
                            .selectable(selected = model.name == openModel, role = Role.Button) { open(model.name) }
                            .padding(horizontal = 8.dp)
                    ) {
                        Text(model.name)
                    }
                }
            }
        }
    }
}

/** A model's versions as choices, Stable first and marked; then the choice is confirmed. */
@Composable
private fun ModelDetail(images: List<CatalogImage>, selected: CatalogImage?, onChoose: (CatalogImage) -> Unit) {
    val first = images.firstOrNull() ?: return
    var choice by rememberSaveable(first.name) { mutableStateOf(selected?.key) }
    // The choice, else the first version that can be checked (never a preselected dead end). Looked
    // up each time: a choice Android restores may be gone from the catalog Google publishes now.
    val chosen = images.firstOrNull { it.key == choice } ?: images.firstOrNull { it.canBeChecked } ?: first
    StepLayout(
        actions = {
            Button(
                // A version Google published no checksum for can't be proven, so it can't be chosen.
                onClick = { if (chosen.canBeChecked) onChoose(chosen) },
                enabled = chosen.canBeChecked,
                modifier = Modifier.fillMaxWidth().height(56.dp).focusRing(CircleShape)
            ) {
                Text(stringResource(R.string.models_select_version), style = MaterialTheme.typography.titleMedium.opticalLabel())
            }
        }
    ) {
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StepTitle(first.name)
            Text(first.manufacturer, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            stringResource(R.string.models_channel_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() }
        )
        // A model chosen by keyboard puts focus on its chosen version, so the next key works in
        // this pane, not back in the list beside it. Touch input leaves focus alone.
        val chosenOption = remember { FocusRequester() }
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(first.name) {
            if (inputMode.inputMode == InputMode.Keyboard) chosenOption.requestFocus()
        }
        images.forEachIndexed { index, image ->
            ChannelOption(
                image = image,
                recommended = index == 0 && image.channel == "STABLE" && image.canBeChecked,
                isSelected = image.key == chosen.key,
                onSelect = { choice = image.key },
                modifier = if (image.key == chosen.key) Modifier.focusRequester(chosenOption) else Modifier
            )
        }
    }
}

@Composable
private fun ChannelOption(image: CatalogImage, recommended: Boolean, isSelected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedCard(
        border = BorderStroke(
            if (isSelected) 2.dp else 1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        ),
        modifier = modifier.fillMaxWidth().focusRing(CardDefaults.shape).selectable(selected = isSelected, role = Role.RadioButton, onClick = onSelect)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RadioButton(selected = isSelected, onClick = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(channelLabel(image.channel), style = MaterialTheme.typography.titleMedium)
                    if (recommended) {
                        Text(
                            stringResource(R.string.models_channel_recommended),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                versionLine(image)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                sizeLine(image)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!image.canBeChecked) {
                    Text(stringResource(R.string.models_no_checksum), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun channelLabel(channel: String): String = when (channel.uppercase()) {
    "STABLE" -> stringResource(R.string.models_channel_stable)
    "BETA" -> stringResource(R.string.models_channel_beta)
    "DEV" -> stringResource(R.string.models_channel_dev)
    "LTS" -> stringResource(R.string.models_channel_lts)
    "LTC" -> stringResource(R.string.models_channel_ltc)
    "LTR" -> stringResource(R.string.models_channel_ltr)
    else -> channel.lowercase().replaceFirstChar { it.titlecase() }
}

/** A ChromeOS version number as is; a Googlebook build by its publication date, which a person can read. */
@Composable
private fun versionLine(image: CatalogImage): String? =
    image.updated?.let { stringResource(R.string.models_channel_updated, it.format(VERSION_DATE)) }
        ?: image.version?.let { stringResource(R.string.models_channel_version, it) }

/** "Nov 6, 2026": English, as every line of the app is. */
private val VERSION_DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

@Composable
private fun sizeLine(image: CatalogImage): String? {
    val needs = image.imageBytes?.let { formatNeeded(DriveRequirement(it)) } ?: return null
    return image.downloadBytes?.let { stringResource(R.string.models_size_line, formatBytes(it), needs) }
        ?: stringResource(R.string.models_size_line_unknown, needs)
}

/**
 * Distinct models under their manufacturer, both sorted, filtered by [query]:
 * a model matches on its name, its manufacturer, or the hardware ID its
 * recovery screen shows.
 */
internal fun groupModels(images: List<CatalogImage>, query: String): List<Pair<String, List<CatalogImage>>> {
    val q = query.trim()
    return images
        .distinctBy { it.name }
        .filter { image ->
            q.isEmpty() || image.name.contains(q, ignoreCase = true) ||
                image.manufacturer.contains(q, ignoreCase = true) || HardwareId.couldBe(image, q)
        }
        .groupBy { it.manufacturer }
        .toSortedMap(String.CASE_INSENSITIVE_ORDER)
        .map { (manufacturer, models) -> manufacturer to models.sortedBy { it.name.lowercase() } }
}
