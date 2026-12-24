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
import com.notificationreader.app.audio.SpeechSegment
import com.notificationreader.app.audio.TtsSpeechEngine
import com.notificationreader.app.data.ReaderSettings
import com.notificationreader.app.data.SettingsRepository
import com.notificationreader.app.language.LanguageDetector
import com.notificationreader.app.notification.MessageDeduplicator
import com.notificationreader.app.notification.NotificationParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

class MessageReaderNotificationService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val latestSettings = AtomicReference(ReaderSettings())

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var languageDetector: LanguageDetector
    private lateinit var deduplicator: MessageDeduplicator
    private lateinit var ttsEngine: TtsSpeechEngine
    private var audioManager: AudioManager? = null

    private var noisyReceiverRegistered = false
    private var audioCallbackRegistered = false

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (!HeadphoneDetector.getHeadphoneStatus(this@MessageReaderNotificationService).isConnected) {
                ttsEngine.stopAndClear()
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                ttsEngine.stopAndClear()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        languageDetector = LanguageDetector()
        deduplicator = MessageDeduplicator()
        ttsEngine = TtsSpeechEngine(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        ReaderRuntimeController.registerStopHandler { ttsEngine.stopAndClear() }

        serviceScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                latestSettings.set(settings)
                if (!settings.enabled) {
                    ttsEngine.stopAndClear()
                }
            }
        }

        serviceScope.launch {
            ttsEngine.isSpeaking.collect { speaking ->
                ReaderRuntimeController.setServiceSpeaking(speaking)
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
        if (newMessages.isEmpty()) {
            return
        }

        serviceScope.launch {
            for (message in newMessages) {
                val textLang = languageDetector.detect(message.text)
                val segments = if (message.sender.isNotBlank()) {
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

                val currentSettings = latestSettings.get()
                if (!currentSettings.enabled ||
                    !HeadphoneDetector.getHeadphoneStatus(this@MessageReaderNotificationService).isConnected
                ) {
                    return@launch
                }

                ttsEngine.enqueue(segments, currentSettings.speechRate)

                val summary = if (message.sender.isNotBlank()) {
                    "${message.sender}: ${message.text} [${textLang.shortLabel}]"
                } else {
                    "${message.text} [${textLang.shortLabel}]"
                }
                ReaderRuntimeController.setLastRead(summary)
            }
        }
    }

    override fun onDestroy() {
        unregisterAudioGuards()
        ReaderRuntimeController.registerStopHandler(null)
        ReaderRuntimeController.setServiceConnected(false)
        ReaderRuntimeController.setServiceSpeaking(false)
        ttsEngine.shutdown()
        languageDetector.close()
        serviceScope.cancel()
        super.onDestroy()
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
