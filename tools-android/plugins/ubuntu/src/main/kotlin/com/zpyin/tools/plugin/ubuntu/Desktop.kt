package com.zpyin.tools.plugin.ubuntu

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** The picture of a remote desktop as it arrives. Called on the reading thread. */
internal interface Screen {
    fun size(width: Int, height: Int)
    /** [pixels] holds opaque ARGB values, row by row. */
    fun draw(x: Int, y: Int, width: Int, height: Int, pixels: IntArray)
    fun copy(fromX: Int, fromY: Int, x: Int, y: Int, width: Int, height: Int)
    /** A complete update has been drawn. */
    fun shown()
}

/**
 * RFB 3.8 (VNC) without authentication, for TigerVNC on the other end of a private connection. The link is as
 * fast as memory, so pixels travel uncompressed; the server only sends what changed.
 */
internal class Rfb(input: InputStream, output: OutputStream, private val screen: Screen) {
    private val input = DataInputStream(BufferedInputStream(input, 1 shl 18))
    private val output = DataOutputStream(output.buffered())
    private var width = 0
    private var height = 0
    private var layout: ByteArray? = null
    private var bytes = ByteArray(0)
    private var pixels = IntArray(0)

    fun handshake() {
        val version = ByteArray(12).also(input::readFully).decodeToString()
        if (!version.startsWith("RFB 003.")) throw IOException("Not a VNC server")
        send { write("RFB 003.008\n".toByteArray()) }
        val count = input.readUnsignedByte()
        if (count == 0) throw IOException(text())
        val types = ByteArray(count).also(input::readFully)
        if (1.toByte() !in types) throw IOException("The VNC server asks for a password")
        send { writeByte(1) }
        if (input.readInt() != 0) throw IOException(text())
        send { writeByte(1) } // shared
        width = input.readUnsignedShort()
        height = input.readUnsignedShort()
        input.skipNBytes(16)
        text() // desktop name
        screen.size(width, height)
        send {
            write(byteArrayOf(0, 0, 0, 0))
            // 32 bits per pixel, little-endian, 8 bits each for red (shift 16), green (8) and blue (0)
            write(byteArrayOf(32, 24, 0, 1, 0, -1, 0, -1, 0, -1, 16, 8, 0, 0, 0, 0))
            val encodings = intArrayOf(COPY_RECT, RAW, EXTENDED_SIZE, DESKTOP_SIZE)
            writeByte(2)
            writeByte(0)
            writeShort(encodings.size)
            encodings.forEach(::writeInt)
        }
        request(false)
    }

    private fun text(): String = ByteArray(input.readInt().coerceIn(0, 1 shl 16)).also(input::readFully).decodeToString()

    private inline fun send(block: DataOutputStream.() -> Unit) = synchronized(output) {
        output.block()
        output.flush()
    }

    private fun request(incremental: Boolean) = send {
        writeByte(3)
        writeByte(if (incremental) 1 else 0)
        writeShort(0)
        writeShort(0)
        writeShort(width)
        writeShort(height)
    }

    /** Handles one message; blocks until there is one. */
    fun step() {
        when (val type = input.readUnsignedByte()) {
            0 -> update()
            1 -> { input.skipNBytes(3); repeat(input.readUnsignedShort()) { input.skipNBytes(6) } }
            2 -> Unit
            3 -> { input.skipNBytes(3); input.skipNBytes(kotlin.math.abs(input.readInt()).toLong()) }
            else -> throw IOException("Unexpected VNC message $type")
        }
    }

    private fun update() {
        input.skipNBytes(1)
        var resized = false
        repeat(input.readUnsignedShort()) {
            val x = input.readUnsignedShort()
            val y = input.readUnsignedShort()
            val w = input.readUnsignedShort()
            val h = input.readUnsignedShort()
            when (val encoding = input.readInt()) {
                RAW -> raw(x, y, w, h)
                COPY_RECT -> {
                    val fromX = input.readUnsignedShort()
                    val fromY = input.readUnsignedShort()
                    screen.copy(fromX, fromY, x, y, w, h)
                }
                DESKTOP_SIZE -> resized = resized(w, h) || resized
                EXTENDED_SIZE -> {
                    val screens = input.readUnsignedByte()
                    input.skipNBytes(3)
                    layout = ByteArray(16 * screens).also(input::readFully).takeIf { screens > 0 }
                    if (y == 0) resized = resized(w, h) || resized // otherwise the server refused a size
                }
                else -> throw IOException("Unexpected VNC encoding $encoding")
            }
        }
        screen.shown()
        request(incremental = !resized)
    }

    private fun resized(w: Int, h: Int): Boolean {
        if (w == width && h == height) return false
        width = w
        height = h
        screen.size(w, h)
        return true
    }

    private fun raw(x: Int, y: Int, w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val rows = ((1 shl 18) / w).coerceIn(1, h)
        if (pixels.size < rows * w) {
            pixels = IntArray(rows * w)
            bytes = ByteArray(rows * w * 4)
        }
        var done = 0
        while (done < h) {
            val n = minOf(rows, h - done)
            input.readFully(bytes, 0, n * w * 4)
            var at = 0
            for (i in 0 until n * w) {
                pixels[i] = OPAQUE or (bytes[at + 2].toInt() and 0xFF shl 16) or (bytes[at + 1].toInt() and 0xFF shl 8) or (bytes[at].toInt() and 0xFF)
                at += 4
            }
            screen.draw(x, y + done, w, n, pixels)
            done += n
        }
    }

    /** Asks for another desktop size. TigerVNC supports it once it has described its screens. */
    fun resize(w: Int, h: Int) {
        val first = layout ?: return
        if (w == width && h == height) return
        send {
            writeByte(251)
            writeByte(0)
            writeShort(w)
            writeShort(h)
            writeByte(1)
            writeByte(0)
            write(first, 0, 4) // the id of the first screen
            writeShort(0)
            writeShort(0)
            writeShort(w)
            writeShort(h)
            write(first, 12, 4)
        }
    }

    fun pointer(buttons: Int, x: Int, y: Int) = send {
        writeByte(5)
        writeByte(buttons)
        writeShort(x.coerceIn(0, (width - 1).coerceAtLeast(0)))
        writeShort(y.coerceIn(0, (height - 1).coerceAtLeast(0)))
    }

    fun key(symbol: Int, down: Boolean) = send {
        writeByte(4)
        writeByte(if (down) 1 else 0)
        writeShort(0)
        writeInt(symbol)
    }

    companion object {
        const val RAW = 0
        const val COPY_RECT = 1
        const val DESKTOP_SIZE = -223
        const val EXTENDED_SIZE = -308
        private const val OPAQUE = 0xFF shl 24

        /** X11 key symbol of a character. */
        fun symbol(codepoint: Int): Int = when (codepoint) {
            '\n'.code, '\r'.code -> 0xFF0D
            '\t'.code -> 0xFF09
            0x08 -> 0xFF08
            0x1B -> 0xFF1B
            in 0x20..0x7E, in 0xA0..0xFF -> codepoint
            else -> 0x01000000 or codepoint
        }
    }
}

/** The connection to the graphical desktop; like [Session], it belongs to the machine and not to the screen. */
internal class Desktop : Screen {
    enum class State { OFF, CONNECTING, ON }

    var state by mutableStateOf(State.OFF)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var bitmap by mutableStateOf<Bitmap?>(null)
        private set
    var version by mutableIntStateOf(0)
        private set
    @Volatile private var channel: Channel? = null
    @Volatile private var rfb: Rfb? = null
    @Volatile private var wanted: Pair<Int, Int>? = null
    @Volatile private var attempt = 0
    private var events: LinkedBlockingQueue<(Rfb) -> Unit>? = null

    fun connect(width: Int, height: Int, dpi: Int) {
        if (state != State.OFF) return
        state = State.CONNECTING
        problem = null
        wanted = width to height
        val mine = ++attempt
        val queue = LinkedBlockingQueue<(Rfb) -> Unit>()
        events = queue
        thread(name = "desktop", isDaemon = true) {
            try {
                Machine.open().use { it.request("desktop", "width" to width, "height" to height, "dpi" to dpi) }
                Machine.open().use { c ->
                    channel = c
                    if (mine != attempt) return@use
                    c.request("tcp", "port" to VNC_PORT)
                    val r = Rfb(c.input, c.output, this)
                    r.handshake()
                    rfb = r
                    thread(name = "desktop-input", isDaemon = true) {
                        runCatching { while (true) queue.take()(r) }
                    }
                    state = State.ON
                    wanted?.let { (w, h) -> post { it.resize(w, h) } }
                    while (true) r.step()
                }
            } catch (e: Exception) {
                if (mine == attempt) problem = Machine.describe(e)
            } finally {
                queue.put { throw InterruptedException() }
                if (mine == attempt) {
                    rfb = null
                    channel = null
                    state = State.OFF
                }
            }
        }
    }

    fun disconnect() {
        attempt++
        channel?.close()
        channel = null
        rfb = null
        problem = null
        bitmap = null
        state = State.OFF
    }

    /** Network writes never happen on the main thread. */
    private fun post(action: (Rfb) -> Unit) {
        if (rfb != null) events?.put(action)
    }

    fun resize(width: Int, height: Int) {
        wanted = width to height
        post { it.resize(width, height) }
    }

    fun pointer(buttons: Int, x: Int, y: Int) = post { it.pointer(buttons, x, y) }
    fun key(symbol: Int, down: Boolean) = post { it.key(symbol, down) }

    fun press(symbol: Int) {
        key(symbol, true)
        key(symbol, false)
    }

    fun type(text: String) = text.codePoints().forEach { press(Rfb.symbol(it)) }

    // Drawn into from the reading thread while the screen reads it: a frame may show half an update for an instant.
    private var target: Bitmap? = null
    private var scratch = IntArray(0)

    override fun size(width: Int, height: Int) {
        val next = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        next.setHasAlpha(false)
        target = next
        bitmap = next
    }

    override fun draw(x: Int, y: Int, width: Int, height: Int, pixels: IntArray) {
        target?.setPixels(pixels, 0, width, x, y, width, height)
    }

    override fun copy(fromX: Int, fromY: Int, x: Int, y: Int, width: Int, height: Int) {
        if (scratch.size < width * height) scratch = IntArray(width * height)
        target?.getPixels(scratch, 0, width, fromX, fromY, width, height)
        target?.setPixels(scratch, 0, width, x, y, width, height)
    }

    override fun shown() {
        version++
    }

    private companion object {
        const val VNC_PORT = 5901
    }
}
