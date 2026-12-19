package com.naimish.sixeyes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark

/**
 * Lightweight zero-allocation overlay that draws glowing cyan hand bones
 * and fingertip dots directly over the floating bubble PreviewView.
 */
class HandLandmarkOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var landmarks: List<NormalizedLandmark> = emptyList()
    private var mirrorX: Boolean = true

    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC00F0FF")
        strokeWidth = 3f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val tipGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5500F0FF")
        style = Paint.Style.FILL
    }

    private val tipCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00F0FF")
        style = Paint.Style.FILL
    }

    private val connections = arrayOf(
        intArrayOf(0, 1), intArrayOf(1, 2), intArrayOf(2, 3), intArrayOf(3, 4),
        intArrayOf(0, 5), intArrayOf(5, 6), intArrayOf(6, 7), intArrayOf(7, 8),
        intArrayOf(5, 9), intArrayOf(9, 10), intArrayOf(10, 11), intArrayOf(11, 12),
        intArrayOf(9, 13), intArrayOf(13, 14), intArrayOf(14, 15), intArrayOf(15, 16),
        intArrayOf(13, 17), intArrayOf(17, 18), intArrayOf(18, 19), intArrayOf(19, 20),
        intArrayOf(0, 17)
    )

    private val fingertips = booleanArrayOf(
        false, false, false, false, true,  // 4
        false, false, false, true,         // 8
        false, false, false, true,         // 12
        false, false, false, true,         // 16
        false, false, false, true          // 20
    )

    fun updateLandmarks(points: List<NormalizedLandmark>?, mirrorHorizontal: Boolean = true) {
        mirrorX = mirrorHorizontal
        landmarks = points ?: emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pts = landmarks
        if (pts.size < 21) return

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Draw bones
        for (edge in connections) {
            val a = pts[edge[0]]
            val b = pts[edge[1]]
            val ax = (if (mirrorX) 1f - a.x() else a.x()) * w
            val ay = a.y() * h
            val bx = (if (mirrorX) 1f - b.x() else b.x()) * w
            val by = b.y() * h
            canvas.drawLine(ax, ay, bx, by, bonePaint)
        }

        // Draw joints and glowing cyan fingertips
        for (i in 0 until 21) {
            val p = pts[i]
            val px = (if (mirrorX) 1f - p.x() else p.x()) * w
            val py = p.y() * h
            if (fingertips[i]) {
                canvas.drawCircle(px, py, 9f, tipGlowPaint)
                canvas.drawCircle(px, py, 4.5f, tipCorePaint)
            } else {
                canvas.drawCircle(px, py, 2.5f, jointPaint)
            }
        }
    }
}
