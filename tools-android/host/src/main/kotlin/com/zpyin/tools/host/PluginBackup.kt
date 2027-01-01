package com.zpyin.tools.host

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.WorkerThread
import com.zpyin.tools.R
import com.zpyin.tools.sdk.PluginContract
import java.io.File
import java.io.FilterInputStream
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
 *   data/<id>/...           the plugin's private data, without its no-backup directory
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
            val damaged = store.list().filter { it.compatibility == Compatibility.DAMAGED }.map { it.id }
            val count = out.use { write(it) }
            val done = context.resources.getQuantityString(R.plurals.backup_done, count, count)
            return if (damaged.isEmpty()) done
            else context.getString(R.string.backup_partial, done, damaged.joinToString())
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

    /** Writes every readable plugin and returns their number. */
    internal fun write(out: OutputStream): Int {
        val ids = store.list().filter { it.compatibility != Compatibility.DAMAGED }.map { it.id }
        ZipOutputStream(out.buffered()).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry(HEADER))
            zip.write(FORMAT.toByteArray())
            zip.closeEntry()
            for (id in ids) {
                zip.add("$PLUGINS/$id.tplug", File(PluginLayout.pluginDir(context, id), PluginLayout.APK))
                val data = PluginLayout.dataDir(context, id)
                val skipped = File(data, PluginContract.NO_BACKUP_DIR)
                data.walkTopDown().onEnter { it != skipped }.filter { it.isFile }.forEach { f ->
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
        val tail = TailInputStream(input)
        ZipInputStream(tail.buffered()).use { zip ->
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
            // A file cut off between two entries reads without an error; only its end shows that it is incomplete.
            check(tail.endsWithZipTrailer()) { context.getString(R.string.restore_incomplete) }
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
        if (from.isDirectory) {
            from.fsyncTree()
            if (!from.renameTo(dest)) {
                old.renameTo(dest)
                error("Can't restore plugin data")
            }
        }
        // Not part of any backup, so what the device already has stays (for example a virtual machine's disk).
        store.keepLocalFiles(old, dest)
        dest.parentFile?.fsync()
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

/** Remembers the last bytes read, to recognise the record that ends every complete zip file. */
private class TailInputStream(input: InputStream) : FilterInputStream(input) {
    private var tail = ByteArray(0)

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) tail = (tail + b.copyOfRange(off + maxOf(0, n - TRAILER), off + n)).takeLast(TRAILER).toByteArray()
        return n
    }

    /** Reads to the end first. Backups have no zip comment, so the trailer is exactly the last 22 bytes. */
    fun endsWithZipTrailer(): Boolean {
        val buf = ByteArray(DEFAULT_BUFFER_SIZE)
        do { val n = read(buf, 0, buf.size) } while (n >= 0)
        return tail.size == TRAILER && tail.copyOf(4).contentEquals(byteArrayOf(0x50, 0x4B, 5, 6))
    }

    private companion object {
        const val TRAILER = 22
    }
}
