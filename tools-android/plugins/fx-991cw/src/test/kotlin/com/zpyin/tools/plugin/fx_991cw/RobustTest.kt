package com.zpyin.tools.plugin.fx_991cw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class RobustTest {
    /** No sequence of keys may crash the calculator or make it hang. */
    @Test fun randomKeys() {
        val bad = LinkedHashMap<String, String>(); var slow = ""
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(null, it, "keys", 16L shl 20) }
        worker.submit {
            for (seed in 0 until 1500) {
                val r = Random(seed); val m = Machine { r.nextDouble() }
                val app = App.entries[seed % App.entries.size]
                m.open(app)
                val log = ArrayList<String>()
                for (i in 0 until 250) {
                    val k = if (r.nextInt(12) == 0) Key.EXE else if (r.nextInt(9) == 0) Key.OK else Key.entries[r.nextInt(Key.entries.size)]
                    if (k == Key.HOME || k == Key.ON || k == Key.AC && m.shift) continue
                    log += k.name
                    val stop = java.util.Timer(true).also { it.schedule(object : java.util.TimerTask() { override fun run() { m.stop = true } }, 1500) }
                    val t = System.nanoTime()
                    try { m.press(k) } catch (_: Stopped) { } catch (e: Throwable) {
                        bad.putIfAbsent("$e @ ${e.stackTrace.first { "fx_991cw" in it.className }}", "$app " + log.takeLast(12)); break
                    } finally { stop.cancel() }
                    val ms = (System.nanoTime() - t) / 1_000_000
                    if (ms > 2500) slow += "$ms ms: $app ${log.takeLast(10)}\n"
                    try { m.render(); m.top.qr } catch (e: Throwable) { bad.putIfAbsent("draw $e @ ${e.stackTrace.first { "fx_991cw" in it.className }}", "$app " + log.takeLast(12)); break }
                }
                val a = Memo.write(m); val n = Machine(); Memo.read(n, a)
                if (Memo.write(n) != a) bad.putIfAbsent("memo", a + "\n---\n" + Memo.write(n))
            }
        }.get()
        worker.shutdown()
        assertEquals("", bad.entries.joinToString("\n") { "${it.key}\n    ${it.value}" } + slow)
    }

    @Test fun qr() {
        val dir = File(System.getProperty("java.io.tmpdir"), "fx-qr").apply { mkdirs() }
        for ((v, s) in listOf(3 to "1/3+sqrt(8)=3.16", 11 to "Statistics x=1,2,3 " + "abc".repeat(80))) {
            val q = Qr.make(s, v)!!; assertEquals(17 + 4 * v, q.size)
            val n = q.size + 8; val im = java.awt.image.BufferedImage(n * 8, n * 8, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (y in 0 until n * 8) for (x in 0 until n * 8) im.setRGB(x, y, if (q.getOrNull(y / 8 - 4)?.getOrNull(x / 8 - 4) == true) 0 else 0xFFFFFF)
            javax.imageio.ImageIO.write(im, "png", File(dir, "v$v.png"))
        }
        assertTrue(Qr.make("x".repeat(400), 11) == null)
    }
}
