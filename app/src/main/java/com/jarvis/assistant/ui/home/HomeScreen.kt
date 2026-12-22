package com.jarvis.assistant.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.data.AssistantState
import com.jarvis.assistant.data.JarvisRuntimeSnapshot
import com.jarvis.assistant.ui.orb.FibonacciOrb
import com.jarvis.assistant.ui.theme.NeutralGray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Minimalist strict monochrome Home screen:
 * - Centered animated 700-dot Fibonacci 3D orb
 * - Crisp status text directly below orb
 * - "Settings" link at top-right
 * - Hidden developer debug controls unlocked by 5 rapid taps on "JARVIS"
 */
@Composable
fun HomeScreen(
    snapshot: JarvisRuntimeSnapshot,
    hasApiKey: Boolean,
    modelName: String,
    onOrbClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onConfirmAction: () -> Unit,
    onCancelAction: () -> Unit,
    onUpdateModel: (String) -> Unit,
    onStopAll: () -> Unit,
    onClearLogs: () -> Unit
) {
    var debugVisible by remember { mutableStateOf(false) }
    var tapCount by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableLongStateOf(0L) }

    if (debugVisible) {
        BackHandler { debugVisible = false }
    }

    val fg = MaterialTheme.colorScheme.onBackground
    val bg = MaterialTheme.colorScheme.background

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // Minimal top row: quiet JARVIS wordmark (5 taps unlocks hidden debug panel) + Settings link.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            val now = System.currentTimeMillis()
                            if (now - lastTapMs > 1200L) {
                                tapCount = 1
                            } else {
                                tapCount += 1
                            }
                            lastTapMs = now
                            if (tapCount >= 5) {
                                debugVisible = !debugVisible
                                tapCount = 0
                            }
                        }
                    )
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "JARVIS",
                    style = MaterialTheme.typography.labelLarge,
                    color = NeutralGray
                )
            }

            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("settings_link")
                    .clickable(
                        role = Role.Button,
                        onClick = onOpenSettings
                    )
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Text(
                    text = "SETTINGS",
                    style = MaterialTheme.typography.labelLarge,
                    color = fg
                )
            }
        }

        // Centered Fibonacci 3D orb + status readout below.
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            FibonacciOrb(
                state = snapshot.state,
                inputLevel = snapshot.inputLevel,
                outputLevel = snapshot.outputLevel,
                isLightTheme = snapshot.isLightTheme,
                onClick = onOrbClick,
                modifier = Modifier.fillMaxWidth(0.84f)
            )

            Spacer(modifier = Modifier.height(28.dp))

            val primaryStatus = when {
                snapshot.state == AssistantState.IDLE && !hasApiKey ->
                    "Add API key in Settings"
                else -> snapshot.statusDetail
            }

            Text(
                text = primaryStatus,
                style = MaterialTheme.typography.titleMedium,
                color = if (snapshot.state == AssistantState.ERROR) fg else fg,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("status_text")
            )

            Spacer(modifier = Modifier.height(8.dp))

            val secondaryStatus = when {
                snapshot.state == AssistantState.ERROR && !snapshot.errorMessage.isNullOrBlank() ->
                    "Tap orb to retry"
                snapshot.isSessionActive ->
                    "${snapshot.activeVoice.voiceName.uppercase(Locale.US)}  /  LIVE"
                snapshot.wakeWordEnabled ->
                    "${snapshot.activeVoice.voiceName.uppercase(Locale.US)}  /  WAKE ${if (snapshot.state == AssistantState.WAKE_LISTENING) "ON" else "IDLE"}"
                else ->
                    snapshot.activeVoice.voiceName.uppercase(Locale.US)
            }

            Text(
                text = secondaryStatus,
                style = MaterialTheme.typography.labelMedium,
                color = NeutralGray,
                textAlign = TextAlign.Center
            )

            // Explicit confirmation gate for sensitive actions (never hidden, strict monochrome).
            val pending = snapshot.pendingConfirmation
            if (pending != null) {
                Spacer(modifier = Modifier.height(28.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, fg)
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = pending.targetDescription.uppercase(Locale.US),
                        style = MaterialTheme.typography.labelLarge,
                        color = fg,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = pending.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NeutralGray,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TextButton(
                            onClick = onCancelAction,
                            modifier = Modifier
                                .weight(1f)
                                .border(1.dp, NeutralGray)
                                .testTag("cancel_action_button")
                        ) {
                            Text("CANCEL", style = MaterialTheme.typography.labelLarge, color = NeutralGray)
                        }
                        TextButton(
                            onClick = onConfirmAction,
                            modifier = Modifier
                                .weight(1f)
                                .background(fg)
                                .testTag("confirm_action_button")
                        ) {
                            Text("CONFIRM", style = MaterialTheme.typography.labelLarge, color = bg)
                        }
                    }
                }
            }
        }

        // Hidden developer debug panel (revealed only by 5 rapid taps on "JARVIS").
        if (debugVisible) {
            DeveloperDebugOverlay(
                snapshot = snapshot,
                modelName = modelName,
                onUpdateModel = onUpdateModel,
                onStopAll = onStopAll,
                onClearLogs = onClearLogs,
                onClose = { debugVisible = false },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

@Composable
private fun DeveloperDebugOverlay(
    snapshot: JarvisRuntimeSnapshot,
    modelName: String,
    onUpdateModel: (String) -> Unit,
    onStopAll: () -> Unit,
    onClearLogs: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fg = MaterialTheme.colorScheme.onBackground
    val bg = MaterialTheme.colorScheme.background
    var draftModel by remember(modelName) { mutableStateOf(modelName) }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 600.dp)
            .background(bg)
            .border(1.dp, fg)
            .padding(16.dp)
            .testTag("debug_panel")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("DEVELOPER DEBUG", style = MaterialTheme.typography.labelLarge, color = fg)
            TextButton(onClick = onClose, modifier = Modifier.testTag("close_debug_button")) {
                Text("CLOSE", style = MaterialTheme.typography.labelLarge, color = NeutralGray)
            }
        }

        HorizontalDivider(color = NeutralGray, thickness = 1.dp)
        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "STATE=${snapshot.state}  MIC=${snapshot.micOwner}  WS=${if (snapshot.isConnected) "UP" else "DOWN"}  A11Y=${if (snapshot.accessibilityEnabled) "ON" else "OFF"}",
            style = MaterialTheme.typography.labelSmall,
            color = fg
        )
        Text(
            text = "WAKE=${snapshot.wakeModelStatus}  IN=${"%.2f".format(snapshot.inputLevel)}  OUT=${"%.2f".format(snapshot.outputLevel)}  TOOL=${snapshot.lastToolName ?: "-"}",
            style = MaterialTheme.typography.labelSmall,
            color = NeutralGray
        )

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draftModel,
                onValueChange = { draftModel = it },
                label = { Text("Live model", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = fg,
                    unfocusedBorderColor = NeutralGray,
                    focusedTextColor = fg,
                    unfocusedTextColor = fg,
                    cursorColor = fg,
                    focusedLabelColor = fg,
                    unfocusedLabelColor = NeutralGray
                ),
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { onUpdateModel(draftModel) }) {
                Text("SET", style = MaterialTheme.typography.labelLarge, color = fg)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = onStopAll, modifier = Modifier.border(1.dp, NeutralGray)) {
                Text("STOP SERVICE", style = MaterialTheme.typography.labelSmall, color = fg)
            }
            TextButton(onClick = onClearLogs, modifier = Modifier.border(1.dp, NeutralGray)) {
                Text("CLEAR LOGS", style = MaterialTheme.typography.labelSmall, color = NeutralGray)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = NeutralGray, thickness = 1.dp)
        Spacer(modifier = Modifier.height(6.dp))

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
        ) {
            items(snapshot.debugLogs.asReversed()) { entry ->
                Text(
                    text = "${timeFormat.format(Date(entry.timestampMs))} [${entry.tag}] ${entry.message}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeutralGray,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }
    }
}
