package com.example.ocr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.translate.GeminiErrorKind
import com.example.translate.GeminiTranslateResult
import com.example.translate.GeminiTranslator
import com.example.translate.ModelDownloadState
import com.example.translate.OnDeviceTranslator
import com.example.translate.TranslationEngineMode
import com.example.translate.TranslationLanguageCatalog
import com.example.translate.TranslationModelDownloadManager
import com.example.translate.TranslationPanel
import com.example.translate.TranslationPreferences
import com.example.translate.TranslationUiState
import com.example.ui.theme.Roboto
import com.example.ui.theme.TangkapAreaTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Activity bergaya dialog untuk menampilkan hasil OCR dengan font monospace,
 * dukungan gulir horizontal dan vertikal, seleksi teks sebagian, panel terjemahan
 * offline terpisah, serta tombol Salin asli, Salin terjemahan, & Tutup.
 */
class OcrResultActivity : ComponentActivity() {

    private var currentResult by mutableStateOf<OcrResult>(OcrResult.Empty)
    private var selectedImageMode by mutableStateOf(OcrImageMode.NORMAL)
    private var selectedSourceScript by mutableStateOf(OcrSourceScript.AUTO)
    private var processedPreviewBitmap by mutableStateOf<Bitmap?>(null)
    private var upscaleFactor by mutableStateOf(1)
    private var isReprocessingOcr by mutableStateOf(false)
    private var rawCropBitmap: Bitmap? = null
    private var showTranslationPanel by mutableStateOf(false)
    private var translationState by mutableStateOf<TranslationUiState>(TranslationUiState.Idle)
    private var engineMode by mutableStateOf(TranslationEngineMode.OFFLINE)
    private var sourceLanguageCode by mutableStateOf(TranslationLanguageCatalog.AUTO_DETECT_CODE)
    private var targetLanguageCode by mutableStateOf("id")

    private lateinit var preferences: TranslationPreferences
    private val translator by lazy { OnDeviceTranslator() }
    private var translationJob: Job? = null
    private var reprocessJob: Job? = null
    private var waitingForDownloadCompletion = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        preferences = TranslationPreferences(this)
        engineMode = preferences.getTranslationEngineMode()
        sourceLanguageCode = preferences.getSourceLanguage()
        targetLanguageCode = preferences.getTargetLanguage()
        selectedSourceScript = preferences.getOcrSourceScript()
        applyIncomingPayload(resolvePayload(intent))
        syncWithModelDownloadState()
        observeModelDownloadState()

        setContent {
            TangkapAreaTheme {
                OcrResultDialogContent(
                    result = currentResult,
                    selectedImageMode = selectedImageMode,
                    selectedSourceScript = selectedSourceScript,
                    processedPreview = processedPreviewBitmap,
                    upscaleFactor = upscaleFactor,
                    isReprocessing = isReprocessingOcr,
                    showTranslationPanel = showTranslationPanel,
                    engineMode = engineMode,
                    translationState = translationState,
                    sourceCode = sourceLanguageCode,
                    targetCode = targetLanguageCode,
                    onImageModeSelected = ::handleImageModeSelected,
                    onSourceScriptSelected = ::handleSourceScriptSelected,
                    onEngineModeSelected = ::handleEngineModeSelected,
                    onTranslateClick = {
                        showTranslationPanel = true
                        startTranslation()
                    },
                    onSourceSelected = { newCode ->
                        sourceLanguageCode = newCode
                        preferences.setSourceLanguage(newCode)
                        if (showTranslationPanel) startTranslation()
                    },
                    onTargetSelected = { newCode ->
                        targetLanguageCode = newCode
                        preferences.setTargetLanguage(newCode)
                        if (showTranslationPanel) startTranslation()
                    },
                    onSwapLanguages = {
                        if (sourceLanguageCode != TranslationLanguageCatalog.AUTO_DETECT_CODE) {
                            val oldSource = sourceLanguageCode
                            sourceLanguageCode = targetLanguageCode
                            targetLanguageCode = oldSource
                            preferences.setSourceLanguage(sourceLanguageCode)
                            preferences.setTargetLanguage(targetLanguageCode)
                            if (showTranslationPanel) startTranslation()
                        }
                    },
                    onRetryTranslate = { startTranslation() },
                    onClose = { finish() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        translationJob?.cancel()
        reprocessJob?.cancel()
        isReprocessingOcr = false
        waitingForDownloadCompletion = false
        showTranslationPanel = false
        translationState = TranslationUiState.Idle
        applyIncomingPayload(resolvePayload(intent))
        syncWithModelDownloadState()
    }

    override fun onDestroy() {
        translationJob?.cancel()
        reprocessJob?.cancel()
        val oldPreview = processedPreviewBitmap
        val oldRaw = rawCropBitmap
        processedPreviewBitmap = null
        rawCropBitmap = null
        translator.close()
        super.onDestroy()
        recycleBitmapSafely(oldPreview)
        if (oldRaw !== oldPreview) {
            recycleBitmapSafely(oldRaw)
        }
    }

    private fun applyIncomingPayload(payload: OcrSessionPayload) {
        val oldPreview = processedPreviewBitmap
        val oldRaw = rawCropBitmap

        currentResult = payload.result
        selectedImageMode = payload.imageMode
        selectedSourceScript = payload.sourceScript
        rawCropBitmap = payload.rawCropBitmap
        processedPreviewBitmap = payload.processedPreviewBitmap
        upscaleFactor = payload.upscaleFactor

        scheduleRecycleIfReplaced(oldPreview, processedPreviewBitmap, rawCropBitmap)
        if (oldRaw !== oldPreview) {
            scheduleRecycleIfReplaced(oldRaw, processedPreviewBitmap, rawCropBitmap)
        }
    }

    private fun handleImageModeSelected(mode: OcrImageMode) {
        if (mode == selectedImageMode && !isReprocessingOcr) return
        selectedImageMode = mode
        preferences.setImageMode(mode)
        reprocessOcr(mode = mode, script = selectedSourceScript)
    }

    private fun handleSourceScriptSelected(script: OcrSourceScript) {
        if (script == selectedSourceScript && !isReprocessingOcr) return
        selectedSourceScript = script
        preferences.setOcrSourceScript(script)
        reprocessOcr(mode = selectedImageMode, script = script)
    }

    private fun handleEngineModeSelected(mode: TranslationEngineMode) {
        if (mode == engineMode) return
        engineMode = mode
        preferences.setTranslationEngineMode(mode)
        if (mode == TranslationEngineMode.OFFLINE &&
            !TranslationLanguageCatalog.isTranslateSupported(targetLanguageCode)
        ) {
            targetLanguageCode = "id"
            preferences.setTargetLanguage(targetLanguageCode)
        }
        if (mode == TranslationEngineMode.OFFLINE &&
            sourceLanguageCode != TranslationLanguageCatalog.AUTO_DETECT_CODE &&
            !TranslationLanguageCatalog.isTranslateSupported(sourceLanguageCode)
        ) {
            sourceLanguageCode = TranslationLanguageCatalog.AUTO_DETECT_CODE
            preferences.setSourceLanguage(sourceLanguageCode)
        }
        if (showTranslationPanel) startTranslation()
    }

    private fun reprocessOcr(mode: OcrImageMode, script: OcrSourceScript) {
        val raw = rawCropBitmap
        if (raw == null || raw.isRecycled) return

        reprocessJob?.cancel()
        isReprocessingOcr = true
        reprocessJob = lifecycleScope.launch {
            val output = OcrRecognizer.recognizeFromBitmapWithPreview(
                rawBitmap = raw,
                imageMode = mode,
                sourceScript = script,
                context = applicationContext,
            )
            if (mode != selectedImageMode || script != selectedSourceScript) {
                recycleBitmapSafely(output.processedPreview)
                return@launch
            }
            val oldPreview = processedPreviewBitmap
            currentResult = output.result
            processedPreviewBitmap = output.processedPreview
            upscaleFactor = output.upscaleFactor
            isReprocessingOcr = false
            scheduleRecycleIfReplaced(oldPreview, processedPreviewBitmap, rawCropBitmap)
        }
    }

    private fun scheduleRecycleIfReplaced(
        oldBitmap: Bitmap?,
        currentPreview: Bitmap?,
        currentRaw: Bitmap?,
    ) {
        if (oldBitmap == null || oldBitmap.isRecycled) return
        if (oldBitmap === currentPreview || oldBitmap === currentRaw) return
        val decor = window?.decorView
        if (decor != null) {
            decor.post {
                decor.post {
                    recycleBitmapSafely(oldBitmap)
                }
            }
        } else {
            recycleBitmapSafely(oldBitmap)
        }
    }

    private fun recycleBitmapSafely(bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            bitmap.recycle()
        }
    }

    private fun syncWithModelDownloadState() {
        if (currentResult !is OcrResult.Success) return
        if (engineMode == TranslationEngineMode.ONLINE) return
        when (val state = TranslationModelDownloadManager.downloadState.value) {
            is ModelDownloadState.Downloading -> {
                showTranslationPanel = true
                waitingForDownloadCompletion = true
                translationState = TranslationUiState.DownloadingModel(state.languageLabel)
            }

            is ModelDownloadState.Failed -> {
                showTranslationPanel = true
                waitingForDownloadCompletion = false
                translationState = TranslationUiState.DownloadFailed(state.errorMessage)
            }

            ModelDownloadState.Idle -> Unit
        }
    }

    private fun observeModelDownloadState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TranslationModelDownloadManager.downloadState.collect { state ->
                    when (state) {
                        is ModelDownloadState.Downloading -> {
                            if (currentResult is OcrResult.Success) {
                                showTranslationPanel = true
                                if (translationJob?.isActive != true) {
                                    waitingForDownloadCompletion = true
                                }
                                translationState = TranslationUiState.DownloadingModel(state.languageLabel)
                            }
                        }

                        is ModelDownloadState.Failed -> {
                            if (showTranslationPanel || waitingForDownloadCompletion) {
                                waitingForDownloadCompletion = false
                                showTranslationPanel = true
                                translationState = TranslationUiState.DownloadFailed(state.errorMessage)
                            }
                        }

                        ModelDownloadState.Idle -> {
                            if (waitingForDownloadCompletion) {
                                waitingForDownloadCompletion = false
                                if (currentResult is OcrResult.Success && translationJob?.isActive != true) {
                                    startTranslation()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun startTranslation() {
        val text = (currentResult as? OcrResult.Success)?.text ?: return

        if (engineMode == TranslationEngineMode.ONLINE) {
            startOnlineTranslation(text)
            return
        }

        // Jika masih ada unduhan model yang berjalan di scope aplikasi, cukup
        // tampilkan status yang sedang berlangsung tanpa memulai unduhan baru.
        val activeDownload = TranslationModelDownloadManager.downloadState.value
        if (activeDownload is ModelDownloadState.Downloading) {
            showTranslationPanel = true
            waitingForDownloadCompletion = true
            translationState = TranslationUiState.DownloadingModel(activeDownload.languageLabel)
            return
        }

        TranslationModelDownloadManager.clearError()
        waitingForDownloadCompletion = false
        translationJob?.cancel()
        translationJob = lifecycleScope.launch {
            val outcome = translator.translate(
                text = text,
                sourceSelectionCode = sourceLanguageCode,
                targetCode = targetLanguageCode,
                onStateChanged = { progressState ->
                    translationState = progressState
                },
                usePersistentDownloadManager = true,
            )
            translationState = outcome
        }
    }

    private fun startOnlineTranslation(text: String) {
        waitingForDownloadCompletion = false
        translationJob?.cancel()
        translationState = TranslationUiState.Translating()
        val apiKey = preferences.getGeminiApiKey()
        val model = preferences.getGeminiModel()
        val source = sourceLanguageCode
        val target = targetLanguageCode

        translationJob = lifecycleScope.launch {
            val result = GeminiTranslator.translate(
                context = applicationContext,
                text = text,
                sourceCode = source,
                targetCode = target,
                apiKey = apiKey,
                model = model,
            )
            when (result) {
                is GeminiTranslateResult.Success -> {
                    translationState = TranslationUiState.Success(
                        translatedText = result.translatedText,
                        resolvedSourceCode = source,
                        targetCode = target,
                        wasAutoDetected = false,
                        sameLanguageFallback = source != TranslationLanguageCatalog.AUTO_DETECT_CODE && source == target,
                    )
                }

                is GeminiTranslateResult.Error -> {
                    val canFallbackOffline =
                        result.kind == GeminiErrorKind.QUOTA_EXCEEDED ||
                            result.kind == GeminiErrorKind.NO_INTERNET
                    if (canFallbackOffline) {
                        val fallbackNoteRes = if (result.kind == GeminiErrorKind.QUOTA_EXCEEDED) {
                            R.string.translate_fallback_quota_note
                        } else {
                            R.string.translate_fallback_offline_note
                        }
                        val offlineFallback = translator.translateOfflineIfModelAvailable(
                            text = text,
                            sourceSelectionCode = source,
                            targetCode = target,
                            fallbackNote = getString(fallbackNoteRes),
                        )
                        if (offlineFallback != null) {
                            translationState = offlineFallback
                            return@launch
                        }
                    }

                    val errorMessage = when (result.kind) {
                        GeminiErrorKind.MISSING_API_KEY -> getString(R.string.translate_error_missing_api_key)
                        GeminiErrorKind.QUOTA_EXCEEDED -> getString(R.string.translate_error_quota_429)
                        GeminiErrorKind.NO_INTERNET -> getString(R.string.translate_error_no_internet)
                        GeminiErrorKind.AUTH_ERROR -> getString(R.string.translate_error_auth)
                        GeminiErrorKind.MODEL_NOT_FOUND -> getString(R.string.translate_error_model_not_found, model)
                        GeminiErrorKind.API_ERROR -> result.detail?.takeIf { it.isNotBlank() }
                            ?: getString(R.string.translate_error_failed)
                    }
                    translationState = TranslationUiState.Failed(errorMessage)
                }
            }
        }
    }

    private fun resolvePayload(intent: Intent?): OcrSessionPayload {
        OcrResultHolder.consumePayload()?.let { return it }

        val status = intent?.getStringExtra(EXTRA_STATUS)
        val text = intent?.getStringExtra(EXTRA_TEXT).orEmpty()
        val result = when (status) {
            STATUS_SUCCESS -> if (text.isBlank()) OcrResult.Empty else OcrResult.Success(text)
            STATUS_ERROR -> OcrResult.Error(intent?.getStringExtra(EXTRA_ERROR_MESSAGE))
            else -> OcrResult.Empty
        }
        return OcrSessionPayload(
            result = result,
            imageMode = preferences.getImageMode(),
            sourceScript = preferences.getOcrSourceScript(),
        )
    }

    companion object {
        const val EXTRA_STATUS = "extra_ocr_status"
        const val EXTRA_TEXT = "extra_ocr_text"
        const val EXTRA_ERROR_MESSAGE = "extra_ocr_error_message"

        const val STATUS_SUCCESS = "success"
        const val STATUS_EMPTY = "empty"
        const val STATUS_ERROR = "error"

        fun createIntent(context: Context, result: OcrResult): Intent =
            createIntent(context, OcrSessionPayload(result = result))

        fun createIntent(context: Context, payload: OcrSessionPayload): Intent {
            OcrResultHolder.putPayload(payload)
            val status = when (payload.result) {
                is OcrResult.Success -> STATUS_SUCCESS
                OcrResult.Empty -> STATUS_EMPTY
                is OcrResult.Error -> STATUS_ERROR
            }
            return Intent(context, OcrResultActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_STATUS, status)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OcrResultDialogContent(
    result: OcrResult,
    selectedImageMode: OcrImageMode,
    selectedSourceScript: OcrSourceScript,
    processedPreview: Bitmap?,
    upscaleFactor: Int,
    isReprocessing: Boolean,
    showTranslationPanel: Boolean,
    engineMode: TranslationEngineMode,
    translationState: TranslationUiState,
    sourceCode: String,
    targetCode: String,
    onImageModeSelected: (OcrImageMode) -> Unit,
    onSourceScriptSelected: (OcrSourceScript) -> Unit,
    onEngineModeSelected: (TranslationEngineMode) -> Unit,
    onTranslateClick: () -> Unit,
    onSourceSelected: (String) -> Unit,
    onTargetSelected: (String) -> Unit,
    onSwapLanguages: () -> Unit,
    onRetryTranslate: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val hasText = result is OcrResult.Success && result.text.isNotEmpty()
    val translatedText = (translationState as? TranslationUiState.Success)?.translatedText
    val hasTranslation = !translatedText.isNullOrEmpty()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.08f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        val maxDialogHeight = (maxHeight * 0.88f).coerceAtLeast(300.dp)
        val bodyAvailableHeight = (maxDialogHeight - 160.dp).coerceAtLeast(160.dp)
        val originalMaxHeight = if (showTranslationPanel) {
            (bodyAvailableHeight * 0.42f).coerceAtLeast(96.dp)
        } else {
            (bodyAvailableHeight - 58.dp).coerceAtLeast(120.dp)
        }
        val translationMaxHeight = (bodyAvailableHeight * 0.42f).coerceAtLeast(96.dp)

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 580.dp)
                .heightIn(max = maxDialogHeight)
                .clip(RoundedCornerShape(24.dp))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(24.dp),
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* Cegah klik di dalam kartu menutup dialog */ },
                ),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 16.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DocumentScanner,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.ocr_dialog_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.ocr_dialog_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("ocr_close_icon_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_ocr_close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Area konten utama
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ImageModeAndPreviewSection(
                        selectedMode = selectedImageMode,
                        selectedScript = selectedSourceScript,
                        previewBitmap = processedPreview,
                        upscaleFactor = upscaleFactor,
                        isReprocessing = isReprocessing,
                        onModeSelected = onImageModeSelected,
                        onScriptSelected = onSourceScriptSelected,
                    )

                    when (result) {
                        is OcrResult.Success -> {
                            val verticalScroll = rememberScrollState()
                            val horizontalScroll = rememberScrollState()

                            // Header kecil untuk teks asli + tombol Terjemahkan
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.ocr_section_original),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                FilledTonalButton(
                                    onClick = onTranslateClick,
                                    modifier = Modifier.testTag("ocr_translate_button"),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Translate,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.ocr_action_translate),
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }

                            // Kotak teks asli (independen scroll & seleksi sebagian)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 96.dp, max = originalMaxHeight)
                                    .padding(horizontal = 16.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(16.dp),
                                    ),
                            ) {
                                SelectionContainer {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .verticalScroll(verticalScroll)
                                            .horizontalScroll(horizontalScroll)
                                            .padding(14.dp),
                                    ) {
                                        Text(
                                            text = result.text,
                                            style = TextStyle(
                                                fontFamily = Roboto,
                                                fontWeight = FontWeight.Normal,
                                                fontSize = 13.5.sp,
                                                lineHeight = 20.sp,
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            softWrap = false,
                                            modifier = Modifier.testTag("ocr_result_text"),
                                        )
                                    }
                                }
                            }

                            // Panel terjemahan terpisah di bawah teks asli
                            AnimatedVisibility(visible = showTranslationPanel) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                    )
                                    TranslationPanel(
                                        engineMode = engineMode,
                                        sourceCode = sourceCode,
                                        targetCode = targetCode,
                                        state = translationState,
                                        maxTextHeight = translationMaxHeight,
                                        onEngineModeSelected = onEngineModeSelected,
                                        onSourceSelected = onSourceSelected,
                                        onTargetSelected = onTargetSelected,
                                        onSwapLanguages = onSwapLanguages,
                                        onRetry = onRetryTranslate,
                                        onCopyError = { detail ->
                                            val fallback = context.getString(R.string.translate_error_download_failed)
                                            copyTextToClipboard(
                                                context = context,
                                                label = context.getString(R.string.translate_action_copy_error),
                                                text = detail.ifBlank { fallback },
                                                toastRes = R.string.translate_error_copied_toast,
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        OcrResult.Empty -> {
                            OcrStatusMessage(
                                icon = Icons.Outlined.TextFields,
                                iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                                title = stringResource(R.string.ocr_empty_title),
                                message = stringResource(R.string.ocr_empty_message),
                            )
                        }

                        is OcrResult.Error -> {
                            OcrStatusMessage(
                                icon = Icons.Outlined.ErrorOutline,
                                iconTint = MaterialTheme.colorScheme.error,
                                title = stringResource(R.string.ocr_error_title),
                                message = stringResource(R.string.ocr_error_message),
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Footer tombol Tutup, Salin asli, dan Salin terjemahan
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("ocr_close_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ocr_action_close),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            if (result is OcrResult.Success) {
                                copyTextToClipboard(
                                    context = context,
                                    label = context.getString(R.string.ocr_section_original),
                                    text = result.text,
                                    toastRes = R.string.ocr_copied_original_toast,
                                )
                            }
                        },
                        enabled = hasText,
                        modifier = Modifier.testTag("ocr_copy_original_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.ocr_action_copy_original),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }

                    Button(
                        onClick = {
                            if (!translatedText.isNullOrEmpty()) {
                                copyTextToClipboard(
                                    context = context,
                                    label = context.getString(R.string.ocr_section_translation),
                                    text = translatedText,
                                    toastRes = R.string.ocr_copied_translation_toast,
                                )
                            }
                        },
                        enabled = hasTranslation,
                        modifier = Modifier.testTag("ocr_copy_translation_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.ocr_action_copy_translation),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageModeAndPreviewSection(
    selectedMode: OcrImageMode,
    selectedScript: OcrSourceScript,
    previewBitmap: Bitmap?,
    upscaleFactor: Int,
    isReprocessing: Boolean,
    onModeSelected: (OcrImageMode) -> Unit,
    onScriptSelected: (OcrSourceScript) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.ocr_script_label),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OcrSourceScript.entries.forEach { script ->
                FilterChip(
                    selected = script == selectedScript,
                    onClick = { onScriptSelected(script) },
                    label = {
                        Text(
                            text = stringResource(script.labelRes),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    modifier = Modifier.testTag("ocr_script_${script.testTagSuffix}"),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.ocr_image_mode_label),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (isReprocessing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.ocr_reprocessing),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OcrImageMode.entries.forEach { mode ->
                FilterChip(
                    selected = mode == selectedMode,
                    onClick = { onModeSelected(mode) },
                    label = {
                        Text(
                            text = stringResource(mode.labelRes),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    modifier = Modifier.testTag("ocr_image_mode_${mode.testTagSuffix}"),
                )
            }
        }

        if (previewBitmap != null && !previewBitmap.isRecycled) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.ocr_preview_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (upscaleFactor > 1) {
                        Text(
                            text = stringResource(R.string.ocr_preview_upscale_badge, upscaleFactor),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp, max = 128.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_ocr_preview),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 116.dp)
                            .testTag("ocr_processed_preview_image"),
                    )
                }
            }
        }
    }
}

@Composable
private fun OcrStatusMessage(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    message: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun copyTextToClipboard(
    context: Context,
    label: String,
    text: String,
    toastRes: Int,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    clipboard.setPrimaryClip(clip)
    Toast.makeText(
        context,
        context.getString(toastRes),
        Toast.LENGTH_SHORT,
    ).show()
}
