package com.example.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.MainActivity
import com.example.R
import com.example.record.RecordSessionState
import com.example.service.CaptureSessionBridge

/**
 * Quick Settings Tile untuk memicu tangkapan area layar.
 * Jika AccessibilityService belum aktif, tile otomatis membuka halaman utama aplikasi.
 */
class CaptureTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()

        val serviceReady = CaptureSessionBridge.isServiceEnabled(this)
        if (!serviceReady) {
            openHomeScreen()
            return
        }

        // Menekan tile saat merekam akan menghentikan rekaman
        if (RecordSessionState.isRecording.value) {
            RecordSessionState.stopRecording()
            refreshTileState()
            return
        }

        // Menekan tile saat mode Live aktif akan menghentikannya
        if (CaptureSessionBridge.isLiveActive.value) {
            CaptureSessionBridge.stopLive()
            refreshTileState()
            return
        }

        // Tutup panel notifikasi lewat Activity transparan tanpa animasi agar bekerja
        // andal termasuk di Infinix Hot 60i (XOS).
        openCaptureTrampoline()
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

    private fun openCaptureTrampoline() {
        val intent = Intent(this, TileCaptureTrampolineActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
        }
        launchActivityAndCollapse(intent, REQUEST_CODE_START_CAPTURE)
    }

    private fun openHomeScreen() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        launchActivityAndCollapse(intent, REQUEST_CODE_OPEN_HOME)
    }

    private fun launchActivityAndCollapse(intent: Intent, requestCode: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        private const val REQUEST_CODE_OPEN_HOME = 1001
        private const val REQUEST_CODE_START_CAPTURE = 1002
    }
}
