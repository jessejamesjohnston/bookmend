package com.merrimentlabs.bookmend.util

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import java.util.Locale

/**
 * The locale every number on screen is written in. Bookmend is English only,
 * so a size or a percentage reads "7.7 GB" and "12.5%" whatever the device's
 * language: a German "7,7 GB" or Arabic digits inside English sentences would
 * be half translated.
 */
val UI_NUMBER_LOCALE: Locale = Locale.US

/** Fills [id]'s placeholders with numbers written in [UI_NUMBER_LOCALE], not the device's locale. */
fun Context.englishString(@StringRes id: Int, vararg args: Any): String =
    String.format(UI_NUMBER_LOCALE, resources.getString(id), *args)

/** [englishString] for Compose: a string resource whose numbers are written in [UI_NUMBER_LOCALE]. */
@Composable
fun englishStringResource(@StringRes id: Int, vararg args: Any): String =
    String.format(UI_NUMBER_LOCALE, LocalResources.current.getString(id), *args)
