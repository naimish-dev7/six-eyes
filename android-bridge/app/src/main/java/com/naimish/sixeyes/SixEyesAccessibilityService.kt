package com.naimish.sixeyes

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

enum class SwipeDirection { UP, DOWN, LEFT, RIGHT }

class SixEyesAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SixEyesAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        BankShield.load(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Minimal footprint: only inspect package name on window state change for banking auto-hide
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString().orEmpty()
            if (pkg.isNotEmpty()) {
                BankShield.onForegroundPackageChanged(this, pkg)
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun performSwipe(direction: SwipeDirection) {
        if (BankShield.isPaused) return
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()

        val path = Path()
        when (direction) {
            SwipeDirection.UP -> {
                path.moveTo(w * 0.5f, h * 0.72f)
                path.lineTo(w * 0.5f, h * 0.25f)
            }
            SwipeDirection.DOWN -> {
                path.moveTo(w * 0.5f, h * 0.28f)
                path.lineTo(w * 0.5f, h * 0.75f)
            }
            SwipeDirection.LEFT -> {
                path.moveTo(w * 0.80f, h * 0.5f)
                path.lineTo(w * 0.20f, h * 0.5f)
            }
            SwipeDirection.RIGHT -> {
                path.moveTo(w * 0.20f, h * 0.5f)
                path.lineTo(w * 0.80f, h * 0.5f)
            }
        }

        val stroke = GestureDescription.StrokeDescription(path, 0L, 220L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performTap(normX: Float, normY: Float) {
        if (BankShield.isPaused) return
        val dm = resources.displayMetrics
        val x = (normX.coerceIn(0.02f, 0.98f)) * dm.widthPixels
        val y = (normY.coerceIn(0.02f, 0.98f)) * dm.heightPixels

        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performHome() {
        if (BankShield.isPaused) return
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    fun performBackOrMediaSkip(mediaSkip: Boolean = false) {
        if (BankShield.isPaused) return
        if (mediaSkip) {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null && am.isMusicActive) {
                val now = SystemClock.uptimeMillis()
                am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT, 0))
                am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT, 0))
                return
            }
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
    }
}
