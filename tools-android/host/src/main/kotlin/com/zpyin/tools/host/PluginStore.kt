package com.zpyin.tools.host

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.annotation.WorkerThread
import androidx.compose.ui.graphics.asImageBitmap
import com.zpyin.tools.R
import com.zpyin.tools.sdk.PluginContract
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.Collator
import java.util.zip.ZipFile
import kotlin.math.roundToInt

/**
 * Plugin store: packages are imported into private storage, never installed on the system.
 *
 *   files/plugins/<id>/plugin.apk         read-only (required for dynamic loading on Android 14+)
 *                     /lib/<abi>.so       native libraries for the device ABI
 *                     /plugin.properties  metadata; the list reads only this
 *                     /icon.png
 *   files/plugin-data/<id>/               the plugin's own data
 *
 * Replacement goes through a staging directory and a rename, so a failed import never leaves half a plugin.
 */
internal class PluginStore(
    private val context: Context,
    private val packages: PackageReader = ApkReader(context),
    private val pluginAlive: () -> Boolean = { PluginProcess.isAlive(context) },
) {
    private val hostLibs by lazy { PluginLayout.hostLibs(context) }

    /** Lazily resolved inside @WorkerThread methods so constructing PluginStore on main thread does no disk I/O. */
    private val root by lazy { PluginLayout.pluginsDir(context) }
    private val cache = HashMap<String, CachedInfo>()

    private class CachedInfo(val metaTime: Long, val iconTime: Long, val iconPx: Int, val info: PluginInfo)

    private val isDebuggable: Boolean
        get() = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** Lightweight label lookup for crash dialogs without rescanning/decoding every plugin icon. */
    @WorkerThread
    fun readLabel(id: String): String {
        cache[id]?.let { return it.info.label }
        if (!PluginContract.ID_PATTERN.matches(id)) return id
        val meta = File(File(root, id), PluginLayout.META)
        if (!meta.isFile) return id
        return runCatching { PluginLayout.readMeta(meta).label }.getOrNull()?.takeIf { it.isNotEmpty() } ?: id
    }

    /** The last plugin crash as (plugin id, stack trace), removed once read. */
    @WorkerThread
    fun takeCrash(): Pair<String, String>? {
        val file = PluginLayout.crashFile(context)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull()
        file.delete()
        return text?.let { it.substringBefore('\n') to it.substringAfter('\n', "") }
    }

    /**
     * The latest native crash (.so) of the plugin process that was not shown yet. No exception handler
     * sees those, so they come from the system's exit records.
     */
    @WorkerThread
    fun takeNativeCrash(): Pair<String, String>? {
        val exit = context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 16)
            .firstOrNull {
                it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE &&
                    it.processName == context.packageName + PluginLayout.PROCESS_SUFFIX
            } ?: return null
        val seen = File(context.filesDir, PluginLayout.NATIVE_CRASH_SEEN)
        if (exit.timestamp <= (runCatching { seen.readText().toLong() }.getOrNull() ?: 0L)) return null
        seen.writeText(exit.timestamp.toString())
        val id = exit.processStateSummary?.decodeToString().orEmpty()
        return id to "Native crash (signal ${exit.status})\n${exit.description.orEmpty()}"
    }

    @WorkerThread
    fun list(): List<PluginInfo> {
        recoverInterrupted()
        val collator = Collator.getInstance()
        val dirs = root.listFiles().orEmpty()
            .filter { it.isDirectory && PluginContract.ID_PATTERN.matches(it.name) }
        val activeIds = dirs.mapTo(HashSet(dirs.size)) { it.name }
        cache.keys.retainAll(activeIds)
        return dirs
            .map(::readInfo)
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    /**
     * The process can die mid-import (callers hold the import lock, so nothing is in flight here):
     * ".<id>.old" without "<id>" is restored, every other leftover (".<id>.new", ".<id>.del", temp copies)
     * is removed.
     * Plugin data uses the same names while a backup is being restored.
     */
    internal fun recoverInterrupted() {
        for (parent in listOf(root, PluginLayout.dataRoot(context))) {
            parent.listFiles { f -> f.name.startsWith('.') }.orEmpty().forEach { dir ->
                val id = dir.name.removePrefix(".").substringBeforeLast('.')
                val dest = File(parent, id)
                val restore = dir.name.endsWith(".old") && PluginContract.ID_PATTERN.matches(id) && !dest.exists()
                if (!restore || !dir.renameTo(dest)) {
                    if (dir.name.endsWith(".old")) keepLocalFiles(dir, dest)
                    dir.deleteRecursively()
                }
            }
        }
        PluginLayout.restoreDir(context).deleteRecursively()
        context.cacheDir.listFiles { f -> f.name.startsWith("import") && f.name.endsWith(".apk") }.orEmpty().forEach { it.delete() }
    }

    /** Moves files no backup contains (for example a virtual machine's disk) from replaced data to its replacement. */
    internal fun keepLocalFiles(old: File, dest: File) {
        val kept = File(old, PluginContract.NO_BACKUP_DIR)
        val target = File(dest, PluginContract.NO_BACKUP_DIR)
        if (!kept.isDirectory || target.exists()) return
        dest.mkdirs()
        check(kept.renameTo(target)) { "Can't keep the plugin's local files" }
        dest.fsync()
    }

    /** Returns whether it succeeded and a user-facing message. */
    @WorkerThread
    fun import(uri: Uri): Pair<Boolean, String> =
        importFromStream { context.contentResolver.openInputStream(uri) }

    /**
     * Development aid (debuggable builds only): packages (.tplug / .apk) pushed with adb to
     * Android/data/com.zpyin.tools/files/dropins/ are copied to private cache before verification
     * (preventing TOCTOU tampering on shared external storage) and imported on resume.
     */
    @WorkerThread
    fun importDropins(): List<Pair<Boolean, String>> {
        if (!isDebuggable) return emptyList()
        val dir = context.getExternalFilesDir("dropins") ?: return emptyList()
        return dir.listFiles { f -> f.isFile && (f.name.endsWith(".tplug") || f.name.endsWith(".apk")) }.orEmpty().map { f ->
            try {
                importFromStream { f.inputStream() }
            } finally {
                f.delete()
            }
        }
    }

    /** Copies a bounded stream into a private temp file before verification to prevent TOCTOU and OOM/disk abuse. */
    private fun importFromStream(open: () -> InputStream?): Pair<Boolean, String> {
        root.mkdirs()
        val tmp = File.createTempFile(".import", ".apk", root)
        return try {
            val size = open()?.use { input ->
                tmp.outputStream().use { input.copyToBounded(it, MAX_BYTES + 1) }
            }
            when {
                size == null -> false to text(R.string.import_bad_apk)
                size > MAX_BYTES -> false to text(R.string.import_too_large, MAX_BYTES / (1024 * 1024))
                else -> importPackage(tmp)
            }
        } catch (e: Exception) {
            false to text(R.string.import_failed, e.message ?: e.javaClass.simpleName)
        } finally {
            tmp.delete()
        }
    }

    /**
     * Returns whether everything is gone. Both directories are renamed away before deleting, so an
     * interruption leaves no half plugin and no orphaned data, only leftovers for [recoverInterrupted].
     */
    @WorkerThread
    fun remove(id: String): Boolean {
        require(PluginContract.ID_PATTERN.matches(id))
        closePlugin(id)
        cache.remove(id)
        val trash = listOf(PluginLayout.dataDir(context, id), File(root, id)).filter { it.exists() }.map { dir ->
            val target = File(dir.parentFile, ".$id.del").apply { deleteRecursively() }
            if (!dir.renameTo(target)) return false
            target
        }
        return trash.map { it.deleteRecursively() }.all { it }
    }

    /**
     * Closes the screen and the running task of [id], then waits for :plugin to exit so nothing is
     * written to files that are being removed or replaced. Goes on after the timeout in any case.
     */
    private fun closePlugin(id: String) {
        if (!pluginAlive()) return
        context.sendBroadcast(
            Intent(PluginLayout.ACTION_CLOSE_PLUGIN)
                .setPackage(context.packageName)
                .putExtra(PluginLayout.EXTRA_ID, id),
        )
        PluginProcess.awaitExit(CLOSE_WAIT_MS, pluginAlive)
    }

    /** Verifies and installs [apk], which is moved away on success; the caller holds the import lock. */
    @WorkerThread
    internal fun importPackage(apk: File): Pair<Boolean, String> {
        val pkg = packages.read(apk) ?: return false to text(R.string.import_bad_apk)
        val md = pkg.metaData
        val name = pkg.packageName
        val api = md.getInt(PluginContract.META_API, 0)
        val entry = md.getString(PluginContract.META_ENTRY)?.let { if (it.startsWith('.')) name + it else it }
            ?: return false to text(R.string.import_not_plugin)
        val id = md.getString(PluginContract.META_ID) ?: name.removePrefix(PluginContract.PACKAGE_PREFIX)
        val libs = md.getString(PluginContract.META_LIBS).orEmpty()

        if (!name.startsWith(PluginContract.PACKAGE_PREFIX) || api == 0 || !PluginContract.ID_PATTERN.matches(id)) {
            return false to text(R.string.import_not_plugin)
        }
        // The plugin's signers must include every signing certificate of the host.
        val hostSigners = packages.hostSigners()
        if (hostSigners.isEmpty() || !pkg.signers.containsAll(hostSigners)) {
            return false to text(R.string.import_bad_signature)
        }
        when (PluginLayout.compatibility(api, libs, hostLibs)) {
            Compatibility.API -> return false to text(R.string.import_incompatible, api)
            Compatibility.LIBRARIES -> return false to text(R.string.import_libs_mismatch)
            else -> Unit
        }

        // Read everything from the package before it is moved.
        val label = pkg.label()
        val description = pkg.description()
        val iconPx = (96 * context.resources.displayMetrics.density).roundToInt()
        val icon = runCatching { pkg.icon(iconPx) }.getOrNull() // without one the list shows a letter tile

        val stage = File(root, ".$id.new").apply { deleteRecursively(); mkdirs() }
        try {
            val target = File(stage, PluginLayout.APK)
            if (!apk.renameTo(target)) apk.copyTo(target, overwrite = true)
            check(target.setReadOnly())
            if (!extractNativeLibs(target, File(stage, PluginLayout.LIB))) {
                stage.deleteRecursively()
                return false to text(R.string.import_no_abi)
            }
            icon?.let { bitmap ->
                File(stage, PluginLayout.ICON).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            PluginLayout.writeMeta(
                File(stage, PluginLayout.META),
                PluginMeta(
                    label = label,
                    description = description,
                    version = md.getString(PluginContract.META_VERSION) ?: pkg.versionName,
                    api = api,
                    entry = entry,
                    libs = libs,
                ),
            )
            stage.fsyncTree()
            val dest = File(root, id)
            val old = File(root, ".$id.old").apply { deleteRecursively() }
            val replacing = dest.exists()
            if (replacing) {
                closePlugin(id)
                check(dest.renameTo(old))
            }
            try {
                check(stage.renameTo(dest))
            } catch (e: Exception) {
                if (replacing && !dest.exists() && old.exists()) old.renameTo(dest)
                throw e
            }
            root.fsync() // the old version goes only once the new one is safely in place
            cache.remove(id)
            old.deleteRecursively()
        } catch (e: Exception) {
            stage.deleteRecursively()
            throw e
        }
        return true to text(R.string.installed, label)
    }

    /** A plugin that can't be read is listed as damaged, so the user can remove it or import it again. */
    private fun readInfo(dir: File): PluginInfo = runCatching {
        val metaFile = File(dir, PluginLayout.META)
        check(metaFile.isFile && File(dir, PluginLayout.APK).isFile)
        val iconFile = File(dir, PluginLayout.ICON)
        val iconPx = (ICON_DP * context.resources.displayMetrics.density).roundToInt()
        val metaTime = metaFile.lastModified()
        val iconTime = if (iconFile.isFile) iconFile.lastModified() else 0L
        cache[dir.name]?.takeIf { it.metaTime == metaTime && it.iconTime == iconTime && it.iconPx == iconPx }?.let { return it.info }
        val meta = PluginLayout.readMeta(metaFile)
        check(meta.entry.isNotEmpty())
        val info = PluginInfo(
            id = dir.name,
            label = meta.label.ifEmpty { dir.name },
            description = meta.description,
            version = meta.version,
            api = meta.api,
            compatibility = PluginLayout.compatibility(meta.api, meta.libs, hostLibs),
            icon = if (iconTime != 0L) decodeIcon(iconFile, iconPx) else null,
        )
        cache[dir.name] = CachedInfo(metaTime, iconTime, iconPx, info)
        info
    }.getOrElse {
        PluginInfo(dir.name, label = dir.name, description = "", version = "", api = 0, Compatibility.DAMAGED, icon = null)
    }

    private fun decodeIcon(file: File, sizePx: Int) = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ -> decoder.setTargetSize(sizePx, sizePx) }
            .asImageBitmap()
    }.getOrNull()

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    companion object {
        /** Upper bound for an imported package, so a wrong file can't fill the storage. */
        const val MAX_BYTES = 200L * 1024 * 1024
        /** Longer than a closing plugin may take to finish its writes. */
        private const val CLOSE_WAIT_MS = ProcessLifetime.MAX_WAIT_MS + 1_000L
        /** Upper bound for extracted native libraries, protecting against zip bombs. */
        const val MAX_NATIVE_BYTES = 128L * 1024 * 1024

        /**
         * Extracts .so files for the preferred ABI only; entries containing subpaths are skipped.
         * Returns false if the package has native libraries, but none for this device.
         * Android 17 (API 37) Safer DCL enforces read-only permissions on dynamically loaded native libraries.
         */
        internal fun extractNativeLibs(
            apk: File,
            dir: File,
            supportedAbis: Array<String> = Build.SUPPORTED_64_BIT_ABIS,
            maxBytes: Long = MAX_NATIVE_BYTES,
        ): Boolean {
            ZipFile(apk).use { zip ->
                val entries = zip.entries().toList()
                if (entries.none { it.name.startsWith("lib/") && it.name.endsWith(".so") }) return true
                val abi = supportedAbis.firstOrNull { a -> entries.any { it.name.startsWith("lib/$a/") } } ?: return false
                dir.mkdirs()
                var totalBytes = 0L
                for (e in entries) {
                    val name = e.name.removePrefix("lib/$abi/")
                    if (name == e.name || e.isDirectory || '/' in name || !name.endsWith(".so")) continue
                    val libFile = File(dir, name)
                    val remaining = maxBytes - totalBytes
                    val copied = zip.getInputStream(e).use { input ->
                        libFile.outputStream().use { input.copyToBounded(it, remaining + 1) }
                    }
                    totalBytes += copied
                    check(totalBytes <= maxBytes) { "Native libraries exceed ${maxBytes / (1024 * 1024)} MB limit" }
                    check(libFile.setReadOnly()) { "Failed to mark native library read-only: $name" }
                }
            }
            return true
        }
    }
}

/** Copies at most [limit] bytes and returns how many were copied. */
internal fun InputStream.copyToBounded(out: OutputStream, limit: Long): Long {
    val buf = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (total < limit) {
        val n = read(buf, 0, minOf(buf.size.toLong(), limit - total).toInt())
        if (n < 0) break
        out.write(buf, 0, n)
        total += n
    }
    return total
}
