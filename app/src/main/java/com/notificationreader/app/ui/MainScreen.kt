package com.notificationreader.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.notificationreader.app.R
import com.notificationreader.app.audio.HeadphoneStatus
import com.notificationreader.app.audio.RemoteVoiceProfile
import com.notificationreader.app.audio.TtsSpeechEngine
import com.notificationreader.app.data.InstalledAppInfo
import com.notificationreader.app.data.RemoteTtsSettings
import com.notificationreader.app.language.SupportedLanguage
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionAndVoices()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Озвучення сповіщень",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    if (state.isSpeaking) {
                        IconButton(onClick = viewModel::stopSpeaking) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Зупинити озвучення",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Switch(
                        checked = state.enabled,
                        onCheckedChange = viewModel::setEnabled,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "permission_status") {
                PermissionCard(
                    hasAccess = state.hasNotificationAccess,
                    isServiceConnected = state.isServiceConnected,
                    onOpenNotificationSettings = { openNotificationListenerSettings(context) },
                    onOpenAppDetails = { openAppDetailsSettings(context) }
                )
            }

            item(key = "headphone_status") {
                HeadphoneStatusCard(status = state.headphoneStatus)
            }

            item(key = "languages_and_speed") {
                LanguagesAndSpeedCard(
                    languageAvailability = state.languageAvailability,
                    isTtsReady = state.isTtsReady,
                    speechRate = state.speechRate,
                    onTestLanguage = viewModel::testLanguage,
                    onSpeechRateCommit = viewModel::setSpeechRate,
                    onInstallVoices = { openTtsInstallOrSettings(context) }
                )
            }

            item(key = "voicestudio_settings") {
                VoiceStudioCard(
                    settings = state.remoteTts,
                    isTesting = state.isTestingRemoteTts,
                    remoteVoices = state.remoteVoices,
                    isLoadingVoices = state.isLoadingRemoteVoices,
                    onEnabledChange = viewModel::setRemoteTtsEnabled,
                    onToggleLanguage = viewModel::toggleRemoteTtsLanguage,
                    onLoadVoices = viewModel::loadRemoteVoices,
                    onSave = viewModel::saveRemoteTtsConfig,
                    onTest = { baseUrl, apiKey, model, voice, timeoutSec ->
                        val testLang = SupportedLanguage.entries.firstOrNull {
                            it.bcp47Tag in state.remoteTts.enabledLanguageTags
                        } ?: SupportedLanguage.UKRAINIAN
                        viewModel.testRemoteTts(
                            baseUrl = baseUrl,
                            apiKey = apiKey,
                            model = model,
                            voice = voice,
                            timeoutSeconds = timeoutSec,
                            language = testLang
                        )
                    },
                    onClearCache = viewModel::clearRemoteTtsCache
                )
            }

            if (!state.lastReadSummary.isNullOrBlank()) {
                item(key = "last_read") {
                    LastReadCard(summary = state.lastReadSummary!!)
                }
            }

            item(key = "apps_header") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Додатки для озвучення",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = viewModel::updateSearchQuery,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Пошук додатків...") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = null
                            )
                        },
                        trailingIcon = {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                    Icon(
                                        imageVector = Icons.Filled.Clear,
                                        contentDescription = "Очистити пошук"
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.showSelectedOnly,
                            onClick = { viewModel.setShowSelectedOnly(!state.showSelectedOnly) },
                            label = { Text("Обрані (${state.selectedPackages.size})") }
                        )
                        FilterChip(
                            selected = state.showSystemApps,
                            onClick = { viewModel.setShowSystemApps(!state.showSystemApps) },
                            label = { Text("Системні") }
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        IconButton(onClick = viewModel::loadApps) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Оновити список додатків"
                            )
                        }
                    }
                }
            }

            if (state.isLoadingApps) {
                item(key = "loading_apps") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (state.filteredApps.isEmpty()) {
                item(key = "empty_apps") {
                    Text(
                        text = if (state.showSelectedOnly) {
                            "Ще не вибрано жодного додатку."
                        } else {
                            "Додатків за цим запитом не знайдено."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                    )
                }
            } else {
                items(
                    items = state.filteredApps,
                    key = { it.packageName }
                ) { app ->
                    AppRow(
                        app = app,
                        isSelected = app.packageName in state.selectedPackages,
                        onToggle = { viewModel.toggleApp(app.packageName) }
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun PermissionCard(
    hasAccess: Boolean,
    isServiceConnected: Boolean,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppDetails: () -> Unit
) {
    if (hasAccess) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = if (isServiceConnected) {
                        "Доступ до сповіщень надано · служба активна"
                    } else {
                        "Доступ до сповіщень надано"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    } else {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = "Потрібен доступ до сповіщень",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                Text(
                    text = "Щоб зачитувати повідомлення вибраних додатків, увімкніть «Озвучення сповіщень» у налаштуваннях доступу.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Text(
                        text = "На Android 13+: якщо перемикач неактивний, відкрийте «Про додаток» → ⋮ → «Дозволити обмежені налаштування».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(onClick = onOpenNotificationSettings) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Відкрити налаштування")
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        TextButton(onClick = onOpenAppDetails) {
                            Text(
                                text = "Про додаток",
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeadphoneStatusCard(status: HeadphoneStatus) {
    val containerColor = if (status.isConnected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (status.isConnected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_headphones),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (status.isConnected) {
                        "Навушники підключено"
                    } else {
                        "Навушники не підключено"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                )
                Text(
                    text = if (status.isConnected) {
                        status.deviceName ?: "Озвучення активне"
                    } else {
                        "Підключіть навушники — озвучення працює лише в навушниках"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.85f)
                )
            }
        }
    }
}

@Composable
private fun LanguagesAndSpeedCard(
    languageAvailability: Map<SupportedLanguage, Boolean>,
    isTtsReady: Boolean,
    speechRate: Float,
    onTestLanguage: (SupportedLanguage) -> Unit,
    onSpeechRateCommit: (Float) -> Unit,
    onInstallVoices: () -> Unit
) {
    var sliderValue by remember(speechRate) { mutableFloatStateOf(speechRate) }
    val hasMissingVoice = isTtsReady && languageAvailability.values.any { !it }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Мови озвучення (автовизначення)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SupportedLanguage.entries.forEach { lang ->
                    val available = languageAvailability[lang] == true
                    OutlinedButton(
                        onClick = { onTestLanguage(lang) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = if (available || !isTtsReady) {
                                Icons.Filled.PlayArrow
                            } else {
                                Icons.Filled.Warning
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (available || !isTtsReady) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isTtsReady) {
                                "${lang.shortLabel} ${if (available) "✓" else "!"}"
                            } else {
                                lang.shortLabel
                            },
                            maxLines = 1,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            if (hasMissingVoice) {
                TextButton(
                    onClick = onInstallVoices,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                ) {
                    Text("Завантажити голоси TTS")
                }
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Швидкість мовлення",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = String.format(Locale.US, "%.2fx", sliderValue),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
                Slider(
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    onValueChangeFinished = { onSpeechRateCommit(sliderValue) },
                    valueRange = TtsSpeechEngine.MIN_SPEECH_RATE..TtsSpeechEngine.MAX_SPEECH_RATE
                )
            }
        }
    }
}

@Composable
private fun VoiceStudioCard(
    settings: RemoteTtsSettings,
    isTesting: Boolean,
    remoteVoices: List<RemoteVoiceProfile>,
    isLoadingVoices: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onToggleLanguage: (String) -> Unit,
    onLoadVoices: (baseUrl: String, apiKey: String) -> Unit,
    onSave: (baseUrl: String, apiKey: String, model: String, voice: String, timeoutSec: Int) -> Unit,
    onTest: (baseUrl: String, apiKey: String, model: String, voice: String, timeoutSec: Int) -> Unit,
    onClearCache: () -> Unit
) {
    var expanded by remember { mutableStateOf(settings.enabled) }
    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var apiKey by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var model by remember(settings.model) { mutableStateOf(settings.model) }
    var voice by remember(settings.voice) { mutableStateOf(settings.voice) }
    var timeoutValue by remember(settings.timeoutSeconds) {
        mutableFloatStateOf(settings.timeoutSeconds.toFloat())
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "VoiceStudio на ПК (власний голос)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (settings.enabled) {
                            settings.baseUrl.ifBlank { "Вкажіть URL сервера" }
                        } else {
                            "Вимкнено · працює системний Android TTS"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) {
                        Icons.Filled.KeyboardArrowUp
                    } else {
                        Icons.Filled.KeyboardArrowDown
                    },
                    contentDescription = if (expanded) "Згорнути" else "Розгорнути",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = { enabled ->
                        onEnabledChange(enabled)
                        if (enabled) {
                            expanded = true
                        }
                    }
                )
            }

            if (expanded) {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("URL сервера (LAN або Tailscale)") },
                    placeholder = { Text("http://192.168.1.50:3900") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Модель") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp)
                    )
                    OutlinedTextField(
                        value = voice,
                        onValueChange = { voice = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Голос (Voice ID)") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp)
                    )
                }

                OutlinedButton(
                    enabled = !isLoadingVoices,
                    onClick = { onLoadVoices(baseUrl, apiKey) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isLoadingVoices) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Завантажити голоси з VoiceStudio")
                }

                if (remoteVoices.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        remoteVoices.forEach { profile ->
                            val isSelected = voice.equals(profile.voiceId, ignoreCase = true) ||
                                voice.equals(profile.name, ignoreCase = true)
                            val label = if (!profile.language.isNullOrBlank()) {
                                "${profile.name} (${profile.language})"
                            } else {
                                profile.name
                            }
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    voice = profile.voiceId
                                    val snappedTimeout = (timeoutValue / 5f).roundToInt() * 5
                                    onSave(baseUrl, apiKey, model, profile.voiceId, snappedTimeout)
                                },
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API ключ (необов'язково)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(10.dp)
                )

                val snappedTimeoutSeconds = ((timeoutValue / 5f).roundToInt() * 5)
                    .coerceIn(
                        RemoteTtsSettings.MIN_TIMEOUT_SECONDS,
                        RemoteTtsSettings.MAX_TIMEOUT_SECONDS
                    )

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Таймаут генерації",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "$snappedTimeoutSeconds с",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Slider(
                        value = timeoutValue,
                        onValueChange = { timeoutValue = it },
                        steps = 22,
                        valueRange = RemoteTtsSettings.MIN_TIMEOUT_SECONDS.toFloat()..
                            RemoteTtsSettings.MAX_TIMEOUT_SECONDS.toFloat()
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Мови для VoiceStudio",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SupportedLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = lang.bcp47Tag in settings.enabledLanguageTags,
                                onClick = { onToggleLanguage(lang.bcp47Tag) },
                                label = { Text(lang.shortLabel) }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            onSave(baseUrl, apiKey, model, voice, snappedTimeoutSeconds)
                        }
                    ) {
                        Text("Зберегти")
                    }
                    OutlinedButton(
                        enabled = !isTesting,
                        onClick = {
                            onTest(baseUrl, apiKey, model, voice, snappedTimeoutSeconds)
                        }
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text("Тест")
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onClearCache) {
                        Text("Очистити кеш")
                    }
                }

                Text(
                    text = "Якщо ПК вимкнений або не встиг за таймаут — автоматично спрацює системний TTS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LastReadCard(summary: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "Останнє озвучене",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AppRow(
    app: InstalledAppInfo,
    isSelected: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (app.icon != null) {
            Image(
                bitmap = app.icon,
                contentDescription = app.label,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = app.label.firstOrNull()?.uppercase() ?: "?",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Checkbox(
            checked = isSelected,
            onCheckedChange = { onToggle() }
        )
    }
}

private fun openNotificationListenerSettings(context: Context) {
    val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    runCatching { context.startActivity(intent) }
}

private fun openAppDetailsSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }
    runCatching { context.startActivity(intent) }
}

private fun openTtsInstallOrSettings(context: Context) {
    val installIntent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
    if (runCatching { context.startActivity(installIntent) }.isSuccess) {
        return
    }
    val ttsSettingsIntent = Intent("com.android.settings.TTS_SETTINGS")
    if (runCatching { context.startActivity(ttsSettingsIntent) }.isSuccess) {
        return
    }
    runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
}
