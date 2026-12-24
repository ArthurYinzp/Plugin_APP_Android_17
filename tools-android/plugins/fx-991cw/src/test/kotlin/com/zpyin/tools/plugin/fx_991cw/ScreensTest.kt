package com.zpyin.tools.plugin.fx_991cw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Renders the calculator for a visual check and presses its keys by touch; only with -Pfx.screens=true, one class to a process. */
abstract class Screens {
    private val out = File("../../../Claude outputs/screens/fx-991cw")
    private fun settle() = repeat(12) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(25) }

    protected fun run(name: String) {
        assumeTrue(System.getProperty("fx.screens") == "true")
        val a = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        a.actionBar?.hide()
        val app = AppState(File("build/tmp/screens-$name").apply { deleteRecursively(); mkdirs() }, CoroutineScope(Dispatchers.Main))
        a.setContent { Calculator(app) }
        val v = a.window.decorView
        fun shoot(n: String) {
            settle()
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
            out.mkdirs(); File(out, "$name-$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        settle()
        kotlinx.coroutines.runBlocking { app.load() }
        while (app.frame.value == null) Thread.sleep(20)
        shoot("home")
        val k = minOf(v.width / Case.W, v.height / Case.H)
        val left = (v.width - (Case.W * k).toInt()) / 2f; val top = (v.height - (Case.H * k).toInt()) / 2f
        fun touch(action: Int, key: Key) {
            val p = Case.PLACES.first { it.key == key }; val t = SystemClock.uptimeMillis()
            val e = MotionEvent.obtain(t, t, action, left + p.x * k, top + p.y * k, 0); v.dispatchTouchEvent(e); e.recycle()
            settle()
        }
        val keys = listOf(Key.OK, Key.FRAC, Key.D1, Key.DOWN, Key.D3, Key.RIGHT, Key.PLUS, Key.ROOT, Key.D8, Key.RIGHT, Key.EXE)
        for (key in keys) { touch(MotionEvent.ACTION_DOWN, key); if (key == Key.EXE) shoot("pressed"); touch(MotionEvent.ACTION_UP, key) }
        shoot("calculate")
        val m = Machine(); keys.forEach(m::press)
        assertEquals(Frame.of(m).dots.toList(), app.frame.value!!.dots.toList())
    }
}

@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneScreensTest : Screens() {
    @Test @Config(sdk = [37], qualifiers = "w412dp-h915dp-port-420dpi") fun phone() = run("phone")
}

@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabletScreensTest : Screens() {
    @Test @Config(sdk = [37], qualifiers = "w1280dp-h800dp-land-xhdpi") fun tablet() = run("tablet")
}
