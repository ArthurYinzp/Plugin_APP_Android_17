package com.zpyin.tools.plugin.compass

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class HeadingTest {
    /** Device turned to [heading], its top edge then raised by [pitch] degrees. Rows are east, north, up. */
    private fun matrix(heading: Double, pitch: Double): FloatArray {
        val h = Math.toRadians(heading)
        val p = Math.toRadians(pitch)
        return floatArrayOf(
            cos(h).toFloat(), (sin(h) * cos(p)).toFloat(), (-sin(h) * sin(p)).toFloat(),
            (-sin(h)).toFloat(), (cos(h) * cos(p)).toFloat(), (-cos(h) * sin(p)).toFloat(),
            0f, sin(p).toFloat(), cos(p).toFloat(),
        )
    }

    private fun assertHeading(expected: Double, actual: Float, message: String) {
        val diff = abs(((actual - expected + 540.0) % 360.0) - 180.0)
        assertEquals("$message: $actual", 0.0, diff, 0.05)
    }

    @Test
    fun headingHoldsFromFlatToPastVertical() {
        for (h in 0 until 360 step 15) {
            var upright = false
            for (pitch in (0..115 step 5) + (115 downTo -115 step 5) + (-115..0 step 5)) {
                val r = matrix(h.toDouble(), pitch.toDouble())
                upright = isUpright(r, upright)
                assertHeading(h.toDouble(), headingOf(r, upright), "heading $h, pitch $pitch")
            }
        }
    }
}
