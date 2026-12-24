package com.zpyin.tools.plugin.knowledge_map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.zpyin.tools.sdk.ToolsTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * Drives the real screens with touches. With -Pkm.zip they show a real atlas and are also written to
 * `Claude outputs/screens/knowledge-map/` for a visual check.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    @get:Rule val tmp = TemporaryFolder()
    private val real = System.getProperty("km.zip").orEmpty()
    private val out = File("../../../Claude outputs/screens/knowledge-map")
    private lateinit var activity: ComponentActivity
    private lateinit var app: AppState
    private lateinit var dir: File

    private fun settle() = repeat(12) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(60))
        Thread.sleep(25)
    }

    private fun shoot(name: String) {
        settle()
        val v = activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        if (real.isEmpty()) return
        out.mkdirs()
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun start(import: Boolean = true) {
        dir = tmp.newFolder()
        if (import) ContentStore(dir).import(if (real.isEmpty()) Sample.zip(tmp.newFile()) else File(real))
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.actionBar?.hide()
        app = AppState(dir, CoroutineScope(Dispatchers.Main))
        activity.setContent {
            androidx.compose.runtime.LaunchedEffect(Unit) { app.load() }
            ToolsTheme { KnowledgeMapUi(app, Pages(app.content.root, "", "", "")) {} }
        }
        settle()
    }

    private fun touch(from: Pair<Float, Float>, to: Pair<Float, Float> = from) {
        val t = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float, after: Long) {
            val e = MotionEvent.obtain(t, t + after, action, x, y, 0)
            activity.window.decorView.dispatchTouchEvent(e)
            e.recycle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        send(MotionEvent.ACTION_DOWN, from.first, from.second, 0)
        if (to != from) for (i in 1..8) send(MotionEvent.ACTION_MOVE, from.first + (to.first - from.first) * i / 8, from.second + (to.second - from.second) * i / 8, i * 16L)
        send(MotionEvent.ACTION_UP, to.first, to.second, 200)
        settle()
    }

    private fun tour(prefix: String) {
        start()
        val course = app.atlas!!.courses.let { it.getOrNull(1) ?: it[0] }
        val topic = course.topics[2]
        app.mark(course.topics[1].key, Mark.KNOWN)
        app.mark(topic.key, Mark.GAP)
        app.go(Screen.Lesson(topic.key)); app.back()
        shoot("$prefix-home")
        app.go(Screen.InCourse(course.code))
        shoot("$prefix-map")
        val camera = app.cameras.getValue(course.code)
        assertEquals("the map opens at the last page", topic.id, camera.selected)

        // Where the selected node is on screen: it was centred in the map, whose bottom is the window's bottom.
        val view = activity.window.decorView
        val x = view.width / 2f
        val y = view.height - camera.viewport.height / 2
        touch(x to y, x + 90 to y - 60)
        val place = assertNotNull(app.moved[topic.key]).let { app.moved.getValue(topic.key) }
        val home = MapLayout(course).nodes.getValue(topic.id)
        val scale = camera.zoom * activity.resources.displayMetrics.density
        assertEquals(90 / scale, place.x - home.x, 1f)
        assertEquals(-60 / scale, place.y - home.y, 1f)
        shoot("$prefix-map-moved")

        val before = camera.pan
        touch(6f to y, 66f to y) // the left edge, on the background or a node: only check when it panned
        if (app.moved.size == 1) assertTrue(camera.pan != before)

        // Everything is on disk and comes back.
        val again = AppState(dir, CoroutineScope(Dispatchers.Main))
        kotlinx.coroutines.runBlocking { again.load() }
        assertEquals(place, again.moved[topic.key])
        assertEquals(Mark.GAP, again.marks[topic.key])
        assertEquals(topic.key, again.last)

        camera.selected = null
        camera.zoom = 0.3f
        camera.pan = androidx.compose.ui.geometry.Offset(20f, 40f)
        shoot("$prefix-map-all")
        app.showList[course.code] = true
        shoot("$prefix-contents")
        app.go(Screen.Lesson(topic.key))
        shoot("$prefix-lesson-frame")
        app.turnTo(course.topics[3])
        app.back()
        assertEquals(Screen.InCourse(course.code), app.screen)
        app.go(Screen.Search)
        shoot("$prefix-search")
    }

    @Test @Config(sdk = [37], qualifiers = "w390dp-h844dp-port-xhdpi")
    fun phone() = tour("phone")

    @Test @Config(sdk = [37], qualifiers = "w1280dp-h800dp-land-night-xhdpi")
    fun tablet() = tour("tablet")

    @Test @Config(sdk = [37], qualifiers = "w390dp-h844dp-port-xhdpi")
    fun nothingImported() {
        start(import = false)
        assertNull(app.atlas)
        assertTrue(app.loaded)
        shoot("phone-empty")
    }
}
