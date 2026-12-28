package com.naimish.sixeyes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

class MainActivity : AppCompatActivity() {

    private lateinit var pillCamera: TextView
    private lateinit var pillOverlay: TextView
    private lateinit var pillAccessibility: TextView
    private lateinit var pillBankMode: TextView
    private lateinit var btnToggleBubble: MaterialButton
    private lateinit var btnBankPause: MaterialButton
    private lateinit var gestureRows: Map<String, TextView>

    private val handler = Handler(Looper.getMainLooper())
    private var clearHighlightRunnable: Runnable? = null

    private val camPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        BankShield.load(this)

        pillCamera = findViewById(R.id.pillCamera)
        pillOverlay = findViewById(R.id.pillOverlay)
        pillAccessibility = findViewById(R.id.pillAccessibility)
        pillBankMode = findViewById(R.id.pillBankMode)
        btnToggleBubble = findViewById(R.id.btnToggleBubble)
        btnBankPause = findViewById(R.id.btnBankPause)

        gestureRows = mapOf(
            "WAVE" to findViewById(R.id.rowWave),
            "PINCH" to findViewById(R.id.rowPinch),
            "PALM" to findViewById(R.id.rowPalm),
            "FLICK" to findViewById(R.id.rowFlick)
        )
        gestureRows.values.forEach { styleGestureRow(it, active = false) }

        findViewById<MaterialButton>(R.id.btnCamera).setOnClickListener {
            camPermLauncher.launch(Manifest.permission.CAMERA)
        }

        findViewById<MaterialButton>(R.id.btnOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<MaterialButton>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnToggleBubble.setOnClickListener {
            val svcIntent = Intent(this, FloatingVisionService::class.java)
            if (FloatingVisionService.isRunning) {
                stopService(svcIntent)
            } else {
                BankShield.setPausedManual(this, false)
                ContextCompat.startForegroundService(this, svcIntent)
            }
            btnToggleBubble.postDelayed({ refreshStatus() }, 250)
        }

        btnBankPause.setOnClickListener {
            BankShield.toggle(this)
            refreshStatus()
        }

        val bridge = GestureActionBridge(applicationContext)

        findViewById<MaterialButton>(R.id.btnOpenSixEyes).setOnClickListener {
            startActivity(Intent(this, SixEyesWebActivity::class.java))
        }

        findViewById<MaterialButton>(R.id.btnOpenUltron).setOnClickListener {
            bridge.onGesture("pinch")
        }

        findViewById<MaterialButton>(R.id.btnPingNiso).setOnClickListener {
            bridge.onGesture("peace")
        }
    }

    override fun onResume() {
        super.onResume()
        FloatingVisionService.onGestureTriggered = { key ->
            handler.post { highlightGestureRow(key) }
        }
        BankShield.onStateChanged = { _, _ ->
            handler.post { refreshStatus() }
        }
        refreshStatus()
    }

    override fun onPause() {
        super.onPause()
        FloatingVisionService.onGestureTriggered = null
        BankShield.onStateChanged = null
    }

    private fun styleGestureRow(row: TextView, active: Boolean) {
        val stroke = if (active) Color.parseColor("#00F0FF") else Color.parseColor("#2A2E39")
        val fill = if (active) Color.parseColor("#2200F0FF") else Color.parseColor("#11131A")
        val textCol = if (active) Color.parseColor("#00F0FF") else Color.parseColor("#C4C7D0")
        row.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f
            setColor(fill)
            setStroke(if (active) 3 else 1, stroke)
        }
        row.setTextColor(textCol)
    }

    private fun highlightGestureRow(key: String) {
        clearHighlightRunnable?.let { handler.removeCallbacks(it) }
        gestureRows.forEach { (k, row) -> styleGestureRow(row, active = (k == key)) }
        val clear = Runnable {
            gestureRows.values.forEach { styleGestureRow(it, active = false) }
        }
        clearHighlightRunnable = clear
        handler.postDelayed(clear, 900L)
    }

    private fun stylePill(pill: TextView, ok: Boolean, label: String, okState: String, failState: String, warnGold: Boolean = false) {
        val accent = when {
            ok -> Color.parseColor("#30D158")
            warnGold -> Color.parseColor("#F5C451")
            else -> Color.parseColor("#FF3B4E")
        }
        val fill = when {
            ok -> Color.parseColor("#1430D158")
            warnGold -> Color.parseColor("#18F5C451")
            else -> Color.parseColor("#18FF3B4E")
        }
        pill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(fill)
            setStroke(2, accent)
        }
        pill.setTextColor(accent)
        pill.text = "● $label: ${if (ok) okState else failState}"
    }

    private fun refreshStatus() {
        val camOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val overlayOk = Settings.canDrawOverlays(this)
        val accOk = SixEyesAccessibilityService.instance != null
        val paused = BankShield.isPaused

        stylePill(pillCamera, camOk, "CAMERA PERMISSION", "GRANTED", "MISSING")
        stylePill(pillOverlay, overlayOk, "OVERLAY PERMISSION", "GRANTED", "MISSING")
        stylePill(pillAccessibility, accOk, "ACCESSIBILITY SERVICE", "ACTIVE", "DISABLED (REQUIRED FOR GESTURES)")
        stylePill(
            pillBankMode,
            !paused,
            "BANK SHIELD",
            "ARMED (AUTO-HIDE ON UPI)",
            if (BankShield.autoPausedByPackage != null) "AUTO-PAUSED (BANK APP)" else "PAUSED FOR BANKING",
            warnGold = paused
        )

        btnToggleBubble.isEnabled = camOk && overlayOk
        btnToggleBubble.text = if (FloatingVisionService.isRunning) {
            "STOP FLOATING BUBBLE"
        } else {
            "START FLOATING BUBBLE"
        }
        btnBankPause.text = if (paused) "RESUME SIX-EYES" else "PAUSE FOR BANKING"
    }
}
