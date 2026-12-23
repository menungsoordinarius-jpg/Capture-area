package com.example.record

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.RectF
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.service.CaptureSessionBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service bertipe mediaProjection untuk merekam area layar terpilih:
 * - Menjalankan startForeground() sebelum getMediaProjection().
 * - Mendaftarkan MediaProjection.Callback sebelum createVirtualDisplay().
 * - Memberi hitung mundur 3 detik sebelum rekaman dimulai.
 * - Berhenti aman saat tombol Stop, notifikasi Stop, tile ditekan, layar mati,
 *   orientasi berubah, atau izin MediaProjection dicabut.
 */
class ScreenRecordService : Service() {

    private enum class StopReason {
        USER,
        SCREEN_OFF,
        ORIENTATION_CHANGED,
        PROJECTION_REVOKED,
        ERROR,
    }

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + serviceJob)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var muxerCoordinator: SharedMuxerCoordinator? = null
    private var videoEngine: GlCropRecorderEngine? = null
    private var audioRecorder: InternalAudioRecorder? = null

    private var sessionJob: Job? = null
    private var timerJob: Job? = null
    private var screenOffReceiverRegistered = false
    private var activeOrientation = 0
    private var recordingStartedAtMs = 0L
    private var recordingStarted = false
    private val isStopping = AtomicBoolean(false)

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                stopRecordingSafely(StopReason.SCREEN_OFF)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        RecordSessionState.attachService(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRecordingSafely(StopReason.USER)
                return START_NOT_STICKY
            }

            ACTION_START -> {
                if (mediaProjection != null || RecordSessionState.isRecording.value) {
                    showToast(getString(R.string.record_busy_toast))
                    return START_NOT_STICKY
                }
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val resultData: Intent? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                val request = parseRequest(intent)
                if (resultData == null || request == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                // Wajib panggil startForeground(mediaProjection) sebelum getMediaProjection() di Android 14+
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(getString(R.string.record_notification_countdown, COUNTDOWN_SECONDS)),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )

                beginSession(resultCode, resultData, request)
                return START_NOT_STICKY
            }

            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (RecordSessionState.isRecording.value && newConfig.orientation != activeOrientation) {
            stopRecordingSafely(StopReason.ORIENTATION_CHANGED)
        }
    }

    override fun onDestroy() {
        stopRecordingSafely(StopReason.USER, fromDestroy = true)
        RecordSessionState.detachService(this)
        serviceScope.cancel()
        super.onDestroy()
    }

    fun requestStopFromExternal() {
        stopRecordingSafely(StopReason.USER)
    }

    private fun beginSession(resultCode: Int, resultData: Intent, request: RecordRequest) {
        isStopping.set(false)
        recordingStarted = false
        activeOrientation = request.orientation
        RecordSessionState.setRecording(true)
        registerScreenOffReceiver()

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = runCatching {
            projectionManager.getMediaProjection(resultCode, resultData)
        }.getOrNull()

        if (projection == null) {
            showToast(getString(R.string.record_failed_toast))
            stopRecordingSafely(StopReason.ERROR)
            return
        }

        // Daftarkan MediaProjection.Callback SEBELUM createVirtualDisplay (wajib di Android 14+)
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    stopRecordingSafely(StopReason.PROJECTION_REVOKED)
                }
            }
        }
        projection.registerCallback(callback, mainHandler)
        mediaProjection = projection
        projectionCallback = callback

        sessionJob = serviceScope.launch {
            for (second in COUNTDOWN_SECONDS downTo 1) {
                if (isStopping.get()) return@launch
                updateNotification(getString(R.string.record_notification_countdown, second))
                CaptureSessionBridge.showRecordCountdown(
                    viewRect = request.viewRect,
                    viewWidth = request.viewWidth,
                    viewHeight = request.viewHeight,
                    secondsLeft = second,
                )
                delay(1000L)
            }
            if (isStopping.get()) return@launch

            // Tampilkan bingkai & kontrol di luar area tepat sebelum merekam (countdown dihapus)
            CaptureSessionBridge.showRecordOverlay(
                viewRect = request.viewRect,
                viewWidth = request.viewWidth,
                viewHeight = request.viewHeight,
                onStopRequested = { stopRecordingSafely(StopReason.USER) },
            )

            // Beri satu frame singkat agar overlay countdown benar-benar hilang sebelum capture dimulai
            delay(80L)
            if (isStopping.get()) return@launch

            val startSuccess = withContext(Dispatchers.IO) {
                startEncoders(projection, request)
            }
            if (!startSuccess || isStopping.get()) {
                if (!startSuccess && !isStopping.get()) {
                    showToast(getString(R.string.record_failed_toast))
                    stopRecordingSafely(StopReason.ERROR)
                }
                return@launch
            }

            recordingStarted = true
            recordingStartedAtMs = System.currentTimeMillis()
            startDurationTicker()
        }
    }

    private fun startEncoders(projection: MediaProjection, request: RecordRequest): Boolean {
        val muxer = SharedMuxerCoordinator(
            context = applicationContext,
            expectAudio = request.recordAudio,
        )
        if (muxer.prepare().isFailure) {
            Log.e(LOG_TAG, "Gagal menyiapkan SharedMuxerCoordinator")
            return false
        }
        muxerCoordinator = muxer

        val startTimeNs = System.nanoTime()
        val video = GlCropRecorderEngine(
            mediaProjection = projection,
            request = request,
            muxerCoordinator = muxer,
            startTimeNs = startTimeNs,
        )
        val videoStart = video.start()
        if (videoStart.isFailure) {
            Log.e(LOG_TAG, "Gagal memulai encoder video: ${videoStart.exceptionOrNull()?.message}")
            video.stop()
            muxer.finishAndPublish()
            return false
        }
        videoEngine = video

        if (request.recordAudio) {
            val audio = InternalAudioRecorder(
                mediaProjection = projection,
                muxerCoordinator = muxer,
                startTimeNs = startTimeNs,
            )
            val audioResult = audio.start()
            if (audioResult.isSuccess) {
                audioRecorder = audio
            } else {
                // Bila audio internal gagal diinisialisasi, tetap rekam video tanpa suara
                muxer.disableAudioTrack()
            }
        }
        return true
    }

    private fun startDurationTicker() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (!isStopping.get()) {
                val formatted = VideoSizeCalculator.formatDuration(
                    System.currentTimeMillis() - recordingStartedAtMs,
                )
                CaptureSessionBridge.updateRecordDuration(formatted)
                updateNotification(getString(R.string.record_notification_text, formatted))
                delay(1000L)
            }
        }
    }

    private fun stopRecordingSafely(reason: StopReason, fromDestroy: Boolean = false) {
        if (!isStopping.compareAndSet(false, true)) return

        sessionJob?.cancel()
        timerJob?.cancel()
        sessionJob = null
        timerJob = null

        CaptureSessionBridge.dismissRecordOverlay()
        unregisterScreenOffReceiver()

        val audio = audioRecorder
        val video = videoEngine
        val muxer = muxerCoordinator
        val projection = mediaProjection
        val callback = projectionCallback
        val didRecord = recordingStarted
        val elapsedMs = if (didRecord) (System.currentTimeMillis() - recordingStartedAtMs).coerceAtLeast(0L) else 0L

        audioRecorder = null
        videoEngine = null
        muxerCoordinator = null
        mediaProjection = null
        projectionCallback = null
        recordingStarted = false

        val cleanupAndFinish: () -> Unit = {
            runCatching { audio?.stop() }
            runCatching { video?.stop() }
            if (projection != null) {
                if (callback != null) {
                    runCatching { projection.unregisterCallback(callback) }
                }
                if (reason != StopReason.PROJECTION_REVOKED) {
                    runCatching { projection.stop() }
                }
            }
            val saveResult = muxer?.finishAndPublish()

            mainHandler.post {
                RecordSessionState.setRecording(false)
                if (reason != StopReason.ERROR && saveResult != null) {
                    saveResult.onSuccess {
                        val durText = VideoSizeCalculator.formatDuration(elapsedMs)
                        val msg = when (reason) {
                            StopReason.ORIENTATION_CHANGED ->
                                "${getString(R.string.record_stopped_orientation_toast)} ${getString(R.string.record_saved_toast, durText)}"
                            StopReason.PROJECTION_REVOKED ->
                                "${getString(R.string.record_stopped_revoked_toast)} ${getString(R.string.record_saved_toast, durText)}"
                            StopReason.SCREEN_OFF ->
                                "${getString(R.string.record_stopped_screen_off_toast)} ${getString(R.string.record_saved_toast, durText)}"
                            else -> getString(R.string.record_saved_toast, durText)
                        }
                        showToast(msg)
                    }.onFailure {
                        if (didRecord) {
                            showToast(getString(R.string.record_failed_toast))
                        }
                    }
                }
                if (!fromDestroy) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }

        if (fromDestroy) {
            Thread(cleanupAndFinish, "TangkapAreaRecordStop").start()
        } else {
            serviceScope.launch(Dispatchers.IO) { cleanupAndFinish() }
        }
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return
        runCatching {
            registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
            screenOffReceiverRegistered = true
        }
    }

    private fun unregisterScreenOffReceiver() {
        if (!screenOffReceiverRegistered) return
        runCatching { unregisterReceiver(screenOffReceiver) }
        screenOffReceiverRegistered = false
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.record_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        val stopIntent = Intent(this, ScreenRecordService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_capture_tile)
            .setContentTitle(getString(R.string.record_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.record_action_stop),
                stopPendingIntent,
            )
            .build()
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun showToast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val LOG_TAG = "TangkapAreaRecord"
        private const val CHANNEL_ID = "tangkap_area_screen_record"
        private const val NOTIFICATION_ID = 4102
        private const val REQUEST_CODE_STOP = 4103
        private const val COUNTDOWN_SECONDS = 3

        const val ACTION_START = "com.example.record.ACTION_START"
        const val ACTION_STOP = "com.example.record.ACTION_STOP"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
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
        private const val EXTRA_RECORD_AUDIO = "extra_record_audio"

        fun startRecording(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            request: RecordRequest,
        ) {
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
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
                putExtra(EXTRA_RECORD_AUDIO, request.recordAudio)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        private fun parseRequest(intent: Intent): RecordRequest? {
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
                recordAudio = intent.getBooleanExtra(EXTRA_RECORD_AUDIO, false),
            )
        }
    }
}
