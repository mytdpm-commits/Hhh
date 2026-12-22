package com.jarvis.assistant.ui.home

import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.JarvisRuntimeSnapshot
import com.jarvis.assistant.data.JarvisStateBus
import com.jarvis.assistant.data.JarvisVoice
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.service.JarvisService
import com.jarvis.assistant.wake.VoskModelManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = JarvisPreferences(application)
    private val modelManager = VoskModelManager(application)

    val snapshot: StateFlow<JarvisRuntimeSnapshot> = JarvisStateBus.snapshot

    private val _maskedApiKey = MutableStateFlow(prefs.getMaskedApiKey())
    val maskedApiKey: StateFlow<String> = _maskedApiKey.asStateFlow()

    private val _hasApiKey = MutableStateFlow(prefs.hasApiKey())
    val hasApiKey: StateFlow<Boolean> = _hasApiKey.asStateFlow()

    private val _isEncryptedAvailable = MutableStateFlow(prefs.isEncryptedStorageAvailable())
    val isEncryptedAvailable: StateFlow<Boolean> = _isEncryptedAvailable.asStateFlow()

    private val _modelName = MutableStateFlow(prefs.getModelName())
    val modelName: StateFlow<String> = _modelName.asStateFlow()

    init {
        modelManager.syncStatus()
        JarvisStateBus.update {
            it.copy(
                activeVoice = prefs.getVoice(),
                wakeWordEnabled = prefs.isWakeWordEnabled(),
                isLightTheme = prefs.isLightTheme(),
                accessibilityEnabled = JarvisAccessibilityService.isServiceEnabled(application)
            )
        }
        viewModelScope.launch {
            modelManager.unpackBundledIfPresent()
        }
    }

    fun refreshSystemState(context: Context) {
        val enabled = JarvisAccessibilityService.isServiceEnabled(context)
        JarvisStateBus.update { it.copy(accessibilityEnabled = enabled) }
        _maskedApiKey.value = prefs.getMaskedApiKey()
        _hasApiKey.value = prefs.hasApiKey()
        modelManager.syncStatus()
    }

    fun saveApiKey(rawKey: String): Boolean {
        val ok = prefs.setApiKey(rawKey)
        _maskedApiKey.value = prefs.getMaskedApiKey()
        _hasApiKey.value = prefs.hasApiKey()
        if (ok && prefs.hasApiKey()) {
            JarvisStateBus.log("KEY", "Gemini API key saved to encrypted storage")
        }
        return ok
    }

    fun clearApiKey() {
        prefs.clearApiKey()
        _maskedApiKey.value = ""
        _hasApiKey.value = false
        JarvisStateBus.log("KEY", "Gemini API key cleared")
    }

    fun selectVoice(voice: JarvisVoice) {
        prefs.setVoice(voice)
        JarvisStateBus.update { it.copy(activeVoice = voice) }
        JarvisService.dispatch(getApplication(), JarvisService.ACTION_SWITCH_VOICE, voice.voiceName)
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.setWakeWordEnabled(enabled)
        JarvisStateBus.update { it.copy(wakeWordEnabled = enabled) }
        JarvisService.dispatch(getApplication(), JarvisService.ACTION_SYNC_WAKE)
    }

    fun downloadWakeModel() {
        viewModelScope.launch {
            val ok = modelManager.downloadModel()
            if (ok && prefs.isWakeWordEnabled()) {
                JarvisService.dispatch(getApplication(), JarvisService.ACTION_SYNC_WAKE)
            }
        }
    }

    fun setLightTheme(light: Boolean) {
        prefs.setLightTheme(light)
        JarvisStateBus.update { it.copy(isLightTheme = light) }
    }

    fun setModelName(model: String) {
        prefs.setModelName(model)
        _modelName.value = prefs.getModelName()
        JarvisStateBus.log("LIVE", "Model set to ${prefs.getModelName()}")
    }

    fun toggleLiveSession() {
        JarvisService.dispatch(getApplication(), JarvisService.ACTION_TOGGLE_SESSION)
    }

    fun syncWakeService() {
        if (prefs.isWakeWordEnabled()) {
            JarvisService.dispatch(getApplication(), JarvisService.ACTION_SYNC_WAKE)
        }
    }

    fun stopAllServices() {
        JarvisService.dispatch(getApplication(), JarvisService.ACTION_STOP_ALL)
    }

    fun confirmPendingAction() {
        JarvisService.dispatch(getApplication(), JarvisService.ACTION_CONFIRM_TOOL)
    }

    fun cancelPendingAction() {
        JarvisService.dispatch(getApplication(), JarvisService.ACTION_CANCEL_TOOL)
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun clearDebugLogs() {
        JarvisStateBus.clearLogs()
    }
}
