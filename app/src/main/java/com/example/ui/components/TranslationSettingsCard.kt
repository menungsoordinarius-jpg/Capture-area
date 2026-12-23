package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.translate.GeminiErrorKind
import com.example.translate.GeminiTranslateResult
import com.example.translate.GeminiTranslator
import com.example.translate.TranslationEngineMode
import com.example.translate.TranslationPreferences
import kotlinx.coroutines.launch

private sealed class ConnectionTestUiState {
    data object Idle : ConnectionTestUiState()
    data object Testing : ConnectionTestUiState()
    data class Success(val model: String) : ConnectionTestUiState()
    data class Error(val message: String) : ConnectionTestUiState()
}

@Composable
fun TranslationSettingsCard(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preferences = remember(context) { TranslationPreferences(context) }

    var engineMode by remember { mutableStateOf(preferences.getTranslationEngineMode()) }
    var apiKey by remember { mutableStateOf(preferences.getGeminiApiKey()) }
    var modelName by remember { mutableStateOf(preferences.getGeminiModel()) }
    var showApiKey by remember { mutableStateOf(false) }
    var testState by remember { mutableStateOf<ConnectionTestUiState>(ConnectionTestUiState.Idle) }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.translate_settings_section_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        Spacer(modifier = Modifier.height(10.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(24.dp),
                ),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Translate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = engineMode == TranslationEngineMode.OFFLINE,
                            onClick = {
                                engineMode = TranslationEngineMode.OFFLINE
                                preferences.setTranslationEngineMode(TranslationEngineMode.OFFLINE)
                                testState = ConnectionTestUiState.Idle
                            },
                            label = { Text(stringResource(R.string.translate_mode_offline)) },
                            modifier = Modifier.testTag("settings_translate_mode_offline"),
                        )
                        FilterChip(
                            selected = engineMode == TranslationEngineMode.ONLINE,
                            onClick = {
                                engineMode = TranslationEngineMode.ONLINE
                                preferences.setTranslationEngineMode(TranslationEngineMode.ONLINE)
                            },
                            label = { Text(stringResource(R.string.translate_mode_online)) },
                            modifier = Modifier.testTag("settings_translate_mode_online"),
                        )
                    }
                }

                AnimatedVisibility(visible = engineMode == TranslationEngineMode.ONLINE) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { updated ->
                                apiKey = updated
                                preferences.setGeminiApiKey(updated)
                                testState = ConnectionTestUiState.Idle
                            },
                            label = { Text(stringResource(R.string.translate_api_key_label)) },
                            placeholder = { Text(stringResource(R.string.translate_api_key_placeholder)) },
                            supportingText = { Text(stringResource(R.string.translate_api_key_helper)) },
                            singleLine = true,
                            visualTransformation = if (showApiKey) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(
                                    onClick = { showApiKey = !showApiKey },
                                    modifier = Modifier.testTag("settings_toggle_api_key_visibility"),
                                ) {
                                    Icon(
                                        imageVector = if (showApiKey) {
                                            Icons.Outlined.VisibilityOff
                                        } else {
                                            Icons.Outlined.Visibility
                                        },
                                        contentDescription = stringResource(R.string.cd_toggle_api_key_visibility),
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_gemini_api_key_input"),
                        )

                        OutlinedTextField(
                            value = modelName,
                            onValueChange = { updated ->
                                modelName = updated
                                preferences.setGeminiModel(updated)
                                testState = ConnectionTestUiState.Idle
                            },
                            label = { Text(stringResource(R.string.translate_model_label)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_gemini_model_input"),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val safeModel = modelName.trim()
                                        .ifEmpty { TranslationPreferences.DEFAULT_GEMINI_MODEL }
                                    preferences.setGeminiApiKey(apiKey)
                                    preferences.setGeminiModel(safeModel)
                                    testState = ConnectionTestUiState.Testing
                                    scope.launch {
                                        val res = GeminiTranslator.testConnection(
                                            context = context,
                                            apiKey = apiKey,
                                            model = safeModel,
                                        )
                                        testState = when (res) {
                                            is GeminiTranslateResult.Success ->
                                                ConnectionTestUiState.Success(safeModel)

                                            is GeminiTranslateResult.Error -> {
                                                val msg = when (res.kind) {
                                                    GeminiErrorKind.MISSING_API_KEY ->
                                                        context.getString(R.string.translate_error_missing_api_key)

                                                    GeminiErrorKind.QUOTA_EXCEEDED ->
                                                        context.getString(R.string.translate_error_quota_429)

                                                    GeminiErrorKind.NO_INTERNET ->
                                                        context.getString(R.string.translate_error_no_internet)

                                                    GeminiErrorKind.AUTH_ERROR ->
                                                        context.getString(R.string.translate_error_auth)

                                                    GeminiErrorKind.MODEL_NOT_FOUND ->
                                                        context.getString(
                                                            R.string.translate_error_model_not_found,
                                                            safeModel,
                                                        )

                                                    GeminiErrorKind.API_ERROR ->
                                                        res.detail?.takeIf { it.isNotBlank() }
                                                            ?: context.getString(R.string.translate_error_failed)
                                                }
                                                ConnectionTestUiState.Error(msg)
                                            }
                                        }
                                    }
                                },
                                enabled = testState !is ConnectionTestUiState.Testing,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                modifier = Modifier.testTag("settings_test_gemini_connection_button"),
                            ) {
                                if (testState is ConnectionTestUiState.Testing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.translate_testing_connection))
                                } else {
                                    Text(stringResource(R.string.translate_test_connection))
                                }
                            }
                        }

                        when (val current = testState) {
                            is ConnectionTestUiState.Success -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .testTag("settings_test_connection_status"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.translate_test_success, current.model),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }

                            is ConnectionTestUiState.Error -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f))
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .testTag("settings_test_connection_status"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = current.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }

                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}
