package com.example.service

import android.content.ComponentName
import android.content.Context
import android.graphics.RectF
import android.provider.Settings
import android.text.TextUtils
import com.example.tile.CaptureTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Jembatan ringan antara TileService, MainActivity, dan ScreenCaptureAccessibilityService.
 * Menggunakan WeakReference agar tidak menyebabkan memory leak saat layanan dihentikan sistem.
 */
object CaptureSessionBridge {

    private var serviceRef: WeakReference<ScreenCaptureAccessibilityService>? = null
    private var tileServiceRef: WeakReference<CaptureTileService>? = null

    private val _isServiceConnected = MutableStateFlow(false)
    val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

    private val _isCaptureActive = MutableStateFlow(false)
    val isCaptureActive: StateFlow<Boolean> = _isCaptureActive.asStateFlow()

    private val _isLiveActive = MutableStateFlow(false)
    val isLiveActive: StateFlow<Boolean> = _isLiveActive.asStateFlow()

    fun attachService(service: ScreenCaptureAccessibilityService) {
        serviceRef = WeakReference(service)
        _isServiceConnected.value = true
    }

    fun detachService(service: ScreenCaptureAccessibilityService) {
        if (serviceRef?.get() === service) {
            serviceRef = null
            _isServiceConnected.value = false
            _isCaptureActive.value = false
            _isLiveActive.value = false
        }
    }

    fun attachTileService(tileService: CaptureTileService) {
        tileServiceRef = WeakReference(tileService)
    }

    fun detachTileService(tileService: CaptureTileService) {
        if (tileServiceRef?.get() === tileService) {
            tileServiceRef = null
        }
    }

    fun setCaptureActive(active: Boolean) {
        _isCaptureActive.value = active
    }

    fun setLiveActive(active: Boolean) {
        _isLiveActive.value = active
    }

    /**
     * Memeriksa apakah layanan benar-benar aktif baik dari referensi aktif
     * maupun dari Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES.
     */
    fun isServiceEnabled(context: Context): Boolean {
        if (serviceRef?.get() != null) return true

        val expectedComponent = ComponentName(
            context,
            ScreenCaptureAccessibilityService::class.java,
        )
        val enabledServicesSetting = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServicesSetting)
        while (splitter.hasNext()) {
            val componentNameString = splitter.next()
            val enabledComponent = ComponentName.unflattenFromString(componentNameString)
            if (enabledComponent != null && enabledComponent == expectedComponent) {
                return true
            }
        }
        return false
    }

    /**
     * Meminta layanan aksesibilitas memulai alur tangkap layar.
     * @return true jika perintah berhasil dikirim ke layanan yang sedang aktif.
     */
    fun requestCapture(
        dismissShadeFirst: Boolean = true,
        captureDelayMs: Long? = null,
    ): Boolean {
        val service = serviceRef?.get() ?: return false
        service.startCaptureFlow(
            dismissShadeFirst = dismissShadeFirst,
            captureDelayMs = captureDelayMs,
        )
        return true
    }

    fun requestCollapseShadeViaTile(): Boolean {
        val tile = tileServiceRef?.get() ?: return false
        return tile.collapseShadeWithTrampoline()
    }

    fun resumeCaptureAfterTrampoline(captureDelayMs: Long): Boolean {
        val service = serviceRef?.get() ?: return false
        service.resumeCaptureAfterTrampoline(captureDelayMs)
        return true
    }

    fun stopLive(): Boolean {
        val service = serviceRef?.get() ?: return false
        service.stopLiveMode(showStoppedToast = true)
        return true
    }

    fun showRecordCountdown(
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
        secondsLeft: Int,
    ) {
        serviceRef?.get()?.showRecordCountdown(viewRect, viewWidth, viewHeight, secondsLeft)
    }

    fun showRecordOverlay(
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
        onStopRequested: () -> Unit,
    ) {
        serviceRef?.get()?.showRecordOverlay(viewRect, viewWidth, viewHeight, onStopRequested)
    }

    fun updateRecordDuration(formattedDuration: String) {
        serviceRef?.get()?.updateRecordDuration(formattedDuration)
    }

    fun dismissRecordOverlay() {
        serviceRef?.get()?.dismissRecordOverlay()
    }
}
