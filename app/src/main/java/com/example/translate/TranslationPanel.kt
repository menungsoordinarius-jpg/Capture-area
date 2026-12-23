package com.example.translate

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.Roboto

/**
 * Panel terpisah di bawah teks asli yang berisi pemilih bahasa sumber/tujuan,
 * indikator unduh model / terjemahan, serta kotak teks hasil terjemahan yang
 * dapat digulir horizontal/vertikal dan diseleksi sebagian.
 */
@Composable
fun TranslationPanel(
    engineMode: TranslationEngineMode,
    sourceCode: String,
    targetCode: String,
    state: TranslationUiState,
    maxTextHeight: Dp,
    onEngineModeSelected: (TranslationEngineMode) -> Unit,
    onSourceSelected: (String) -> Unit,
    onTargetSelected: (String) -> Unit,
    onSwapLanguages: () -> Unit,
    onRetry: () -> Unit,
    onCopyError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sourceOptions = remember(engineMode) { TranslationLanguageCatalog.sourceLanguagesFor(engineMode) }
    val targetOptions = remember(engineMode) { TranslationLanguageCatalog.targetLanguagesFor(engineMode) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header label + badge bahasa terdeteksi
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.ocr_section_translation),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (state is TranslationUiState.Success && state.wasAutoDetected) {
                Text(
                    text = stringResource(
                        R.string.translate_detected_badge,
                        TranslationLanguageCatalog.labelFor(state.resolvedSourceCode),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Pilihan mesin terjemahan ringkas: Offline (ML Kit) / Online (Gemini)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = engineMode == TranslationEngineMode.OFFLINE,
                onClick = { onEngineModeSelected(TranslationEngineMode.OFFLINE) },
                label = {
                    Text(
                        text = stringResource(R.string.translate_mode_offline_short),
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
                modifier = Modifier.testTag("translate_engine_offline_chip"),
            )
            FilterChip(
                selected = engineMode == TranslationEngineMode.ONLINE,
                onClick = { onEngineModeSelected(TranslationEngineMode.ONLINE) },
                label = {
                    Text(
                        text = stringResource(R.string.translate_mode_online_short),
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
                modifier = Modifier.testTag("translate_engine_online_chip"),
            )
        }

        // Pemilih bahasa sumber -> tukar -> bahasa tujuan
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LanguageDropdownChip(
                labelPrefix = stringResource(R.string.translate_source_label),
                selectedCode = sourceCode,
                options = sourceOptions,
                onSelected = onSourceSelected,
                testTag = "translate_source_selector",
                modifier = Modifier.weight(1f),
            )

            IconButton(
                onClick = onSwapLanguages,
                enabled = sourceCode != TranslationLanguageCatalog.AUTO_DETECT_CODE,
                modifier = Modifier.testTag("translate_swap_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = stringResource(R.string.cd_swap_languages),
                    modifier = Modifier.size(20.dp),
                )
            }

            LanguageDropdownChip(
                labelPrefix = stringResource(R.string.translate_target_label),
                selectedCode = targetCode,
                options = targetOptions,
                onSelected = onTargetSelected,
                testTag = "translate_target_selector",
                modifier = Modifier.weight(1f),
            )
        }

        // Konten hasil terjemahan / status proses / pesan error
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp, max = maxTextHeight)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                    shape = RoundedCornerShape(16.dp),
                ),
        ) {
            when (state) {
                TranslationUiState.Idle -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.translate_status_detecting),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                TranslationUiState.DetectingLanguage -> {
                    TranslationProgressBox(
                        message = stringResource(R.string.translate_status_detecting),
                    )
                }

                is TranslationUiState.DownloadingModel -> {
                    TranslationProgressBox(
                        message = stringResource(
                            R.string.translate_status_downloading,
                            state.languageLabel,
                        ),
                    )
                }

                is TranslationUiState.Translating -> {
                    val translatingRes = if (engineMode == TranslationEngineMode.ONLINE) {
                        R.string.translate_status_online
                    } else {
                        R.string.translate_status_translating
                    }
                    TranslationProgressBox(
                        message = stringResource(translatingRes),
                    )
                }

                is TranslationUiState.Success -> {
                    val vScroll = rememberScrollState()
                    val hScroll = rememberScrollState()

                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (!state.fallbackNote.isNullOrBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = state.fallbackNote,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.testTag("translation_fallback_note"),
                                )
                            }
                        }

                        if (state.sameLanguageFallback) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.translate_same_language_note),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        SelectionContainer {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(vScroll)
                                    .horizontalScroll(hScroll)
                                    .padding(14.dp),
                            ) {
                                Text(
                                    text = state.translatedText,
                                    style = TextStyle(
                                        fontFamily = Roboto,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = 13.5.sp,
                                        lineHeight = 20.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    softWrap = false,
                                    modifier = Modifier.testTag("translation_result_text"),
                                )
                            }
                        }
                    }
                }

                is TranslationUiState.DetectionFailed -> {
                    val msg = if (state.unsupportedLanguageName != null) {
                        stringResource(
                            R.string.translate_error_unsupported,
                            state.unsupportedLanguageName,
                        )
                    } else {
                        stringResource(R.string.translate_error_detect_failed)
                    }
                    TranslationMessageBox(
                        message = msg,
                        showRetry = false,
                        onRetry = onRetry,
                    )
                }

                is TranslationUiState.DownloadFailed -> {
                    val errorDetail = state.message?.takeIf { it.isNotBlank() }
                    TranslationMessageBox(
                        message = stringResource(R.string.translate_error_download_failed),
                        detailMessage = errorDetail,
                        showRetry = true,
                        onRetry = onRetry,
                        onCopyError = {
                            onCopyError(errorDetail ?: "")
                        },
                    )
                }

                is TranslationUiState.Failed -> {
                    val errorMsg = state.message?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.translate_error_failed)
                    TranslationMessageBox(
                        message = errorMsg,
                        showRetry = true,
                        onRetry = onRetry,
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguageDropdownChip(
    labelPrefix: String,
    selectedCode: String,
    options: List<LanguageOption>,
    onSelected: (String) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(12.dp),
                )
                .testTag(testTag),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = labelPrefix,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = TranslationLanguageCatalog.labelFor(selectedCode),
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 12.5.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 300.dp),
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option.labelId,
                            fontWeight = if (option.code == selectedCode) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelected(option.code)
                    },
                )
            }
        }
    }
}

@Composable
private fun TranslationProgressBox(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.5.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranslationMessageBox(
    message: String,
    showRetry: Boolean,
    onRetry: () -> Unit,
    detailMessage: String? = null,
    onCopyError: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false),
            )
        }

        if (!detailMessage.isNullOrBlank()) {
            val detailVScroll = rememberScrollState()
            val detailHScroll = rememberScrollState()
            SelectionContainer {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 100.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(10.dp),
                        )
                        .verticalScroll(detailVScroll)
                        .horizontalScroll(detailHScroll)
                        .padding(10.dp),
                ) {
                    Text(
                        text = detailMessage,
                        style = TextStyle(
                            fontFamily = JetBrainsMono,
                            fontWeight = FontWeight.Normal,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        softWrap = false,
                        modifier = Modifier.testTag("translate_error_detail_text"),
                    )
                }
            }
        }

        if (showRetry || onCopyError != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (onCopyError != null) {
                    TextButton(
                        onClick = onCopyError,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("translate_copy_error_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.translate_action_copy_error))
                    }
                }

                if (showRetry) {
                    TextButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("translate_retry_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.translate_retry))
                    }
                }
            }
        }
    }
}
