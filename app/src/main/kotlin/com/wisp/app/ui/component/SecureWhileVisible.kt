package com.wisp.app.ui.component

import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import java.util.WeakHashMap

internal object SecureWindowRegistry {
    private val lock = Any()
    private val refCounts = WeakHashMap<Window, Int>()

    fun acquire(window: Window?) {
        if (window == null) return
        synchronized(lock) {
            val next = (refCounts[window] ?: 0) + 1
            refCounts[window] = next
            if (next == 1) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    fun release(window: Window?) {
        if (window == null) return
        synchronized(lock) {
            val cur = refCounts[window] ?: return
            if (cur <= 1) {
                refCounts.remove(window)
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                refCounts[window] = cur - 1
            }
        }
    }
}

/**
 * Blurs the app in recents/screenshots while secret key material is on
 * screen (nsec, ncryptsec, recovery phrase). FLAG_SECURE also blocks
 * non-remote screen casts while the composable is visible, ref-counted per
 * window so closing nested dialogs cannot drop protection early.
 */
@Composable
fun SecureWhileVisible() {
    val context = LocalContext.current
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
        ?: (view as? DialogWindowProvider)?.window
        ?: (context as? android.app.Activity)?.window
    DisposableEffect(window) {
        SecureWindowRegistry.acquire(window)
        onDispose { SecureWindowRegistry.release(window) }
    }
}
