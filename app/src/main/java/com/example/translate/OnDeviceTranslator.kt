package com.example.translate

import com.example.ocr.OcrTextLayoutBuilder
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed class TranslationUiState {
    data object Idle : TranslationUiState()
    data object DetectingLanguage : TranslationUiState()
    data class DownloadingModel(val languageLabel: String) : TranslationUiState()
    data class Translating(val detectedSourceCode: String? = null) : TranslationUiState()
    data class Success(
        val translatedText: String,
        val resolvedSourceCode: String,
        val targetCode: String,
        val wasAutoDetected: Boolean,
        val sameLanguageFallback: Boolean = false,
        val fallbackNote: String? = null,
    ) : TranslationUiState()

    data class DetectionFailed(val unsupportedLanguageName: String? = null) : TranslationUiState()
    data class DownloadFailed(val message: String?) : TranslationUiState()
    data class Failed(val message: String?) : TranslationUiState()
}

/**
 * Mesin terjemahan offline menggunakan ML Kit Language Identification (tertanam)
 * dan ML Kit Translate dengan manajemen unduhan model serta terjemahan per paragraf.
 */
class OnDeviceTranslator {

    private val languageIdentifier by lazy {
        LanguageIdentification.getClient()
    }

    private val remoteModelManager by lazy {
        RemoteModelManager.getInstance()
    }

    private var activeTranslator: Translator? = null
    private var activeSourceCode: String? = null
    private var activeTargetCode: String? = null

    suspend fun translate(
        text: String,
        sourceSelectionCode: String,
        targetCode: String,
        onStateChanged: (TranslationUiState) -> Unit,
        usePersistentDownloadManager: Boolean = false,
    ): TranslationUiState {
        if (text.isBlank()) {
            return TranslationUiState.Success(
                translatedText = "",
                resolvedSourceCode = if (sourceSelectionCode == TranslationLanguageCatalog.AUTO_DETECT_CODE) {
                    targetCode
                } else {
                    sourceSelectionCode
                },
                targetCode = targetCode,
                wasAutoDetected = false,
            )
        }

        val wasAutoDetected = sourceSelectionCode == TranslationLanguageCatalog.AUTO_DETECT_CODE
        val resolvedSource = if (wasAutoDetected) {
            onStateChanged(TranslationUiState.DetectingLanguage)
            val detected = detectLanguageCode(text)
            if (detected.isEmpty()) {
                return TranslationUiState.DetectionFailed()
            }
            if (!TranslationLanguageCatalog.isTranslateSupported(detected)) {
                return TranslationUiState.DetectionFailed(
                    unsupportedLanguageName = TranslationLanguageCatalog.labelFor(detected),
                )
            }
            detected
        } else {
            sourceSelectionCode
        }

        // Jika bahasa sumber sama dengan tujuan, langsung tampilkan teks asli
        if (resolvedSource == targetCode) {
            return TranslationUiState.Success(
                translatedText = text,
                resolvedSourceCode = resolvedSource,
                targetCode = targetCode,
                wasAutoDetected = wasAutoDetected,
                sameLanguageFallback = true,
            )
        }

        val sourceMlKit = TranslateLanguage.fromLanguageTag(resolvedSource)
            ?: return TranslationUiState.DetectionFailed(TranslationLanguageCatalog.labelFor(resolvedSource))
        val targetMlKit = TranslateLanguage.fromLanguageTag(targetCode)
            ?: return TranslationUiState.Failed("Bahasa tujuan tidak didukung.")

        // Cek apakah model bahasa sumber/tujuan perlu diunduh
        if (usePersistentDownloadManager) {
            val downloadResult = TranslationModelDownloadManager.ensureModelsDownloaded(
                sourceMlKitCode = sourceMlKit,
                targetMlKitCode = targetMlKit,
                onDownloading = { label ->
                    onStateChanged(TranslationUiState.DownloadingModel(label))
                },
            )
            if (downloadResult.isFailure) {
                return TranslationUiState.DownloadFailed(downloadResult.exceptionOrNull()?.message)
            }
        } else {
            val translator = getOrCreateTranslator(sourceMlKit, targetMlKit)
            val missingLabels = findMissingModelLabels(sourceMlKit, targetMlKit)
            if (missingLabels.isNotEmpty()) {
                onStateChanged(TranslationUiState.DownloadingModel(missingLabels.joinToString(" & ")))
                val downloadResult = runCatching {
                    awaitDownloadModel(translator)
                }
                if (downloadResult.isFailure) {
                    return TranslationUiState.DownloadFailed(downloadResult.exceptionOrNull()?.message)
                }
            }
        }

        val translator = getOrCreateTranslator(sourceMlKit, targetMlKit)
        onStateChanged(TranslationUiState.Translating(if (wasAutoDetected) resolvedSource else null))

        return try {
            val translatedText = ParagraphTranslationHelper.translatePreservingLayout(text) { paragraph ->
                awaitTranslateText(translator, paragraph)
            }
            TranslationUiState.Success(
                translatedText = translatedText,
                resolvedSourceCode = resolvedSource,
                targetCode = targetCode,
                wasAutoDetected = wasAutoDetected,
                sameLanguageFallback = false,
            )
        } catch (t: Throwable) {
            TranslationUiState.Failed(t.message)
        }
    }

    /**
     * Menerjemahkan secara offline HANYA jika model bahasa sudah tersedia di perangkat,
     * tanpa memulai unduhan model baru (dipakai saat fallback dari Gemini 429 / offline).
     */
    suspend fun translateOfflineIfModelAvailable(
        text: String,
        sourceSelectionCode: String,
        targetCode: String,
        fallbackNote: String? = null,
    ): TranslationUiState.Success? {
        if (text.isBlank()) return null

        val wasAutoDetected = sourceSelectionCode == TranslationLanguageCatalog.AUTO_DETECT_CODE
        val resolvedSource = if (wasAutoDetected) {
            val detected = detectLanguageCode(text)
            if (detected.isEmpty() || !TranslationLanguageCatalog.isTranslateSupported(detected)) {
                return null
            }
            detected
        } else {
            sourceSelectionCode
        }

        if (resolvedSource == targetCode) {
            return TranslationUiState.Success(
                translatedText = text,
                resolvedSourceCode = resolvedSource,
                targetCode = targetCode,
                wasAutoDetected = wasAutoDetected,
                sameLanguageFallback = true,
                fallbackNote = fallbackNote,
            )
        }

        val sourceMlKit = TranslateLanguage.fromLanguageTag(resolvedSource) ?: return null
        val targetMlKit = TranslateLanguage.fromLanguageTag(targetCode) ?: return null
        val missing = findMissingModelLabels(sourceMlKit, targetMlKit)
        if (missing.isNotEmpty()) return null

        val translator = getOrCreateTranslator(sourceMlKit, targetMlKit)
        return runCatching {
            val translatedText = ParagraphTranslationHelper.translatePreservingLayout(text) { paragraph ->
                awaitTranslateText(translator, paragraph)
            }
            TranslationUiState.Success(
                translatedText = translatedText,
                resolvedSourceCode = resolvedSource,
                targetCode = targetCode,
                wasAutoDetected = wasAutoDetected,
                sameLanguageFallback = false,
                fallbackNote = fallbackNote,
            )
        }.getOrNull()
    }

    fun close() {
        runCatching { activeTranslator?.close() }
        activeTranslator = null
        activeSourceCode = null
        activeTargetCode = null
        runCatching { languageIdentifier.close() }
    }

    private fun getOrCreateTranslator(sourceCode: String, targetCode: String): Translator {
        val current = activeTranslator
        if (current != null && activeSourceCode == sourceCode && activeTargetCode == targetCode) {
            return current
        }
        runCatching { current?.close() }

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(sourceCode)
            .setTargetLanguage(targetCode)
            .build()
        return Translation.getClient(options).also {
            activeTranslator = it
            activeSourceCode = sourceCode
            activeTargetCode = targetCode
        }
    }

    private suspend fun detectLanguageCode(text: String): String {
        val raw = runCatching { awaitIdentifyLanguage(text) }.getOrNull().orEmpty()
        val normalized = TranslationLanguageCatalog.normalizeDetectedCode(raw)
        if (normalized.isNotEmpty()) return normalized

        // Fallback ringan bila teks pendek berisi huruf Han sehingga language-id mengembalikan "und"
        if (OcrTextLayoutBuilder.containsHan(text)) {
            return TranslateLanguage.CHINESE
        }
        return ""
    }

    private suspend fun findMissingModelLabels(sourceCode: String, targetCode: String): List<String> {
        val missing = mutableListOf<String>()
        if (sourceCode != TranslateLanguage.ENGLISH && !isModelDownloaded(sourceCode)) {
            missing.add(TranslationLanguageCatalog.labelFor(sourceCode))
        }
        if (targetCode != TranslateLanguage.ENGLISH && !isModelDownloaded(targetCode)) {
            missing.add(TranslationLanguageCatalog.labelFor(targetCode))
        }
        return missing
    }

    private suspend fun isModelDownloaded(languageCode: String): Boolean {
        val model = TranslateRemoteModel.Builder(languageCode).build()
        return runCatching {
            suspendCancellableCoroutine { continuation ->
                remoteModelManager.isModelDownloaded(model)
                    .addOnSuccessListener { downloaded ->
                        if (continuation.isActive) continuation.resume(downloaded)
                    }
                    .addOnFailureListener {
                        if (continuation.isActive) continuation.resume(false)
                    }
            }
        }.getOrDefault(false)
    }

    private suspend fun awaitIdentifyLanguage(text: String): String =
        suspendCancellableCoroutine { continuation ->
            languageIdentifier.identifyLanguage(text)
                .addOnSuccessListener { code ->
                    if (continuation.isActive) continuation.resume(code)
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                }
        }

    private suspend fun awaitDownloadModel(translator: Translator): Unit =
        suspendCancellableCoroutine { continuation ->
            val conditions = DownloadConditions.Builder().build()
            translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener {
                    if (continuation.isActive) continuation.resume(Unit)
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                }
        }

    private suspend fun awaitTranslateText(translator: Translator, text: String): String =
        suspendCancellableCoroutine { continuation ->
            translator.translate(text)
                .addOnSuccessListener { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                }
        }
}
