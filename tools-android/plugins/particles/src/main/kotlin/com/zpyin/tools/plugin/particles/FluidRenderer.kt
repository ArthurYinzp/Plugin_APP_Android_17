package com.zpyin.tools.plugin.particles

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Clock digits as a top-down 8-bit mask (blurred, so particles can climb its gradient). */
internal class ClockMask(val bytes: ByteArray, val width: Int, val height: Int)

/**
 * GPU stable-fluids simulation (after Pavel Dobryakov's WebGL Fluid Simulation, see Shaders.kt) with up
 * to 512k particles riding the flow (transform feedback ping-pong), bloom and sunrays. Runs on the
 * GLSurfaceView thread; the UI thread only writes the few fields marked thread-safe below.
 */
internal class FluidRenderer(private val debug: Boolean) : GLSurfaceView.Renderer {
    // --- written by the UI thread ---
    @Volatile var clock = false
    @Volatile var pointers = 0
    @Volatile var displayRefreshRate = 60f
    @Volatile private var pausedReset = false
    private val pendingMask = AtomicReference<ClockMask?>(null)
    /** Called on the GL thread with the frame rate the content wants (60 or 120). */
    @Volatile var onRate: (Float) -> Unit = {}
    /** Called on the GL thread if GLES initialisation fails, so the view stops continuous rendering. */
    @Volatile var onFailed: () -> Unit = {}
    private val queueLock = Any()
    private val queue = FloatArray(QUEUE * 5)
    private var queued = 0

    fun setPendingMask(mask: ClockMask) = pendingMask.set(mask)
    fun onPaused() { pausedReset = true }

    /** A finger moved by ([dx], [dy]) in screen-fraction units at ([x], [y]) (uv, y up); [hue] drifts along the stroke. */
    fun pointerSplat(x: Float, y: Float, dx: Float, dy: Float, hue: Float) = synchronized(queueLock) {
        if (queued == QUEUE) return@synchronized
        val o = queued++ * 5
        queue[o] = x; queue[o + 1] = y; queue[o + 2] = dx; queue[o + 3] = dy; queue[o + 4] = hue
    }

    // --- GL thread only ---
    private val local = FloatArray(QUEUE * 5)
    private val rnd = Random(System.nanoTime())
    private lateinit var progs: Programs
    private var quadVao = 0
    private var quadVbo = 0
    private var screenW = 1
    private var screenH = 1
    private var ready = false
    private var failed = false
    private var maskBuf: ByteBuffer? = null
    private val colorAttachment0 = intArrayOf(GL_COLOR_ATTACHMENT0)

    private lateinit var dye: DoubleFbo
    private lateinit var velocity: DoubleFbo
    private lateinit var pressure: DoubleFbo
    private lateinit var divergence: Fbo
    private lateinit var curl: Fbo
    private lateinit var bloom: Fbo
    private val bloomMips = ArrayList<Fbo>()
    private lateinit var sunrays: Fbo
    private lateinit var sunraysTemp: Fbo
    private var maskTex = 0
    private var haveFbos = false

    private val particleBuf = IntArray(2)
    private val particleVao = IntArray(2)
    private val feedback = IntArray(2)
    private var current = 0

    private var level = 0
    private var last = 0L
    private var time = 0f
    private var frame = 0
    private var rate = 0f
    private var sinceBig = 99f
    private var nextSplat = 0.5f
    private var burst = 0
    private var clockMix = 0f
    private var hue = rnd.nextFloat()
    private var slow = 0
    private var counted = 0
    private val color = FloatArray(3)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // A new context: everything below is (re)created; old names died with the old context.
        ready = false
        failed = false
        haveFbos = false
        rate = 0f
        last = 0L
        bloomMips.clear()
        try {
            progs = Programs()
            quadVao = createQuad()
            createParticles()
            maskTex = createMaskTexture()
        } catch (e: RuntimeException) {
            failed = true
            onFailed()
            Log.e(TAG, "GL init failed", e)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        if (failed) return
        screenW = max(1, width); screenH = max(1, height)
        rate = 0f
        last = 0L
        ready = false // the old targets go first; nothing may draw into them if the new ones fail
        try {
            createFramebuffers()
            ready = true
            multipleSplats(8 + rnd.nextInt(12))
        } catch (e: RuntimeException) {
            failed = true
            onFailed()
            Log.e(TAG, "framebuffers failed", e)
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!ready) {
            glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT); return
        }
        if (pausedReset) {
            pausedReset = false
            last = 0L
            rate = 0f
        }
        val now = System.nanoTime()
        val interval = if (last == 0L) 1f / 60f else (now - last) / 1e9f
        last = now
        val dt = interval.coerceIn(0f, 1f / 30f)
        time = (time + dt) % TIME_PERIOD; frame++; sinceBig += dt
        adaptQuality(interval)
        val want = if (pointers > 0 || sinceBig < 0.5f) 120f else 60f
        if (want != rate) { rate = want; onRate(want) }

        pendingMask.getAndSet(null)?.let(::uploadMask)
        clockMix += ((if (clock) 1f else 0f) - clockMix) * (1f - exp(-1.5f * dt))
        applyInput()
        randomSplats(dt)
        step(dt)
        render()
        particles(dt)
    }

    // ------------------------------------------------------------------ input and autopilot

    private fun applyInput() {
        val n: Int
        synchronized(queueLock) {
            n = queued
            queue.copyInto(local, 0, 0, n * 5)
            queued = 0
        }
        // A finger mostly stirs: a small splat that is nearly all velocity, with a little dye that grows with
        // the finger's speed, capped per splat and per frame so strokes never blow out into a flat bloom.
        var dyeSum = 0f
        for (i in 0 until n) {
            val o = i * 5
            val dx = local[o + 2]
            val dy = local[o + 3]
            dyeSum += min(hypot(dx, dy) * TOUCH_DYE_PER_SPEED, TOUCH_DYE_MAX)
        }
        val budget = if (dyeSum > TOUCH_DYE_FRAME) TOUCH_DYE_FRAME / dyeSum else 1f
        for (i in 0 until n) {
            val o = i * 5
            val dx = local[o + 2]
            val dy = local[o + 3]
            hsv(local[o + 4], color, min(hypot(dx, dy) * TOUCH_DYE_PER_SPEED, TOUCH_DYE_MAX) * budget)
            splat(local[o], local[o + 1], dx * SPLAT_FORCE, dy * SPLAT_FORCE, color, TOUCH_RADIUS)
        }
    }

    /** Poisson-timed splats anywhere, sometimes in bursts: random direction, force, size and vivid colour. */
    private fun randomSplats(dt: Float) {
        nextSplat -= dt
        if (nextSplat > 0f) return
        val r = rnd.nextFloat()
        val force = 300f + 2200f * r * r * r
        val angle = rnd.nextFloat() * TAU
        // In clock mode the splashes are thinner and dimmer, so the digits can surface between them.
        val calm = 1f - CLOCK_CALM * clockMix
        randomColor(color, (0.4f + 1.2f * rnd.nextFloat() * rnd.nextFloat()) * calm)
        splat(rnd.nextFloat(), rnd.nextFloat(), cos(angle) * force, sin(angle) * force, color, (0.06f + 0.4f * rnd.nextFloat() * rnd.nextFloat()) * calm)
        if (force > 1200f) sinceBig = 0f
        if (burst > 0) {
            burst--; nextSplat = 0.06f + 0.2f * rnd.nextFloat()
        } else {
            if (rnd.nextFloat() < 0.2f) burst = 1 + rnd.nextInt(4)
            nextSplat = (-ln(1f - 0.97f * rnd.nextFloat()) * MEAN_GAP).coerceIn(0.08f, 3f)
        }
    }

    private fun multipleSplats(count: Int) {
        repeat(count) {
            randomColor(color, 1.2f)
            splat(rnd.nextFloat(), rnd.nextFloat(), 1000f * (rnd.nextFloat() - 0.5f), 1000f * (rnd.nextFloat() - 0.5f), color, SPLAT_RADIUS)
        }
    }

    private fun randomColor(out: FloatArray, scale: Float) = hsv(rnd.nextFloat(), out, scale)

    // ------------------------------------------------------------------ simulation

    private fun splat(x: Float, y: Float, dx: Float, dy: Float, c: FloatArray, radiusPercent: Float) {
        val p = progs.splat
        val aspect = screenW.toFloat() / screenH
        p.use()
        glUniform1i(p.uTarget, velocity.read.bind(0))
        glUniform1f(p.aspectRatio, aspect)
        glUniform2f(p.point, x, y)
        glUniform3f(p.color, dx, dy, 0f)
        val radius = radiusPercent / 100f * (if (aspect > 1f) aspect else 1f)
        glUniform1f(p.radius, radius)
        blit(velocity.write); velocity.swap()
        glUniform1i(p.uTarget, dye.read.bind(0))
        glUniform3f(p.color, c[0], c[1], c[2])
        blit(dye.write); dye.swap()
    }

    private fun step(dt: Float) {
        glDisable(GL_BLEND)
        val tx = velocity.read.texelX
        val ty = velocity.read.texelY

        progs.curl.let { p ->
            p.use(); glUniform2f(p.texelSize, tx, ty)
            glUniform1i(p.uVelocity, velocity.read.bind(0))
            blit(curl)
        }

        progs.vorticity.let { p ->
            p.use(); glUniform2f(p.texelSize, tx, ty)
            glUniform1i(p.uVelocity, velocity.read.bind(0))
            glUniform1i(p.uCurl, curl.bind(1))
            glUniform1f(p.curl, CURL)
            glUniform1f(p.dt, dt)
            blit(velocity.write); velocity.swap()
        }

        progs.divergence.let { p ->
            p.use(); glUniform2f(p.texelSize, tx, ty)
            glUniform1i(p.uVelocity, velocity.read.bind(0))
            blit(divergence)
        }

        progs.clear.let { p ->
            p.use()
            glUniform1i(p.uTexture, pressure.read.bind(0))
            glUniform1f(p.value, PRESSURE)
            blit(pressure.write); pressure.swap()
        }

        progs.pressure.let { p ->
            p.use(); glUniform2f(p.texelSize, tx, ty)
            glUniform1i(p.uDivergence, divergence.bind(0))
            glUniform1i(p.uPressure, 1)
            repeat(PRESSURE_ITERATIONS) {
                pressure.read.bind(1)
                blit(pressure.write); pressure.swap()
            }
        }

        progs.gradient.let { p ->
            p.use(); glUniform2f(p.texelSize, tx, ty)
            glUniform1i(p.uPressure, pressure.read.bind(0))
            glUniform1i(p.uVelocity, velocity.read.bind(1))
            blit(velocity.write); velocity.swap()
        }

        progs.advection.let { p ->
            p.use(); glUniform2f(p.texelSize, tx, ty)
            glUniform1i(p.uVelocity, velocity.read.bind(0))
            glUniform1i(p.uSource, 0)
            glUniform1f(p.dt, dt)
            glUniform1f(p.dissipation, VELOCITY_DISSIPATION)
            blit(velocity.write); velocity.swap()

            glUniform1i(p.uVelocity, velocity.read.bind(0))
            glUniform1i(p.uSource, dye.read.bind(1))
            glUniform1f(p.dissipation, DENSITY_DISSIPATION)
            blit(dye.write); dye.swap()
        }

        if (clockMix > 0.01f) {
            // The time is breathed into the dye very faintly, slowly shifting hue: it smears with the flow.
            hue = (hue + dt * 0.02f) % 1f
            hsv(hue, color, CLOCK_DYE * clockMix * DENSITY_DISSIPATION * dt)
            progs.mask.let { p ->
                p.use()
                glUniform1i(p.uTarget, dye.read.bind(0))
                glUniform1i(p.uMask, bindMask(1))
                glUniform3f(p.color, color[0], color[1], color[2])
                blit(dye.write); dye.swap()
            }
        }
    }

    private fun render() {
        applyBloom()
        applySunrays()
        val p = progs.display
        p.use()
        glUniform2f(p.texelSize, 1f / screenW, 1f / screenH)
        glUniform1i(p.uTexture, dye.read.bind(0))
        glUniform1i(p.uBloom, bloom.bind(1))
        glUniform1i(p.uSunrays, sunrays.bind(2))
        blit(null)
    }

    private fun applyBloom() {
        val knee = BLOOM_THRESHOLD * BLOOM_SOFT_KNEE + 0.0001f
        progs.bloomPrefilter.let { p ->
            p.use()
            glUniform3f(p.curve, BLOOM_THRESHOLD - knee, knee * 2f, 0.25f / knee)
            glUniform1f(p.threshold, BLOOM_THRESHOLD)
            glUniform1i(p.uTexture, dye.read.bind(0))
            blit(bloom)
        }

        val p = progs.bloomBlur
        p.use()
        glUniform1f(p.intensity, 1f)
        glUniform1i(p.uTexture, 0)
        var last = bloom
        for (fb in bloomMips) {
            glUniform2f(p.texelSize, last.texelX, last.texelY)
            last.bind(0)
            blit(fb); last = fb
        }
        glBlendFunc(GL_ONE, GL_ONE)
        glEnable(GL_BLEND)
        for (i in bloomMips.size - 2 downTo 0) {
            val fb = bloomMips[i]
            glUniform2f(p.texelSize, last.texelX, last.texelY)
            last.bind(0)
            blit(fb, invalidate = false); last = fb
        }
        glDisable(GL_BLEND)
        glUniform1f(p.intensity, BLOOM_INTENSITY)
        glUniform2f(p.texelSize, last.texelX, last.texelY)
        last.bind(0)
        blit(bloom)
    }

    private fun applySunrays() {
        // Render mask directly at SUNRAYS_RESOLUTION (196 R16F) instead of 1024 RGBA16F dye.write (~50x less bandwidth).
        progs.sunraysMask.let { p ->
            p.use()
            glUniform1i(p.uTexture, dye.read.bind(0))
            blit(sunraysTemp)
        }
        progs.sunrays.let { p ->
            p.use()
            glUniform1f(p.weight, SUNRAYS_WEIGHT)
            glUniform1i(p.uTexture, sunraysTemp.bind(0))
            blit(sunrays)
        }
        progs.blur.let { p ->
            p.use()
            glUniform1i(p.uTexture, 0)
            glUniform2f(p.offset, sunrays.texelX, 0f)
            sunrays.bind(0)
            blit(sunraysTemp)
            glUniform2f(p.offset, 0f, sunrays.texelY)
            sunraysTemp.bind(0)
            blit(sunrays)
        }
    }

    private fun particles(dt: Float) {
        val count = PARTICLES[level]
        val aspect = screenW.toFloat() / screenH
        progs.particleUpdate.let { p ->
            p.use()
            glUniform1i(p.uVelocity, velocity.read.bind(0))
            glUniform1i(p.uMask, bindMask(1))
            glUniform2f(p.uSimTexel, velocity.read.texelX, velocity.read.texelY)
            glUniform1f(p.uDt, dt)
            glUniform1f(p.uTime, time)
            glUniform1f(p.uAspect, aspect)
            glUniform1f(p.uClock, clockMix)
            glUniform1ui(p.uFrame, frame)
        }
        glEnable(GL_RASTERIZER_DISCARD)
        glBindVertexArray(particleVao[current])
        glBindTransformFeedback(GL_TRANSFORM_FEEDBACK, feedback[1 - current])
        glBeginTransformFeedback(GL_POINTS)
        glDrawArrays(GL_POINTS, 0, count)
        glEndTransformFeedback()
        glBindTransformFeedback(GL_TRANSFORM_FEEDBACK, 0)
        glDisable(GL_RASTERIZER_DISCARD)
        current = 1 - current

        progs.particleDraw.let { p ->
            p.use()
            glUniform1i(p.uDye, dye.read.bind(0))
            glUniform1f(p.uPointSize, if (screenW * screenH > 3_000_000) 2f else 1.5f)
            glUniform1f(p.uAspect, aspect)
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, screenW, screenH)
        glBlendFunc(GL_ONE, GL_ONE)
        glEnable(GL_BLEND)
        glBindVertexArray(particleVao[current])
        glDrawArrays(GL_POINTS, 0, count)
        glDisable(GL_BLEND)
        glBindVertexArray(quadVao)
    }

    /** Frames that miss their actual display vsync slot step quality down: fewer particles, then a smaller dye grid. */
    private fun adaptQuality(interval: Float) {
        if (frame < 180 || level == PARTICLES.size - 1 || interval > 0.25f) return
        val expectedHz = min(max(rate, 60f), max(displayRefreshRate, 60f))
        if (interval > 1.45f / expectedHz) slow++
        if (++counted < 120) return
        if (slow > 30) {
            level++
            if (debug) Log.d(TAG, "quality down to level $level (${PARTICLES[level]} particles)")
            if (DYE_RESOLUTION[level] != DYE_RESOLUTION[level - 1]) resizeDye()
        }
        slow = 0; counted = 0
    }

    /** Resizes only the dye target while copying its content so stepping down quality causes no black flash. */
    private fun resizeDye() {
        val old = dye
        val (dyeW, dyeH) = resolution(DYE_RESOLUTION[level])
        dye = DoubleFbo(dyeW, dyeH, GL_RGBA16F, GL_RGBA, GL_LINEAR)
        glDisable(GL_BLEND)
        glBindVertexArray(quadVao)
        progs.clear.use()
        glUniform1i(progs.clear.uTexture, old.read.bind(0))
        glUniform1f(progs.clear.value, 1f)
        blit(dye.read)
        old.delete()
    }

    // ------------------------------------------------------------------ GL objects

    private fun blit(target: Fbo?, invalidate: Boolean = true) {
        if (target == null) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0); glViewport(0, 0, screenW, screenH)
        } else {
            glBindFramebuffer(GL_FRAMEBUFFER, target.fbo)
            // Hint mobile TBDR GPUs not to load previous DRAM tile contents when overwriting the whole target.
            if (invalidate) glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, colorAttachment0, 0)
            glViewport(0, 0, target.width, target.height)
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun createQuad(): Int {
        val ids = IntArray(1)
        glGenVertexArrays(1, ids, 0)
        glBindVertexArray(ids[0])
        val quad = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val buf = IntArray(1)
        glGenBuffers(1, buf, 0)
        quadVbo = buf[0]
        glBindBuffer(GL_ARRAY_BUFFER, quadVbo)
        glBufferData(GL_ARRAY_BUFFER, quad.size * 4, floats(quad), GL_STATIC_DRAW)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0)
        return ids[0]
    }

    private fun createParticles() {
        val n = PARTICLES[0]
        // Fill the direct buffer in place instead of also allocating an 8.4 MB heap FloatArray.
        val data = ByteBuffer.allocateDirect(n * 16).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (i in 0 until n) {
            data.put(rnd.nextFloat()).put(rnd.nextFloat()).put(0f).put(0f)
        }
        data.position(0)
        glGenBuffers(2, particleBuf, 0)
        glGenVertexArrays(2, particleVao, 0)
        glGenTransformFeedbacks(2, feedback, 0)
        for (i in 0..1) {
            glBindVertexArray(particleVao[i])
            glBindBuffer(GL_ARRAY_BUFFER, particleBuf[i])
            glBufferData(GL_ARRAY_BUFFER, n * 16, data, GL_DYNAMIC_COPY)
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 4, GL_FLOAT, false, 16, 0)
            glBindTransformFeedback(GL_TRANSFORM_FEEDBACK, feedback[i])
            glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, particleBuf[i])
        }
        glBindTransformFeedback(GL_TRANSFORM_FEEDBACK, 0)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glBindVertexArray(quadVao)
    }

    private fun createMaskTexture(): Int {
        val ids = IntArray(1)
        glGenTextures(1, ids, 0)
        glBindTexture(GL_TEXTURE_2D, ids[0])
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, 1, 1, 0, GL_RED, GL_UNSIGNED_BYTE, ByteBuffer.allocateDirect(1))
        return ids[0]
    }

    private fun uploadMask(m: ClockMask) {
        glBindTexture(GL_TEXTURE_2D, maskTex)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        val buf = maskBuf?.takeIf { it.capacity() >= m.bytes.size }
            ?: ByteBuffer.allocateDirect(m.bytes.size).also { maskBuf = it }
        buf.clear()
        buf.put(m.bytes)
        buf.flip()
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, m.width, m.height, 0, GL_RED, GL_UNSIGNED_BYTE, buf)
    }

    private fun bindMask(unit: Int): Int {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(GL_TEXTURE_2D, maskTex)
        return unit
    }

    private fun createFramebuffers() {
        if (haveFbos) {
            dye.delete(); velocity.delete(); pressure.delete(); divergence.delete(); curl.delete()
            bloom.delete(); bloomMips.forEach(Fbo::delete); bloomMips.clear(); sunrays.delete(); sunraysTemp.delete()
        }
        val (simW, simH) = resolution(SIM_RESOLUTION)
        val (dyeW, dyeH) = resolution(DYE_RESOLUTION[level])
        dye = DoubleFbo(dyeW, dyeH, GL_RGBA16F, GL_RGBA, GL_LINEAR)
        velocity = DoubleFbo(simW, simH, GL_RG16F, GL_RG, GL_LINEAR)
        pressure = DoubleFbo(simW, simH, GL_R16F, GL_RED, GL_NEAREST)
        divergence = Fbo(simW, simH, GL_R16F, GL_RED, GL_NEAREST)
        curl = Fbo(simW, simH, GL_R16F, GL_RED, GL_NEAREST)
        val (bw, bh) = resolution(BLOOM_RESOLUTION)
        bloom = Fbo(bw, bh, GL_RGBA16F, GL_RGBA, GL_LINEAR)
        for (i in 1..BLOOM_ITERATIONS) {
            val w = bw shr i
            val h = bh shr i
            if (w < 2 || h < 2) break
            bloomMips += Fbo(w, h, GL_RGBA16F, GL_RGBA, GL_LINEAR)
        }
        val (sw, sh) = resolution(SUNRAYS_RESOLUTION)
        sunrays = Fbo(sw, sh, GL_R16F, GL_RED, GL_LINEAR)
        sunraysTemp = Fbo(sw, sh, GL_R16F, GL_RED, GL_LINEAR)
        haveFbos = true
        glBindVertexArray(quadVao)
    }

    /** [res] on the shorter side, the longer side by aspect ratio. */
    private fun resolution(res: Int): Pair<Int, Int> {
        val aspect = max(screenW, screenH).toFloat() / minOf(screenW, screenH)
        val long = (res * aspect).roundToInt()
        return if (screenW >= screenH) long to res else res to long
    }

    private companion object {
        const val TAG = "Particles"
        const val QUEUE = 64
        const val TAU = (2 * PI).toFloat()
        /** Exact common period of curl-noise time frequencies (0.6, 0.8, 1.0), preventing float drift over hours. */
        const val TIME_PERIOD = (10.0 * PI).toFloat()
        val PARTICLES = intArrayOf(524_288, 262_144, 131_072)
        val DYE_RESOLUTION = intArrayOf(1024, 1024, 640)
        const val SIM_RESOLUTION = 160
        const val BLOOM_RESOLUTION = 256
        const val BLOOM_ITERATIONS = 8
        const val BLOOM_INTENSITY = 0.8f
        const val BLOOM_THRESHOLD = 0.7f
        const val BLOOM_SOFT_KNEE = 0.7f
        const val SUNRAYS_RESOLUTION = 196
        const val SUNRAYS_WEIGHT = 1f
        const val DENSITY_DISSIPATION = 0.7f
        const val VELOCITY_DISSIPATION = 0.2f
        const val PRESSURE = 0.8f
        const val PRESSURE_ITERATIONS = 20
        const val CURL = 30f
        const val SPLAT_RADIUS = 0.25f
        const val SPLAT_FORCE = 6000f
        const val TOUCH_RADIUS = 0.07f // finger splats: about 1/3.5 of the random ones
        const val TOUCH_DYE_PER_SPEED = 2f // dye per unit of finger travel (screen fractions) in one event
        const val TOUCH_DYE_MAX = 0.04f // per splat
        const val TOUCH_DYE_FRAME = 0.08f // all fingers together, per frame
        const val MEAN_GAP = 0.45f // s between random splats on average
        const val CLOCK_DYE = 0.1f // steady dye brightness along the digits: faint on purpose
        const val CLOCK_CALM = 0.5f
    }
}

/** HSV (s = v = 1) → RGB times [scale]. */
internal fun hsv(h: Float, out: FloatArray, scale: Float) {
    val i = floor(h * 6f)
    val f = h * 6f - i
    val q = 1f - f
    when (i.toInt() % 6) {
        0 -> { out[0] = 1f; out[1] = f; out[2] = 0f }
        1 -> { out[0] = q; out[1] = 1f; out[2] = 0f }
        2 -> { out[0] = 0f; out[1] = 1f; out[2] = f }
        3 -> { out[0] = 0f; out[1] = q; out[2] = 1f }
        4 -> { out[0] = f; out[1] = 0f; out[2] = 1f }
        else -> { out[0] = 1f; out[1] = 0f; out[2] = q }
    }
    out[0] *= scale; out[1] *= scale; out[2] *= scale
}

private fun floats(a: FloatArray) =
    ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(a).also { it.position(0) }

private open class Program(vs: String, fs: String, feedback: String? = null) {
    val id = glCreateProgram()

    init {
        val v = try {
            compile(GL_VERTEX_SHADER, vs)
        } catch (e: RuntimeException) {
            glDeleteProgram(id); throw e
        }
        val f = try {
            compile(GL_FRAGMENT_SHADER, fs)
        } catch (e: RuntimeException) {
            glDeleteShader(v); glDeleteProgram(id); throw e
        }
        glAttachShader(id, v); glAttachShader(id, f)
        if (feedback != null) glTransformFeedbackVaryings(id, arrayOf(feedback), GL_INTERLEAVED_ATTRIBS)
        glLinkProgram(id)
        glDeleteShader(v); glDeleteShader(f)
        val ok = IntArray(1)
        glGetProgramiv(id, GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = glGetProgramInfoLog(id)
            glDeleteProgram(id)
            error("link: $log")
        }
    }

    fun use() = glUseProgram(id)
    protected fun loc(name: String): Int = glGetUniformLocation(id, name)

    private fun compile(type: Int, src: String): Int {
        val s = glCreateShader(type)
        glShaderSource(s, src)
        glCompileShader(s)
        val ok = IntArray(1)
        glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = glGetShaderInfoLog(s)
            glDeleteShader(s)
            error("compile: $log")
        }
        return s
    }
}

private class ClearProg : Program(UV_VS, CLEAR_FS) {
    val uTexture = loc("uTexture")
    val value = loc("value")
}

private class SplatProg : Program(UV_VS, SPLAT_FS) {
    val uTarget = loc("uTarget")
    val aspectRatio = loc("aspectRatio")
    val point = loc("point")
    val color = loc("color")
    val radius = loc("radius")
}

private class MaskProg : Program(UV_VS, MASK_FS) {
    val uTarget = loc("uTarget")
    val uMask = loc("uMask")
    val color = loc("color")
}

private class AdvectionProg : Program(UV_VS, ADVECTION_FS) {
    val texelSize = loc("texelSize")
    val uVelocity = loc("uVelocity")
    val uSource = loc("uSource")
    val dt = loc("dt")
    val dissipation = loc("dissipation")
}

private class DivergenceProg : Program(BASE_VS, DIVERGENCE_FS) {
    val texelSize = loc("texelSize")
    val uVelocity = loc("uVelocity")
}

private class CurlProg : Program(BASE_VS, CURL_FS) {
    val texelSize = loc("texelSize")
    val uVelocity = loc("uVelocity")
}

private class VorticityProg : Program(BASE_VS, VORTICITY_FS) {
    val texelSize = loc("texelSize")
    val uVelocity = loc("uVelocity")
    val uCurl = loc("uCurl")
    val curl = loc("curl")
    val dt = loc("dt")
}

private class PressureProg : Program(BASE_VS, PRESSURE_FS) {
    val texelSize = loc("texelSize")
    val uDivergence = loc("uDivergence")
    val uPressure = loc("uPressure")
}

private class GradientProg : Program(BASE_VS, GRADIENT_SUBTRACT_FS) {
    val texelSize = loc("texelSize")
    val uPressure = loc("uPressure")
    val uVelocity = loc("uVelocity")
}

private class BloomPrefilterProg : Program(UV_VS, BLOOM_PREFILTER_FS) {
    val curve = loc("curve")
    val threshold = loc("threshold")
    val uTexture = loc("uTexture")
}

private class BloomBlurProg : Program(BASE_VS, BLOOM_BLUR_FS) {
    val texelSize = loc("texelSize")
    val uTexture = loc("uTexture")
    val intensity = loc("intensity")
}

private class SunraysMaskProg : Program(UV_VS, SUNRAYS_MASK_FS) {
    val uTexture = loc("uTexture")
}

private class SunraysProg : Program(UV_VS, SUNRAYS_FS) {
    val weight = loc("weight")
    val uTexture = loc("uTexture")
}

private class BlurProg : Program(BLUR_VS, BLUR_FS) {
    val offset = loc("offset")
    val uTexture = loc("uTexture")
}

private class DisplayProg : Program(BASE_VS, DISPLAY_FS) {
    val texelSize = loc("texelSize")
    val uTexture = loc("uTexture")
    val uBloom = loc("uBloom")
    val uSunrays = loc("uSunrays")
}

private class ParticleUpdateProg : Program(PARTICLE_UPDATE_VS, PARTICLE_FS_DUMMY, "vState") {
    val uVelocity = loc("uVelocity")
    val uMask = loc("uMask")
    val uSimTexel = loc("uSimTexel")
    val uDt = loc("uDt")
    val uTime = loc("uTime")
    val uAspect = loc("uAspect")
    val uClock = loc("uClock")
    val uFrame = loc("uFrame")
}

private class ParticleDrawProg : Program(PARTICLE_DRAW_VS, PARTICLE_DRAW_FS) {
    val uDye = loc("uDye")
    val uPointSize = loc("uPointSize")
    val uAspect = loc("uAspect")
}

private class Programs {
    val clear = ClearProg()
    val splat = SplatProg()
    val mask = MaskProg()
    val advection = AdvectionProg()
    val divergence = DivergenceProg()
    val curl = CurlProg()
    val vorticity = VorticityProg()
    val pressure = PressureProg()
    val gradient = GradientProg()
    val bloomPrefilter = BloomPrefilterProg()
    val bloomBlur = BloomBlurProg()
    val sunraysMask = SunraysMaskProg()
    val sunrays = SunraysProg()
    val blur = BlurProg()
    val display = DisplayProg()
    val particleUpdate = ParticleUpdateProg()
    val particleDraw = ParticleDrawProg()
}

/** A half-float render target. */
private class Fbo(val width: Int, val height: Int, internalFormat: Int, format: Int, filter: Int) {
    val tex: Int
    val fbo: Int
    val texelX = 1f / width
    val texelY = 1f / height

    init {
        val ids = IntArray(1)
        glGenTextures(1, ids, 0)
        tex = ids[0]
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, tex)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexImage2D(GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, GL_HALF_FLOAT, null)
        glGenFramebuffers(1, ids, 0)
        fbo = ids[0]
        glBindFramebuffer(GL_FRAMEBUFFER, fbo)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "half-float framebuffer not supported" }
        glViewport(0, 0, width, height)
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
    }

    fun bind(unit: Int): Int {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(GL_TEXTURE_2D, tex)
        return unit
    }

    fun delete() {
        glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        glDeleteTextures(1, intArrayOf(tex), 0)
    }
}

private class DoubleFbo(w: Int, h: Int, internalFormat: Int, format: Int, filter: Int) {
    var read = Fbo(w, h, internalFormat, format, filter)
        private set
    var write = Fbo(w, h, internalFormat, format, filter)
        private set

    fun swap() { val t = read; read = write; write = t }
    fun delete() { read.delete(); write.delete() }
}
