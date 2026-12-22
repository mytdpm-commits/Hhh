package com.jarvis.assistant.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Local settings store using EncryptedSharedPreferences (AES-256-GCM / AES-256-SIV)
 * for the Gemini API key. Never logs or hardcodes API keys, and never falls back to
 * plaintext storage.
 */
@Suppress("DEPRECATION")
class JarvisPreferences(private val context: Context) {

    private val settingsPrefs: SharedPreferences =
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)

    private val securePrefs: SharedPreferences? = createEncryptedPrefs()

    private val _voiceFlow = MutableStateFlow(getVoice())
    val voiceFlow: StateFlow<JarvisVoice> = _voiceFlow.asStateFlow()

    private val _wakeWordEnabledFlow = MutableStateFlow(isWakeWordEnabled())
    val wakeWordEnabledFlow: StateFlow<Boolean> = _wakeWordEnabledFlow.asStateFlow()

    private val _isLightThemeFlow = MutableStateFlow(isLightTheme())
    val isLightThemeFlow: StateFlow<Boolean> = _isLightThemeFlow.asStateFlow()

    private val _hasApiKeyFlow = MutableStateFlow(hasApiKey())
    val hasApiKeyFlow: StateFlow<Boolean> = _hasApiKeyFlow.asStateFlow()

    private fun createEncryptedPrefs(): SharedPreferences? {
        return try {
            buildEncryptedPrefs()
        } catch (_: Exception) {
            // Attempt one recovery if keystore entry became invalid after reinstall/restore.
            try {
                context.deleteSharedPreferences(SECURE_PREFS_NAME)
                val prefsFile = File(context.filesDir.parentFile, "shared_prefs/$SECURE_PREFS_NAME.xml")
                if (prefsFile.exists()) prefsFile.delete()
                buildEncryptedPrefs()
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun buildEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            SECURE_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun isEncryptedStorageAvailable(): Boolean = securePrefs != null

    fun getApiKey(): String {
        return securePrefs?.getString(KEY_API_KEY, "")?.trim().orEmpty()
    }

    fun setApiKey(rawKey: String): Boolean {
        val prefs = securePrefs ?: return false
        val cleaned = rawKey.trim()
        prefs.edit().putString(KEY_API_KEY, cleaned).apply()
        _hasApiKeyFlow.value = cleaned.isNotEmpty()
        return true
    }

    fun clearApiKey() {
        securePrefs?.edit()?.remove(KEY_API_KEY)?.apply()
        _hasApiKeyFlow.value = false
    }

    fun hasApiKey(): Boolean = getApiKey().isNotEmpty()

    fun getMaskedApiKey(): String {
        val key = getApiKey()
        if (key.isEmpty()) return ""
        return if (key.length <= 8) {
            "*".repeat(key.length)
        } else {
            "${key.take(4)}${"*".repeat((key.length - 8).coerceIn(4, 16))}${key.takeLast(4)}"
        }
    }

    fun getVoice(): JarvisVoice {
        return JarvisVoice.fromName(settingsPrefs.getString(KEY_VOICE, JarvisVoice.DEFAULT.voiceName))
    }

    fun setVoice(voice: JarvisVoice) {
        settingsPrefs.edit().putString(KEY_VOICE, voice.voiceName).apply()
        _voiceFlow.value = voice
    }

    fun isWakeWordEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_WAKE_WORD_ENABLED, false)
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        settingsPrefs.edit().putBoolean(KEY_WAKE_WORD_ENABLED, enabled).apply()
        _wakeWordEnabledFlow.value = enabled
    }

    fun isLightTheme(): Boolean {
        return settingsPrefs.getBoolean(KEY_LIGHT_THEME, false)
    }

    fun setLightTheme(light: Boolean) {
        settingsPrefs.edit().putBoolean(KEY_LIGHT_THEME, light).apply()
        _isLightThemeFlow.value = light
    }

    fun getModelName(): String {
        return settingsPrefs.getString(KEY_MODEL_NAME, DEFAULT_LIVE_MODEL)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_LIVE_MODEL
    }

    fun setModelName(model: String) {
        val normalized = model.trim().ifEmpty { DEFAULT_LIVE_MODEL }
        settingsPrefs.edit().putString(KEY_MODEL_NAME, normalized).apply()
    }

    companion object {
        private const val SECURE_PREFS_NAME = "jarvis_secure_prefs"
        private const val SETTINGS_PREFS_NAME = "jarvis_settings"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_VOICE = "selected_voice"
        private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        private const val KEY_LIGHT_THEME = "light_theme"
        private const val KEY_MODEL_NAME = "live_model_name"
        const val DEFAULT_LIVE_MODEL = "models/gemini-live-1"
    }
}
