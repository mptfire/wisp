package com.wisp.app.ui.component

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Blurs the app in recents/screenshots while secret key material is on
 * screen (nsec, ncryptsec, recovery phrase). FLAG_SECURE also blocks
 * non-remote screen casts while the composable is visible.
 */
@Composable
fun SecureWhileVisible() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = (context as? android.app.Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
