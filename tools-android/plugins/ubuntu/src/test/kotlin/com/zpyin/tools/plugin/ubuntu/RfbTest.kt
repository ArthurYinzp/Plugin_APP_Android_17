package com.zpyin.tools.plugin.ubuntu

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class RfbTest {
    private val calls = mutableListOf<String>()
    private val screen = object : Screen {
        override fun size(width: Int, height: Int) { calls += "size $width $height" }
        override fun draw(x: Int, y: Int, width: Int, height: Int, pixels: IntArray) {
            calls += "draw $x $y $width $height ${pixels.take(width * height).joinToString(",") { "%08x".format(it) }}"
        }
        override fun copy(fromX: Int, fromY: Int, x: Int, y: Int, width: Int, height: Int) { calls += "copy $fromX $fromY $x $y $width $height" }
        override fun shown() { calls += "shown" }
    }

    @Test fun session() {
        val server = ByteArrayOutputStream()
        DataOutputStream(server).apply {
            writeBytes("RFB 003.008\n")
            write(byteArrayOf(1, 1))
            writeInt(0)
            writeShort(4); writeShort(3); write(ByteArray(16)); writeInt(1); writeBytes("U")
            // an update: a new size with one screen, two pixels, a moved area
            writeByte(0); writeByte(0); writeShort(3)
            for (v in listOf(0, 0, 8, 6)) writeShort(v)
            writeInt(Rfb.EXTENDED_SIZE); writeByte(1); write(ByteArray(3)); writeInt(7); for (v in listOf(0, 0, 8, 6)) writeShort(v); writeInt(9)
            for (v in listOf(1, 2, 2, 1)) writeShort(v)
            writeInt(Rfb.RAW); write(byteArrayOf(0x33, 0x22, 0x11, 0, -1, 0, 0, 0))
            for (v in listOf(4, 5, 2, 1)) writeShort(v)
            writeInt(Rfb.COPY_RECT); writeShort(1); writeShort(2)
            // clipboard text and a bell are skipped
            writeByte(3); write(ByteArray(3)); writeInt(2); writeBytes("hi")
            writeByte(2)
        }
        val client = ByteArrayOutputStream()
        val rfb = Rfb(server.toByteArray().inputStream(), client, screen)
        rfb.handshake()
        repeat(3) { rfb.step() }
        assertEquals(listOf("size 4 3", "size 8 6", "draw 1 2 2 1 ff112233,ff0000ff", "copy 1 2 4 5 2 1", "shown"), calls)

        client.reset()
        rfb.resize(8, 6)
        assertEquals("nothing to change", 0, client.size())
        rfb.resize(10, 5)
        assertArrayEquals(byteArrayOf(-5, 0, 0, 10, 0, 5, 1, 0, 0, 0, 0, 7, 0, 0, 0, 0, 0, 10, 0, 5, 0, 0, 0, 9), client.toByteArray())
        client.reset()
        rfb.pointer(1, 99, 2)
        rfb.key(Rfb.symbol('中'.code), true)
        assertArrayEquals(byteArrayOf(5, 1, 0, 7, 0, 2, 4, 1, 0, 0, 1, 0, 0x4E, 0x2D), client.toByteArray())
    }
}
