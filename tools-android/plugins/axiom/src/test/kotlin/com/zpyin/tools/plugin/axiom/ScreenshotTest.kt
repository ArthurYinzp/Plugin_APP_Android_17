package com.zpyin.tools.plugin.axiom

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.zpyin.tools.plugin.axiom.Action.Ins
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.engine.Cell
import com.zpyin.tools.plugin.axiom.engine.Model
import com.zpyin.tools.plugin.axiom.modes.Mode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

/**
 * Renders every mode in dark and light to build/screens/ for a visual check. Off by default (it is slow):
 * run with -Paxiom.screens=true.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    private val out = File("../../../Claude outputs/screens/axiom")

    private fun settle() {
        repeat(12) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(60))
            Thread.sleep(25)
        }
    }

    private fun shoot(a: ComponentActivity, name: String) {
        settle()
        val v = a.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        out.mkdirs()
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun demo(app: AppState) {
        val c = app.calc
        fun calc(vararg a: Action) { a.forEach(c::act); c.act(Action.Equals); settle() }
        calc(Ins("sin("), Ins("3"), Ins("0"), Ins(")"))
        c.act(Action.Clear)
        calc(Action.Tpl(Kind.FRAC), Ins("1"), Action.Right, Ins("3"), Action.Right, Ins("+"), Action.Tpl(Kind.SQRT), Ins("8"), Action.Right)

        val gr = app.graph
        gr.slots[0].field.setPlain("x^2−2")
        gr.slots[1].field.setPlain("x")
        gr.scheduleCompute(0)

        val l = app.linear
        listOf("1", "2", "3", "4").forEachIndexed { i, v -> l.matrices[0].cells[i / 2][i % 2].setPlain(v) }
        l.resize(l.matrices[1], 2, 2)
        listOf("0", "1", "1", "0").forEachIndexed { i, v -> l.matrices[1].cells[i / 2][i % 2].setPlain(v) }
        listOf("MatA", "⁻¹", "×", "MatB").forEach { l.matrixExpr.act(Ins(it)) }
        l.compute(vector = false)
        settle()
        listOf("1", "2", "3").forEachIndexed { i, v -> l.vectors[0].cells[0][i].setPlain(v) }
        listOf("4", "5", "6").forEachIndexed { i, v -> l.vectors[1].cells[0][i].setPlain(v) }
        listOf("cross(", "VctA", ",", "VctB", ")").forEach { l.vectorExpr.act(Ins(it)) }
        l.compute(vector = true)

        val s = app.stats
        s.chooseModel(Model.LINEAR)
        val xs = listOf("1", "2", "3", "4", "5", "6", "7")
        val ys = listOf("2.1", "3.9", "6.2", "7.8", "10.1", "12.2", "13.8")
        xs.indices.forEach { i ->
            val r = s.rows.getOrNull(i) ?: run { s.rows.last().y.act(Action.Equals); s.rows.last() }
            r.x.setPlain(xs[i]); r.y.setPlain(ys[i])
        }
        s.estX.setPlain("8")
        s.recompute()

        val t = app.table
        listOf(Ins("x"), Action.Tpl(Kind.POW), Ins("2"), Action.Right, Ins("−"), Ins("2"), Ins("x")).forEach(t.f::act)
        t.start.setPlain("-2"); t.end.setPlain("4"); t.step.setPlain("0.5")
        t.compute()

        val sh = app.sheet
        listOf("12", "7.5", "3", "-4", "9").forEachIndexed { i, v -> sh.select(Cell(0, i)); sh.edit.setPlain(v); sh.edit.act(Action.Equals) }
        sh.select(Cell(1, 0)); listOf("Sum(", "A", "1", ":", "A", "5", ")").forEach { sh.edit.act(Ins(it)) }; sh.edit.act(Action.Equals)
        sh.select(Cell(1, 1)); listOf("Mean(", "A", "1", ":", "A", "5", ")").forEach { sh.edit.act(Ins(it)) }; sh.edit.act(Action.Equals)
        sh.select(Cell(1, 2)); listOf("B", "1", "÷", "A", "3").forEach { sh.edit.act(Ins(it)) }; sh.edit.act(Action.Equals)
        sh.select(Cell(2, 0)); listOf("A", "1", "^", "2").forEach { sh.edit.act(Ins(it)) }; sh.edit.act(Action.Equals)
        sh.select(Cell(2, 0)); sh.fillDown()
        sh.select(Cell(0, 0)); sh.extend(Cell(2, 2))
    }

    private fun run(prefix: String) {
        val a = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        a.actionBar?.hide()
        val dir = File("build/tmp/screens-data-$prefix").apply { deleteRecursively(); mkdirs() }
        val app = AppState(dir, CoroutineScope(Dispatchers.Main))
        var dark by mutableStateOf(true)
        a.setContent { AxiomRoot(app, Strings(a.resources), dark) {} }
        settle()
        demo(app)
        settle()
        for (d in listOf(true, false)) {
            dark = d
            for (m in Mode.entries) {
                app.select(m)
                shoot(a, "$prefix-${m.name.lowercase()}-${if (d) "dark" else "light"}")
            }
        }
    }

    private fun enabled() = System.getProperty("axiom.screens") == "true"

    @Test
    @Config(sdk = [37], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabletLandscape() {
        assumeTrue(enabled())
        run("land")
    }

    @Test
    @Config(sdk = [37], qualifiers = "w800dp-h1280dp-port-xhdpi")
    fun tabletPortrait() {
        assumeTrue(enabled())
        run("port")
    }

    @Test
    @Config(sdk = [37], qualifiers = "w390dp-h844dp-port-xhdpi")
    fun phonePortrait() {
        assumeTrue(enabled())
        run("phone")
    }
}
