package com.jarvis.assistant.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.data.JarvisRuntimeSnapshot
import com.jarvis.assistant.data.JarvisVoice
import com.jarvis.assistant.data.WakeModelStatus
import com.jarvis.assistant.ui.theme.NeutralGray

/**
 * Strict monochrome Settings screen with EXACTLY five main settings:
 * 1. Gemini API Key (encrypted local storage)
 * 2. Voice selection (8 voices, default Kore)
 * 3. Wake word on/off (offline Vosk model)
 * 4. Black/white theme
 * 5. Phone control accessibility status
 */
@Composable
fun SettingsScreen(
    snapshot: JarvisRuntimeSnapshot,
    maskedApiKey: String,
    hasApiKey: Boolean,
    isEncryptedStorageAvailable: Boolean,
    onBack: () -> Unit,
    onSaveApiKey: (String) -> Boolean,
    onClearApiKey: () -> Unit,
    onSelectVoice: (JarvisVoice) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onDownloadWakeModel: () -> Unit,
    onToggleLightTheme: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    BackHandler { onBack() }

    val fg = MaterialTheme.colorScheme.onBackground
    val bg = MaterialTheme.colorScheme.background

    var apiKeyDraft by remember { mutableStateOf("") }
    var keyStatusMessage by remember { mutableStateOf<String?>(null) }
    var showVoicePicker by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .align(Alignment.CenterHorizontally)
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            // Header bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "SETTINGS",
                    style = MaterialTheme.typography.titleLarge,
                    color = fg
                )
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("settings_done_button")
                        .clickable(role = Role.Button, onClick = onBack)
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Text(
                        text = "DONE",
                        style = MaterialTheme.typography.labelLarge,
                        color = fg
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = fg, thickness = 1.dp)

            // 1. Gemini API Key
            SettingSection(number = "01", title = "GEMINI API KEY") {
                val statusText = when {
                    !isEncryptedStorageAvailable -> "Encrypted storage unavailable on this device"
                    hasApiKey -> "Saved securely: $maskedApiKey"
                    else -> "Not configured"
                }
                Text(
                    text = keyStatusMessage ?: statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NeutralGray
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = {
                        apiKeyDraft = it
                        keyStatusMessage = null
                    },
                    placeholder = {
                        Text(
                            text = if (hasApiKey) "Enter new key to replace" else "Paste Gemini API key",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NeutralGray
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = fg,
                        unfocusedBorderColor = NeutralGray,
                        focusedTextColor = fg,
                        unfocusedTextColor = fg,
                        cursorColor = fg
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("api_key_input")
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(
                        onClick = {
                            val trimmed = apiKeyDraft.trim()
                            if (trimmed.isEmpty()) {
                                keyStatusMessage = "Enter a valid key before saving"
                            } else if (onSaveApiKey(trimmed)) {
                                apiKeyDraft = ""
                                keyStatusMessage = "Key saved in encrypted local storage"
                            } else {
                                keyStatusMessage = "Failed to save key securely"
                            }
                        },
                        modifier = Modifier
                            .background(fg)
                            .testTag("save_api_key_button")
                    ) {
                        Text("SAVE", style = MaterialTheme.typography.labelLarge, color = bg)
                    }
                    if (hasApiKey) {
                        TextButton(
                            onClick = {
                                onClearApiKey()
                                apiKeyDraft = ""
                                keyStatusMessage = "Key cleared"
                            },
                            modifier = Modifier
                                .border(1.dp, NeutralGray)
                                .testTag("clear_api_key_button")
                        ) {
                            Text("CLEAR", style = MaterialTheme.typography.labelLarge, color = NeutralGray)
                        }
                    }
                }
            }

            HorizontalDivider(color = NeutralGray, thickness = 1.dp)

            // 2. Voice selection
            SettingSection(number = "02", title = "VOICE") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("voice_picker_toggle")
                        .clickable(role = Role.Button) { showVoicePicker = !showVoicePicker }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = snapshot.activeVoice.voiceName,
                            style = MaterialTheme.typography.bodyLarge,
                            color = fg
                        )
                        Text(
                            text = snapshot.activeVoice.styleLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = NeutralGray
                        )
                    }
                    Text(
                        text = if (showVoicePicker) "HIDE" else "CHANGE",
                        style = MaterialTheme.typography.labelLarge,
                        color = fg
                    )
                }

                if (showVoicePicker) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(modifier = Modifier.border(1.dp, NeutralGray)) {
                        JarvisVoice.entries.forEachIndexed { idx, voice ->
                            val selected = voice == snapshot.activeVoice
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (selected) fg else bg)
                                    .minimumInteractiveComponentSize()
                                    .testTag("voice_option_${voice.voiceName.lowercase()}")
                                    .clickable(role = Role.RadioButton) {
                                        onSelectVoice(voice)
                                        showVoicePicker = false
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = voice.voiceName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (selected) bg else fg
                                )
                                Text(
                                    text = voice.styleLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) bg else NeutralGray
                                )
                            }
                            if (idx < JarvisVoice.entries.lastIndex) {
                                HorizontalDivider(color = NeutralGray, thickness = 1.dp)
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = NeutralGray, thickness = 1.dp)

            // 3. Wake word on/off
            SettingSection(number = "03", title = "WAKE WORD") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(
                            text = if (snapshot.wakeWordEnabled) "Enabled" else "Off",
                            style = MaterialTheme.typography.bodyLarge,
                            color = fg
                        )
                        Text(
                            text = "Hey Jarvis, OK Jarvis, Jarvis",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NeutralGray
                        )
                    }
                    Switch(
                        checked = snapshot.wakeWordEnabled,
                        onCheckedChange = onToggleWakeWord,
                        colors = monochromeSwitchColors(fg, bg),
                        modifier = Modifier.testTag("wake_word_switch")
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = snapshot.wakeModelMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = NeutralGray
                )

                if (snapshot.wakeModelStatus == WakeModelStatus.DOWNLOADING) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { snapshot.wakeModelProgress },
                        color = fg,
                        trackColor = NeutralGray,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                } else if (snapshot.wakeModelStatus != WakeModelStatus.READY) {
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        onClick = onDownloadWakeModel,
                        modifier = Modifier
                            .border(1.dp, fg)
                            .testTag("download_wake_model_button")
                    ) {
                        Text("DOWNLOAD OFFLINE MODEL", style = MaterialTheme.typography.labelLarge, color = fg)
                    }
                }
            }

            HorizontalDivider(color = NeutralGray, thickness = 1.dp)

            // 4. Black/white theme
            SettingSection(number = "04", title = "THEME") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(
                            text = if (snapshot.isLightTheme) "White (#FFFFFF)" else "Black (#000000)",
                            style = MaterialTheme.typography.bodyLarge,
                            color = fg
                        )
                        Text(
                            text = "Strict monochrome display",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NeutralGray
                        )
                    }
                    Switch(
                        checked = snapshot.isLightTheme,
                        onCheckedChange = onToggleLightTheme,
                        colors = monochromeSwitchColors(fg, bg),
                        modifier = Modifier.testTag("theme_switch")
                    )
                }
            }

            HorizontalDivider(color = NeutralGray, thickness = 1.dp)

            // 5. Phone control accessibility status
            SettingSection(number = "05", title = "PHONE CONTROL") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("accessibility_settings_row")
                        .clickable(role = Role.Button, onClick = onOpenAccessibilitySettings)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(
                            text = if (snapshot.accessibilityEnabled) "Accessibility Enabled" else "Accessibility Disabled",
                            style = MaterialTheme.typography.bodyLarge,
                            color = fg
                        )
                        Text(
                            text = "Required for screen inspection and taps",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NeutralGray
                        )
                    }
                    Text(
                        text = if (snapshot.accessibilityEnabled) "MANAGE" else "ENABLE",
                        style = MaterialTheme.typography.labelLarge,
                        color = fg
                    )
                }
            }

            HorizontalDivider(color = NeutralGray, thickness = 1.dp)
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingSection(
    number: String,
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelMedium,
                color = NeutralGray
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun monochromeSwitchColors(
    fg: androidx.compose.ui.graphics.Color,
    bg: androidx.compose.ui.graphics.Color
) = SwitchDefaults.colors(
    checkedThumbColor = bg,
    checkedTrackColor = fg,
    checkedBorderColor = fg,
    uncheckedThumbColor = NeutralGray,
    uncheckedTrackColor = bg,
    uncheckedBorderColor = NeutralGray
)
