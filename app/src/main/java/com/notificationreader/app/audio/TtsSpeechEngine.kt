package com.notificationreader.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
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
import java.io.File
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

    private sealed interface QueueItem {
        data class TtsUtterance(
            val segment: SpeechSegment,
            val speechRate: Float
        ) : QueueItem

        data class AudioClip(
            val file: File
        ) : QueueItem
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val lock = Any()
    private val queue = ArrayDeque<QueueItem>()
    private var initState = InitState.UNINITIALIZED
    private var tts: TextToSpeech? = null
    private var mediaPlayer: MediaPlayer? = null
    private var currentItemId: String? = null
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
            mainHandler.post { onItemFinished(utteranceId) }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            mainHandler.post { onItemFinished(utteranceId) }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            mainHandler.post { onItemFinished(utteranceId) }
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
                queue.addLast(QueueItem.TtsUtterance(segment, coercedRate))
            }
            if (currentItemId == null) {
                if (queue.firstOrNull() is QueueItem.AudioClip || initState == InitState.READY) {
                    shouldStart = true
                }
            }
            if (initState == InitState.UNINITIALIZED || initState == InitState.ERROR) {
                shouldInit = true
            }
        }

        if (shouldInit) {
            initializeTts()
        }
        if (shouldStart) {
            mainHandler.post { playNext() }
        }
    }

    fun enqueueAudioClip(file: File) {
        if (!file.isFile || file.length() <= 0L) return

        if (!HeadphoneDetector.getHeadphoneStatus(appContext).isConnected) {
            stopAndClear()
            return
        }

        val shouldStart: Boolean
        synchronized(lock) {
            if (isShutDown) return
            if (queue.size >= MAX_QUEUE_SIZE) {
                queue.removeFirst()
            }
            queue.addLast(QueueItem.AudioClip(file))
            shouldStart = currentItemId == null
        }

        if (shouldStart) {
            mainHandler.post { playNext() }
        }
    }

    fun stopAndClear() {
        val ttsRef: TextToSpeech?
        val playerRef: MediaPlayer?
        synchronized(lock) {
            queue.clear()
            currentItemId = null
            watchdogJob?.cancel()
            watchdogJob = null
            ttsRef = tts
            playerRef = mediaPlayer
            mediaPlayer = null
        }
        _isSpeaking.value = false
        runCatching { ttsRef?.stop() }
        releaseMediaPlayer(playerRef)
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
        val playerRef: MediaPlayer?
        synchronized(lock) {
            if (isShutDown) return
            isShutDown = true
            queue.clear()
            currentItemId = null
            watchdogJob?.cancel()
            watchdogJob = null
            ttsRef = tts
            tts = null
            playerRef = mediaPlayer
            mediaPlayer = null
            initState = InitState.UNINITIALIZED
        }
        _isSpeaking.value = false
        _isReady.value = false
        abandonAudioFocusIfNeeded()
        releaseMediaPlayer(playerRef)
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
                    val shouldStartNow: Boolean
                    synchronized(lock) {
                        if (isShutDown) return@post
                        initState = if (isOk) InitState.READY else InitState.ERROR
                        if (isOk) {
                            tts?.setAudioAttributes(audioAttributes)
                            tts?.setOnUtteranceProgressListener(progressListener)
                        }
                        shouldStartNow = isOk && currentItemId == null && queue.isNotEmpty()
                    }
                    _isReady.value = isOk
                    if (isOk) {
                        onLanguagesReady?.invoke(checkLanguageAvailability())
                        if (shouldStartNow) {
                            playNext()
                        }
                    } else {
                        // Drop only TTS utterances so queued AudioClips can still play
                        val shouldPlayClip: Boolean
                        synchronized(lock) {
                            queue.removeAll { it is QueueItem.TtsUtterance }
                            shouldPlayClip = currentItemId == null && queue.isNotEmpty()
                        }
                        if (shouldPlayClip) {
                            playNext()
                        }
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

    private fun playNext() {
        if (!HeadphoneDetector.getHeadphoneStatus(appContext).isConnected) {
            stopAndClear()
            return
        }

        val nextItem: QueueItem
        val itemId: String
        val ttsRef: TextToSpeech?
        var shouldInitTts = false

        synchronized(lock) {
            if (isShutDown || currentItemId != null) return

            val head = queue.firstOrNull()
            if (head == null) {
                _isSpeaking.value = false
                abandonAudioFocusIfNeeded()
                return
            }

            if (head is QueueItem.TtsUtterance) {
                if (initState != InitState.READY || tts == null) {
                    if (initState == InitState.UNINITIALIZED || initState == InitState.ERROR) {
                        shouldInitTts = true
                    }
                    ttsRef = null
                    nextItem = head
                    itemId = ""
                } else {
                    nextItem = queue.removeFirst()
                    itemId = UUID.randomUUID().toString()
                    currentItemId = itemId
                    ttsRef = tts
                }
            } else {
                nextItem = queue.removeFirst()
                itemId = UUID.randomUUID().toString()
                currentItemId = itemId
                ttsRef = null
            }
        }

        if (itemId.isEmpty()) {
            if (shouldInitTts) {
                initializeTts()
            }
            return
        }

        requestAudioFocusIfNeeded()
        _isSpeaking.value = true

        when (nextItem) {
            is QueueItem.TtsUtterance -> startTtsUtterance(nextItem, ttsRef, itemId)
            is QueueItem.AudioClip -> startAudioClip(nextItem, itemId)
        }
    }

    private fun startTtsUtterance(
        item: QueueItem.TtsUtterance,
        ttsRef: TextToSpeech?,
        itemId: String
    ) {
        if (ttsRef == null) {
            onItemFinished(itemId)
            return
        }

        val speakResult = runCatching {
            ttsRef.setSpeechRate(item.speechRate)
            applyBestVoice(ttsRef, item.segment.language)
            val params = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            }
            ttsRef.speak(
                item.segment.text,
                TextToSpeech.QUEUE_FLUSH,
                params,
                itemId
            )
        }.getOrDefault(TextToSpeech.ERROR)

        if (speakResult == TextToSpeech.ERROR) {
            onItemFinished(itemId)
            return
        }

        scheduleWatchdog(itemId, UTTERANCE_WATCHDOG_MS)
    }

    private fun startAudioClip(item: QueueItem.AudioClip, itemId: String) {
        val player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(audioAttributes)
                setDataSource(item.file.absolutePath)
                setOnCompletionListener {
                    mainHandler.post { onItemFinished(itemId) }
                }
                setOnErrorListener { _, _, _ ->
                    mainHandler.post { onItemFinished(itemId) }
                    true
                }
                setOnPreparedListener { preparedPlayer ->
                    val shouldPlay = synchronized(lock) {
                        !isShutDown && currentItemId == itemId && mediaPlayer === preparedPlayer
                    }
                    if (!shouldPlay) {
                        releaseMediaPlayer(preparedPlayer)
                        return@setOnPreparedListener
                    }
                    if (!HeadphoneDetector.getHeadphoneStatus(appContext).isConnected) {
                        stopAndClear()
                        return@setOnPreparedListener
                    }
                    val started = runCatching { preparedPlayer.start() }.isSuccess
                    if (!started) {
                        onItemFinished(itemId)
                    }
                }
                prepareAsync()
            }
        }.getOrNull()

        if (player == null) {
            onItemFinished(itemId)
            return
        }

        val stale: Boolean
        synchronized(lock) {
            stale = isShutDown || currentItemId != itemId
            if (!stale) {
                mediaPlayer = player
            }
        }
        if (stale) {
            releaseMediaPlayer(player)
            return
        }

        scheduleWatchdog(itemId, AUDIO_CLIP_WATCHDOG_MS)
    }

    private fun applyBestVoice(ttsRef: TextToSpeech, language: SupportedLanguage) {
        val bestVoice = runCatching {
            ttsRef.voices
                ?.asSequence()
                ?.filter { voice ->
                    voice.locale.language.equals(language.bcp47Tag, ignoreCase = true) &&
                        voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
                }
                ?.sortedWith(
                    compareByDescending<android.speech.tts.Voice> {
                        it.locale.country.equals(language.locale.country, ignoreCase = true)
                    }
                        .thenByDescending { it.quality }
                        .thenBy { it.isNetworkConnectionRequired }
                )
                ?.firstOrNull()
        }.getOrNull()

        val voiceApplied = if (bestVoice != null) {
            runCatching { ttsRef.setVoice(bestVoice) == TextToSpeech.SUCCESS }.getOrDefault(false)
        } else {
            false
        }

        if (!voiceApplied) {
            ttsRef.setLanguage(language.locale)
        }
    }

    private fun scheduleWatchdog(itemId: String, timeoutMs: Long) {
        synchronized(lock) {
            if (currentItemId == itemId) {
                watchdogJob?.cancel()
                watchdogJob = engineScope.launch {
                    delay(timeoutMs)
                    onItemFinished(itemId)
                }
            }
        }
    }

    private fun onItemFinished(itemId: String?) {
        val hasMore: Boolean
        val playerRef: MediaPlayer?
        synchronized(lock) {
            if (itemId != null && currentItemId != itemId) {
                return
            }
            watchdogJob?.cancel()
            watchdogJob = null
            currentItemId = null
            playerRef = mediaPlayer
            mediaPlayer = null
            hasMore = queue.isNotEmpty()
        }

        releaseMediaPlayer(playerRef)

        if (hasMore) {
            playNext()
        } else {
            _isSpeaking.value = false
            abandonAudioFocusIfNeeded()
        }
    }

    private fun releaseMediaPlayer(player: MediaPlayer?) {
        if (player == null) return
        runCatching {
            if (player.isPlaying) {
                player.stop()
            }
        }
        runCatching { player.reset() }
        runCatching { player.release() }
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
        private const val AUDIO_CLIP_WATCHDOG_MS = 60_000L
    }
}
