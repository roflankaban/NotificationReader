package com.notificationreader.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import com.notificationreader.app.audio.HeadphoneDetector
import com.notificationreader.app.audio.RemoteTtsClient
import com.notificationreader.app.audio.RemoteTtsResult
import com.notificationreader.app.audio.SpeechSegment
import com.notificationreader.app.audio.TtsSpeechEngine
import com.notificationreader.app.data.ReaderSettings
import com.notificationreader.app.data.SettingsRepository
import com.notificationreader.app.language.LanguageDetector
import com.notificationreader.app.notification.MessageDeduplicator
import com.notificationreader.app.notification.NotificationParser
import com.notificationreader.app.notification.ParsedMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

class MessageReaderNotificationService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val latestSettings = AtomicReference(ReaderSettings())
    private val messageQueue = Channel<ParsedMessage>(
        capacity = 10,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var languageDetector: LanguageDetector
    private lateinit var deduplicator: MessageDeduplicator
    private lateinit var ttsEngine: TtsSpeechEngine
    private lateinit var remoteTtsClient: RemoteTtsClient
    private var audioManager: AudioManager? = null

    private var noisyReceiverRegistered = false
    private var audioCallbackRegistered = false

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (!HeadphoneDetector.getHeadphoneStatus(this@MessageReaderNotificationService).isConnected) {
                clearPendingAndStop()
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                clearPendingAndStop()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        languageDetector = LanguageDetector()
        deduplicator = MessageDeduplicator()
        ttsEngine = TtsSpeechEngine(this)
        remoteTtsClient = RemoteTtsClient(cacheDir)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        ReaderRuntimeController.registerStopHandler { clearPendingAndStop() }

        serviceScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                latestSettings.set(settings)
                if (!settings.enabled) {
                    clearPendingAndStop()
                }
            }
        }

        serviceScope.launch {
            ttsEngine.isSpeaking.collect { speaking ->
                ReaderRuntimeController.setServiceSpeaking(speaking)
            }
        }

        serviceScope.launch {
            for (message in messageQueue) {
                processMessage(message)
            }
        }

        registerAudioGuards()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        ReaderRuntimeController.setServiceConnected(true)
        seedExistingNotifications()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        ReaderRuntimeController.setServiceConnected(false)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        deduplicator.onNotificationRemoved(key)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        val settings = latestSettings.get()

        if (notification.packageName !in settings.selectedPackages) {
            return
        }

        val extracted = NotificationParser.extractMessages(notification, packageName)
        if (extracted.isEmpty()) {
            return
        }

        // Always record messages for selected apps so MessagingStyle history items
        // received before plugging in headphones are never burst-read later.
        if (!settings.enabled || !HeadphoneDetector.getHeadphoneStatus(this).isConnected) {
            deduplicator.markAlreadySeen(extracted)
            return
        }

        val newMessages = extracted.filter { deduplicator.shouldSpeak(it) }
        for (message in newMessages) {
            messageQueue.trySend(message)
        }
    }

    override fun onDestroy() {
        unregisterAudioGuards()
        ReaderRuntimeController.registerStopHandler(null)
        ReaderRuntimeController.setServiceConnected(false)
        ReaderRuntimeController.setServiceSpeaking(false)
        messageQueue.close()
        ttsEngine.shutdown()
        languageDetector.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun processMessage(message: ParsedMessage) {
        val settings = latestSettings.get()
        if (!settings.enabled || !HeadphoneDetector.getHeadphoneStatus(this).isConnected) {
            return
        }

        val textLang = languageDetector.detect(message.text)
        val localSegments = if (message.sender.isNotBlank()) {
            val senderLang = languageDetector.detect(message.sender, fallback = textLang)
            if (senderLang == textLang) {
                listOf(SpeechSegment("${message.sender}. ${message.text}", textLang))
            } else {
                listOf(
                    SpeechSegment(message.sender, senderLang),
                    SpeechSegment(message.text, textLang)
                )
            }
        } else {
            listOf(SpeechSegment(message.text, textLang))
        }

        val useRemote = settings.remoteTts.enabled &&
            textLang.bcp47Tag in settings.remoteTts.enabledLanguageTags

        if (useRemote) {
            val spokenText = if (message.sender.isNotBlank()) {
                "${message.sender}. ${message.text}"
            } else {
                message.text
            }

            val result = remoteTtsClient.synthesize(
                text = spokenText,
                settings = settings.remoteTts,
                speechRate = settings.speechRate
            )

            val afterSettings = latestSettings.get()
            if (!afterSettings.enabled || !HeadphoneDetector.getHeadphoneStatus(this).isConnected) {
                return
            }

            when (result) {
                is RemoteTtsResult.Success -> {
                    ttsEngine.enqueueAudioClip(result.audioFile)
                    val timing = if (result.fromCache) {
                        "кеш"
                    } else {
                        String.format(Locale.US, "%.1fс", result.latencyMs / 1000.0)
                    }
                    ReaderRuntimeController.setLastRead(
                        formatSummary(message, "${textLang.shortLabel} · VoiceStudio · $timing")
                    )
                }

                is RemoteTtsResult.Failure -> {
                    ttsEngine.enqueue(localSegments, afterSettings.speechRate)
                    ReaderRuntimeController.setLastRead(
                        formatSummary(message, "${textLang.shortLabel} · TTS fallback")
                    )
                }
            }
        } else {
            val currentSettings = latestSettings.get()
            if (!currentSettings.enabled || !HeadphoneDetector.getHeadphoneStatus(this).isConnected) {
                return
            }
            ttsEngine.enqueue(localSegments, currentSettings.speechRate)
            ReaderRuntimeController.setLastRead(
                formatSummary(message, textLang.shortLabel)
            )
        }
    }

    private fun formatSummary(message: ParsedMessage, tag: String): String {
        return if (message.sender.isNotBlank()) {
            "${message.sender}: ${message.text} [$tag]"
        } else {
            "${message.text} [$tag]"
        }
    }

    private fun clearPendingAndStop() {
        while (messageQueue.tryReceive().isSuccess) {
            // Drain queued messages when stopped or headphones disconnected
        }
        ttsEngine.stopAndClear()
    }

    private fun seedExistingNotifications() {
        runCatching {
            val active = activeNotifications ?: return
            val existingMessages = active.flatMap { sbn ->
                NotificationParser.extractMessages(sbn, packageName)
            }
            if (existingMessages.isNotEmpty()) {
                deduplicator.markAlreadySeen(existingMessages)
            }
        }
    }

    private fun registerAudioGuards() {
        audioManager?.let { manager ->
            runCatching {
                manager.registerAudioDeviceCallback(
                    audioDeviceCallback,
                    Handler(Looper.getMainLooper())
                )
                audioCallbackRegistered = true
            }
        }

        runCatching {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            ContextCompat.registerReceiver(
                this,
                becomingNoisyReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterAudioGuards() {
        if (audioCallbackRegistered) {
            runCatching { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) }
            audioCallbackRegistered = false
        }
        if (noisyReceiverRegistered) {
            runCatching { unregisterReceiver(becomingNoisyReceiver) }
            noisyReceiverRegistered = false
        }
    }
}
