package com.wineff.akonmoney.ui.feature.sync.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import java.util.WeakHashMap

private object SecureHolders {
    val counts: WeakHashMap<Activity, Int> = WeakHashMap()
}

@Composable
fun SecureWindow() {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(activity) {
        SecureHolders.counts[activity] = (SecureHolders.counts[activity] ?: 0) + 1
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            val left = (SecureHolders.counts[activity] ?: 1) - 1
            if (left > 0) {
                SecureHolders.counts[activity] = left
            } else {
                SecureHolders.counts.remove(activity)
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
