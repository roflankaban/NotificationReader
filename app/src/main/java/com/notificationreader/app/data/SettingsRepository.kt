package com.notificationreader.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.notificationreader.app.audio.TtsSpeechEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.notificationReaderDataStore by preferencesDataStore(
    name = "notification_reader_prefs"
)

data class ReaderSettings(
    val enabled: Boolean = true,
    val selectedPackages: Set<String> = emptySet(),
    val speechRate: Float = 1.0f
)

class SettingsRepository(context: Context) {
    private val dataStore = context.applicationContext.notificationReaderDataStore

    val settingsFlow: Flow<ReaderSettings> = dataStore.data.map { prefs ->
        ReaderSettings(
            enabled = prefs[KEY_ENABLED] ?: true,
            selectedPackages = prefs[KEY_SELECTED_PACKAGES] ?: emptySet(),
            speechRate = (prefs[KEY_SPEECH_RATE] ?: 1.0f)
                .coerceIn(TtsSpeechEngine.MIN_SPEECH_RATE, TtsSpeechEngine.MAX_SPEECH_RATE)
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

    companion object {
        private val KEY_ENABLED = booleanPreferencesKey("enabled")
        private val KEY_SELECTED_PACKAGES = stringSetPreferencesKey("selected_packages")
        private val KEY_SPEECH_RATE = floatPreferencesKey("speech_rate")
    }
}
