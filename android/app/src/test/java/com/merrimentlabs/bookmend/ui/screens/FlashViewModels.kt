package com.merrimentlabs.bookmend.ui.screens

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.KeepAlive
import com.merrimentlabs.bookmend.usb.UsbFlasher
import java.util.concurrent.TimeUnit
import org.junit.Assert.fail
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf

/**
 * The write screens' view models a test makes, each held in a store of its own as a screen's is, so
 * a test can leave a screen the way Android does: by clearing the store.
 */
class FlashViewModels(private val app: Application) {

    private val stores = mutableMapOf<FlashViewModel, ViewModelStore>()

    fun make(request: FlashRequest?, flasher: UsbFlasher): FlashViewModel {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T = checkNotNull(modelClass.cast(FlashViewModel(app, request, flasher)))
        }
        return ViewModelProvider(store, factory)[FlashViewModel::class.java].also { stores[it] = store }
    }

    /** Destroys [vm]'s screen, as a swipe out of Recents or Android reclaiming the activity does. */
    fun leave(vm: FlashViewModel) = checkNotNull(stores.remove(vm)).clear()

    /**
     * Leaves every screen the test made and waits for its writes to return. A write that returned
     * later would stop its service on the next test's Android, and a screen never left would keep
     * listening for unplugs, so that a later test's unplug could find the event buffer full.
     */
    fun leaveAll() {
        stores.keys.toList().forEach(::leave)
        waitForWritesToReturn()
    }
}

/** For tests that show the write screen itself: outside the compose rule, whose end leaves the screen. */
class EveryWriteReturns : ExternalResource() {
    override fun after() = waitForWritesToReturn()
}

private fun waitForWritesToReturn() = waitUntil("every write to return") { !KeepAlive.isHeld() }

/** Runs what reached the main thread, if this is it, until [condition] holds. */
fun waitUntil(what: String, condition: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (true) {
        if (Looper.myLooper() == Looper.getMainLooper()) shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        if (System.nanoTime() > deadline) fail("timed out waiting for $what")
        Thread.sleep(10)
    }
}
