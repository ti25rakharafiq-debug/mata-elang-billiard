package com.rakha.mataelang

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.rakha.mataelang.service.FloatingEagleService

class MainActivity : AppCompatActivity() {

    private lateinit var tvPermissionStatus: TextView

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            launchEagleOverlayService(result.resultCode, result.data)
            Toast.makeText(
                this,
                "Mata Elang AUTO-VISION aktif! Buka 8 Ball Pool sekarang.",
                Toast.LENGTH_LONG
            ).show()
        } else {
            // Tetap jalan aman dalam mode cadangan 1-Tap Manual tanpa crash
            launchEagleOverlayService(Activity.RESULT_CANCELED, null)
            Toast.makeText(
                this,
                "Rekam layar dilewati — aktif dalam Mode 1-Tap Manual!",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        requestScreenCaptureAndLaunch()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvPermissionStatus = findViewById(R.id.tvPermissionStatus)

        findViewById<MaterialButton>(R.id.btnGrantOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, "Izin overlay sudah aktif!", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnRedmiAutostart).setOnClickListener {
            openRedmiAutostartSettings()
        }

        findViewById<MaterialButton>(R.id.btnRedmiBattery).setOnClickListener {
            requestIgnoreBatteryOptimizations()
        }

        findViewById<MaterialButton>(R.id.btnStartEagle).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this,
                    "Aktifkan izin 'Tampil di atas aplikasi' terlebih dahulu",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                requestScreenCaptureAndLaunch()
            }
        }

        findViewById<MaterialButton>(R.id.btnStopEagle).setOnClickListener {
            stopService(Intent(this, FloatingEagleService::class.java))
            Toast.makeText(this, "Overlay Mata Elang dihentikan", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatusUi()
    }

    private fun updatePermissionStatusUi() {
        val granted = Settings.canDrawOverlays(this)
        if (granted) {
            tvPermissionStatus.text = "Status Izin: AKTIF (Siap Meluncur)"
            tvPermissionStatus.setTextColor(ContextCompat.getColor(this, R.color.neon_green))
        } else {
            tvPermissionStatus.text = "Status Izin: BELUM AKTIF (Ketuk tombol emas di bawah)"
            tvPermissionStatus.setTextColor(ContextCompat.getColor(this, R.color.eagle_gold))
        }
    }

    private fun requestScreenCaptureAndLaunch() {
        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (projectionManager != null) {
            runCatching {
                screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
            }.onFailure {
                launchEagleOverlayService(Activity.RESULT_CANCELED, null)
            }
        } else {
            launchEagleOverlayService(Activity.RESULT_CANCELED, null)
        }
    }

    private fun launchEagleOverlayService(resultCode: Int, resultData: Intent?) {
        val intent = Intent(this, FloatingEagleService::class.java).apply {
            action = FloatingEagleService.ACTION_START_WITH_PROJECTION
            putExtra(FloatingEagleService.EXTRA_RESULT_CODE, resultCode)
            if (resultData != null) {
                putExtra(FloatingEagleService.EXTRA_RESULT_DATA, resultData)
            }
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun openRedmiAutostartSettings() {
        val intents = listOf(
            Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            ),
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity"
                )
                putExtra("extra_pkgname", packageName)
            },
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
        )

        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun requestIgnoreBatteryOptimizations() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        })
    }
}
