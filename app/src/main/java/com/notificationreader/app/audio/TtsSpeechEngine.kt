package com.notificationreader.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.notificationreader.app.language.SupportedLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

data class SpeechSegment(
    val text: String,
    val language: SupportedLanguage
)

class TtsSpeechEngine(
    context: Context,
    private val onLanguagesReady: ((Map<SupportedLanguage, Boolean>) -> Unit)? = null
) {
    private enum class InitState {
        UNINITIALIZED,
        INITIALIZING,
        READY,
        ERROR
    }

    private data class QueuedUtterance(
        val segment: SpeechSegment,
        val speechRate: Float
    )

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val lock = Any()
    private val queue = ArrayDeque<QueuedUtterance>()
    private var initState = InitState.UNINITIALIZED
    private var tts: TextToSpeech? = null
    private var currentUtteranceId: String? = null
    private var hasAudioFocus = false
    private var watchdogJob: Job? = null
    private var isShutDown = false

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val audioFocusRequest: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(audioAttributes)
            .setOnAudioFocusChangeListener { focusChange ->
                if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                    stopAndClear()
                }
            }
            .build()

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            // Already marked speaking when starting utterance
        }

        override fun onDone(utteranceId: String?) {
            mainHandler.post { onUtteranceFinished(utteranceId) }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            mainHandler.post { onUtteranceFinished(utteranceId) }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            mainHandler.post { onUtteranceFinished(utteranceId) }
        }
    }

    init {
        initializeTts()
    }

    fun enqueue(segments: List<SpeechSegment>, speechRate: Float) {
        val validSegments = segments.filter { it.text.isNotBlank() }
        if (validSegments.isEmpty()) return

        if (!HeadphoneDetector.getHeadphoneStatus(appContext).isConnected) {
            stopAndClear()
            return
        }

        val coercedRate = speechRate.coerceIn(MIN_SPEECH_RATE, MAX_SPEECH_RATE)
        var shouldStart = false
        var shouldInit = false

        synchronized(lock) {
            if (isShutDown) return
            for (segment in validSegments) {
                if (queue.size >= MAX_QUEUE_SIZE) {
                    queue.removeFirst()
                }
                queue.addLast(QueuedUtterance(segment, coercedRate))
            }
            if (initState == InitState.READY && currentUtteranceId == null) {
                shouldStart = true
            } else if (initState == InitState.UNINITIALIZED || initState == InitState.ERROR) {
                shouldInit = true
            }
        }

        if (shouldInit) {
            initializeTts()
        } else if (shouldStart) {
            mainHandler.post { speakNext() }
        }
    }

    fun stopAndClear() {
        val ttsRef: TextToSpeech?
        synchronized(lock) {
            queue.clear()
            currentUtteranceId = null
            watchdogJob?.cancel()
            watchdogJob = null
            ttsRef = tts
        }
        _isSpeaking.value = false
        runCatching { ttsRef?.stop() }
        abandonAudioFocusIfNeeded()
    }

    fun checkLanguageAvailability(): Map<SupportedLanguage, Boolean> {
        val ttsRef = synchronized(lock) {
            if (initState == InitState.READY) tts else null
        } ?: return SupportedLanguage.entries.associateWith { false }

        return SupportedLanguage.entries.associateWith { language ->
            runCatching {
                val status = ttsRef.isLanguageAvailable(language.locale)
                status >= TextToSpeech.LANG_AVAILABLE
            }.getOrDefault(false)
        }
    }

    fun shutdown() {
        val ttsRef: TextToSpeech?
        synchronized(lock) {
            if (isShutDown) return
            isShutDown = true
            queue.clear()
            currentUtteranceId = null
            watchdogJob?.cancel()
            watchdogJob = null
            ttsRef = tts
            tts = null
            initState = InitState.UNINITIALIZED
        }
        _isSpeaking.value = false
        _isReady.value = false
        abandonAudioFocusIfNeeded()
        runCatching {
            ttsRef?.stop()
            ttsRef?.shutdown()
        }
        engineScope.cancel()
    }

    private fun initializeTts() {
        mainHandler.post {
            synchronized(lock) {
                if (isShutDown || initState == InitState.INITIALIZING || initState == InitState.READY) {
                    return@post
                }
                initState = InitState.INITIALIZING
            }

            runCatching {
                tts?.shutdown()
            }

            val instance = TextToSpeech(appContext) { status ->
                mainHandler.post {
                    val isOk = status == TextToSpeech.SUCCESS
                    val shouldSpeakNow: Boolean
                    synchronized(lock) {
                        if (isShutDown) return@post
                        initState = if (isOk) InitState.READY else InitState.ERROR
                        if (isOk) {
                            tts?.setAudioAttributes(audioAttributes)
                            tts?.setOnUtteranceProgressListener(progressListener)
                        }
                        shouldSpeakNow = isOk && currentUtteranceId == null && queue.isNotEmpty()
                    }
                    _isReady.value = isOk
                    if (isOk) {
                        onLanguagesReady?.invoke(checkLanguageAvailability())
                        if (shouldSpeakNow) {
                            speakNext()
                        }
                    } else {
                        stopAndClear()
                    }
                }
            }

            synchronized(lock) {
                if (isShutDown) {
                    runCatching { instance.shutdown() }
                    return@post
                }
                tts = instance
            }
        }
    }

    private fun speakNext() {
        if (!HeadphoneDetector.getHeadphoneStatus(appContext).isConnected) {
            stopAndClear()
            return
        }

        val nextItem: QueuedUtterance
        val ttsRef: TextToSpeech
        val utteranceId: String

        synchronized(lock) {
            if (isShutDown || initState != InitState.READY) return
            if (currentUtteranceId != null) return

            val item = queue.removeFirstOrNull()
            val engine = tts
            if (item == null || engine == null) {
                _isSpeaking.value = false
                abandonAudioFocusIfNeeded()
                return
            }

            nextItem = item
            ttsRef = engine
            utteranceId = UUID.randomUUID().toString()
            currentUtteranceId = utteranceId
        }

        requestAudioFocusIfNeeded()
        _isSpeaking.value = true

        val speakResult = runCatching {
            ttsRef.setSpeechRate(nextItem.speechRate)
            ttsRef.setLanguage(nextItem.segment.language.locale)
            val params = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            }
            ttsRef.speak(
                nextItem.segment.text,
                TextToSpeech.QUEUE_FLUSH,
                params,
                utteranceId
            )
        }.getOrDefault(TextToSpeech.ERROR)

        if (speakResult == TextToSpeech.ERROR) {
            onUtteranceFinished(utteranceId)
            return
        }

        synchronized(lock) {
            if (currentUtteranceId == utteranceId) {
                watchdogJob?.cancel()
                watchdogJob = engineScope.launch {
                    delay(UTTERANCE_WATCHDOG_MS)
                    onUtteranceFinished(utteranceId)
                }
            }
        }
    }

    private fun onUtteranceFinished(utteranceId: String?) {
        val hasMore: Boolean
        synchronized(lock) {
            if (utteranceId != null && currentUtteranceId != utteranceId) {
                return
            }
            watchdogJob?.cancel()
            watchdogJob = null
            currentUtteranceId = null
            hasMore = queue.isNotEmpty()
        }

        if (hasMore) {
            speakNext()
        } else {
            _isSpeaking.value = false
            abandonAudioFocusIfNeeded()
        }
    }

    private fun requestAudioFocusIfNeeded() {
        val manager = audioManager ?: return
        synchronized(lock) {
            if (hasAudioFocus) return
            val result = manager.requestAudioFocus(audioFocusRequest)
            hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocusIfNeeded() {
        val manager = audioManager ?: return
        synchronized(lock) {
            if (!hasAudioFocus) return
            runCatching { manager.abandonAudioFocusRequest(audioFocusRequest) }
            hasAudioFocus = false
        }
    }

    companion object {
        const val MIN_SPEECH_RATE = 0.75f
        const val MAX_SPEECH_RATE = 1.5f
        private const val MAX_QUEUE_SIZE = 15
        private const val UTTERANCE_WATCHDOG_MS = 25_000L
    }
}
