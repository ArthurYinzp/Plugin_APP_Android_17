package com.zpyin.tools.host

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.WorkerThread
import com.zpyin.tools.R
import com.zpyin.tools.sdk.PluginContract
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Moves all plugins and their data to another device through one zip file:
 *
 *   tools-backup            format version (first entry)
 *   plugins/<id>.tplug      the plugin package; verified like any import when restored
 *   data/<id>/...           the plugin's private data
 *
 * Callers hold the import lock. Both directions refuse to run while a plugin is open, so data is never
 * copied or replaced in the middle of a write.
 */
internal class PluginBackup(
    private val context: Context,
    private val store: PluginStore,
    private val pluginAlive: () -> Boolean = { PluginProcess.isAlive(context) },
) {
    @WorkerThread
    fun export(uri: Uri): String {
        requireIdle()
        try {
            val out = checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Can't write the file" }
            val count = out.use { write(it) }
            return context.resources.getQuantityString(R.plurals.backup_done, count, count)
        } catch (e: Exception) {
            // A partial file must not pass for a backup.
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
            throw e
        }
    }

    @WorkerThread
    fun restore(uri: Uri): String {
        requireIdle()
        val input = checkNotNull(context.contentResolver.openInputStream(uri)) { "Can't read the file" }
        return input.use { read(it) }
    }

    internal fun write(out: OutputStream): Int {
        val ids = store.list().map { it.id }
        ZipOutputStream(out.buffered()).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry(HEADER))
            zip.write(FORMAT.toByteArray())
            zip.closeEntry()
            for (id in ids) {
                zip.add("$PLUGINS/$id.tplug", File(PluginLayout.pluginDir(context, id), PluginLayout.APK))
                val data = PluginLayout.dataDir(context, id)
                data.walkTopDown().filter { it.isFile }.forEach { f ->
                    zip.add("$DATA/$id/${f.relativeTo(data).invariantSeparatorsPath}", f)
                }
            }
        }
        return ids.size
    }

    private fun ZipOutputStream.add(name: String, file: File) {
        putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }

    /** Unpacks everything first; installed plugins and data are only touched once the whole file proved readable. */
    internal fun read(input: InputStream): String {
        val stage = PluginLayout.restoreDir(context)
        stage.deleteRecursively()
        try {
            unpack(input, stage)
            var restored = 0
            val failed = ArrayList<String>()
            for (pkg in File(stage, PLUGINS).listFiles().orEmpty().sortedBy { it.name }) {
                val id = pkg.name.removeSuffix(".tplug")
                val problem = runCatching {
                    val (ok, message) = store.importPackage(pkg)
                    if (ok) restoreData(id, File(stage, "$DATA/$id"))
                    message.takeUnless { ok }
                }.getOrElse { it.message ?: it.javaClass.simpleName }
                if (problem == null) restored++ else failed += "$id: $problem"
            }
            val done = context.resources.getQuantityString(R.plurals.restore_done, restored, restored)
            return if (failed.isEmpty()) done
            else context.getString(R.string.restore_partial, done, failed.joinToString("; "))
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun unpack(input: InputStream, stage: File) {
        var remaining = context.filesDir.usableSpace - RESERVED_BYTES
        ZipInputStream(input.buffered()).use { zip ->
            val header = zip.nextEntry
            val valid = header?.name == HEADER && zip.readNBytes(16).decodeToString() == FORMAT
            check(valid) { context.getString(R.string.restore_not_backup) }
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val target = File(stage, checkedPath(entry.name))
                target.parentFile?.mkdirs()
                remaining -= target.outputStream().use { zip.copyToBounded(it, remaining + 1) }
                check(remaining >= 0) { context.getString(R.string.restore_no_space) }
            }
        }
    }

    /** Only "plugins/<id>.tplug" and "data/<id>/<path>" without any way out of the staging directory. */
    private fun checkedPath(name: String): String {
        val parts = name.split('/')
        val safe = parts.none { it.isEmpty() || it == "." || it == ".." || '\\' in it }
        val known = when (parts[0]) {
            PLUGINS -> parts.size == 2 && parts[1].endsWith(".tplug") &&
                PluginContract.ID_PATTERN.matches(parts[1].removeSuffix(".tplug"))
            DATA -> parts.size >= 3 && PluginContract.ID_PATTERN.matches(parts[1])
            else -> false
        }
        check(safe && known) { context.getString(R.string.restore_not_backup) }
        return name
    }

    /** Swaps by rename; an interruption is repaired by [PluginStore.recoverInterrupted]. */
    private fun restoreData(id: String, from: File) {
        val dest = PluginLayout.dataDir(context, id)
        val old = File(dest.parentFile, ".$id.old").apply { deleteRecursively() }
        dest.parentFile?.mkdirs()
        if (dest.exists()) check(dest.renameTo(old)) { "Can't replace plugin data" }
        if (from.isDirectory && !from.renameTo(dest)) {
            old.renameTo(dest)
            error("Can't restore plugin data")
        }
        old.deleteRecursively()
    }

    private fun requireIdle() =
        check(PluginProcess.awaitExit(IDLE_WAIT_MS, pluginAlive)) { context.getString(R.string.plugin_running) }

    private companion object {
        const val HEADER = "tools-backup"
        const val FORMAT = "1"
        const val PLUGINS = "plugins"
        const val DATA = "data"
        const val IDLE_WAIT_MS = 2_000L
        const val RESERVED_BYTES = 64L * 1024 * 1024
    }
}
