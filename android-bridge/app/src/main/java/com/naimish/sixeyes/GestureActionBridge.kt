package com.naimish.sixeyes

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.webkit.JavascriptInterface
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * WebView JavaScript bridge (`window.AndroidBridge`) for Six-Eyes v2.0 Gesture HUD.
 *
 * Supported gestures (1500ms cooldown + 45ms haptic tick):
 *  - "pinch" -> Launch OpenUltron (com.ultron.phone)
 *  - "peace" -> POST working status to Niso/HK bridge (http://127.0.0.1:8765/status)
 *  - "fist"  -> POST idle status to Niso/HK bridge (http://127.0.0.1:8765/status)
 *  - "palm"  -> Android HOME intent
 */
class GestureActionBridge(private val context: Context) {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile
    private var lastTriggerMs: Long = 0L
    @Volatile
    private var lastHapticMs: Long = 0L

    @JavascriptInterface
    fun onHaptic() {
        val now = System.currentTimeMillis()
        if (now - lastHapticMs < HAPTIC_COOLDOWN_MS) return
        lastHapticMs = now
        vibrateTick()
    }

    @JavascriptInterface
    fun onGesture(rawName: String?) {
        val name = rawName?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) return

        if (name == "flick" || name == "pulse") {
            onHaptic()
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < COOLDOWN_MS) return
        lastTriggerMs = now

        vibrateTick()

        when (name) {
            "pinch" -> launchOpenUltron()
            "peace" -> postBridgeStatus("working", "Six-eyes", "Peace gesture triggered")
            "fist" -> postBridgeStatus("idle", "Six-eyes", "Fist gesture — idle")
            "palm" -> goHome()
        }
    }

    private fun vibrateTick() {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(HAPTIC_MS, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            }
        } catch (_: Exception) {
            // Never crash if vibration service is unavailable
        }
    }

    private fun launchOpenUltron() {
        try {
            val pm = context.packageManager
            val intent = pm.getLaunchIntentForPackage(OPENULTRON_PACKAGE)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        } catch (_: Exception) {
            // OpenUltron not installed
        }
    }

    private fun postBridgeStatus(state: String, project: String, message: String) {
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(BRIDGE_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 1500
                    readTimeout = 1500
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                val payload = """{"state":"$state","project":"$project","message":"$message"}"""
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                conn.responseCode // trigger request
            } catch (_: Exception) {
                // Fail silently when Niso/HK Termux bridge is offline
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun goHome() {
        try {
            val home = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(home)
        } catch (_: Exception) {
            // Ignore
        }
    }

    companion object {
        const val JS_NAME = "AndroidBridge"
        const val COOLDOWN_MS = 1500L
        const val HAPTIC_COOLDOWN_MS = 120L
        const val HAPTIC_MS = 45L
        const val OPENULTRON_PACKAGE = "com.ultron.phone"
        const val BRIDGE_URL = "http://127.0.0.1:8765/status"
    }
}
