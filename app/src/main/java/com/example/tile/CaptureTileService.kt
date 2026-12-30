package com.example.tile

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.example.MainActivity
import com.example.R
import com.example.record.RecordSessionState
import com.example.service.CaptureSessionBridge

/**
 * Quick Settings Tile untuk memicu alur seleksi area layar.
 * Saat ditekan, layanan aksesibilitas menutup panel dulu dengan
 * GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE tanpa membuka Activity apa pun
 * (agar YouTube tidak masuk Picture-in-Picture).
 * Hanya jika panel masih terbuka ~500 ms kemudian (kasus Infinix),
 * startActivityAndCollapse dipanggil lewat Activity transparan.
 */
class CaptureTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        CaptureSessionBridge.attachTileService(this)
        refreshTileState()
    }

    override fun onDestroy() {
        CaptureSessionBridge.detachTileService(this)
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        CaptureSessionBridge.attachTileService(this)

        val serviceReady = CaptureSessionBridge.isServiceEnabled(this)
        Log.i(
            LOG_TAG,
            "Tile onClick (serviceReady=$serviceReady, recording=${RecordSessionState.isRecording.value}, live=${CaptureSessionBridge.isLiveActive.value}, captureActive=${CaptureSessionBridge.isCaptureActive.value})",
        )
        if (!serviceReady) {
            CaptureSessionBridge.setCaptureActive(false)
            openHomeScreen()
            return
        }

        // Menekan tile saat merekam akan menghentikan rekaman
        if (RecordSessionState.isRecording.value) {
            Log.i(LOG_TAG, "Tile menghentikan rekaman")
            RecordSessionState.stopRecording()
            refreshTileState()
            return
        }

        // Menekan tile saat mode Live aktif akan menghentikannya
        if (CaptureSessionBridge.isLiveActive.value) {
            Log.i(LOG_TAG, "Tile menghentikan mode Live")
            CaptureSessionBridge.stopLive()
            refreshTileState()
            return
        }

        // Tutup panel lewat GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE tanpa membuka Activity apa pun
        val triggered = CaptureSessionBridge.requestCapture(
            dismissShadeFirst = true,
            captureDelayMs = SHADE_CHECK_DELAY_MS,
        )
        Log.i(LOG_TAG, "Tile requestCapture result=$triggered")
        if (!triggered) {
            CaptureSessionBridge.setCaptureActive(false)
            android.widget.Toast.makeText(
                applicationContext,
                getString(R.string.toast_service_inactive),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /**
     * Dipanggil HANYA sebagai fallback bila panel notifikasi masih terbuka
     * ~500 ms setelah GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE (mis. Infinix XOS).
     */
    fun collapseShadeWithTrampoline(): Boolean {
        return runCatching {
            val intent = Intent(this, TileCaptureTrampolineActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_NO_USER_ACTION
            }
            launchActivityAndCollapse(intent, REQUEST_CODE_START_CAPTURE, noAnimation = true)
            Log.i(LOG_TAG, "collapseShadeWithTrampoline berhasil dipanggil")
            true
        }.onFailure {
            Log.e(LOG_TAG, "collapseShadeWithTrampoline gagal membuka Activity", it)
        }.getOrDefault(false)
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val enabled = CaptureSessionBridge.isServiceEnabled(this)
        val liveActive = CaptureSessionBridge.isLiveActive.value
        val recordingActive = RecordSessionState.isRecording.value
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.qs_tile_label)
        tile.subtitle = getString(
            when {
                !enabled -> R.string.qs_tile_subtitle_inactive
                recordingActive -> R.string.qs_tile_subtitle_recording
                liveActive -> R.string.qs_tile_subtitle_live
                else -> R.string.qs_tile_subtitle_ready
            },
        )
        tile.updateTile()
    }

    private fun openHomeScreen() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        launchActivityAndCollapse(intent, REQUEST_CODE_OPEN_HOME, noAnimation = false)
    }

    private fun launchActivityAndCollapse(
        intent: Intent,
        requestCode: Int,
        noAnimation: Boolean,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val options = if (noAnimation) {
                ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()
            } else {
                null
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                options,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        private const val LOG_TAG = "TangkapAreaFlow"
        private const val REQUEST_CODE_OPEN_HOME = 1001
        private const val REQUEST_CODE_START_CAPTURE = 1002
        private const val SHADE_CHECK_DELAY_MS = 500L
    }
}
