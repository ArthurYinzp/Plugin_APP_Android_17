package com.zpyin.tools.plugin.particles

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * [text] (the time) drawn light-weight, about two thirds of the screen wide, into a small 8-bit mask with
 * the screen's [aspect] (width / height), then box-blurred twice so the strokes have soft edges whose
 * gradient particles can climb. Rows are top-down.
 */
internal fun clockMask(text: String, aspect: Float): ClockMask {
    val safeAspect = aspect.coerceAtLeast(0.1f)
    var w = 384
    var h = max(1, (w / safeAspect).toInt())
    if (h > MAX_MASK_HEIGHT) {
        h = MAX_MASK_HEIGHT
        w = max(1, (h * safeAspect).toInt())
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, 300, false)
        textSize = 100f
    }
    val baseWidth = paint.measureText(text).coerceAtLeast(1f)
    paint.textSize = min(100f * w * 0.66f / baseWidth, h * 0.6f)
    val bounds = Rect().also { paint.getTextBounds(text, 0, text.length, it) }
    val bitmap = createBitmap(w, h, Bitmap.Config.ALPHA_8)
    Canvas(bitmap).drawText(text, (w - paint.measureText(text)) / 2f, h / 2f - bounds.exactCenterY(), paint)
    val row = bitmap.rowBytes
    val raw = ByteArray(row * h)
    bitmap.copyPixelsToBuffer(ByteBuffer.wrap(raw))
    bitmap.recycle()

    val a = IntArray(w * h) { raw[(it / w) * row + it % w].toInt() and 0xFF }
    val b = IntArray(w * h)
    repeat(2) {
        boxBlur(a, b, w, h, 1, w, RADIUS)  // horizontal
        boxBlur(b, a, w, h, w, 1, RADIUS)  // vertical
    }
    return ClockMask(ByteArray(w * h) { a[it].coerceAtMost(255).toByte() }, w, h)
}

/** One pass of a (2r+1) box blur along the axis with element [step]; [lines] lines are [lineStep] apart. */
private fun boxBlur(src: IntArray, dst: IntArray, w: Int, h: Int, step: Int, lineStep: Int, r: Int) {
    val horizontal = step == 1
    val length = if (horizontal) w else h
    val lines = if (horizontal) h else w
    for (line in 0 until lines) {
        val base = line * lineStep
        var sum = 0
        for (k in -r..r) sum += src[base + k.coerceIn(0, length - 1) * step]
        for (i in 0 until length) {
            dst[base + i * step] = sum / (2 * r + 1)
            sum += src[base + min(i + r + 1, length - 1) * step] - src[base + max(i - r, 0) * step]
        }
    }
}

private const val RADIUS = 2
private const val MAX_MASK_HEIGHT = 1024
