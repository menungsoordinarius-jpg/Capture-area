package com.example.record

import android.graphics.Rect
import android.graphics.RectF
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Konfigurasi area dan ukuran sumber untuk sesi perekaman layar terpotong.
 */
data class RecordRequest(
    val cropRect: Rect,
    val viewRect: RectF,
    val viewWidth: Int,
    val viewHeight: Int,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val orientation: Int,
    val densityDpi: Int,
    val recordAudio: Boolean = false,
)

/**
 * Jembatan status ringan antara ScreenRecordService, CaptureTileService,
 * dan ScreenCaptureAccessibilityService tanpa memory leak.
 */
object RecordSessionState {

    private var serviceRef: WeakReference<ScreenRecordService>? = null

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    fun attachService(service: ScreenRecordService) {
        serviceRef = WeakReference(service)
    }

    fun detachService(service: ScreenRecordService) {
        if (serviceRef?.get() === service) {
            serviceRef = null
            _isRecording.value = false
        }
    }

    fun setRecording(active: Boolean) {
        _isRecording.value = active
    }

    fun stopRecording(): Boolean {
        val service = serviceRef?.get() ?: return false
        service.requestStopFromExternal()
        return true
    }
}
