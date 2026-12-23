package com.example.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveOnlineThrottleTest {

    @Test
    fun enforcesFiveSecondRateLimitBetweenRequests() {
        val throttle = LiveOnlineThrottle(minIntervalMs = 5_000L, maxCacheEntries = 4)
        assertTrue(throttle.canSendNow(1_000L))
        assertEquals(0L, throttle.remainingWaitMs(1_000L))

        throttle.recordRequestSent(1_000L)
        assertFalse(throttle.canSendNow(3_500L))
        assertEquals(2_500L, throttle.remainingWaitMs(3_500L))
        assertFalse(throttle.canSendNow(5_999L))
        assertTrue(throttle.canSendNow(6_000L))
    }

    @Test
    fun cachesTranslationsAndEvictsLeastRecentlyUsed() {
        val throttle = LiveOnlineThrottle(minIntervalMs = 5_000L, maxCacheEntries = 2)
        val k1 = throttle.buildKey("en", "id", "Hello")
        val k2 = throttle.buildKey("en", "id", "World")
        val k3 = throttle.buildKey("en", "id", "Again")

        throttle.putCached(k1, "Halo")
        throttle.putCached(k2, "Dunia")
        // Akses k1 agar k2 menjadi entri paling lama tidak dipakai
        assertEquals("Halo", throttle.getCached(k1))

        throttle.putCached(k3, "Lagi")
        assertEquals("Halo", throttle.getCached(k1))
        assertNull(throttle.getCached(k2))
        assertEquals("Lagi", throttle.getCached(k3))
    }

    @Test
    fun preserveLineStructureKeepsIndentationAndBlankLines() {
        val original = "First line\n\n    Indented line"
        val modelOutput = "Baris pertama\n\nBaris menjorok"
        val preserved = GeminiTranslator.preserveLineStructure(original, modelOutput)
        assertEquals("Baris pertama\n\n    Baris menjorok", preserved)
    }

    @Test
    fun stripOptionalCodeFenceRemovesSurroundingBackticks() {
        val fenced = "```\nHalo\n    Dunia\n```"
        assertEquals("Halo\n    Dunia", GeminiTranslator.stripOptionalCodeFence(fenced))
    }

    @Test
    fun classifyHttpStatusMapsQuotaAuthAndModelErrors() {
        assertEquals(GeminiErrorKind.QUOTA_EXCEEDED, GeminiTranslator.classifyHttpStatus(429))
        assertEquals(GeminiErrorKind.AUTH_ERROR, GeminiTranslator.classifyHttpStatus(401))
        assertEquals(GeminiErrorKind.AUTH_ERROR, GeminiTranslator.classifyHttpStatus(403))
        assertEquals(GeminiErrorKind.MODEL_NOT_FOUND, GeminiTranslator.classifyHttpStatus(404))
        assertEquals(GeminiErrorKind.API_ERROR, GeminiTranslator.classifyHttpStatus(500))
    }

    @Test
    fun onlineLanguageCatalogIncludesJavaneseAndSundanese() {
        assertTrue(TranslationLanguageCatalog.isOnlineSupported("jv"))
        assertTrue(TranslationLanguageCatalog.isOnlineSupported("su"))
        assertEquals("Jawa", TranslationLanguageCatalog.labelFor("jv"))
        assertEquals("Sunda", TranslationLanguageCatalog.labelFor("su"))
        assertFalse(TranslationLanguageCatalog.isTranslateSupported("jv"))
    }
}
