package com.zpyin.tools.host

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import com.zpyin.tools.sdk.PluginContract

/** Metadata of an imported plugin, read from plugin.properties; listing never touches plugin code. */
@Immutable
data class PluginInfo(
    val id: String,
    val label: String,
    val description: String,
    val version: String,
    val api: Int,
    val icon: ImageBitmap?,
) {
    val compatible: Boolean get() = PluginContract.isCompatible(api)
}

@Immutable
data class HostState(
    val plugins: List<PluginInfo> = emptyList(),
    val loaded: Boolean = false,
    val busy: Boolean = false,
    /** Last plugin crash (label, stack trace), shown once. */
    val crash: Pair<String, String>? = null,
)
