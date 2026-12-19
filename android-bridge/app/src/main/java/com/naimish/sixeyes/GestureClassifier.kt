package com.naimish.sixeyes

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.abs
import kotlin.math.hypot

sealed class RecognizedGesture(val label: String, val key: String) {
    data class Swipe(val direction: SwipeDirection) : RecognizedGesture("WAVE ${direction.name}", "WAVE")
    data class PinchTap(val normX: Float, val normY: Float) : RecognizedGesture("PINCH TAP", "PINCH")
    data object OpenPalmHome : RecognizedGesture("PALM HOME", "PALM")
    data object TwoFingerFlick : RecognizedGesture("2F FLICK", "FLICK")
}

class GestureClassifier {
    companion object {
        // Strict 600ms cooldown after every gesture so one wave doesn't spam swipes
        private const val GLOBAL_COOLDOWN_MS = 600L
        private const val PALM_HOLD_MS = 1000L
        private const val PINCH_THRESHOLD = 0.055f
    }

    private var lastActionAt = 0L
    private var lastWristX: Float? = null
    private var lastWristY: Float? = null
    private var lastWristAt = 0L
    private var palmHoldStart = 0L
    private var wasPinching = false

    fun reset() {
        lastWristX = null
        lastWristY = null
        lastWristAt = 0L
        palmHoldStart = 0L
        wasPinching = false
    }

    fun process(landmarks: List<NormalizedLandmark>, nowMs: Long): RecognizedGesture? {
        if (landmarks.size < 21) return null

        val wrist = landmarks[0]
        val thumbTip = landmarks[4]
        val indexMcp = landmarks[5]
        val indexTip = landmarks[8]
        val middleMcp = landmarks[9]
        val middleTip = landmarks[12]
        val ringMcp = landmarks[13]
        val ringTip = landmarks[16]
        val pinkyMcp = landmarks[17]
        val pinkyTip = landmarks[20]

        val indexUp = indexTip.y() < indexMcp.y() - 0.035f
        val middleUp = middleTip.y() < middleMcp.y() - 0.035f
        val ringUp = ringTip.y() < ringMcp.y() - 0.035f
        val pinkyUp = pinkyTip.y() < pinkyMcp.y() - 0.035f

        val cooldownReady = (nowMs - lastActionAt) >= GLOBAL_COOLDOWN_MS

        // 1. Pinch -> Screen tap at mapped fingertip coordinates
        val pinchDist = hypot(thumbTip.x() - indexTip.x(), thumbTip.y() - indexTip.y())
        if (pinchDist < PINCH_THRESHOLD) {
            if (!wasPinching && cooldownReady) {
                wasPinching = true
                lastActionAt = nowMs
                val mappedX = 1f - indexTip.x() // front-camera mirror
                val mappedY = indexTip.y()
                return RecognizedGesture.PinchTap(mappedX, mappedY)
            }
            return null
        } else {
            wasPinching = false
        }

        // 2. Open Palm Hold (1s) -> GLOBAL_ACTION_HOME
        if (indexUp && middleUp && ringUp && pinkyUp) {
            if (palmHoldStart == 0L) {
                palmHoldStart = nowMs
            } else if ((nowMs - palmHoldStart) >= PALM_HOLD_MS && cooldownReady) {
                palmHoldStart = 0L
                lastActionAt = nowMs
                return RecognizedGesture.OpenPalmHome
            }
        } else {
            palmHoldStart = 0L
        }

        // Track wrist velocity for wave & two-finger flick
        val prevX = lastWristX
        val prevY = lastWristY
        val dt = (nowMs - lastWristAt).coerceAtLeast(1L)
        lastWristX = wrist.x()
        lastWristY = wrist.y()
        lastWristAt = nowMs

        if (prevX != null && prevY != null && dt < 280L && cooldownReady) {
            val dx = (prevX - wrist.x()) // mirrored for front camera so wave left/right feels natural
            val dy = (wrist.y() - prevY)
            val speed = hypot(dx, dy)

            // 3. Two-Finger Flick -> GLOBAL_ACTION_BACK or media skip
            if (indexUp && middleUp && !ringUp && !pinkyUp && speed > 0.105f) {
                lastActionAt = nowMs
                return RecognizedGesture.TwoFingerFlick
            }

            // 4. Wave Up/Down/Left/Right -> dispatchGesture() smooth scroll/swipe
            if (speed > 0.135f) {
                lastActionAt = nowMs
                val dir = if (abs(dx) > abs(dy)) {
                    if (dx > 0) SwipeDirection.RIGHT else SwipeDirection.LEFT
                } else {
                    if (dy > 0) SwipeDirection.DOWN else SwipeDirection.UP
                }
                return RecognizedGesture.Swipe(dir)
            }
        }

        return null
    }
}
