package com.naimish.sixeyes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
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
    private lateinit var btnToggleBubble: MaterialButton

    private val camPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        pillCamera = findViewById(R.id.pillCamera)
        pillOverlay = findViewById(R.id.pillOverlay)
        pillAccessibility = findViewById(R.id.pillAccessibility)
        btnToggleBubble = findViewById(R.id.btnToggleBubble)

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
                ContextCompat.startForegroundService(this, svcIntent)
            }
            btnToggleBubble.postDelayed({ refreshStatus() }, 250)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun stylePill(pill: TextView, ok: Boolean, label: String, okState: String, failState: String) {
        val accent = if (ok) Color.parseColor("#30D158") else Color.parseColor("#FF3B4E")
        val fill = if (ok) Color.parseColor("#1430D158") else Color.parseColor("#18FF3B4E")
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

        stylePill(pillCamera, camOk, "CAMERA PERMISSION", "GRANTED", "MISSING")
        stylePill(pillOverlay, overlayOk, "OVERLAY PERMISSION", "GRANTED", "MISSING")
        stylePill(pillAccessibility, accOk, "ACCESSIBILITY SERVICE", "ACTIVE", "DISABLED (REQUIRED FOR GESTURES)")

        btnToggleBubble.isEnabled = camOk && overlayOk
        btnToggleBubble.text = if (FloatingVisionService.isRunning) {
            "STOP FLOATING BUBBLE"
        } else {
            "START FLOATING BUBBLE"
        }
    }
}
