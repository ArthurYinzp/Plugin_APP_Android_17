package com.zpyin.tools.plugin.knowledge_map

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** The zip holds no atlas (no `_km/manifest.js`). */
internal class NotAnAtlas : IOException("No ${Atlas.MANIFEST} in this file")

/**
 * The imported atlas under [home]: `content` is live, `incoming` is being written, `previous` only exists
 * while the two are swapped, so an interrupted import never loses the atlas that was there.
 */
internal class ContentStore(private val home: File) {
    val root = File(home, "content")
    private val incoming = File(home, "incoming")
    private val previous = File(home, "previous")
    /** Where the picked zip is copied to while it is imported. */
    val download = File(home, "import.zip")

    /** The live atlas, or null if nothing has been imported. */
    fun open(): Atlas? {
        if (!root.exists() && previous.exists()) previous.renameTo(root)
        // Left over if the app was killed during an import.
        incoming.deleteRecursively()
        previous.deleteRecursively()
        download.delete()
        return if (File(root, Atlas.MANIFEST).isFile) Atlas.read(root) else null
    }

    /** Unpacks [zip] and makes it the live atlas; [onEntry] runs before each file and may throw to stop. */
    fun import(zip: File, onEntry: () -> Unit = {}): Atlas {
        incoming.deleteRecursively()
        try {
            ZipFile(zip).use { unpack(it, onEntry) }
            val atlas = Atlas.read(incoming)
            if (atlas.courses.none { it.topics.isNotEmpty() }) throw NotAnAtlas()
            previous.deleteRecursively()
            if (root.exists() && !root.renameTo(previous)) throw IOException("Could not replace the old atlas")
            if (!incoming.renameTo(root)) {
                previous.renameTo(root)
                throw IOException("Could not store the atlas")
            }
            previous.deleteRecursively()
            return atlas
        } finally {
            incoming.deleteRecursively()
        }
    }

    private fun unpack(zip: ZipFile, onEntry: () -> Unit) {
        val entries = zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name.replace('\\', '/') to it }.toList() // some Windows tools write \
        // The folder may be zipped itself or by its contents, so the atlas can start at any depth.
        val prefix = entries.map { it.first }.filter { it == Atlas.MANIFEST || it.endsWith("/" + Atlas.MANIFEST) }
            .filterNot { it.startsWith("__MACOSX/") }.minByOrNull { it.length }?.removeSuffix(Atlas.MANIFEST) ?: throw NotAnAtlas()
        val base = incoming.canonicalFile
        var left = MAX_BYTES
        val buffer = ByteArray(1 shl 16)
        for ((name, entry) in entries) {
            if (!name.startsWith(prefix)) continue
            val path = name.removePrefix(prefix)
            if (path.split('/').any { it.startsWith('.') || it in SKIPPED }) continue
            onEntry()
            val target = File(base, path).canonicalFile
            if (!target.startsWith(base)) throw IOException("Unsafe path in zip: $path")
            target.parentFile?.mkdirs()
            zip.getInputStream(entry).use { from ->
                target.outputStream().use { to ->
                    while (true) {
                        val n = from.read(buffer)
                        if (n < 0) break
                        left -= n
                        if (left < 0) throw IOException("The atlas is larger than ${MAX_BYTES shr 20} MB")
                        to.write(buffer, 0, n)
                    }
                }
            }
        }
    }

    private companion object {
        const val MAX_BYTES = 1L shl 30
        /** Build sources, not needed to show the atlas. */
        val SKIPPED = setOf("_src", "__pycache__", "__MACOSX")
    }
}
