package com.example.tile

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.example.service.CaptureSessionBridge

/**
 * Activity transparan tanpa animasi sebagai fallback khusus ketika panel notifikasi
 * masih terbuka ~500 ms setelah GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE (mis. Infinix XOS).
 * Tidak pernah membuka halaman utama aplikasi.
 */
class TileCaptureTrampolineActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(LOG_TAG, "TileCaptureTrampolineActivity onCreate")
        disableTransition()

        finish()
        disableTransition()

        val resumed = CaptureSessionBridge.resumeCaptureAfterTrampoline(TILE_CAPTURE_DELAY_MS)
        if (!resumed) {
            Log.w(LOG_TAG, "resumeCaptureAfterTrampoline gagal — layanan tidak terhubung, reset status")
            CaptureSessionBridge.setCaptureActive(false)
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
        private const val LOG_TAG = "TangkapAreaFlow"
        private const val TILE_CAPTURE_DELAY_MS = 600L
    }
}
