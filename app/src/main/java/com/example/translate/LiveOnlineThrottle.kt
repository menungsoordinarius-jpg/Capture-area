package com.example.translate

/**
 * Pengatur cache LRU dan pembatas laju (rate limiter) untuk terjemahan Gemini di mode Live.
 * - Mengirim permintaan hanya jika teks berubah (dikelola bersama pemanggil).
 * - Menyimpan cache agar teks yang muncul lagi tidak memicu panggilan ulang.
 * - Membatasi maksimal 1 permintaan per [minIntervalMs] (default 5 detik).
 */
class LiveOnlineThrottle(
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val maxCacheEntries: Int = DEFAULT_MAX_CACHE_ENTRIES,
) {
    private val cache = object : LinkedHashMap<String, String>(maxCacheEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > maxCacheEntries
        }
    }

    private var lastRequestTimestampMs: Long = Long.MIN_VALUE

    fun buildKey(sourceCode: String, targetCode: String, text: String): String {
        return "$sourceCode|$targetCode|${text.trim()}"
    }

    fun getCached(key: String): String? = cache[key]

    fun putCached(key: String, translatedText: String) {
        cache[key] = translatedText
    }

    fun canSendNow(nowMs: Long): Boolean {
        if (lastRequestTimestampMs == Long.MIN_VALUE) return true
        return (nowMs - lastRequestTimestampMs) >= minIntervalMs
    }

    fun remainingWaitMs(nowMs: Long): Long {
        if (lastRequestTimestampMs == Long.MIN_VALUE) return 0L
        return (minIntervalMs - (nowMs - lastRequestTimestampMs)).coerceAtLeast(0L)
    }

    fun recordRequestSent(nowMs: Long) {
        lastRequestTimestampMs = nowMs
    }

    fun clear() {
        cache.clear()
        lastRequestTimestampMs = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 5_000L
        const val DEFAULT_MAX_CACHE_ENTRIES = 64
    }
}
