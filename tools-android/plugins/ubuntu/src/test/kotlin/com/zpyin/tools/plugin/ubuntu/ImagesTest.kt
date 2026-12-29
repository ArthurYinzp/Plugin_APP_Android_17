package com.zpyin.tools.plugin.ubuntu

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

class ImagesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun gzip(data: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(data) } }.toByteArray()

    private fun entry(name: String, data: ByteArray): ByteArray {
        val header = ByteArray(512)
        name.toByteArray().copyInto(header)
        "%011o".format(data.size).toByteArray().copyInto(header, 124)
        header[156] = '0'.code.toByte()
        return header + data + ByteArray((512 - data.size % 512) % 512)
    }

    @Test fun unpacksTheImageSparsely() {
        val image = ByteArray(5 shl 20)
        Random(1).nextBytes(image, 0, 70_000)
        Random(2).nextBytes(image, 3 shl 20, (3 shl 20) + 1000)
        val archive = folder.newFile().apply { writeBytes(gzip(entry("README", ByteArray(700) { 1 }) + entry("x-arm64.img", image) + ByteArray(1024))) }
        val out = File(folder.root, "disk")
        unpackImage(archive, out, {}, {})
        assertArrayEquals(image, out.readBytes())
        assertFalse(File(out.path + ".new").exists())
    }

    @Test fun cutOffArchiveLeavesNoImage() {
        val whole = gzip(entry("a.img", Random(3).nextBytes(200_000)))
        val archive = folder.newFile().apply { writeBytes(whole.copyOf(whole.size / 2)) }
        val out = File(folder.root, "disk")
        assertThrows(IOException::class.java) { unpackImage(archive, out, {}, {}) }
        assertFalse(out.exists())
    }

    @Test fun tarSizes() {
        assertEquals(8L, tarNumber("00000000010\u0000".toByteArray(), 0, 12))
        val big = ByteArray(12).also { it[0] = 0x80.toByte(); it[7] = 3 }
        assertEquals(3L shl 32, tarNumber(big, 0, 12))
    }

    private fun <T> serving(data: ByteArray, honourRange: Boolean = true, block: (String, List<String?>) -> T): T {
        val ranges = mutableListOf<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file") { x ->
            val range = x.requestHeaders.getFirst("Range")
            ranges += range
            val from = if (honourRange) range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0 else 0
            if (from >= data.size) x.sendResponseHeaders(416, -1)
            else {
                x.sendResponseHeaders(if (from > 0) 206 else 200, (data.size - from).toLong())
                x.responseBody.write(data, from, data.size - from)
            }
            x.close()
        }
        server.start()
        try { return block("http://127.0.0.1:${server.address.port}", ranges) } finally { server.stop(0) }
    }

    private fun hash(data: ByteArray) = sha256(folder.newFile().apply { writeBytes(data) })

    @Test fun downloadsAndContinues() {
        val data = Random(4).nextBytes(900_000)
        for (honour in listOf(true, false)) for (have in listOf(0, 400_000, data.size)) serving(data, honour) { url, ranges ->
            val target = File(folder.root, "t-$honour-$have")
            if (have > 0) File(target.path + ".part").writeBytes(data.copyOf(have))
            var last = 0L
            download(Download("$url/file", hash(data), 0), target, {}) { done, total -> last = done; assertEquals(data.size.toLong(), total) }
            assertArrayEquals(data, target.readBytes())
            assertEquals(if (have > 0) "bytes=$have-" else null, ranges.single())
            if (have < data.size) assertEquals(data.size.toLong(), last)
        }
    }

    @Test fun rejectsDamageAndReportsMissingFiles() = serving(ByteArray(1000)) { url, _ ->
        val target = File(folder.root, "t")
        assertThrows(IOException::class.java) { download(Download("$url/file", "0".repeat(64), 0), target, {}) { _, _ -> } }
        assertFalse(target.exists() || File(target.path + ".part").exists())
        assertThrows(GoneException::class.java) { download(Download("$url/gone", "", 0), target, {}) { _, _ -> } }
        Unit
    }

    @Test fun cancellingKeepsThePart() = serving(Random(5).nextBytes(2_000_000)) { url, _ ->
        val target = File(folder.root, "t")
        var calls = 0
        assertThrows(IllegalStateException::class.java) { download(Download("$url/file", "", 0), target, { check(calls++ < 3) }) { _, _ -> } }
        assertTrue(File(target.path + ".part").length() > 0)
    }

    @Test fun setupDiskLayout() {
        val disk = setupDisk("print(1)".toByteArray(), """{"a":"中"}""".toByteArray())
        assertEquals(0, disk.size % 512)
        assertEquals("print(1)", String(disk, 0, STAGE_BYTES).trim())
        val rest = String(disk, STAGE_BYTES, disk.size - STAGE_BYTES)
        assertEquals("11", rest.lines()[0])
        assertEquals("""{"a":"中"}""", rest.lines()[1].trim())
    }

    @Test fun kernelIsUnpackedOnlyIfPacked() {
        val image = Random(6).nextBytes(100_000).also { it[0] = 'M'.code.toByte(); it[1] = 'Z'.code.toByte() }
        for (source in listOf(image, gzip(image))) {
            val out = File(folder.root, "kernel")
            unpackKernel(source.inputStream(), out)
            assertArrayEquals(image, out.readBytes())
        }
    }

    @Test fun checksumsAndPorts() {
        val sum = "ab".repeat(32)
        assertEquals(sum, Sources.checksum("${"0".repeat(64)} *other\n$sum *x.tar.gz\n", "x.tar.gz"))
        assertThrows(IOException::class.java) { Sources.checksum("", "x") }
        assertEquals(listOf(8888, 3000), parsePorts(" 8888, 3000 8888"))
        assertEquals(emptyList<Int>(), parsePorts(""))
        assertEquals(null, parsePorts("80"))
    }

    @Test fun kernelParametersKeepTheCodeInOnePiece() {
        val words = Machine.KERNEL_PARAMS.split(' ')
        assertEquals(listOf("--", "-c", "exec(open('/dev/vdb','rb').read(65536))"), words.takeLast(3))
        assertTrue(File("src/main/assets/guest/stage.py").length() <= STAGE_BYTES)
    }

    @Test fun bootMessagesLoseTheirColors() {
        assertEquals("[  OK  ] Started a.service - A.", plainText("[\u001b[0;32m  OK  \u001b[0m] Started \u001b[0;1;39ma.service\u001b[0m - A.\r"))
        assertEquals("Welcome", plainText("\u001bP+q6E616D65\u001b\\\u001b[6n\u001b[!p\u001b]104\u001b\\\u001b[?7hWelcome\u001b]3008;start=1\u0007"))
    }

    /** With it, Ubuntu's memory and disk get damaged on GenieZone (Galaxy Tab S11). */
    @Test fun balloonStaysOff() = assertTrue("initcall_blacklist=virtio_balloon_driver_init" in Machine.KERNEL_PARAMS.split(' '))
}
