package com.example.translate

import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed class ModelDownloadState {
    data object Idle : ModelDownloadState()

    data class Downloading(
        val languageCodes: Set<String>,
        val languageLabel: String,
    ) : ModelDownloadState()

    data class Failed(
        val languageCodes: Set<String>,
        val languageLabel: String,
        val errorMessage: String,
    ) : ModelDownloadState()
}

class ModelDownloadException(
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Pengelola unduhan model terjemahan ML Kit pada scope tingkat aplikasi
 * menggunakan [RemoteModelManager.download], sehingga unduhan tetap berjalan
 * walaupun jendela hasil OCR ditutup.
 */
object TranslationModelDownloadManager {

    const val LOG_TAG = "TangkapAreaDownload"

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val remoteModelManager: RemoteModelManager by lazy {
        RemoteModelManager.getInstance()
    }

    private val lock = Any()
    private val inFlightDownloads = mutableMapOf<String, Deferred<Result<Unit>>>()

    private val _downloadState = MutableStateFlow<ModelDownloadState>(ModelDownloadState.Idle)
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    fun isDownloading(): Boolean = _downloadState.value is ModelDownloadState.Downloading

    fun clearError() {
        synchronized(lock) {
            if (_downloadState.value is ModelDownloadState.Failed) {
                _downloadState.value = ModelDownloadState.Idle
            }
        }
    }

    /**
     * Memastikan model bahasa sumber dan tujuan (selain Inggris yang tertanam)
     * sudah tersedia di perangkat. Jika ada unduhan yang sedang berjalan, metode
     * ini akan menunggu unduhan tersebut tanpa memulai duplikat.
     */
    suspend fun ensureModelsDownloaded(
        sourceMlKitCode: String,
        targetMlKitCode: String,
        onDownloading: (String) -> Unit,
    ): Result<Unit> {
        val requiredCodes = listOf(sourceMlKitCode, targetMlKitCode)
            .distinct()
            .filter { it != TranslateLanguage.ENGLISH }

        if (requiredCodes.isEmpty()) {
            return Result.success(Unit)
        }

        // Tentukan model yang masih perlu diunduh atau sedang diunduh.
        val targetCodes = mutableListOf<String>()
        for (code in requiredCodes) {
            val alreadyInFlight = synchronized(lock) { inFlightDownloads.containsKey(code) }
            if (alreadyInFlight || !isModelDownloaded(code)) {
                targetCodes.add(code)
            }
        }

        if (targetCodes.isEmpty()) {
            clearError()
            return Result.success(Unit)
        }

        val (deferreds, label) = synchronized(lock) {
            val started = targetCodes.map { code ->
                code to getOrStartDownloadLocked(code)
            }
            val activeCodes = inFlightDownloads.keys.toSet().ifEmpty { targetCodes.toSet() }
            val activeLabel = formatLanguageLabel(activeCodes)
            _downloadState.value = ModelDownloadState.Downloading(activeCodes, activeLabel)
            started to activeLabel
        }
        onDownloading(label)

        // Tunggu seluruh model yang dibutuhkan tanpa membatalkan pekerjaan di appScope
        // apabila coroutine pemanggil (Activity) ditutup.
        for ((code, deferred) in deferreds) {
            val result = deferred.await()
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                    ?: ModelDownloadException("Gagal mengunduh model bahasa $code.")
                return Result.failure(error)
            }
        }

        synchronized(lock) {
            if (inFlightDownloads.isEmpty() && _downloadState.value is ModelDownloadState.Downloading) {
                _downloadState.value = ModelDownloadState.Idle
            }
        }
        return Result.success(Unit)
    }

    private fun getOrStartDownloadLocked(languageCode: String): Deferred<Result<Unit>> {
        inFlightDownloads[languageCode]?.let { existing ->
            return existing
        }

        val deferred = appScope.async {
            val model = TranslateRemoteModel.Builder(languageCode).build()
            val conditions = DownloadConditions.Builder().build()
            val singleLabel = TranslationLanguageCatalog.labelFor(languageCode)

            try {
                awaitRemoteModelDownload(model, conditions)
                Result.success(Unit)
            } catch (t: Throwable) {
                val errorDetail = formatErrorDetail(
                    languageLabel = singleLabel,
                    languageCode = languageCode,
                    error = t,
                )
                Log.e(LOG_TAG, errorDetail, t)
                synchronized(lock) {
                    _downloadState.value = ModelDownloadState.Failed(
                        languageCodes = setOf(languageCode),
                        languageLabel = singleLabel,
                        errorMessage = errorDetail,
                    )
                }
                Result.failure(ModelDownloadException(errorDetail, t))
            } finally {
                synchronized(lock) {
                    inFlightDownloads.remove(languageCode)
                    val remainingCodes = inFlightDownloads.keys.toSet()
                    if (remainingCodes.isNotEmpty() &&
                        _downloadState.value is ModelDownloadState.Downloading
                    ) {
                        _downloadState.value = ModelDownloadState.Downloading(
                            languageCodes = remainingCodes,
                            languageLabel = formatLanguageLabel(remainingCodes),
                        )
                    } else if (remainingCodes.isEmpty() &&
                        _downloadState.value is ModelDownloadState.Downloading
                    ) {
                        _downloadState.value = ModelDownloadState.Idle
                    }
                }
            }
        }

        inFlightDownloads[languageCode] = deferred
        return deferred
    }

    private suspend fun isModelDownloaded(languageCode: String): Boolean {
        val model = TranslateRemoteModel.Builder(languageCode).build()
        return runCatching {
            suspendCancellableCoroutine { continuation ->
                remoteModelManager.isModelDownloaded(model)
                    .addOnSuccessListener { downloaded ->
                        if (continuation.isActive) continuation.resume(downloaded)
                    }
                    .addOnFailureListener { error ->
                        Log.w(
                            LOG_TAG,
                            "Gagal memeriksa status model $languageCode: ${error.message}",
                            error,
                        )
                        if (continuation.isActive) continuation.resume(false)
                    }
            }
        }.getOrDefault(false)
    }

    private suspend fun awaitRemoteModelDownload(
        model: TranslateRemoteModel,
        conditions: DownloadConditions,
    ): Unit = suspendCancellableCoroutine { continuation ->
        remoteModelManager.download(model, conditions)
            .addOnSuccessListener {
                if (continuation.isActive) continuation.resume(Unit)
            }
            .addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWith(Result.failure(error))
            }
    }

    private fun formatLanguageLabel(codes: Collection<String>): String =
        codes.joinToString(" & ") { TranslationLanguageCatalog.labelFor(it) }

    private fun formatErrorDetail(
        languageLabel: String,
        languageCode: String,
        error: Throwable,
    ): String {
        val errorType = error::class.java.simpleName.ifBlank { error::class.java.name }
        val errorMessage = error.message?.takeIf { it.isNotBlank() } ?: "Tidak ada pesan detail"
        val causePart = error.cause?.let { cause ->
            val causeType = cause::class.java.simpleName.ifBlank { cause::class.java.name }
            val causeMessage = cause.message?.takeIf { it.isNotBlank() }
            if (causeMessage != null) {
                "\nPenyebab: $causeType: $causeMessage"
            } else {
                "\nPenyebab: $causeType"
            }
        }.orEmpty()
        return "Model: $languageLabel ($languageCode)\nError: $errorType: $errorMessage$causePart"
    }
}
