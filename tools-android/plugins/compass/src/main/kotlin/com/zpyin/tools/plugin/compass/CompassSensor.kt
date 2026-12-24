package com.zpyin.tools.plugin.compass

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.View
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.zpyin.tools.sdk.PluginHost
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Heading and tilt from the best available sensor: rotation vector (fused, tilt-compensated), then the
 * geomagnetic rotation vector, then accelerometer + magnetometer. Sensors are registered through the
 * host, so they only run while the plugin screen is resumed. Callbacks arrive on the main thread and
 * allocate nothing; state is written only when a value moves noticeably, so a still device produces
 * no recomposition and no frames.
 */
@Stable
internal class CompassSensor(private val host: PluginHost, private val view: View) : SensorEventListener {
    private val manager: SensorManager? = host.context.getSystemService(SensorManager::class.java)
    private val fused = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: manager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    private val accel = if (fused == null) manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
    private val magnet = manager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    val available = fused != null || (accel != null && magnet != null)

    /** Degrees clockwise from magnetic north, 0..360; negative until the first reading. */
    var heading by mutableFloatStateOf(-1f)
        private set
    /** Tilt as the sine of the angle towards the screen's right (x) and top (y) edge. */
    var tiltX by mutableFloatStateOf(0f)
        private set
    var tiltY by mutableFloatStateOf(0f)
        private set
    /** True while the magnetometer reports unreliable or low accuracy. */
    var needsCalibration by mutableStateOf(false)
        private set

    private val rotation = FloatArray(9)
    private val remapped = FloatArray(9)
    private var upright = false
    private val gravity = FloatArray(3)
    private val field = FloatArray(3)
    private var hasGravity = false
    private var hasField = false

    fun start() {
        if (fused != null) {
            host.registerSensor(fused, this, PERIOD_US)
            // Only for accuracy reports (calibration hint): slow and batched, so it barely wakes the CPU.
            magnet?.let { host.registerSensor(it, this, 200_000, 1_000_000) }
        } else if (accel != null && magnet != null) {
            host.registerSensor(accel, this, PERIOD_US)
            host.registerSensor(magnet, this, PERIOD_US)
        }
    }

    fun stop() = host.unregisterSensor(this)

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
        if (sensor.type == Sensor.TYPE_MAGNETIC_FIELD || (magnet == null && sensor === fused)) {
            needsCalibration = accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> {
                if (magnet == null) needsCalibration = event.accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
                SensorManager.getRotationMatrixFromVector(rotation, event.values)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                lowPass(event.values, gravity, hasGravity); hasGravity = true
                if (!hasField || !SensorManager.getRotationMatrix(rotation, null, gravity, field)) return
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                needsCalibration = event.accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
                if (fused != null) return // accuracy-only registration
                lowPass(event.values, field, hasField); hasField = true
                if (!hasGravity || !SensorManager.getRotationMatrix(rotation, null, gravity, field)) return
            }
            else -> return
        }
        // Express the matrix in screen axes so heading and tilt are right in every orientation.
        when (view.display?.rotation ?: Surface.ROTATION_0) {
            Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(rotation, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, remapped)
            Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(rotation, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, remapped)
            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(rotation, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, remapped)
            else -> rotation.copyInto(remapped)
        }
        upright = isUpright(remapped, upright)
        val deg = headingOf(remapped, upright)
        if (heading < 0f || abs(((deg - heading + 540f) % 360f) - 180f) >= MIN_HEADING_STEP) heading = deg
        // Row 3 of the matrix is world "up" in screen axes: positive x = right edge raised, positive y = top raised.
        if (abs(remapped[6] - tiltX) >= MIN_TILT_STEP) tiltX = remapped[6]
        if (abs(remapped[7] - tiltY) >= MIN_TILT_STEP) tiltY = remapped[7]
    }

    private fun lowPass(src: FloatArray, dst: FloatArray, initialized: Boolean) {
        if (!initialized) {
            src.copyInto(dst, endIndex = 3)
            return
        }
        for (i in 0 until 3) dst[i] += FALLBACK_ALPHA * (src[i] - dst[i])
    }

    private companion object {
        const val PERIOD_US = 20_000 // 50 Hz while visible: smooth with half the CPU wakeups of 100 Hz
        const val FALLBACK_ALPHA = 0.15f // low-pass smoothing for raw accel + mag fallback
        const val MIN_HEADING_STEP = 0.2f // degrees
        const val MIN_TILT_STEP = 0.003f // about 0.2 degrees
    }
}

/** Whether the screen stands nearly upright (over about 60°), with some hysteresis so it doesn't flicker at the limit. */
internal fun isUpright(r: FloatArray, was: Boolean): Boolean = abs(r[7]) > if (was) 0.82f else 0.87f

/**
 * Degrees clockwise from magnetic north, 0..360, from a rotation matrix in screen axes. Normally the direction
 * of the screen's top edge. That edge points at the sky when the device is held [upright] and backwards just
 * past it, so there it is the direction the user looks through the screen instead (the other way when upside
 * down). Both agree in between.
 */
internal fun headingOf(r: FloatArray, upright: Boolean): Float {
    val sign = if (r[7] > 0) -1f else 1f
    val east = if (upright) sign * r[2] else r[1]
    val north = if (upright) sign * r[5] else r[4]
    return (Math.toDegrees(atan2(east, north).toDouble()).toFloat() + 360f) % 360f
}
