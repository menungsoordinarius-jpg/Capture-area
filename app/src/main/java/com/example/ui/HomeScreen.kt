package com.example.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.service.CaptureSessionBridge
import com.example.tile.CaptureTileService
import com.example.ui.components.HeroBannerCard
import com.example.ui.components.QualityPrivacyCard
import com.example.ui.components.ServiceStatusCard
import com.example.ui.components.TileGuideSection
import com.example.ui.components.TranslationSettingsCard

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val isConnectedFlow by CaptureSessionBridge.isServiceConnected.collectAsStateWithLifecycle()
    var isSettingEnabled by remember {
        mutableStateOf(CaptureSessionBridge.isServiceEnabled(context))
    }

    // Perbarui status otomatis setiap kali pengguna kembali dari Pengaturan Aksesibilitas
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isSettingEnabled = CaptureSessionBridge.isServiceEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isServiceActive = isConnectedFlow || isSettingEnabled
    val canAddTileDirectly = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                HeroBannerCard()

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.status_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    ServiceStatusCard(
                        isServiceEnabled = isServiceActive,
                        onOpenAccessibilitySettings = {
                            openAccessibilitySettings(context)
                        },
                        onCaptureNowClick = {
                            val started = CaptureSessionBridge.requestCapture(
                                dismissShadeFirst = false,
                            )
                            if (!started) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.toast_service_inactive),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }

                TileGuideSection(
                    canRequestAddTileDirectly = canAddTileDirectly,
                    onRequestAddTile = {
                        requestAddQuickSettingsTile(context)
                    },
                )

                TranslationSettingsCard()

                QualityPrivacyCard()

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

private fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

private fun requestAddQuickSettingsTile(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

    val statusBarManager = context.getSystemService(StatusBarManager::class.java) ?: return
    val tileComponent = ComponentName(context, CaptureTileService::class.java)
    val tileLabel = context.getString(R.string.qs_tile_label)
    val tileIcon = Icon.createWithResource(context, R.drawable.ic_qs_capture_tile)

    statusBarManager.requestAddTileService(
        tileComponent,
        tileLabel,
        tileIcon,
        context.mainExecutor,
    ) { resultCode ->
        val messageRes = when (resultCode) {
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> R.string.tile_added_msg
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.tile_already_added_msg
            else -> R.string.tile_add_dismissed_msg
        }
        Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_SHORT).show()
    }
}
