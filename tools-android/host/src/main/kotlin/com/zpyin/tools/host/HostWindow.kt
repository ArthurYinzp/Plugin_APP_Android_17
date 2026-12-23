package com.zpyin.tools.host

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.StrictMode
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

/** Debuggable builds only: main-thread I/O, leaks etc. are reported to logcat. */
internal fun enableStrictModeIfDebuggable(context: Context) {
    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
    StrictMode.setThreadPolicy(
        StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build(),
    )
    StrictMode.setVmPolicy(
        StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build(),
    )
}

/**
 * Draws behind fully transparent status and navigation bars. Bar icons follow light/dark mode
 * unless [darkBackground] overrides it (`true` = dark background / light icons, `false` = light
 * background / dark icons). Navigation-bar contrast enforcement is off so 3-button navigation gets
 * no grey scrim either. Call before super.onCreate(); content handles insets itself.
 */
internal fun ComponentActivity.enableTransparentEdgeToEdge(darkBackground: Boolean? = null) {
    val style = when (darkBackground) {
        true -> SystemBarStyle.dark(Color.TRANSPARENT)
        false -> SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        null -> SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
    }
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    window.isNavigationBarContrastEnforced = false
}
