package com.zpyin.tools.host

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.WorkerThread
import com.zpyin.tools.R
import com.zpyin.tools.sdk.ToolPlugin
import dalvik.system.DexClassLoader
import java.io.File

internal class LoadedPlugin(
    val plugin: ToolPlugin,
    val app: ApplicationInfo,
    val resources: Resources,
    val storageDir: File,
)

/** Turns an imported package into a running plugin; used only in the :plugin process. */
internal object PluginLoader {
    /** Reuses the class loader when a plugin is reopened in the same process (the key changes on update). */
    private val loaders = HashMap<String, ClassLoader>()

    /** Reads metadata, creates the class loader and the entry object. */
    @WorkerThread
    fun load(context: Context, id: String, config: Configuration): LoadedPlugin {
        val dir = PluginLayout.pluginDir(context, id)
        val apk = File(dir, PluginLayout.APK)
        check(apk.isFile) { "Plugin package missing" }
        val dataDir = PluginLayout.dataDir(context, id).apply { mkdirs() }
        val meta = PluginLayout.readMeta(File(dir, PluginLayout.META))
        when (PluginLayout.compatibility(meta.api, meta.libs, PluginLayout.hostLibs(context))) {
            Compatibility.API -> error(context.getString(R.string.import_incompatible, meta.api))
            Compatibility.LIBRARIES -> error(context.getString(R.string.import_libs_mismatch))
            else -> Unit
        }
        check(meta.entry.isNotEmpty()) { "Plugin metadata missing entry class" }

        val key = "$id@${apk.lastModified()}:${apk.length()}"
        val loader = synchronized(loaders) {
            loaders.getOrPut(key) {
                loaders.keys.removeAll { it.startsWith("$id@") } // drop the loader of an older version
                DexClassLoader(apk.path, null, File(dir, PluginLayout.LIB).path, PluginLoader::class.java.classLoader)
            }
        }
        val cls = loader.loadClass(meta.entry)
        check(ToolPlugin::class.java.isAssignableFrom(cls)) {
            "${cls.name} does not implement ${ToolPlugin::class.java.name} (plugin built without the SDK R8 rules?)"
        }
        val entry = cls.getDeclaredConstructor().newInstance() as ToolPlugin

        val app = checkNotNull(context.packageManager.archiveInfo(apk.path, 0)?.applicationInfo)
        app.sourceDir = apk.path
        app.publicSourceDir = apk.path
        return LoadedPlugin(entry, app, resources(context, app, config), dataDir)
    }

    /** The plugin's own resources for [config]. */
    @WorkerThread
    fun resources(context: Context, app: ApplicationInfo, config: Configuration): Resources =
        context.packageManager.getResourcesForApplication(app, config)
}
