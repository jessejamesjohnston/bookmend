package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.ui.screens.CatalogWait
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NamedNavArgument
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.screens.DriveScreen
import com.merrimentlabs.bookmend.ui.screens.EraseScreen
import com.merrimentlabs.bookmend.ui.screens.FamilyScreen
import com.merrimentlabs.bookmend.ui.screens.FlashScreen
import com.merrimentlabs.bookmend.ui.screens.IdentifyScreen
import com.merrimentlabs.bookmend.ui.screens.LicensesScreen
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.screens.WelcomeScreen
import com.merrimentlabs.bookmend.ui.settings.SettingsScreen
import com.merrimentlabs.bookmend.usb.UsbFlasher
import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument

/**
 * Every destination and where each choice leads. Screens get callbacks, not the controller,
 * which keeps them previewable and testable on their own.
 *
 * @param onUseFile Opens the file picker.
 * @param onHome Clears the choices and goes back to the welcome screen.
 */
internal fun NavGraphBuilder.wizardScreens(
    wizard: WizardViewModel,
    navController: NavHostController,
    onUseFile: () -> Unit,
    onHome: () -> Unit,
    flasher: ((Application) -> UsbFlasher)?,
) {
    wizardScreen(Route.Welcome.pattern) {
        val fileCheck by wizard.fileCheck.collectAsStateWithLifecycle()
        val fileNote = when (val check = fileCheck) {
            FileCheck.Checking -> R.string.welcome_checking_file
            is FileCheck.Refused -> check.message
            else -> null
        }
        WelcomeScreen(
            onStart = { navController.navigate(Route.Family.pattern) },
            onUseFile = onUseFile,
            fileNote = fileNote?.let { stringResource(it) }
        )
    }
    wizardScreen(Route.Family.pattern) {
        val family by wizard.family.collectAsStateWithLifecycle()
        FamilyScreen(
            selected = family,
            onChoose = { chosen ->
                wizard.chooseFamily(chosen)
                navController.navigate(
                    if (chosen == DeviceFamily.CHROMEBOOK) Route.Identify.pattern else Route.Models.withQuery()
                )
            }
        )
    }
    wizardScreen(Route.Identify.pattern) {
        val catalog by wizard.catalog.collectAsStateWithLifecycle()
        IdentifyScreen(
            catalog = catalog,
            identify = wizard::identify,
            onRetry = wizard::retryCatalog,
            onFound = { name -> navController.navigate(Route.Models.withQuery(name)) },
            onBrowse = { navController.navigate(Route.Models.withQuery()) }
        )
    }
    wizardScreen(
        Route.Models.pattern,
        arguments = listOf(navArgument(Route.ARG_QUERY) { type = NavType.StringType; nullable = true })
    ) { backStack ->
        val catalog by wizard.catalog.collectAsStateWithLifecycle()
        val family by wizard.family.collectAsStateWithLifecycle()
        val image by wizard.image.collectAsStateWithLifecycle()
        ModelBrowserScreen(
            family = family ?: DeviceFamily.CHROMEBOOK,
            catalog = catalog,
            initialQuery = backStack.arguments?.getString(Route.ARG_QUERY)?.let(Uri::decode),
            selected = image,
            onRetry = wizard::retryCatalog,
            onChoose = { chosen ->
                wizard.chooseImage(chosen)
                navController.navigate(Route.Drive.pattern)
            }
        )
    }
    driveScreens(wizard, navController, onHome, flasher)
    composable(Route.Licenses.pattern) { LicensesScreen() }
    composable(Route.Settings.pattern) { SettingsScreen(onLicenses = { navController.navigate(Route.Licenses.pattern) }) }
}

/** A screen under the wizard's bar. It keeps the bar's room for itself, so it stays put while the bar comes or goes. */
private fun NavGraphBuilder.wizardScreen(pattern: String, arguments: List<NamedNavArgument> = emptyList(), content: @Composable (NavBackStackEntry) -> Unit) =
    composable(pattern, arguments) { entry -> Box(Modifier.padding(top = WizardBarHeight)) { content(entry) } }

/** The drive steps for writing and for erasing, and the screens that do the work. */
private fun NavGraphBuilder.driveScreens(
    wizard: WizardViewModel,
    navController: NavHostController,
    onHome: () -> Unit,
    flasher: ((Application) -> UsbFlasher)?,
) {
    wizardScreen(Route.Drive.pattern) {
        val image by wizard.image.collectAsStateWithLifecycle()
        val file by wizard.localImage.collectAsStateWithLifecycle()
        if (image == null && file == null) {
            // Android rebuilt this screen: the chosen version is found again once the catalog loads.
            val catalog by wizard.catalog.collectAsStateWithLifecycle()
            CatalogWait(catalog, wizard::retryCatalog)
            // Google no longer lists it: back to the models, to choose another.
            LaunchedEffect(catalog) {
                if (catalog is CatalogState.Ready && navController.currentDestination?.route == Route.Drive.pattern) {
                    navController.popBackStack(Route.Models.pattern, inclusive = false)
                }
            }
            return@wizardScreen
        }
        DriveScreen(
            requiredBytes = image?.imageBytes,
            targetName = image?.name,
            eraseOnly = false,
            onConfirmed = { grant ->
                if (wizard.confirmWrite(grant)) navController.navigate(Route.Flash.pattern)
            }
        )
    }
    wizardScreen(Route.EraseDrive.pattern) {
        DriveScreen(
            requiredBytes = null,
            targetName = null,
            eraseOnly = true,
            onConfirmed = { grant ->
                wizard.holdConfirmed(grant)
                navController.navigate(Route.EraseFlash.pattern)
            }
        )
    }
    // The write and erase screens take the hold's grant themselves, once. Rebuilt by
    // Android after the app was closed, they find none and ask for the drive again.
    wizardScreen(Route.Flash.pattern) {
        FlashScreen(
            takeRequest = wizard::takeFlashRequest,
            onFinish = onHome,
            onChooseDriveAgain = { navController.popBackStack(Route.Drive.pattern, inclusive = false) },
            // From the start, so Back from the erase's drive step leads home, not to this screen.
            onEraseDrive = { navController.navigate(Route.EraseDrive.pattern) { popUpTo(Route.Welcome.pattern) } },
            flasher = flasher
        )
    }
    wizardScreen(Route.EraseFlash.pattern) {
        EraseScreen(
            takeGrant = wizard::takeEraseGrant,
            onFinish = onHome,
            onChooseDriveAgain = { navController.popBackStack(Route.EraseDrive.pattern, inclusive = false) },
            flasher = flasher
        )
    }
}
