package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.screens.DriveCheck
import com.merrimentlabs.bookmend.ui.screens.DriveItem
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.DriveSize
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The drive step's sheets and cards drawn at a laptop window and a phone: the hold sheet, the
 * sheet and dialog for a touch-changing accessibility service, and a lone drive being asked about.
 * Each is checked for what it must say and saved as a picture for review.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalRoborazziApi::class)
class DriveSheetShotsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val drive = DriveItem("c", "Samsung BAR", DriveCheck.Done(DriveSize.Known(64_000_000_000)))
    private val options = RoborazziOptions(taskType = RoborazziTaskType.Record)

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        BookmendTheme { Surface(color = MaterialTheme.colorScheme.background) { content() } }
    }

    private fun holdSheet(size: String) {
        show { DrivePicker(listOf(drive), 19_230_966_272, "HP Googlebook 14", false, "c", false, {}, {}, {}, {}, asksForNotifications = true) }
        compose.onNodeWithText(s(R.string.drive_confirm_notifications)).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/sheet-hold-$size.png", roborazziOptions = options)
    }

    private fun adaptedDialog(size: String) {
        show { DrivePicker(listOf(drive), 19_230_966_272, "HP Googlebook 14", false, "c", false, {}, {}, {}, {}, touchAdapted = true) }
        compose.onNodeWithText(s(R.string.drive_confirm_action)).performClick()
        compose.onNodeWithText(s(R.string.drive_confirm_dialog_body, "Samsung BAR (64 GB)")).assertExists()
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/sheet-dialog-$size.png", roborazziOptions = options)
    }

    private fun askingCard(size: String) {
        show { DrivePicker(listOf(DriveItem("a", "SanDisk Ultra", DriveCheck.AskingAccess)), 19_230_966_272, "HP Googlebook 14", false, null, false, {}, {}, {}, {}) }
        compose.onNodeWithText(s(R.string.drive_asking_access), substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/drive-asking-$size.png", roborazziOptions = options)
    }

    @Test @Config(qualifiers = "w1040dp-h660dp-mdpi") fun theHoldSheetInTheDefaultWindow() = holdSheet("laptop")
    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi") fun theHoldSheetOnAPhone() = holdSheet("phone")
    @Test @Config(qualifiers = "w1040dp-h660dp-mdpi") fun theAdaptedDialogInTheDefaultWindow() = adaptedDialog("laptop")
    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi") fun theAdaptedDialogOnAPhone() = adaptedDialog("phone")
    @Test @Config(qualifiers = "w1040dp-h660dp-mdpi") fun aDriveBeingAskedAboutInTheDefaultWindow() = askingCard("laptop")
    @Test @Config(qualifiers = "w412dp-h860dp-xxhdpi") fun aDriveBeingAskedAboutOnAPhone() = askingCard("phone")
}
