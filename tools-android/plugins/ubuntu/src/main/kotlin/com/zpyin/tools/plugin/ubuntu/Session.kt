package com.zpyin.tools.plugin.ubuntu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.DataOutputStream
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** One shell in Ubuntu and its screen. Lives as long as the machine, whether or not it is shown. */
internal class Session(private val installDesktop: Boolean) {
    private class Frame(val kind: Int, val data: ByteArray)

    private val outgoing = LinkedBlockingQueue<Frame>()
    val term = Term(80, 24) { send(it) }
    /** Changes with every update of [term]; reading it in a draw block redraws once per frame at most. */
    var version by mutableIntStateOf(0)
        private set
    var title by mutableStateOf("")
        private set
    var ended by mutableStateOf(false)
        private set
    /** Text a program in Ubuntu copied (OSC 52), for the Android clipboard. */
    var copied by mutableStateOf<String?>(null)

    @Volatile private var channel: Channel? = null
    @Volatile private var closed = false

    fun start() {
        thread(name = "shell-in", isDaemon = true) {
            try {
                val c = Machine.open()
                channel = c
                if (closed) return@thread c.close()
                val (cols, rows) = synchronized(term) { term.cols to term.rows }
                c.request("shell", "cols" to cols, "rows" to rows, "run" to if (installDesktop) "install-desktop" else "")
                thread(name = "shell-out", isDaemon = true) { write(c) }
                val now = synchronized(term) { term.cols to term.rows }
                if (now != cols to rows) sendSize(now.first, now.second)
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = c.input.read(buf)
                    if (n < 0) break
                    synchronized(term) {
                        term.feed(buf, n)
                        if (term.title != title) title = term.title
                        term.clipboard?.let { copied = it; term.clipboard = null }
                    }
                    version++
                }
            } catch (e: Exception) {
                if (!closed) show("\r\n" + Machine.describe(e) + "\r\n")
            } finally {
                ended = true
                close()
            }
        }
    }

    private fun show(text: String) {
        synchronized(term) { term.feed(text.toByteArray()) }
        version++
    }

    private fun write(c: Channel) {
        try {
            val out = DataOutputStream(c.output.buffered())
            while (true) {
                val frame = outgoing.take()
                if (frame.kind < 0) break
                out.writeByte(frame.kind)
                out.writeInt(frame.data.size)
                out.write(frame.data)
                if (outgoing.isEmpty()) out.flush()
            }
        } catch (_: Exception) {
            // The reading side notices the same end and reports it.
        }
    }

    fun send(data: ByteArray) {
        if (!ended && data.isNotEmpty()) outgoing.put(Frame(0, data))
    }

    fun send(text: String) = send(text.toByteArray())

    fun paste(text: String) {
        val clean = text.replace("\r\n", "\r").replace('\n', '\r').replace("\u001b", "")
        val bracketed = synchronized(term) { term.bracketedPaste }
        send(if (bracketed) "\u001b[200~$clean\u001b[201~" else clean)
    }

    fun resize(cols: Int, rows: Int) {
        synchronized(term) {
            if (cols == term.cols && rows == term.rows) return
            term.resize(cols, rows)
        }
        version++
        sendSize(cols, rows)
    }

    private fun sendSize(cols: Int, rows: Int) {
        if (channel == null) return // start() sends the current size once connected
        outgoing.put(Frame(1, byteArrayOf((cols shr 8).toByte(), cols.toByte(), (rows shr 8).toByte(), rows.toByte())))
    }

    fun close() {
        closed = true
        outgoing.put(Frame(-1, ByteArray(0)))
        channel?.close()
    }
}
