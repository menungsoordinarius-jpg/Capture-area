package com.example.tile

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import com.example.MainActivity
import com.example.R
import com.example.service.CaptureSessionBridge

/**
 * Activity transparan tanpa animasi untuk menutup panel notifikasi/Quick Settings
 * lewat startActivityAndCollapse() (penting pada ROM seperti Infinix XOS),
 * langsung selesai, lalu meminta AccessibilityService mengambil screenshot setelah ~600 ms.
 */
class TileCaptureTrampolineActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableTransition()

        finish()
        disableTransition()

        val triggered = CaptureSessionBridge.requestCapture(
            dismissShadeFirst = false,
            captureDelayMs = TILE_CAPTURE_DELAY_MS,
        )
        if (!triggered) {
            Toast.makeText(
                applicationContext,
                getString(R.string.toast_service_inactive),
                Toast.LENGTH_SHORT,
            ).show()
            val homeIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            startActivity(homeIntent)
        }
    }

    private fun disableTransition() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private const val TILE_CAPTURE_DELAY_MS = 600L
    }
}
