package com.naimish.sixeyes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var btnToggleBubble: MaterialButton

    private val camPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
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

    private fun refreshStatus() {
        val camOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val overlayOk = Settings.canDrawOverlays(this)
        val accOk = SixEyesAccessibilityService.instance != null

        statusText.text = buildString {
            append("CAMERA: ${if (camOk) "OK" else "MISSING"}\n")
            append("OVERLAY: ${if (overlayOk) "OK" else "MISSING"}\n")
            append("ACCESSIBILITY: ${if (accOk) "CONNECTED" else "DISABLED"}")
        }

        btnToggleBubble.isEnabled = camOk && overlayOk
        btnToggleBubble.text = if (FloatingVisionService.isRunning) {
            "STOP FLOATING BUBBLE"
        } else {
            "START FLOATING BUBBLE"
        }
    }
}
