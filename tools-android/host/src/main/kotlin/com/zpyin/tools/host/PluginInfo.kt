package com.zpyin.tools.host

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap

/** Metadata of an imported plugin, read from plugin.properties; listing never touches plugin code. */
@Immutable
data class PluginInfo(
    val id: String,
    val label: String,
    val description: String,
    val version: String,
    val api: Int,
    val compatibility: Compatibility,
    val icon: ImageBitmap?,
) {
    val compatible: Boolean get() = compatibility == Compatibility.OK
}

/** Whether this host can run a plugin, and if not, why. DAMAGED: files are missing or unreadable. */
enum class Compatibility { OK, API, LIBRARIES, DAMAGED }

/** Size of a plugin icon in the list, in dp; icons are decoded at exactly this size. */
internal const val ICON_DP = 52

@Immutable
data class HostState(
    val plugins: List<PluginInfo> = emptyList(),
    val loaded: Boolean = false,
    val busy: Boolean = false,
    /** Last plugin crash (label, stack trace), shown once. */
    val crash: Pair<String, String>? = null,
)
