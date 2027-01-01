package com.zpyin.tools.sdk

/**
 * Plugin package contract. A plugin is an APK-format file that is never installed on the system;
 * the host imports it and loads it on demand. These meta-data go under <application> in the
 * plugin's AndroidManifest.xml. The contract only grows; breaking changes must bump [API_VERSION].
 */
object PluginContract {
    /** 2 adds [PluginHost.requestPermissions] and [PluginHost.startTask]; a plugin that uses them declares API 2.
     * 3 adds [TaskType.LONG_RUNNING] and [NO_BACKUP_DIR]. */
    const val API_VERSION = 3
    const val MIN_SUPPORTED_API = 1

    const val PACKAGE_PREFIX = "com.zpyin.tools.plugin."

    const val META_API = "com.zpyin.tools.plugin.API"
    const val META_ID = "com.zpyin.tools.plugin.ID"
    /** Entry class implementing [ToolPlugin]. A leading "." is relative to the package name. */
    const val META_ENTRY = "com.zpyin.tools.plugin.ENTRY"
    const val META_DESCRIPTION = "com.zpyin.tools.plugin.DESCRIPTION"
    const val META_VERSION = "com.zpyin.tools.plugin.VERSION"

    /**
     * Fingerprint of the shared library versions the package was compiled against, added by build-logic.
     * The host declares the same name for itself and only opens plugins with an equal value.
     */
    const val META_LIBS = "com.zpyin.tools.plugin.LIBS"

    /**
     * Directory inside storageDir for large files that can be created again. The host's backup leaves it out,
     * and restoring a backup keeps the one on the device. Since API 3.
     */
    const val NO_BACKUP_DIR = "no-backup"

    /** The plugin ID doubles as a directory name, so only safe characters are allowed. */
    val ID_PATTERN = Regex("[a-z0-9][a-z0-9_-]{0,63}")

    fun isCompatible(api: Int): Boolean = api in MIN_SUPPORTED_API..API_VERSION
}
