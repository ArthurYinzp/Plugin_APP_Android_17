package com.zpyin.tools.plugin.fx_991cw

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The natural textbook layout against the manual's screens. */
class LayoutTest {
    private fun screen(e: String, r: String): Lcd {
        val l = Lcd()
        val lay = Layout()
        val a = lay.row(expr(e)); a.draw(Pen(l, null, false), 1, a.up)
        if (r.isNotEmpty()) { val b = lay.row(expr(r)); b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, 62 - b.down) }
        return l
    }

    @Test fun matchesTheManual() {
        assumeTrue(Figures.available)
        val out = StringBuilder()
        for ((name, e, r) in CASES) out.append(Figures.diff(screen(e, r), name))
        assertEquals("", out.toString())
    }

    private companion object {
        val CASES = listOf(
            Triple("basic_calc01_disp01", "7×8−4×5", "36"),
            Triple("basic_calc02_disp01", "{f:2|3}+{m:1|1|2}", "{f:13|6}"),
            Triple("basic_calc03_disp01", "(5{p:2}){p:3}", "15625"),
            Triple("basic_calc03_disp02", "(1+1){p:2+2}", "16"),
            Triple("basic_calc03_disp03", "{s:2}×3", "3{s:2}"),
            Triple("basic_calc03_disp05", "{r:5|32}", "2"),
            Triple("basic_calc03_disp07", "10{p:-1}", "{f:1|10}"),
            Triple("basic_calc03_disp08", "1.23×10{p:3}", "1230"),
            Triple("calc_apps02_disp06@", "{f:1|200}", "5~e:-3;"),
            Triple("calc_apps02_disp11", "1÷6", "1.67~e:-1;"),
            Triple("changing_calc01_disp04", "3÷2", "{m:1|1|2}"),
            Triple("changing_calc02_disp01", "π÷6", "{f:1|6}π"),
            Triple("changing_calc03_disp02", "1014", "2×3×13{p:2}"),
            Triple("changing_calc08_disp06", "1234", "0.001234~e:6;"),
            Triple("changing_calc09_disp03", "2▫20▫30▫+0▫9▫30▫", "2°30'0\""),
            Triple("advanced_calc01_disp01", "{d:sin(χ)|{f:π|2}}", "0"),
            Triple("advanced_calc01_disp03", "{i:ln(χ)|1|ℯ}", "1"),
            Triple("advanced_calc01_disp05", "{S:χ+1|1|5}", "20"),
            Triple("advanced_calc01_disp16", "{l:2|16}", "4"),
            Triple("advanced_calc02_disp05", "10ᴘ4", "5040"),
            Triple("advanced_calc03_disp03", "{a:2−7}", "5"),
            Triple("advanced_calc04_disp01", "{f:π|2}ʳ", "90"),
            Triple("advanced_calc04_disp02", "Pol({s:2},{s:2})", "r=2,θ=45"),
            Triple("advanced_calc04_disp03", "Rec({s:2},45)", "χ=1,ψ=1"),
            Triple("faq01_disp01", "sin(30){p:2}", "{f:1|4}"),
            Triple("inputting02_disp03@", "{m:3|1|2}+{m:5|3|2}", "10"),
            Triple("using_calc07_disp03", "(1+ⅈ){p:4}+(1−ⅈ){p:2}", "-4−2ⅈ"),
            Triple("using_calc07_disp04", "2∠45", "{s:2}+{s:2}ⅈ"),
            Triple("using_calc07_disp07", "{a:1+ⅈ}", "{s:2}"),
        )
    }
}
