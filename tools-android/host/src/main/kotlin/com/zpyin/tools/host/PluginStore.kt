package com.zpyin.tools.host

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.annotation.WorkerThread
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.zpyin.tools.R
import com.zpyin.tools.sdk.PluginContract
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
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
internal class PluginStore(private val context: Context) {
    /** Lazily resolved inside @WorkerThread methods so constructing PluginStore on main thread does no disk I/O. */
    private val root by lazy { PluginLayout.pluginsDir(context) }
    private val cache = HashMap<String, CachedInfo>()

    private class CachedInfo(val metaTime: Long, val iconTime: Long, val info: PluginInfo)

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

    @WorkerThread
    fun list(): List<PluginInfo> {
        recoverInterrupted()
        val collator = Collator.getInstance()
        val dirs = root.listFiles().orEmpty()
            .filter { it.isDirectory && PluginContract.ID_PATTERN.matches(it.name) }
        val activeIds = dirs.mapTo(HashSet(dirs.size)) { it.name }
        cache.keys.retainAll(activeIds)
        return dirs
            .mapNotNull(::readInfo)
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    /**
     * The process can die mid-import (callers hold the import lock, so nothing is in flight here):
     * ".<id>.old" without "<id>" is restored, every other leftover (".<id>.new", temp copies) is removed.
     */
    internal fun recoverInterrupted() {
        root.listFiles { f -> f.name.startsWith('.') }.orEmpty().forEach { dir ->
            val id = dir.name.removePrefix(".").substringBeforeLast('.')
            val dest = File(root, id)
            val restore = dir.name.endsWith(".old") && PluginContract.ID_PATTERN.matches(id) && !dest.exists()
            if (!restore || !dir.renameTo(dest)) dir.deleteRecursively()
        }
        context.cacheDir.listFiles { f -> f.name.startsWith("import") && f.name.endsWith(".apk") }.orEmpty().forEach { it.delete() }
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

    /** Copies a bounded stream into a private cache temp file before verification to prevent TOCTOU and OOM/disk abuse. */
    private fun importFromStream(open: () -> InputStream?): Pair<Boolean, String> {
        val tmp = File.createTempFile("import", ".apk", context.cacheDir)
        return try {
            val size = open()?.use { input ->
                tmp.outputStream().use { input.copyToBounded(it, MAX_BYTES + 1) }
            }
            when {
                size == null -> false to text(R.string.import_bad_apk)
                size > MAX_BYTES -> false to text(R.string.import_too_large, MAX_BYTES / (1024 * 1024))
                else -> import(tmp)
            }
        } catch (e: Exception) {
            false to text(R.string.import_failed, e.message ?: e.javaClass.simpleName)
        } finally {
            tmp.delete()
        }
    }

    @WorkerThread
    fun remove(id: String) {
        require(PluginContract.ID_PATTERN.matches(id))
        notifyClosePlugin(id)
        cache.remove(id)
        File(root, id).deleteRecursively()
        PluginLayout.dataDir(context, id).deleteRecursively()
    }

    /** Closes any split-screen/multi-window instance of [id] in :plugin before its files are removed or replaced. */
    private fun notifyClosePlugin(id: String) {
        context.sendBroadcast(
            Intent(PluginLayout.ACTION_CLOSE_PLUGIN)
                .setPackage(context.packageName)
                .putExtra(PluginLayout.EXTRA_ID, id),
        )
    }

    private fun import(apk: File): Pair<Boolean, String> {
        val pm = context.packageManager
        val flags = (PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_META_DATA).toLong()
        val info = pm.archiveInfo(apk.path, flags) ?: return false to text(R.string.import_bad_apk)
        val app = info.applicationInfo ?: return false to text(R.string.import_bad_apk)
        app.sourceDir = apk.path
        app.publicSourceDir = apk.path
        val md = app.metaData
        val pkg = info.packageName
        val api = md?.getInt(PluginContract.META_API, 0) ?: 0
        val entry = md?.getString(PluginContract.META_ENTRY)?.let { if (it.startsWith('.')) pkg + it else it }
            ?: return false to text(R.string.import_not_plugin)
        val id = md.getString(PluginContract.META_ID) ?: pkg.removePrefix(PluginContract.PACKAGE_PREFIX)

        when {
            !pkg.startsWith(PluginContract.PACKAGE_PREFIX) || api == 0 || !PluginContract.ID_PATTERN.matches(id) ->
                return false to text(R.string.import_not_plugin)
            !signedByHost(info) -> return false to text(R.string.import_bad_signature)
            !PluginContract.isCompatible(api) -> return false to text(R.string.import_incompatible, api)
        }

        val label = app.loadLabel(pm).toString()
        // android:resource gives an Int; android:value gives a String.
        val descriptionRes = md.getInt(PluginContract.META_DESCRIPTION, 0)
        val description = (
            if (descriptionRes != 0) runCatching { pm.getResourcesForApplication(app).getString(descriptionRes) }.getOrNull()
            else md.getString(PluginContract.META_DESCRIPTION)
            ).orEmpty()

        val stage = File(root, ".$id.new").apply { deleteRecursively(); mkdirs() }
        try {
            val target = File(stage, PluginLayout.APK)
            apk.copyTo(target)
            check(target.setReadOnly())
            extractNativeLibs(target, File(stage, PluginLayout.LIB))
            val iconPx = (96 * context.resources.displayMetrics.density).roundToInt()
            runCatching {
                File(stage, PluginLayout.ICON).outputStream().use {
                    app.loadIcon(pm).toBitmap(iconPx, iconPx).compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }.onFailure { File(stage, PluginLayout.ICON).delete() } // the list falls back to a letter tile
            PluginLayout.writeMeta(
                File(stage, PluginLayout.META),
                PluginMeta(
                    label = label,
                    description = description,
                    version = md.getString(PluginContract.META_VERSION) ?: info.versionName.orEmpty(),
                    api = api,
                    entry = entry,
                ),
            )
            val dest = File(root, id)
            val old = File(root, ".$id.old").apply { deleteRecursively() }
            val replacing = dest.exists()
            if (replacing) {
                notifyClosePlugin(id)
                check(dest.renameTo(old))
            }
            try {
                check(stage.renameTo(dest))
            } catch (e: Exception) {
                if (replacing && !dest.exists() && old.exists()) old.renameTo(dest)
                throw e
            }
            cache.remove(id)
            old.deleteRecursively()
        } catch (e: Exception) {
            stage.deleteRecursively()
            throw e
        }
        return true to text(R.string.installed, label)
    }

    /** The plugin's signers must include every signing certificate of the host. */
    private fun signedByHost(info: PackageInfo): Boolean {
        val host = digests(
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            ),
        )
        val plugin = digests(info)
        return host.isNotEmpty() && host.all { h -> plugin.any { it.contentEquals(h) } }
    }

    /** Current signers of an APK (compatible with key rotation: past revoked certificates are not required). */
    private fun digests(info: PackageInfo): List<ByteArray> {
        val s = info.signingInfo ?: return emptyList()
        val certs = s.apkContentsSigners
        return certs.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()) }
    }

    /** Null for a missing or unreadable entry, so one damaged plugin can't break the list. */
    private fun readInfo(dir: File): PluginInfo? = runCatching {
        val metaFile = File(dir, PluginLayout.META)
        if (!metaFile.isFile) return null
        val iconFile = File(dir, PluginLayout.ICON)
        val metaTime = metaFile.lastModified()
        val iconTime = if (iconFile.isFile) iconFile.lastModified() else 0L
        cache[dir.name]?.takeIf { it.metaTime == metaTime && it.iconTime == iconTime }?.let { return it.info }
        val meta = PluginLayout.readMeta(metaFile)
        val info = PluginInfo(
            id = dir.name,
            label = meta.label.ifEmpty { dir.name },
            description = meta.description,
            version = meta.version,
            api = meta.api,
            icon = if (iconTime != 0L) BitmapFactory.decodeFile(iconFile.path)?.asImageBitmap()?.also { it.prepareToDraw() } else null,
        )
        cache[dir.name] = CachedInfo(metaTime, iconTime, info)
        info
    }.getOrNull()

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    companion object {
        /** Upper bound for an imported package, so a wrong file can't fill the storage. */
        const val MAX_BYTES = 200L * 1024 * 1024
        /** Upper bound for extracted native libraries, protecting against zip bombs. */
        const val MAX_NATIVE_BYTES = 128L * 1024 * 1024

        /**
         * Extracts .so files for the preferred ABI only; entries containing subpaths are skipped.
         * Android 17 (API 37) Safer DCL enforces read-only permissions on dynamically loaded native libraries.
         */
        internal fun extractNativeLibs(
            apk: File,
            dir: File,
            supportedAbis: Array<String> = Build.SUPPORTED_ABIS,
            maxBytes: Long = MAX_NATIVE_BYTES,
        ) {
            ZipFile(apk).use { zip ->
                val entries = zip.entries().toList()
                val abi = supportedAbis.firstOrNull { a -> entries.any { it.name.startsWith("lib/$a/") } } ?: return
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
