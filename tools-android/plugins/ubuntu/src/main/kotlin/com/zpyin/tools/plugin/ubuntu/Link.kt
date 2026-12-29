package com.zpyin.tools.plugin.ubuntu

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.EOFException
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

internal const val AGENT_PORT = 5000L

/** One connection to guest/agent.py. Blocking; closing it from another thread ends a pending read. */
internal class Channel(private val fd: ParcelFileDescriptor) : Closeable {
    // BufferedInputStream asks how much is waiting, and some kernels (Galaxy Tab S11) refuse that for vsock.
    val input: InputStream = object : FileInputStream(fd.fileDescriptor) {
        override fun available(): Int = 0
    }
    val output: OutputStream = FileOutputStream(fd.fileDescriptor)
    private var closed = false

    /** Sends one request and returns the answer; the connection then carries whatever the operation defines. */
    fun request(op: String, vararg values: Pair<String, Any?>): JSONObject {
        val json = JSONObject().put("op", op)
        values.forEach { (key, value) -> json.put(key, value) }
        output.write((json.toString() + "\n").toByteArray())
        return answer()
    }

    fun answer(): JSONObject {
        val line = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("Ubuntu closed the connection")
            if (b == '\n'.code) break
            line.write(b)
        }
        val json = JSONObject(line.toString("UTF-8"))
        if (!json.optBoolean("ok")) throw IOException(json.optString("error", "Request failed"))
        return json
    }

    fun finishWriting() {
        runCatching { Os.shutdown(fd.fileDescriptor, OsConstants.SHUT_WR) }
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        runCatching { Os.shutdown(fd.fileDescriptor, OsConstants.SHUT_RDWR) } // wakes a blocked reader; close alone does not
        runCatching { fd.close() }
    }
}

/** Reads "8888, 3000"; null if something in it is not a usable port. */
internal fun parsePorts(text: String): List<Int>? {
    val parts = text.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }
    val ports = parts.mapNotNull { it.toIntOrNull()?.takeIf { p -> p in 1024..65535 } }
    return ports.distinct().takeIf { ports.size == parts.size }
}

/** Makes a port of the guest reachable at localhost on Android, for the browser and other apps on this device. */
internal class Forward(val port: Int, private val open: () -> Channel) : Closeable {
    private val server = ServerSocket(port, 50, InetAddress.getLoopbackAddress())

    init {
        thread(name = "forward-$port", isDaemon = true) {
            while (true) {
                val client = try { server.accept() } catch (_: IOException) { break }
                thread(name = "forward-$port-client", isDaemon = true) { serve(client) }
            }
        }
    }

    private fun serve(client: Socket) {
        client.use {
            runCatching {
                open().use { guest ->
                    guest.request("tcp", "port" to port)
                    client.tcpNoDelay = true
                    val back = thread(isDaemon = true) {
                        runCatching { guest.input.copyTo(client.getOutputStream(), 1 shl 16) }
                        runCatching { client.shutdownOutput() }
                    }
                    runCatching { client.getInputStream().copyTo(guest.output, 1 shl 16) }
                    guest.finishWriting()
                    back.join()
                }
            }
        }
    }

    override fun close() = server.close()
}

/** Sends a file in length-prefixed blocks; an empty block ends it. */
internal fun Channel.sendFile(name: String, input: InputStream): String {
    request("put", "name" to name)
    val out = DataOutputStream(output)
    val buf = ByteArray(1 shl 18)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        if (n == 0) continue
        out.writeInt(n)
        out.write(buf, 0, n)
    }
    out.writeInt(0)
    out.flush()
    return answer().getString("path")
}

internal fun Channel.receiveFile(name: String, out: OutputStream) {
    var left = request("get", "name" to name).getLong("size")
    val buf = ByteArray(1 shl 18)
    while (left > 0) {
        val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
        if (n < 0) throw EOFException("The file is incomplete")
        out.write(buf, 0, n)
        left -= n
    }
}

private val ESCAPES = Regex("\\x1b(?:\\[[0-?]*[ -/]*[@-~]|[\\]PX^_][^\\x07\\x1b]*(?:\\x07|\\x1b\\\\)?|[ -/]*[0-~])|[\\x00-\\x08\\x0a-\\x1f\\x7f]")

/** A line of the boot messages without colors and other terminal commands. */
internal fun plainText(line: String): String = ESCAPES.replace(line, "")
