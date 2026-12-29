package com.zpyin.tools.plugin.particles

import android.content.Context
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import android.view.Surface
import kotlin.random.Random

/**
 * GLES 3 surface for [FluidRenderer]. Every finger drags the fluid along its own motion, like a hand
 * through water; the colour drifts along each stroke, so a trail is never one flat colour. The renderer votes 60 or 120 Hz on this surface.
 */
internal class FluidView(context: Context) : GLSurfaceView(context) {
    val renderer = FluidRenderer(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
    private val ids = IntArray(MAX_POINTERS) { -1 }
    private val lastX = FloatArray(MAX_POINTERS)
    private val lastY = FloatArray(MAX_POINTERS)
    private val hues = FloatArray(MAX_POINTERS)
    private val rnd = Random(System.nanoTime())
    /** Called on the main thread when the device can't run the shaders. */
    var onFailure: () -> Unit = {}

    /** The rate can change while visible (battery saver); quality must not be stepped down for that. */
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == display?.displayId) readRefreshRate()
        }
    }

    private fun readRefreshRate() {
        renderer.displayRefreshRate = (display?.refreshRate ?: 60f).coerceAtLeast(30f)
    }

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        renderer.onRate = { fps ->
            val surface = holder.surface
            if (surface.isValid) surface.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
        }
        renderer.onFailed = {
            post {
                renderMode = RENDERMODE_WHEN_DIRTY
                onFailure()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        readRefreshRate()
        displays.registerDisplayListener(displayListener, null)
    }

    override fun onDetachedFromWindow() {
        displays.unregisterDisplayListener(displayListener)
        super.onDetachedFromWindow()
    }

    override fun onPause() {
        clearPointers()
        renderer.onPaused()
        super.onPause()
    }

    override fun onResume() {
        readRefreshRate()
        super.onResume()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                val slot = ids.indexOf(-1)
                if (slot >= 0) {
                    ids[slot] = event.getPointerId(i)
                    lastX[slot] = event.getX(i) / w; lastY[slot] = 1f - event.getY(i) / h
                    hues[slot] = rnd.nextFloat()
                    renderer.pointers++
                }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) {
                val slot = ids.indexOf(event.getPointerId(i))
                if (slot < 0) continue
                val x = event.getX(i) / w
                val y = 1f - event.getY(i) / h
                var dx = x - lastX[slot]
                var dy = y - lastY[slot]
                lastX[slot] = x; lastY[slot] = y
                if (dx == 0f && dy == 0f) continue
                val aspect = w / h
                if (aspect < 1f) dx *= aspect else dy /= aspect
                hues[slot] = (hues[slot] + HUE_STEP * (0.5f + rnd.nextFloat())) % 1f
                renderer.pointerSplat(x, y, dx, dy, hues[slot])
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(event.getPointerId(event.actionIndex))
            MotionEvent.ACTION_CANCEL -> clearPointers()
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun release(id: Int) {
        val slot = ids.indexOf(id)
        if (slot < 0) return
        ids[slot] = -1
        renderer.pointers = (renderer.pointers - 1).coerceAtLeast(0)
    }

    private fun clearPointers() {
        ids.fill(-1)
        renderer.pointers = 0
    }

    private companion object {
        const val MAX_POINTERS = 10
        const val HUE_STEP = 0.012f // average hue drift per move event (a full cycle every ~80 events)
    }
}
