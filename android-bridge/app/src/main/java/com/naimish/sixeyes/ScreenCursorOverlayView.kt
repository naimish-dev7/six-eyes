package com.naimish.sixeyes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * System-wide, touch-passthrough laptop-style cursor overlay drawn over all apps
 * while Six-Eyes hands-free hand tracking is active.
 *
 * - Smooth 0.22 lerp glide tracking mirrored index fingertip (landmarks[8])
 * - Comfort-zone mapping (0.14..0.86 -> full screen) to reach all corners effortlessly
 * - Gentle 3.9s sine-wave breathing aura around the cursor tip (zero heavy blur)
 * - Expanding click-ring pulse + cursor scale tap on pinch/flick/palm/wave
 * - Auto-hides after 1.2s without a hand (0% CPU when idle)
 */
class ScreenCursorOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density

    private var targetNormX = 0.5f
    private var targetNormY = 0.5f
    @Volatile
    private var curNormX = 0.5f
    @Volatile
    private var curNormY = 0.5f

    private var handPresent = false
    private var lastHandSeenMs = 0L
    private var visibilityAlpha = 0f

    private var clickRingStartMs = 0L
    private var clickRingColor = Color.parseColor("#5CE1FF")
    private var cursorTapScale = 1f
    private var loopRunning = false
    private var lastFrameMs = 0L

    private val arrowPath = Path()

    private val auraFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#335CE1FF")
        style = Paint.Style.FILL
    }
    private val auraRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#885CE1FF")
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
    }
    private val clickRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
    }
    private val cursorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#091528")
        style = Paint.Style.FILL
    }
    private val cursorAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#665CE1FF")
        style = Paint.Style.FILL
    }
    private val cursorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6F9FF")
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val tipDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5CE1FF")
        style = Paint.Style.FILL
    }

    init {
        val s = density * 1.15f
        arrowPath.moveTo(0f, 0f)
        arrowPath.lineTo(0f, 21f * s)
        arrowPath.lineTo(5.2f * s, 16.2f * s)
        arrowPath.lineTo(9.0f * s, 24.0f * s)
        arrowPath.lineTo(12.2f * s, 22.5f * s)
        arrowPath.lineTo(8.5f * s, 14.8f * s)
        arrowPath.lineTo(15.4f * s, 14.8f * s)
        arrowPath.close()
    }

    /**
     * Feeds raw MediaPipe normalized index fingertip coordinates (0..1) from front camera.
     * Mirrors X and expands comfortable inner camera zone (0.14..0.86) to full screen.
     */
    fun updateFromLandmarks(rawIndexX: Float, rawIndexY: Float) {
        val mirroredX = 1f - rawIndexX
        targetNormX = mapComfortZone(mirroredX)
        targetNormY = mapComfortZone(rawIndexY)

        if (!handPresent && visibilityAlpha <= 0.02f) {
            // Snap gently closer on fresh entry so cursor doesn't fly across entire screen
            curNormX = targetNormX
            curNormY = targetNormY
        }
        handPresent = true
        lastHandSeenMs = SystemClock.uptimeMillis()
        ensureLoopRunning()
    }

    fun onHandLost() {
        handPresent = false
    }

    /** Current smoothed normalized cursor tip (0..1) used for exact PINCH-TO-CLICK dispatch. */
    fun normalizedTip(): Pair<Float, Float> {
        return curNormX.coerceIn(0.02f, 0.98f) to curNormY.coerceIn(0.02f, 0.98f)
    }

    /** Emits expanding ripple + subtle cursor scale tap at current tip. */
    fun triggerClickPulse(amber: Boolean = false) {
        clickRingStartMs = SystemClock.uptimeMillis()
        clickRingColor = if (amber) Color.parseColor("#FFD166") else Color.parseColor("#5CE1FF")
        cursorTapScale = 0.76f
        ensureLoopRunning()
    }

    private fun mapComfortZone(v: Float): Float {
        return ((v - ZONE_MIN) / (ZONE_MAX - ZONE_MIN)).coerceIn(0.01f, 0.99f)
    }

    private fun ensureLoopRunning() {
        if (loopRunning) return
        loopRunning = true
        lastFrameMs = SystemClock.uptimeMillis()
        postOnAnimation(frameRunnable)
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val dt = min(0.05f, max(0.001f, (now - lastFrameMs) / 1000f))
            lastFrameMs = now

            // Frame-rate independent lerp (~0.22 at 60fps)
            val lerp = 1f - Math.pow((1f - LERP_FACTOR).toDouble(), (dt * 60f).toDouble()).toFloat()
            curNormX += (targetNormX - curNormX) * lerp
            curNormY += (targetNormY - curNormY) * lerp

            // Tap scale recovery
            cursorTapScale += (1f - cursorTapScale) * (1f - Math.exp((-14f * dt).toDouble()).toFloat())

            // Visibility fade in/out (auto-hide after 1.2s without hand)
            val showTarget = if (handPresent || (now - lastHandSeenMs) < IDLE_HIDE_MS) 1f else 0f
            val fadeSpeed = if (showTarget > visibilityAlpha) 9f else 3.5f
            visibilityAlpha += (showTarget - visibilityAlpha) * (1f - Math.exp((-fadeSpeed * dt).toDouble()).toFloat())

            val ringActive = clickRingStartMs > 0L && (now - clickRingStartMs) < RING_DURATION_MS
            invalidate()

            if (visibilityAlpha > 0.01f || handPresent || ringActive) {
                postOnAnimation(this)
            } else {
                visibilityAlpha = 0f
                loopRunning = false
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || visibilityAlpha <= 0.01f) return

        val now = SystemClock.uptimeMillis()
        val px = curNormX * w
        val py = curNormY * h

        // Subtle 3.9s sine-wave breathing aura around cursor tip (1.00 -> 1.06 -> 1.00)
        val omega = (2.0 * PI) / BREATH_PERIOD_S
        val breath = ((1.0 - cos((now / 1000.0) * omega)) * 0.5).toFloat()
        val auraRadius = (13f + breath * 4.5f) * density

        auraFillPaint.alpha = (visibilityAlpha * (42 + breath * 36)).toInt().coerceIn(0, 255)
        canvas.drawCircle(px, py, auraRadius, auraFillPaint)

        auraRingPaint.alpha = (visibilityAlpha * (95 + breath * 85)).toInt().coerceIn(0, 255)
        canvas.drawCircle(px, py, auraRadius * (1.0f + breath * 0.06f), auraRingPaint)

        // Expanding click-ring pulse on pinch / flick / palm / wave
        if (clickRingStartMs > 0L) {
            val age = now - clickRingStartMs
            if (age in 0..RING_DURATION_MS) {
                val p = age.toFloat() / RING_DURATION_MS.toFloat()
                val eased = 1f - (1f - p) * (1f - p) * (1f - p)
                val r = (8f + eased * 40f) * density
                clickRingPaint.color = clickRingColor
                clickRingPaint.alpha = ((1f - eased) * 235f * visibilityAlpha).toInt().coerceIn(0, 255)
                canvas.drawCircle(px, py, r, clickRingPaint)
            }
        }

        // Crisp laptop-style pointer cursor anchored strictly at tip (px, py)
        canvas.save()
        canvas.translate(px, py)
        canvas.scale(cursorTapScale, cursorTapScale)

        cursorFillPaint.alpha = (visibilityAlpha * 238).toInt().coerceIn(0, 255)
        canvas.drawPath(arrowPath, cursorFillPaint)

        cursorAccentPaint.alpha = (visibilityAlpha * 115).toInt().coerceIn(0, 255)
        canvas.drawPath(arrowPath, cursorAccentPaint)

        cursorStrokePaint.alpha = (visibilityAlpha * 250).toInt().coerceIn(0, 255)
        canvas.drawPath(arrowPath, cursorStrokePaint)

        tipDotPaint.alpha = (visibilityAlpha * 255).toInt().coerceIn(0, 255)
        canvas.drawCircle(0f, 0f, 2.3f * density, tipDotPaint)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRunnable)
        loopRunning = false
        super.onDetachedFromWindow()
    }

    companion object {
        private const val LERP_FACTOR = 0.22f
        private const val ZONE_MIN = 0.14f
        private const val ZONE_MAX = 0.86f
        private const val BREATH_PERIOD_S = 3.9
        private const val IDLE_HIDE_MS = 1200L
        private const val RING_DURATION_MS = 460L
    }
}
