package com.merrimentlabs.bookmend.ui

import android.view.View
import android.view.ViewTreeObserver
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Returns once this view, or one inside it, has focus: at once when it has it already. */
suspend fun View.awaitFocus() {
    if (hasFocus()) return
    suspendCancellableCoroutine { waiting ->
        val listener = object : ViewTreeObserver.OnGlobalFocusChangeListener {
            override fun onGlobalFocusChanged(oldFocus: View?, newFocus: View?) {
                if (!hasFocus()) return
                viewTreeObserver.removeOnGlobalFocusChangeListener(this)
                if (waiting.isActive) waiting.resume(Unit)
            }
        }
        viewTreeObserver.addOnGlobalFocusChangeListener(listener)
        waiting.invokeOnCancellation { viewTreeObserver.removeOnGlobalFocusChangeListener(listener) }
    }
}
