package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeStateDetectorTest {

    @Test
    fun returnsFalseWhenOnlyAppAndStatusBarWindowsAreVisible() {
        val windows = listOf(
            // YouTube layar penuh (TYPE_APPLICATION)
            WindowSnapshot(isSystemType = false, widthPx = 1080, heightPx = 2400, isActive = true, isFocused = true),
            // Status bar normal
            WindowSnapshot(isSystemType = true, widthPx = 1080, heightPx = 96, isActive = false, isFocused = false),
            // Navigation bar normal
            WindowSnapshot(isSystemType = true, widthPx = 1080, heightPx = 126, isActive = false, isFocused = false),
        )
        assertFalse(ShadeStateDetector.isShadeLikelyOpen(windows, 1080, 2400))
    }

    @Test
    fun returnsTrueWhenExpandedNotificationShadeCoversScreen() {
        val windows = listOf(
            WindowSnapshot(isSystemType = false, widthPx = 1080, heightPx = 2400, isActive = false, isFocused = false),
            WindowSnapshot(isSystemType = true, widthPx = 1080, heightPx = 2400, isActive = true, isFocused = true),
        )
        assertTrue(ShadeStateDetector.isShadeLikelyOpen(windows, 1080, 2400))
    }

    @Test
    fun returnsTrueWhenActivePartialShadeStaysOpenInLandscape() {
        val windows = listOf(
            WindowSnapshot(isSystemType = false, widthPx = 2400, heightPx = 1080, isActive = false, isFocused = false),
            WindowSnapshot(isSystemType = true, widthPx = 1200, heightPx = 420, isActive = true, isFocused = false),
        )
        assertTrue(ShadeStateDetector.isShadeLikelyOpen(windows, 2400, 1080))
    }

    @Test
    fun returnsFalseForEmptyWindowListOrSmallSystemOverlay() {
        assertFalse(ShadeStateDetector.isShadeLikelyOpen(emptyList(), 1080, 2400))

        val windows = listOf(
            WindowSnapshot(isSystemType = true, widthPx = 180, heightPx = 500, isActive = false, isFocused = false),
        )
        assertFalse(ShadeStateDetector.isShadeLikelyOpen(windows, 1080, 2400))
    }
}
