package com.example.record

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.RectF
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.R

/**
 * Activity transparan tanpa animasi untuk:
 * 1. Memilih opsi audio internal ("Dengan suara" / "Tanpa suara").
 * 2. Meminta izin RECORD_AUDIO (opsional; bila ditolak tetap lanjut merekam video).
 * 3. Meminta izin MediaProjection (Android 14+ memakai createConfigForDefaultDisplay()).
 * 4. Menjalankan ScreenRecordService lalu langsung selesai.
 */
class RecordPermissionActivity : ComponentActivity() {

    private var recordRequest: RecordRequest? = null
    private var wantAudio = false
    private var audioDialog: AlertDialog? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        if (wantAudio) {
            val audioGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
            if (!audioGranted) {
                wantAudio = false
                Toast.makeText(
                    applicationContext,
                    getString(R.string.record_audio_denied_fallback),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        launchMediaProjectionPrompt()
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val req = recordRequest
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null && req != null) {
            ScreenRecordService.startRecording(
                context = applicationContext,
                resultCode = result.resultCode,
                resultData = data,
                request = req.copy(recordAudio = wantAudio),
            )
        } else {
            Toast.makeText(
                applicationContext,
                getString(R.string.record_permission_cancelled),
                Toast.LENGTH_SHORT,
            ).show()
        }
        finishWithoutAnim()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disableTransition()

        val req = parseRequest(intent)
        if (req == null) {
            finishWithoutAnim()
            return
        }
        if (RecordSessionState.isRecording.value) {
            Toast.makeText(
                applicationContext,
                getString(R.string.record_busy_toast),
                Toast.LENGTH_SHORT,
            ).show()
            finishWithoutAnim()
            return
        }
        recordRequest = req

        showAudioChoiceDialog()
    }

    override fun onDestroy() {
        audioDialog?.dismiss()
        audioDialog = null
        super.onDestroy()
    }

    private fun showAudioChoiceDialog() {
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.record_dialog_title)
            .setMessage(R.string.record_dialog_message)
            .setPositiveButton(R.string.record_option_with_audio) { _, _ ->
                wantAudio = true
                requestNeededPermissionsAndProceed()
            }
            .setNeutralButton(R.string.record_option_no_audio) { _, _ ->
                wantAudio = false
                requestNeededPermissionsAndProceed()
            }
            .setNegativeButton(R.string.record_action_cancel) { _, _ ->
                finishWithoutAnim()
            }
            .setOnCancelListener {
                finishWithoutAnim()
            }
            .create()
        dialog.setCanceledOnTouchOutside(true)
        audioDialog = dialog
        dialog.show()
    }

    private fun requestNeededPermissionsAndProceed() {
        val missingPermissions = mutableListOf<String>()
        if (wantAudio &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            missingPermissions.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            missingPermissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (missingPermissions.isNotEmpty()) {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        } else {
            launchMediaProjectionPrompt()
        }
    }

    private fun launchMediaProjectionPrompt() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        runCatching {
            mediaProjectionLauncher.launch(captureIntent)
        }.onFailure {
            Toast.makeText(
                applicationContext,
                getString(R.string.record_failed_toast),
                Toast.LENGTH_SHORT,
            ).show()
            finishWithoutAnim()
        }
    }

    private fun finishWithoutAnim() {
        finish()
        disableTransition()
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
        private const val EXTRA_CROP_LEFT = "extra_crop_left"
        private const val EXTRA_CROP_TOP = "extra_crop_top"
        private const val EXTRA_CROP_RIGHT = "extra_crop_right"
        private const val EXTRA_CROP_BOTTOM = "extra_crop_bottom"
        private const val EXTRA_VIEW_LEFT = "extra_view_left"
        private const val EXTRA_VIEW_TOP = "extra_view_top"
        private const val EXTRA_VIEW_RIGHT = "extra_view_right"
        private const val EXTRA_VIEW_BOTTOM = "extra_view_bottom"
        private const val EXTRA_VIEW_WIDTH = "extra_view_width"
        private const val EXTRA_VIEW_HEIGHT = "extra_view_height"
        private const val EXTRA_SOURCE_WIDTH = "extra_source_width"
        private const val EXTRA_SOURCE_HEIGHT = "extra_source_height"
        private const val EXTRA_ORIENTATION = "extra_orientation"
        private const val EXTRA_DENSITY_DPI = "extra_density_dpi"

        fun createIntent(context: Context, request: RecordRequest): Intent {
            return Intent(context, RecordPermissionActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_NO_USER_ACTION
                putExtra(EXTRA_CROP_LEFT, request.cropRect.left)
                putExtra(EXTRA_CROP_TOP, request.cropRect.top)
                putExtra(EXTRA_CROP_RIGHT, request.cropRect.right)
                putExtra(EXTRA_CROP_BOTTOM, request.cropRect.bottom)
                putExtra(EXTRA_VIEW_LEFT, request.viewRect.left)
                putExtra(EXTRA_VIEW_TOP, request.viewRect.top)
                putExtra(EXTRA_VIEW_RIGHT, request.viewRect.right)
                putExtra(EXTRA_VIEW_BOTTOM, request.viewRect.bottom)
                putExtra(EXTRA_VIEW_WIDTH, request.viewWidth)
                putExtra(EXTRA_VIEW_HEIGHT, request.viewHeight)
                putExtra(EXTRA_SOURCE_WIDTH, request.sourceWidth)
                putExtra(EXTRA_SOURCE_HEIGHT, request.sourceHeight)
                putExtra(EXTRA_ORIENTATION, request.orientation)
                putExtra(EXTRA_DENSITY_DPI, request.densityDpi)
            }
        }

        private fun parseRequest(intent: Intent?): RecordRequest? {
            if (intent == null) return null
            val sourceW = intent.getIntExtra(EXTRA_SOURCE_WIDTH, 0)
            val sourceH = intent.getIntExtra(EXTRA_SOURCE_HEIGHT, 0)
            if (sourceW <= 0 || sourceH <= 0) return null

            val crop = Rect(
                intent.getIntExtra(EXTRA_CROP_LEFT, 0),
                intent.getIntExtra(EXTRA_CROP_TOP, 0),
                intent.getIntExtra(EXTRA_CROP_RIGHT, 0),
                intent.getIntExtra(EXTRA_CROP_BOTTOM, 0),
            )
            if (crop.width() < 2 || crop.height() < 2) return null

            val viewRect = RectF(
                intent.getFloatExtra(EXTRA_VIEW_LEFT, 0f),
                intent.getFloatExtra(EXTRA_VIEW_TOP, 0f),
                intent.getFloatExtra(EXTRA_VIEW_RIGHT, 0f),
                intent.getFloatExtra(EXTRA_VIEW_BOTTOM, 0f),
            )
            return RecordRequest(
                cropRect = crop,
                viewRect = viewRect,
                viewWidth = intent.getIntExtra(EXTRA_VIEW_WIDTH, sourceW),
                viewHeight = intent.getIntExtra(EXTRA_VIEW_HEIGHT, sourceH),
                sourceWidth = sourceW,
                sourceHeight = sourceH,
                orientation = intent.getIntExtra(EXTRA_ORIENTATION, 0),
                densityDpi = intent.getIntExtra(EXTRA_DENSITY_DPI, 320),
            )
        }
    }
}
