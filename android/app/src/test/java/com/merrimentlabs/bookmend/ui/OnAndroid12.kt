package com.merrimentlabs.bookmend.ui

import android.os.Build
import org.robolectric.util.ReflectionHelpers

/**
 * Runs [block] as Android 12 (API 32) answers SDK_INT, inside the test's own runtime. A separate
 * `@Config(sdk = [32])` would load a fourth Android runtime into the 512 MB test worker.
 */
fun onAndroid12(block: () -> Unit) {
    val real = Build.VERSION.SDK_INT
    ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.S_V2)
    try {
        block()
    } finally {
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", real)
    }
}
