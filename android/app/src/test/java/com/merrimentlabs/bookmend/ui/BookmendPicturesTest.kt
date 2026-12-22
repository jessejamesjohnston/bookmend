package com.merrimentlabs.bookmend.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.CatalogFetcher
import com.merrimentlabs.bookmend.data.CatalogParser
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.PictureCatalog
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.screens.FinishedLayout
import com.merrimentlabs.bookmend.ui.screens.FlashUiState
import com.merrimentlabs.bookmend.ui.screens.ModelBrowserScreen
import com.merrimentlabs.bookmend.ui.screens.WorkingLayout
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.DriveSize
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.pictures.Look
import com.merrimentlabs.pictures.PictureKit
import com.merrimentlabs.pictures.PictureStage
import com.merrimentlabs.pictures.PictureWindow
import com.merrimentlabs.pictures.Shot
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

/**
 * Bookmend's steps as reference pictures (see PictureKit): models named as in Google's public
 * catalog, invented drives, and no real write.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookmendPicturesTest(@Suppress("unused") private val file: String, private val shot: Shot, private val look: Look) {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun picture() = PictureKit.check(compose, shot, look)

    companion object {
        private val FOLD = Look(PictureWindow.FOLD)
        /** The least height a write is watched in: its stop button must stay in sight. */
        private val SHORT = listOf(Look(PictureWindow.PHONE_LANDSCAPE), Look(PictureWindow.PHONE_LANDSCAPE, fontScale = 2f), Look(PictureWindow.SMALLEST))
        private const val MODEL = "Lenovo Chromebook Plus 2-in-1 (14\", 10)"
        private val CATALOG = CatalogParser.chromeOs(PictureCatalog.chromeOs, false)
        private const val IMAGE_BYTES = 4_619_026_944

        /** The whole app at [route], over the public catalog's sample. */
        private fun PictureStage.app(route: String? = null) {
            val wizard = WizardViewModel(SavedStateHandle(), RecoveryRepository(CatalogFetcher { url ->
                if (url == RecoveryRepository.CHROMEOS_URL) PictureCatalog.chromeOs else throw IOException("offline")
            }, Dispatchers.Unconfined))
            wizard.chooseFamily(DeviceFamily.CHROMEBOOK)
            lateinit var nav: NavHostController
            setContent {
                nav = rememberNavController()
                Themed { RecoveryApp(wizard = wizard, navController = nav) }
            }
            waitForLabel("Settings")
            if (route != null) {
                activity!!.runOnUiThread { nav.navigate(route) }
                advance(PictureStage.SETTLE_MS)
            }
        }

        @Composable
        private fun Themed(content: @Composable () -> Unit) = BookmendTheme {
            Surface(color = MaterialTheme.colorScheme.background) { content() }
        }

        private fun PictureStage.screen(content: @Composable () -> Unit) = setContent { Themed(content) }

        private fun PictureStage.drives(confirming: String?) = screen {
            DrivePicker(
                listOf(
                    DriveItem("a", "SanDisk Ultra", DriveCheck.Done(DriveSize.Known(64_000_000_000))),
                    DriveItem("b", "Samsung BAR", DriveCheck.Done(DriveSize.Known(128_000_000_000))),
                    DriveItem("c", "Old keychain drive", DriveCheck.Done(DriveSize.Known(2_000_000_000))),
                ),
                IMAGE_BYTES, MODEL, false, confirming, false, {}, {}, {}, {},
            )
        }

        private val SHOTS = listOf(
            Shot("welcome", "start", Look.EVERY + FOLD) { app() },
            Shot("family", "choose", Look.EVERY + FOLD) { app(Route.Family.pattern) },
            Shot("models", "list", Look.EVERY + FOLD) {
                app("models")
                waitForText(CATALOG.first().name)
            },
            Shot("models", "versions", Look.EVERY + FOLD) {
                screen {
                    ModelBrowserScreen(
                        DeviceFamily.CHROMEBOOK, CatalogState.Ready(CATALOG), null, null, {}, {},
                    )
                }
                tap(CATALOG.first().name)
            },
            Shot("drive", "choose", Look.EVERY + FOLD) { drives(confirming = null) },
            Shot("drive", "confirm", Look.BRIEF + Look(PictureWindow.LAPTOP)) { drives(confirming = "a") },
            Shot("write", "under-way", Look.EVERY + FOLD + SHORT) {
                val state = FlashUiState(stepText = context.getString(R.string.step_writing_usb), progress = 0.42f, secondsLeft = 340)
                screen { WorkingLayout(state, progress = { state.progress }, onSkipCheck = {}, onStop = {}) }
            },
            Shot("write", "done", Look.EVERY + FOLD) {
                val state = FlashUiState(
                    stepText = context.getString(R.string.flash_success_verified),
                    isFinished = true, verification = UsbFlasher.Verification.AUTHENTIC,
                )
                screen { FinishedLayout(state, DeviceFamily.CHROMEBOOK, {}, {}) }
            },
            Shot("settings", "about", Look.EVERY + FOLD) {
                app()
                tapLabel("Settings")
                waitForText("About")
            },
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots(): List<Array<Any>> {
            PictureKit.assertNoStrays(SHOTS)
            return Shot.cases(SHOTS)
        }
    }
}
