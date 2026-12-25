package com.notificationreader.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.notificationreader.app.audio.TtsSpeechEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.notificationReaderDataStore by preferencesDataStore(
    name = "notification_reader_prefs"
)

data class RemoteTtsSettings(
    val enabled: Boolean = false,
    val baseUrl: String = DEFAULT_BASE_URL,
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL,
    val voice: String = DEFAULT_VOICE,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    val enabledLanguageTags: Set<String> = DEFAULT_LANGUAGE_TAGS
) {
    companion object {
        const val DEFAULT_BASE_URL = "http://192.168.1.100:3900"
        const val DEFAULT_MODEL = "omnivoice"
        const val DEFAULT_VOICE = "default"
        const val DEFAULT_TIMEOUT_SECONDS = 45
        const val MIN_TIMEOUT_SECONDS = 5
        const val MAX_TIMEOUT_SECONDS = 120
        val DEFAULT_LANGUAGE_TAGS = setOf("uk", "en", "fi")
    }
}

data class ReaderSettings(
    val enabled: Boolean = true,
    val selectedPackages: Set<String> = emptySet(),
    val speechRate: Float = 1.0f,
    val remoteTts: RemoteTtsSettings = RemoteTtsSettings()
)

class SettingsRepository(context: Context) {
    private val dataStore = context.applicationContext.notificationReaderDataStore

    val settingsFlow: Flow<ReaderSettings> = dataStore.data.map { prefs ->
        ReaderSettings(
            enabled = prefs[KEY_ENABLED] ?: true,
            selectedPackages = prefs[KEY_SELECTED_PACKAGES] ?: emptySet(),
            speechRate = (prefs[KEY_SPEECH_RATE] ?: 1.0f)
                .coerceIn(TtsSpeechEngine.MIN_SPEECH_RATE, TtsSpeechEngine.MAX_SPEECH_RATE),
            remoteTts = RemoteTtsSettings(
                enabled = prefs[KEY_REMOTE_TTS_ENABLED] ?: false,
                baseUrl = prefs[KEY_REMOTE_TTS_BASE_URL] ?: RemoteTtsSettings.DEFAULT_BASE_URL,
                apiKey = prefs[KEY_REMOTE_TTS_API_KEY] ?: "",
                model = (prefs[KEY_REMOTE_TTS_MODEL] ?: RemoteTtsSettings.DEFAULT_MODEL)
                    .ifBlank { RemoteTtsSettings.DEFAULT_MODEL },
                voice = (prefs[KEY_REMOTE_TTS_VOICE] ?: RemoteTtsSettings.DEFAULT_VOICE)
                    .ifBlank { RemoteTtsSettings.DEFAULT_VOICE },
                timeoutSeconds = (prefs[KEY_REMOTE_TTS_TIMEOUT_SEC]
                    ?: RemoteTtsSettings.DEFAULT_TIMEOUT_SECONDS)
                    .coerceIn(
                        RemoteTtsSettings.MIN_TIMEOUT_SECONDS,
                        RemoteTtsSettings.MAX_TIMEOUT_SECONDS
                    ),
                enabledLanguageTags = prefs[KEY_REMOTE_TTS_LANGUAGES]
                    ?: RemoteTtsSettings.DEFAULT_LANGUAGE_TAGS
            )
        )
    }

    suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_ENABLED] = enabled
        }
    }

    suspend fun togglePackage(packageName: String) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_SELECTED_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (!current.add(packageName)) {
                current.remove(packageName)
            }
            prefs[KEY_SELECTED_PACKAGES] = current
        }
    }

    suspend fun setSpeechRate(rate: Float) {
        val coerced = rate.coerceIn(TtsSpeechEngine.MIN_SPEECH_RATE, TtsSpeechEngine.MAX_SPEECH_RATE)
        dataStore.edit { prefs ->
            prefs[KEY_SPEECH_RATE] = coerced
        }
    }

    suspend fun setRemoteTtsEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_REMOTE_TTS_ENABLED] = enabled
        }
    }

    suspend fun updateRemoteTtsConfig(
        baseUrl: String,
        apiKey: String,
        model: String,
        voice: String,
        timeoutSeconds: Int
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_REMOTE_TTS_BASE_URL] = baseUrl.trim()
            prefs[KEY_REMOTE_TTS_API_KEY] = apiKey.trim()
            prefs[KEY_REMOTE_TTS_MODEL] = model.trim().ifBlank { RemoteTtsSettings.DEFAULT_MODEL }
            prefs[KEY_REMOTE_TTS_VOICE] = voice.trim().ifBlank { RemoteTtsSettings.DEFAULT_VOICE }
            prefs[KEY_REMOTE_TTS_TIMEOUT_SEC] = timeoutSeconds.coerceIn(
                RemoteTtsSettings.MIN_TIMEOUT_SECONDS,
                RemoteTtsSettings.MAX_TIMEOUT_SECONDS
            )
        }
    }

    suspend fun toggleRemoteTtsLanguage(bcp47Tag: String) {
        dataStore.edit { prefs ->
            val current = (prefs[KEY_REMOTE_TTS_LANGUAGES]
                ?: RemoteTtsSettings.DEFAULT_LANGUAGE_TAGS).toMutableSet()
            if (!current.add(bcp47Tag)) {
                current.remove(bcp47Tag)
            }
            prefs[KEY_REMOTE_TTS_LANGUAGES] = current
        }
    }

    companion object {
        private val KEY_ENABLED = booleanPreferencesKey("enabled")
        private val KEY_SELECTED_PACKAGES = stringSetPreferencesKey("selected_packages")
        private val KEY_SPEECH_RATE = floatPreferencesKey("speech_rate")

        private val KEY_REMOTE_TTS_ENABLED = booleanPreferencesKey("remote_tts_enabled")
        private val KEY_REMOTE_TTS_BASE_URL = stringPreferencesKey("remote_tts_base_url")
        private val KEY_REMOTE_TTS_API_KEY = stringPreferencesKey("remote_tts_api_key")
        private val KEY_REMOTE_TTS_MODEL = stringPreferencesKey("remote_tts_model")
        private val KEY_REMOTE_TTS_VOICE = stringPreferencesKey("remote_tts_voice")
        private val KEY_REMOTE_TTS_TIMEOUT_SEC = intPreferencesKey("remote_tts_timeout_sec")
        private val KEY_REMOTE_TTS_LANGUAGES = stringSetPreferencesKey("remote_tts_languages")
    }
}
