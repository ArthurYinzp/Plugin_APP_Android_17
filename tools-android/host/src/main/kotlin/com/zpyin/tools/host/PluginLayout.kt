package com.zpyin.tools.host

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.zpyin.tools.sdk.PluginContract
import java.io.File
import java.util.Properties

/**
 * Shared on-disk layout, metadata format, and cross-process constants between [PluginStore] (host
 * process) and [PluginActivity] (:plugin process), eliminating bidirectional coupling between them.
 */
internal object PluginLayout {
    const val APK = "plugin.apk"
    const val LIB = "lib"
    const val META = "plugin.properties"
    const val ICON = "icon.png"

    /** Written by the :plugin process when a plugin crashes; read (and deleted) by the host list. */
    const val CRASH_FILE = "plugin-crash.txt"

    /** Time of the last native plugin crash already shown to the user. */
    const val NATIVE_CRASH_SEEN = "native-crash-seen"

    const val PROCESS_SUFFIX = ":plugin"
    const val EXTRA_ID = "id"
    const val ACTION_CLOSE_PLUGIN = "com.zpyin.tools.action.CLOSE_PLUGIN"

    private const val KEY_LABEL = "label"
    private const val KEY_DESCRIPTION = "description"
    private const val KEY_VERSION = "version"
    private const val KEY_API = "api"
    private const val KEY_ENTRY = "entry"
    private const val KEY_LIBS = "libs"

    /**
     * Packages built before fingerprints existed carry none. They were all compiled against this one set
     * of library versions, so it stands in for the missing value and they stay usable until the next upgrade.
     */
    const val LEGACY_LIBS = "libs-8ff084160646"

    fun pluginsDir(context: Context): File = File(context.filesDir, "plugins")
    fun pluginDir(context: Context, id: String): File = File(pluginsDir(context), id)
    fun dataRoot(context: Context): File = File(context.filesDir, "plugin-data")
    fun dataDir(context: Context, id: String): File = File(dataRoot(context), id)
    /** Staging area of a restore; in the cache, but on the same volume, so results move out by rename. */
    fun restoreDir(context: Context): File = File(context.cacheDir, "restore")

    /** Fingerprint of the shared libraries inside this host. */
    fun hostLibs(context: Context): String = context.packageManager.getApplicationInfo(
        context.packageName,
        PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
    ).metaData?.getString(PluginContract.META_LIBS).orEmpty()

    fun compatibility(api: Int, pluginLibs: String, hostLibs: String): Compatibility = when {
        !PluginContract.isCompatible(api) -> Compatibility.API
        pluginLibs.ifEmpty { LEGACY_LIBS } != hostLibs -> Compatibility.LIBRARIES
        else -> Compatibility.OK
    }

    /**
     * Resolves the crash log path without touching disk (avoids StrictMode main-thread I/O during
     * PluginActivity.onCreate while pointing to the exact same path as `File(filesDir, CRASH_FILE)`).
     */
    fun crashFile(context: Context): File {
        val dataDir = context.applicationInfo.dataDir
        val files = if (!dataDir.isNullOrEmpty()) File(dataDir, "files") else context.filesDir
        return File(files, CRASH_FILE)
    }

    fun readMeta(file: File): PluginMeta {
        val p = Properties().apply { file.inputStream().use(::load) }
        return PluginMeta(
            label = p.getProperty(KEY_LABEL).orEmpty(),
            description = p.getProperty(KEY_DESCRIPTION).orEmpty(),
            version = p.getProperty(KEY_VERSION).orEmpty(),
            api = p.getProperty(KEY_API)?.toIntOrNull() ?: 0,
            entry = p.getProperty(KEY_ENTRY).orEmpty(),
            libs = p.getProperty(KEY_LIBS).orEmpty(),
        )
    }

    fun writeMeta(file: File, meta: PluginMeta) {
        file.outputStream().use { out ->
            Properties().apply {
                setProperty(KEY_LABEL, meta.label)
                setProperty(KEY_DESCRIPTION, meta.description)
                setProperty(KEY_VERSION, meta.version)
                setProperty(KEY_API, meta.api.toString())
                setProperty(KEY_ENTRY, meta.entry)
                setProperty(KEY_LIBS, meta.libs)
            }.store(out, null)
        }
    }
}

internal data class PluginMeta(
    val label: String,
    val description: String,
    val version: String,
    val api: Int,
    val entry: String,
    /** Shared library fingerprint; empty for packages built before it existed. */
    val libs: String = "",
)

internal fun PackageManager.archiveInfo(path: String, flags: Long): PackageInfo? =
    getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags))
