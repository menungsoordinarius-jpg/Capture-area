package com.example.live

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import com.example.R
import com.example.ocr.OcrRecognizer
import com.example.ocr.OcrResult
import com.example.translate.OnDeviceTranslator
import com.example.translate.TranslationPreferences
import com.example.translate.TranslationUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Mengatur siklus mode Live subtitle:
 * - Mengambil screenshot tiap ~1 detik setelah proses sebelumnya selesai.
 * - Memakai ulang OcrRecognizer dan OnDeviceTranslator.
 * - Menerjemahkan hanya jika teks OCR berubah; mengosongkan jika teks hilang.
 * - Membebaskan bitmap layar penuh segera setelah setiap putaran OCR selesai.
 */
class LiveTranslationController(
    private val service: AccessibilityService,
    private val scope: CoroutineScope,
    private val captureScreenshotBitmap: suspend () -> Bitmap?,
    private val onStopped: () -> Unit,
) {

    private val overlay = LiveSubtitleOverlayController(
        service = service,
        onTogglePause = ::togglePause,
        onClose = { stop() },
    )
    private val preferences = TranslationPreferences(service)

    private var translator: OnDeviceTranslator? = null
    private var loopJob: Job? = null
    private var activeCropRect: Rect? = null
    private var activeOrientation: Int = 0
    private var isPaused = false
    private var lastOcrText = ""
    private var lastDisplayedText = ""

    val isActive: Boolean
        get() = loopJob?.isActive == true || overlay.isShowing

    val currentOrientation: Int
        get() = activeOrientation

    fun start(
        cropRect: Rect,
        viewRect: RectF,
        viewportWidth: Int,
        viewportHeight: Int,
        orientation: Int,
    ) {
        stop(notify = false)

        activeCropRect = Rect(cropRect)
        activeOrientation = orientation
        isPaused = false
        lastOcrText = ""
        lastDisplayedText = ""
        translator = OnDeviceTranslator()

        overlay.show(
            selectionViewRect = viewRect,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
        )
        overlay.updatePausedState(false)

        loopJob = scope.launch {
            while (coroutineContext[Job]?.isActive == true && overlay.isShowing) {
                if (isPaused) {
                    delay(PAUSED_POLL_INTERVAL_MS)
                    continue
                }

                runSingleCycle()
                delay(CYCLE_INTERVAL_MS)
            }
        }
    }

    fun togglePause() {
        isPaused = !isPaused
        overlay.updatePausedState(isPaused)
        if (isPaused) {
            overlay.updateSubtitle(
                lastDisplayedText.ifBlank { service.getString(R.string.live_status_paused) },
            )
        }
    }

    fun stop(notify: Boolean = true) {
        val hadSession = isActive || translator != null
        loopJob?.cancel()
        loopJob = null
        activeCropRect = null
        isPaused = false
        lastOcrText = ""
        lastDisplayedText = ""

        overlay.dismiss()
        runCatching { translator?.close() }
        translator = null

        if (notify && hadSession) {
            onStopped()
        }
    }

    private suspend fun runSingleCycle() {
        val cropRect = activeCropRect ?: return
        val fullBitmap = captureScreenshotBitmap() ?: return

        val ocrResult = try {
            OcrRecognizer.recognizeFromCrop(
                sourceBitmap = fullBitmap,
                cropRect = cropRect,
                imageMode = preferences.getImageMode(),
            )
        } finally {
            // Selalu bebaskan bitmap layar penuh begitu OCR selesai pada putaran ini
            if (!fullBitmap.isRecycled) {
                fullBitmap.recycle()
            }
        }

        if (isPaused || loopJob == null || !overlay.isShowing) return

        when (ocrResult) {
            OcrResult.Empty -> {
                if (lastOcrText.isNotEmpty() || lastDisplayedText.isNotEmpty()) {
                    lastOcrText = ""
                    lastDisplayedText = ""
                    overlay.updateSubtitle("")
                }
            }

            is OcrResult.Error -> {
                // Jangan hapus subtitle lama karena kegagalan sesaat (mis. frame transisi)
            }

            is OcrResult.Success -> {
                val normalized = ocrResult.text.trim()
                if (normalized.isEmpty()) {
                    lastOcrText = ""
                    lastDisplayedText = ""
                    overlay.updateSubtitle("")
                    return
                }

                // Lewati terjemahan jika teks OCR sama persis dengan putaran sebelumnya
                if (normalized == lastOcrText) return
                lastOcrText = normalized

                val sourceLang = preferences.getSourceLanguage()
                val targetLang = preferences.getTargetLanguage()
                val currentTranslator = translator ?: return

                val state = currentTranslator.translate(
                    text = normalized,
                    sourceSelectionCode = sourceLang,
                    targetCode = targetLang,
                    onStateChanged = { progress ->
                        if (!isPaused && loopJob != null && overlay.isShowing && progress is TranslationUiState.DownloadingModel) {
                            overlay.updateSubtitle(
                                service.getString(R.string.live_status_downloading, progress.languageLabel),
                            )
                        }
                    },
                )

                if (isPaused || loopJob == null || !overlay.isShowing) return

                when (state) {
                    is TranslationUiState.Success -> {
                        lastDisplayedText = state.translatedText
                        overlay.updateSubtitle(state.translatedText)
                    }

                    is TranslationUiState.DetectionFailed -> {
                        lastDisplayedText = ""
                        overlay.updateSubtitle(service.getString(R.string.live_status_detect_failed))
                    }

                    is TranslationUiState.DownloadFailed -> {
                        lastDisplayedText = ""
                        overlay.updateSubtitle(service.getString(R.string.live_status_download_failed))
                    }

                    is TranslationUiState.Failed -> {
                        lastDisplayedText = ""
                        overlay.updateSubtitle(service.getString(R.string.live_status_error))
                    }

                    else -> Unit
                }
            }
        }
    }

    companion object {
        private const val CYCLE_INTERVAL_MS = 1000L
        private const val PAUSED_POLL_INTERVAL_MS = 250L
    }
}
