package com.merrimentlabs.bookmend.ui

import androidx.compose.ui.zIndex
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.AnimatedVisibility
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.kit.PageMotion
import androidx.compose.runtime.remember
import android.provider.Settings
import androidx.compose.ui.platform.LocalDensity
import com.merrimentlabs.bookmend.util.englishStringResource
import com.merrimentlabs.bookmend.usb.PickedImageCheck
import com.merrimentlabs.bookmend.usb.UsbFlasher
import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bookmend's wizard: Welcome, then Device (family, model), Drive, Write.
 *
 * Choices live in [WizardViewModel] (activity-scoped), so every screen reads
 * the same state and rotation, resizing and process death keep it. The bar is
 * [WizardTopBar] and the destinations are [wizardScreens].
 *
 * @param onRouteChanged Lets the activity follow the wizard (Continue On is
 *   offered on the choosing steps and withheld while a drive is being written).
 * @param settingsRequests Goes up each time the keyboard shortcut for Settings is pressed.
 * @param flasher Builds the flasher for the write and erase screens; tests pass a simulated drive.
 */
@Composable
fun RecoveryApp(
    wizard: WizardViewModel,
    navController: NavHostController = rememberNavController(),
    onRouteChanged: (Route?) -> Unit = {},
    settingsRequests: Int = 0,
    flasher: ((Application) -> UsbFlasher)? = null,
) {
    val entry by navController.currentBackStackEntryAsState()
    val route = Route.of(entry?.destination?.route)
    LaunchedEffect(route) { onRouteChanged(route) }

    // A choice made on another device (Continue On) lands on the same model.
    // It waits for the graph's first destination: on a cold start the handoff
    // can be ready before the NavHost has set its graph.
    val handoff by wizard.handoffRoute.collectAsStateWithLifecycle()
    val graphReady = entry != null
    LaunchedEffect(handoff, graphReady) {
        if (graphReady && !Route.isBusy(route)) handoff?.let { target ->
            navController.popBackStack(Route.Welcome.pattern, inclusive = false)
            navController.navigate(Route.Family.pattern)
            navController.navigate(target)
            wizard.handoffShown()
        }
    }

    val pickFile = rememberFilePick(wizard, route, onAccepted = { navController.navigate(Route.Drive.pattern) })

    fun home() {
        wizard.reset()
        navController.popBackStack(Route.Welcome.pattern, inclusive = false)
    }

    // Ctrl+comma, counted by the activity: opens Settings unless a drive is being written.
    LaunchedEffect(settingsRequests) {
        if (settingsRequests > 0 && !Route.isBusy(route) && route != Route.Settings) navController.navigate(Route.Settings.pattern)
    }

    // Not over a write or an erase, whose screen is about its own drive, nor before it is known where the app opens.
    if (graphReady && !Route.isBusy(route)) LeftWriteNotice(onErase = { navController.navigate(Route.EraseDrive.pattern) { popUpTo(Route.Welcome.pattern) } })

    Scaffold { padding ->
        // Settings and its notices page carry their own bar. This one fades as they come and go,
        // showing the step it belongs to until it is gone; the screens under it keep its room.
        val hasOwnBar = route == Route.Settings || route == Route.Licenses
        val barRoute = remember { arrayOfNulls<Route>(1) }
        if (!hasOwnBar) barRoute[0] = route
        val still = rememberAnimationsOff()
        AnimatedVisibility(
            visible = !hasOwnBar,
            modifier = Modifier.zIndex(1f),
            enter = if (still()) EnterTransition.None else fadeIn(tween(PageMotion.SCREEN_MS - PageMotion.LEAVE_MS, PageMotion.LEAVE_MS, PageMotion.EaseOut)),
            exit = if (still()) ExitTransition.None else fadeOut(tween(PageMotion.LEAVE_MS, easing = LinearEasing)),
        ) {
            WizardTopBar(
                route = barRoute[0],
                onHome = ::home,
                onUp = { navController.navigateUp() },
                onSettings = { navController.navigate(Route.Settings.pattern) },
                onEraseDrive = { navController.navigate(Route.EraseDrive.pattern) }
            )
        }
        // Every Merriment Labs app changes page this way. With predictive back, the system drives the pop.
        val motion = rememberPageMotion()
        NavHost(
            navController = navController,
            startDestination = Route.Welcome.pattern,
            modifier = Modifier.padding(padding),
            enterTransition = { motion.open },
            exitTransition = { motion.openUnder },
            popEnterTransition = { motion.back },
            popExitTransition = { motion.backOver }
        ) {
            wizardScreens(wizard, navController, onUseFile = pickFile, onHome = ::home, flasher = flasher)
        }
    }
}

/** The house page motion, at this screen's density. Bookmend lays out left to right only. */
@Composable
internal fun rememberPageMotion(): PageMotion {
    val still = rememberAnimationsOff()
    val travel = with(LocalDensity.current) { PageMotion.TRAVEL_DP.dp.roundToPx() }
    return remember(still, travel) { PageMotion(travel, still) }
}

/** Asks whether Android's animations are off now. */
@Composable
private fun rememberAnimationsOff(): () -> Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) { { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f } }
}

/**
 * A picked file is checked before the drive step, with the rule the write applies; a file that
 * isn't a recovery image is refused on the welcome screen, saying what is expected. The pick
 * belongs to the visit of the welcome screen that opened the picker (the wizard numbers visits):
 * an answer that comes back to any other visit is dropped.
 *
 * @return Opens the picker.
 */
@Composable
private fun rememberFilePick(wizard: WizardViewModel, route: Route?, onAccepted: () -> Unit): () -> Unit {
    val appContext = LocalContext.current.applicationContext
    val fileCheck by wizard.fileCheck.collectAsStateWithLifecycle()
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            wizard.checkPickedFile(uri.toString()) { picked -> withContext(Dispatchers.IO) { PickedImageCheck(appContext).refusal(picked) } }
        }
    }
    LaunchedEffect(route) {
        when {
            route == Route.Welcome -> wizard.welcomeShown()
            route != null -> wizard.welcomeLeft()
        }
    }
    LaunchedEffect(fileCheck, route) {
        if (route != Route.Welcome) return@LaunchedEffect
        val accepted = wizard.takeAcceptedFile() ?: return@LaunchedEffect
        wizard.chooseLocalImage(accepted)
        onAccepted()
    }
    return { wizard.pickStarted(); filePicker.launch(arrayOf("*/*")) }
}

/**
 * Three segments under the title, the current one in the accent: where you
 * are in Device, Drive, Write. Read by screen readers as one phrase.
 */
@Composable
fun WizardSteps(current: Int, modifier: Modifier = Modifier) {
    val labels = listOf(R.string.step_label_device, R.string.step_label_drive, R.string.step_label_write)
        .map { stringResource(it) }
    val description = englishStringResource(R.string.step_progress_description, current, Route.STEPS, labels[current - 1])
    Column(modifier.widthIn(max = 360.dp).clearAndSetSemantics { contentDescription = description }) {
        Text(labels[current - 1], style = MaterialTheme.typography.titleMedium)
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
        ) {
            for (step in 1..Route.STEPS) {
                val fill by animateFloatAsState(if (step <= current) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "step$step")
                Box(
                    Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fill)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .align(Alignment.CenterStart)
                    )
                }
            }
        }
    }
}
