package com.merrimentlabs.kit

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

/**
 * How one page replaces another, the same in every Merriment Labs app; each keeps an identical copy.
 *
 * Opening moves toward the start of the line and Back moves the other way. The old page goes first,
 * quickly, then the next one fades in as it settles, so two pages of text are never drawn through
 * each other. [travel] is how far a page moves in pixels: 48dp, negated in a right-to-left layout.
 * With Android's animations off every page simply appears; [animationsOff] is asked at each change.
 */
class PageMotion(private val travel: Int, private val animationsOff: () -> Boolean) {
    val open: EnterTransition get() = arrive(travel)
    val openUnder: ExitTransition get() = leave(-travel)
    val back: EnterTransition get() = arrive(-travel)
    val backOver: ExitTransition get() = leave(travel)

    private fun arrive(from: Int): EnterTransition {
        if (animationsOff()) return EnterTransition.None
        return slideInHorizontally(tween(SCREEN_MS - LEAVE_MS, LEAVE_MS, EaseOut)) { from } +
            fadeIn(tween(SCREEN_MS - LEAVE_MS, LEAVE_MS, EaseOut))
    }

    private fun leave(to: Int): ExitTransition {
        if (animationsOff()) return ExitTransition.None
        return slideOutHorizontally(tween(LEAVE_MS, easing = LinearEasing)) { to } + fadeOut(tween(LEAVE_MS, easing = LinearEasing))
    }

    companion object {
        /** A whole page change, and the part of it the old page takes to go. */
        const val SCREEN_MS = 300
        const val LEAVE_MS = 80

        /** How far a page moves, in dp. */
        const val TRAVEL_DP = 48

        /** The house ease-out. */
        val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    }
}
