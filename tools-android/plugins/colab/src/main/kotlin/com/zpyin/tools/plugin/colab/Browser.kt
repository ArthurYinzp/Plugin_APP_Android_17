package com.zpyin.tools.plugin.colab

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri

/**
 * Opens [url] as a Custom Tab of the default browser, which keeps the user's Google sign-in and returns
 * here on Back. Browsers without Custom Tabs open it as an ordinary page. False if there is no browser.
 */
internal fun openTab(context: Context, url: String): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE).putExtras(
        Bundle().apply {
            // What androidx.browser's CustomTabsIntent sets; a null session marks the intent as a Custom Tab.
            putBinder("android.support.customtabs.extra.SESSION", null)
            putInt("androidx.browser.customtabs.extra.COLOR_SCHEME", 0) // follow the system
            putInt("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
            putBoolean("android.support.customtabs.extra.ENABLE_URLBAR_HIDING", true) // more room for the notebook
        },
    )
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
