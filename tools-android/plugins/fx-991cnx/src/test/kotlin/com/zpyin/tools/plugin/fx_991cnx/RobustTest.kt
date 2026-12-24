package com.zpyin.tools.plugin.fx_991cnx

import org.junit.Assert.assertEquals
import org.junit.Test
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
                    val k = if (r.nextInt(12) == 0) Key.EXE else if (r.nextInt(9) == 0) (1 + r.nextInt(4)).let { n -> Key.entries.first { it.digit == n } } else Key.entries[r.nextInt(Key.entries.size)]
                    if (k == Key.MENU && m.mod != Mod.SHIFT && r.nextInt(5) > 0 || k == Key.ON || k == Key.AC && m.mod == Mod.SHIFT) continue
                    log += k.name
                    val stop = java.util.Timer(true).also { it.schedule(object : java.util.TimerTask() { override fun run() { m.stop = true } }, 1500) }
                    val t = System.nanoTime()
                    try { m.press(k) } catch (_: Stopped) { } catch (e: Throwable) {
                        bad.putIfAbsent("$e @ ${e.stackTrace.firstOrNull { "fx_991cnx" in it.className }}", "$app " + log.takeLast(12)); break
                    } finally { stop.cancel() }
                    val ms = (System.nanoTime() - t) / 1_000_000
                    if (ms > 2500) slow += "$ms ms: $app ${log.takeLast(10)}\n"
                    try { m.render(); m.top.spoken } catch (e: Throwable) { bad.putIfAbsent("draw $e @ ${e.stackTrace.firstOrNull { "fx_991cnx" in it.className }}", "$app " + log.takeLast(12)); break }
                }
                val a = Memo.write(m); val n = Machine(); Memo.read(n, a)
                if (Memo.write(n) != a) bad.putIfAbsent("memo", a + "\n---\n" + Memo.write(n))
            }
        }.get()
        worker.shutdown()
        assertEquals("", bad.entries.joinToString("\n") { "${it.key}\n    ${it.value}" } + slow)
    }
}
