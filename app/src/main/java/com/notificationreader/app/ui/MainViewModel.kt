package com.notificationreader.app.ui

import android.app.Application
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.notificationreader.app.audio.HeadphoneDetector
import com.notificationreader.app.audio.HeadphoneStatus
import com.notificationreader.app.audio.SpeechSegment
import com.notificationreader.app.audio.TtsSpeechEngine
import com.notificationreader.app.data.InstalledAppInfo
import com.notificationreader.app.data.InstalledAppsRepository
import com.notificationreader.app.data.ReaderSettings
import com.notificationreader.app.data.SettingsRepository
import com.notificationreader.app.language.SupportedLanguage
import com.notificationreader.app.service.ReaderRuntimeController
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val enabled: Boolean = true,
    val selectedPackages: Set<String> = emptySet(),
    val speechRate: Float = 1.0f,
    val hasNotificationAccess: Boolean = false,
    val isServiceConnected: Boolean = false,
    val headphoneStatus: HeadphoneStatus = HeadphoneStatus(isConnected = false),
    val languageAvailability: Map<SupportedLanguage, Boolean> =
        SupportedLanguage.entries.associateWith { false },
    val isTtsReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val lastReadSummary: String? = null,
    val searchQuery: String = "",
    val showSelectedOnly: Boolean = false,
    val showSystemApps: Boolean = false,
    val isLoadingApps: Boolean = true,
    val filteredApps: List<InstalledAppInfo> = emptyList(),
    val totalInstalledCount: Int = 0
)

private data class FilterState(
    val searchQuery: String = "",
    val showSelectedOnly: Boolean = false,
    val showSystemApps: Boolean = false
)

private data class RuntimeSnapshot(
    val hasNotificationAccess: Boolean,
    val isServiceConnected: Boolean,
    val headphoneStatus: HeadphoneStatus,
    val isSpeaking: Boolean,
    val lastReadSummary: String?
)

private data class TtsSnapshot(
    val isReady: Boolean,
    val languageAvailability: Map<SupportedLanguage, Boolean>
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsRepository = SettingsRepository(application)
    private val installedAppsRepository = InstalledAppsRepository(application)

    private val _hasNotificationAccess = MutableStateFlow(checkNotificationAccess())
    private val _languageAvailability = MutableStateFlow(
        SupportedLanguage.entries.associateWith { false }
    )
    private val _allApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val _isLoadingApps = MutableStateFlow(true)
    private val _filterState = MutableStateFlow(FilterState())

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private val testTtsEngine = TtsSpeechEngine(application) { availability ->
        _languageAvailability.value = availability
    }

    private val headphoneStatusFlow = HeadphoneDetector.observeHeadphoneStatus(application)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = HeadphoneDetector.getHeadphoneStatus(application)
        )

    private val runtimeFlow = combine(
        _hasNotificationAccess,
        ReaderRuntimeController.isServiceConnected,
        headphoneStatusFlow,
        combine(
            ReaderRuntimeController.isServiceSpeaking,
            testTtsEngine.isSpeaking
        ) { serviceSpeaking, testSpeaking -> serviceSpeaking || testSpeaking },
        ReaderRuntimeController.lastReadSummary
    ) { hasAccess, serviceConnected, headphones, speaking, lastRead ->
        RuntimeSnapshot(
            hasNotificationAccess = hasAccess,
            isServiceConnected = serviceConnected,
            headphoneStatus = headphones,
            isSpeaking = speaking,
            lastReadSummary = lastRead
        )
    }

    private val ttsFlow = combine(
        testTtsEngine.isReady,
        _languageAvailability
    ) { ready, availability ->
        TtsSnapshot(isReady = ready, languageAvailability = availability)
    }

    private val appsStateFlow = combine(
        _allApps,
        _isLoadingApps,
        _filterState
    ) { apps, loading, filter ->
        Triple(apps, loading, filter)
    }

    val uiState: StateFlow<MainUiState> = combine(
        settingsRepository.settingsFlow,
        runtimeFlow,
        ttsFlow,
        appsStateFlow
    ) { settings: ReaderSettings, runtime: RuntimeSnapshot, tts: TtsSnapshot, appsBundle ->
        val (allApps, loading, filter) = appsBundle
        val query = filter.searchQuery.trim().lowercase()

        val filtered = allApps
            .asSequence()
            .filter { app ->
                val isSelected = app.packageName in settings.selectedPackages
                if (!filter.showSystemApps && app.isSystemApp && !isSelected) {
                    return@filter false
                }
                if (filter.showSelectedOnly && !isSelected) {
                    return@filter false
                }
                if (query.isNotEmpty()) {
                    return@filter app.label.lowercase().contains(query) ||
                        app.packageName.lowercase().contains(query)
                }
                true
            }
            .sortedWith(
                compareByDescending<InstalledAppInfo> { it.packageName in settings.selectedPackages }
                    .thenBy { it.label.lowercase() }
            )
            .toList()

        MainUiState(
            enabled = settings.enabled,
            selectedPackages = settings.selectedPackages,
            speechRate = settings.speechRate,
            hasNotificationAccess = runtime.hasNotificationAccess,
            isServiceConnected = runtime.isServiceConnected,
            headphoneStatus = runtime.headphoneStatus,
            languageAvailability = tts.languageAvailability,
            isTtsReady = tts.isReady,
            isSpeaking = runtime.isSpeaking,
            lastReadSummary = runtime.lastReadSummary,
            searchQuery = filter.searchQuery,
            showSelectedOnly = filter.showSelectedOnly,
            showSystemApps = filter.showSystemApps,
            isLoadingApps = loading,
            filteredApps = filtered,
            totalInstalledCount = allApps.size
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState(
            hasNotificationAccess = _hasNotificationAccess.value,
            headphoneStatus = HeadphoneDetector.getHeadphoneStatus(application)
        )
    )

    init {
        loadApps()
        viewModelScope.launch {
            headphoneStatusFlow.collect { status ->
                if (!status.isConnected) {
                    testTtsEngine.stopAndClear()
                }
            }
        }
    }

    fun refreshPermissionAndVoices() {
        _hasNotificationAccess.value = checkNotificationAccess()
        if (testTtsEngine.isReady.value) {
            _languageAvailability.value = testTtsEngine.checkLanguageAvailability()
        }
    }

    fun loadApps() {
        viewModelScope.launch {
            _isLoadingApps.value = true
            _allApps.value = installedAppsRepository.loadInstalledApps()
            _isLoadingApps.value = false
        }
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setEnabled(enabled)
            if (!enabled) {
                stopSpeaking()
            }
        }
    }

    fun toggleApp(packageName: String) {
        viewModelScope.launch {
            settingsRepository.togglePackage(packageName)
        }
    }

    fun setSpeechRate(rate: Float) {
        viewModelScope.launch {
            settingsRepository.setSpeechRate(rate)
        }
    }

    fun updateSearchQuery(query: String) {
        _filterState.value = _filterState.value.copy(searchQuery = query)
    }

    fun setShowSelectedOnly(show: Boolean) {
        _filterState.value = _filterState.value.copy(showSelectedOnly = show)
    }

    fun setShowSystemApps(show: Boolean) {
        _filterState.value = _filterState.value.copy(showSystemApps = show)
    }

    fun testLanguage(language: SupportedLanguage) {
        val status = HeadphoneDetector.getHeadphoneStatus(getApplication())
        if (!status.isConnected) {
            _snackbarMessages.tryEmit("Підключіть навушники, щоб перевірити озвучення")
            return
        }

        val isAvailable = _languageAvailability.value[language] == true
        if (testTtsEngine.isReady.value && !isAvailable) {
            _snackbarMessages.tryEmit(
                "Голос «${language.displayNameUk}» не встановлено — завантажте його в налаштуваннях TTS"
            )
            return
        }

        testTtsEngine.stopAndClear()
        testTtsEngine.enqueue(
            segments = listOf(SpeechSegment(language.sampleText, language)),
            speechRate = uiState.value.speechRate
        )
    }

    fun stopSpeaking() {
        ReaderRuntimeController.requestStop()
        testTtsEngine.stopAndClear()
    }

    private fun checkNotificationAccess(): Boolean {
        val context = getApplication<Application>()
        return NotificationManagerCompat
            .getEnabledListenerPackages(context)
            .contains(context.packageName)
    }

    override fun onCleared() {
        testTtsEngine.shutdown()
        super.onCleared()
    }
}
