package com.naimish.sixeyes

import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import android.content.ComponentName
import androidx.core.content.ContextCompat

/**
 * Shared Banking-Safe Shield state for Six-Eyes.
 * When paused (manually via Quick Settings / notification / UI, or auto-paused
 * when a banking/UPI app opens in foreground), overlay + CameraX + Accessibility
 * actions are immediately halted.
 */
object BankShield {
    private const val PREFS = "six_eyes_bank_shield"
    private const val KEY_PAUSED = "paused_for_banking"

    val BANKING_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",                        // PhonePe
        "net.one97.paytm",                        // Paytm
        "com.sbi.lotusintouch"                    // YONO SBI
    )

    @Volatile
    var isPaused: Boolean = false
        private set

    @Volatile
    var autoPausedByPackage: String? = null
        private set

    @Volatile
    var onStateChanged: ((Boolean, String?) -> Unit)? = null

    fun load(context: Context): Boolean {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        isPaused = sp.getBoolean(KEY_PAUSED, false)
        return isPaused
    }

    private fun save(context: Context, paused: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PAUSED, paused)
            .apply()
    }

    fun setPausedManual(context: Context, paused: Boolean) {
        autoPausedByPackage = null
        isPaused = paused
        save(context, paused)

        if (paused) {
            // Stop overlay & CameraX immediately (WindowManager.removeView happens in service)
            FloatingVisionService.pauseForBanking(context)
        } else {
            FloatingVisionService.resumeFromBanking(context)
        }

        requestTileUpdate(context)
        onStateChanged?.invoke(isPaused, null)
    }

    fun toggle(context: Context) {
        setPausedManual(context, !isPaused)
    }

    fun onForegroundPackageChanged(context: Context, pkg: String) {
        if (pkg == context.packageName) return
        val isBankApp = pkg in BANKING_PACKAGES

        if (isBankApp && !isPaused) {
            // Auto-hide overlay & halt CameraX/gestures while banking/UPI app is in foreground
            autoPausedByPackage = pkg
            isPaused = true
            FloatingVisionService.pauseForBanking(context)
            requestTileUpdate(context)
            onStateChanged?.invoke(true, pkg)
        } else if (!isBankApp && autoPausedByPackage != null && pkg != autoPausedByPackage) {
            // Only auto-resume if it was auto-paused (never override a manual kill switch)
            val savedManual = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_PAUSED, false)
            autoPausedByPackage = null
            if (!savedManual) {
                isPaused = false
                FloatingVisionService.resumeFromBanking(context)
                requestTileUpdate(context)
                onStateChanged?.invoke(false, null)
            }
        }
    }

    fun requestTileUpdate(context: Context) {
        try {
            TileService.requestListeningState(
                context,
                ComponentName(context, BankModeTileService::class.java)
            )
        } catch (_: Throwable) {
        }
    }
}
