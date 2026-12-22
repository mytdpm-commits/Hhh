package com.jarvis.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.assistant.ui.home.HomeScreen
import com.jarvis.assistant.ui.home.JarvisViewModel
import com.jarvis.assistant.ui.settings.SettingsScreen
import com.jarvis.assistant.ui.theme.JarvisTheme

class MainActivity : ComponentActivity() {

    private val viewModel: JarvisViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
            val maskedApiKey by viewModel.maskedApiKey.collectAsStateWithLifecycle()
            val hasApiKey by viewModel.hasApiKey.collectAsStateWithLifecycle()
            val isEncryptedAvailable by viewModel.isEncryptedAvailable.collectAsStateWithLifecycle()
            val modelName by viewModel.modelName.collectAsStateWithLifecycle()

            var showSettings by rememberSaveable { mutableStateOf(false) }

            val audioPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) { result ->
                val audioGranted = result[Manifest.permission.RECORD_AUDIO] == true ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (audioGranted) {
                    viewModel.toggleLiveSession()
                }
            }

            val wakePermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    viewModel.setWakeWordEnabled(true)
                } else {
                    viewModel.setWakeWordEnabled(false)
                }
            }

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        viewModel.refreshSystemState(this@MainActivity)
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            LaunchedEffect(Unit) {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED
                ) {
                    viewModel.syncWakeService()
                }
            }

            JarvisTheme(isLightTheme = snapshot.isLightTheme) {
                if (showSettings) {
                    SettingsScreen(
                        snapshot = snapshot,
                        maskedApiKey = maskedApiKey,
                        hasApiKey = hasApiKey,
                        isEncryptedStorageAvailable = isEncryptedAvailable,
                        onBack = { showSettings = false },
                        onSaveApiKey = { viewModel.saveApiKey(it) },
                        onClearApiKey = { viewModel.clearApiKey() },
                        onSelectVoice = { viewModel.selectVoice(it) },
                        onToggleWakeWord = { enabled ->
                            if (enabled && ContextCompat.checkSelfPermission(
                                    this@MainActivity,
                                    Manifest.permission.RECORD_AUDIO
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                wakePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                viewModel.setWakeWordEnabled(enabled)
                            }
                        },
                        onDownloadWakeModel = { viewModel.downloadWakeModel() },
                        onToggleLightTheme = { viewModel.setLightTheme(it) },
                        onOpenAccessibilitySettings = {
                            viewModel.openAccessibilitySettings(this@MainActivity)
                        }
                    )
                } else {
                    HomeScreen(
                        snapshot = snapshot,
                        hasApiKey = hasApiKey,
                        modelName = modelName,
                        onOrbClick = {
                            val hasMic = ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!hasMic) {
                                val perms = buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                audioPermissionLauncher.launch(perms)
                            } else if (!hasApiKey) {
                                showSettings = true
                            } else {
                                viewModel.toggleLiveSession()
                            }
                        },
                        onOpenSettings = { showSettings = true },
                        onConfirmAction = { viewModel.confirmPendingAction() },
                        onCancelAction = { viewModel.cancelPendingAction() },
                        onUpdateModel = { viewModel.setModelName(it) },
                        onStopAll = { viewModel.stopAllServices() },
                        onClearLogs = { viewModel.clearDebugLogs() }
                    )
                }
            }
        }
    }
}
