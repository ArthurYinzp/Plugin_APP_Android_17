package com.zpyin.tools.plugin.ubuntu

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** An official Ubuntu file with a fixed checksum. */
internal class Download(val url: String, val sha256: String, val bytes: Long)

internal object Sources {
    private const val CLOUD = "https://cloud-images.ubuntu.com/releases/26.04"
    private const val SYSTEM_NAME = "ubuntu-26.04-server-cloudimg-arm64.tar.gz"

    /** Ubuntu Server 26.04 LTS, build 20261212: a tar.gz with one raw ext4 image. */
    val system = Download("$CLOUD/release-20261212/$SYSTEM_NAME", "f7938b21aa257b3fc32b004419862a6f8a8be6e81b8eea52592cbabc1aa906ba", 795L shl 20)

    /** Modules of the bundled kernel. Launchpad keeps every published package. */
    val modules = Download(
        "https://launchpad.net/ubuntu/+archive/primary/+files/linux-modules-6.8.0-155-generic_6.8.0-155.155_arm64.deb",
        "55ef059894d12e08c128676ec099011913e1dc15a68cf70e7a06bb0c242e51cd", 87_255_232L,
    )

    /** Ubuntu removes old builds after a while; then the current one is used with the checksum published beside it. */
    fun currentSystem(): Download {
        val sums = URL("$CLOUD/release/SHA256SUMS").openStream().use { it.readNBytes(1 shl 20).decodeToString() }
        return Download("$CLOUD/release/$SYSTEM_NAME", checksum(sums, SYSTEM_NAME), system.bytes)
    }

    internal fun checksum(sums: String, name: String): String =
        sums.lineSequence().map { it.trim().split(Regex("\\s+\\*?"), 2) }
            .firstOrNull { it.size == 2 && it[1] == name && it[0].length == 64 }?.get(0)
            ?: throw IOException("No checksum for $name")
}

/** The server no longer has the file. */
internal class GoneException(message: String) : IOException(message)

/**
 * Downloads to [target], continuing a partial file from an earlier attempt, and verifies the checksum.
 * [progress] gets the bytes so far and the total; [check] may throw to cancel.
 */
internal fun download(source: Download, target: File, check: () -> Unit, progress: (Long, Long) -> Unit) {
    if (target.isFile) return
    val part = File(target.path + ".part")
    target.parentFile?.mkdirs()
    val connection = URL(source.url).openConnection() as HttpURLConnection
    connection.connectTimeout = 20_000
    connection.readTimeout = 30_000
    connection.setRequestProperty("Accept-Encoding", "identity")
    if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
    try {
        val code = connection.responseCode
        when (code) {
            200, 206, 416 -> Unit
            404, 410 -> throw GoneException("HTTP $code")
            else -> throw IOException("HTTP $code")
        }
        if (code != 416) { // 416: the partial file is already complete
            RandomAccessFile(part, "rw").use { out ->
                if (code == 200) out.setLength(0) else out.seek(out.length())
                var done = out.filePointer
                val length = connection.contentLengthLong
                val total = if (length > 0) done + length else source.bytes
                val buf = ByteArray(256 * 1024)
                connection.inputStream.use { input ->
                    while (true) {
                        check()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        progress(done, total)
                    }
                }
                if (length > 0 && done < total) throw EOFException("The connection was interrupted")
                out.fd.sync()
            }
        }
    } finally {
        connection.disconnect()
    }
    if (sha256(part, check) != source.sha256) {
        part.delete()
        throw IOException("The downloaded file is damaged; it was removed")
    }
    if (!part.renameTo(target)) throw IOException("Can't store ${target.name}")
}

internal fun sha256(file: File, check: () -> Unit = {}): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(1 shl 20)
    file.inputStream().use { input ->
        while (true) {
            check()
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Unpacks the first ".img" of a tar.gz to [target], leaving holes for runs of zeros so that only used blocks
 * take up space. The file appears under its name only once it is complete.
 */
internal fun unpackImage(archive: File, target: File, check: () -> Unit, progress: (Float) -> Unit) {
    val part = File(target.path + ".new").apply { delete() }
    val packed = archive.length().coerceAtLeast(1)
    val counter = CountingInputStream(archive.inputStream())
    GZIPInputStream(BufferedInputStream(counter, 1 shl 18), 1 shl 18).use { gz ->
        val header = ByteArray(512)
        while (true) {
            gz.readFully(header, 512)
            if (header.all { it == 0.toByte() }) throw IOException("No disk image in the archive")
            val name = String(header, 0, 100, Charsets.UTF_8).substringBefore('\u0000')
            val size = tarNumber(header, 124, 12)
            val regular = header[156] == '0'.code.toByte() || header[156] == 0.toByte()
            if (regular && name.endsWith(".img")) {
                RandomAccessFile(part, "rw").use { out ->
                    out.setLength(size)
                    val block = ByteArray(64 * 1024)
                    var at = 0L
                    while (at < size) {
                        check()
                        val n = minOf(block.size.toLong(), size - at).toInt()
                        gz.readFully(block, n)
                        if (!isZero(block, n)) {
                            out.seek(at)
                            out.write(block, 0, n)
                        }
                        at += n
                        if (at and 0xFFFFFF == 0L) progress(counter.count.toFloat() / packed)
                    }
                    out.fd.sync()
                }
                if (!part.renameTo(target)) throw IOException("Can't store ${target.name}")
                return
            }
            gz.skipNBytes((size + 511) / 512 * 512)
        }
    }
}

/** Octal text, or binary for sizes from 8 GiB on (first bit set). */
internal fun tarNumber(header: ByteArray, at: Int, length: Int): Long {
    if (header[at].toInt() and 0x80 != 0) {
        var value = (header[at].toInt() and 0x7F).toLong()
        for (i in 1 until length) value = value shl 8 or (header[at + i].toLong() and 0xFF)
        return value
    }
    return String(header, at, length, Charsets.US_ASCII).trim { it == ' ' || it == '\u0000' }.ifEmpty { "0" }.toLong(8)
}

private fun isZero(b: ByteArray, n: Int): Boolean {
    for (i in 0 until n) if (b[i] != 0.toByte()) return false
    return true
}

private fun InputStream.readFully(b: ByteArray, n: Int) {
    if (readNBytes(b, 0, n) < n) throw EOFException("The archive is cut off")
}

private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
    @Volatile var count = 0L
        private set

    override fun read(): Int = super.read().also { if (it >= 0) count++ }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
}

/** Block devices consist of whole sectors: without padding the guest could not read the end of the file. */
internal fun padToSector(file: File) = RandomAccessFile(file, "rw").use { it.setLength((it.length() + 511) / 512 * 512) }

/** Layout of the setup disk, read by guest/stage.py: the script in the first 64 KiB, a length line, the JSON text. */
internal fun setupDisk(stage: ByteArray, config: ByteArray): ByteArray {
    require(stage.size <= STAGE_BYTES) { "stage.py is too long" }
    val length = "${config.size}\n".toByteArray()
    val used = STAGE_BYTES + length.size + config.size
    val out = ByteArray((used + 511) / 512 * 512) { '\n'.code.toByte() }
    stage.copyInto(out)
    length.copyInto(out, STAGE_BYTES)
    config.copyInto(out, STAGE_BYTES + length.size)
    return out
}

internal const val STAGE_BYTES = 65536

/** The kernel ships gzip-compressed, but the virtual machine monitor needs the plain image. */
internal fun unpackKernel(input: InputStream, target: File) {
    val part = File(target.path + ".new")
    val source = BufferedInputStream(input)
    source.mark(2)
    val gzip = source.read() == 0x1F && source.read() == 0x8B
    source.reset()
    part.outputStream().use { out ->
        (if (gzip) GZIPInputStream(source, 1 shl 16) else source).use { it.copyTo(out, 1 shl 16) }
        out.fd.sync()
    }
    if (!part.renameTo(target)) throw IOException("Can't store ${target.name}")
}
