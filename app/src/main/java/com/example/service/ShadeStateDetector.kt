package com.example.service

/**
 * Ringkasan ringan satu jendela sistem dari AccessibilityService.windows
 * untuk mendeteksi apakah panel notifikasi / Pengaturan Cepat masih terbuka.
 */
data class WindowSnapshot(
    val isSystemType: Boolean,
    val widthPx: Int,
    val heightPx: Int,
    val isActive: Boolean,
    val isFocused: Boolean,
)

/**
 * Mendeteksi secara aman apakah panel notifikasi atau Pengaturan Cepat masih terbuka
 * setelah GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE dipanggil.
 *
 * Hanya memeriksa jendela bertipe TYPE_SYSTEM sehingga aplikasi layar penuh
 * (mis. YouTube) maupun keyboard/overlay sendiri tidak pernah dianggap sebagai panel.
 */
object ShadeStateDetector {

    private const val LARGE_SHADE_WIDTH_RATIO = 0.45f
    private const val LARGE_SHADE_HEIGHT_RATIO = 0.45f
    private const val ACTIVE_SHADE_WIDTH_RATIO = 0.40f
    private const val ACTIVE_SHADE_HEIGHT_RATIO = 0.30f

    fun isShadeLikelyOpen(
        windows: List<WindowSnapshot>,
        screenWidthPx: Int,
        screenHeightPx: Int,
    ): Boolean {
        if (windows.isEmpty() || screenWidthPx <= 0 || screenHeightPx <= 0) {
            return false
        }

        val largeMinW = screenWidthPx * LARGE_SHADE_WIDTH_RATIO
        val largeMinH = screenHeightPx * LARGE_SHADE_HEIGHT_RATIO
        val activeMinW = screenWidthPx * ACTIVE_SHADE_WIDTH_RATIO
        val activeMinH = screenHeightPx * ACTIVE_SHADE_HEIGHT_RATIO

        return windows.any { win ->
            if (!win.isSystemType) return@any false
            val coversLargeArea = win.widthPx >= largeMinW && win.heightPx >= largeMinH
            val isActivePartialShade =
                (win.isActive || win.isFocused) &&
                    win.widthPx >= activeMinW &&
                    win.heightPx >= activeMinH
            coversLargeArea || isActivePartialShade
        }
    }
}
