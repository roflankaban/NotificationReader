package com.notificationreader.app.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object ReaderRuntimeController {
    private val _isServiceConnected = MutableStateFlow(false)
    val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

    private val _isServiceSpeaking = MutableStateFlow(false)
    val isServiceSpeaking: StateFlow<Boolean> = _isServiceSpeaking.asStateFlow()

    private val _lastReadSummary = MutableStateFlow<String?>(null)
    val lastReadSummary: StateFlow<String?> = _lastReadSummary.asStateFlow()

    @Volatile
    private var stopHandler: (() -> Unit)? = null

    fun setServiceConnected(connected: Boolean) {
        _isServiceConnected.value = connected
    }

    fun setServiceSpeaking(speaking: Boolean) {
        _isServiceSpeaking.value = speaking
    }

    fun setLastRead(summary: String?) {
        _lastReadSummary.value = summary
    }

    fun registerStopHandler(handler: (() -> Unit)?) {
        stopHandler = handler
    }

    fun requestStop() {
        stopHandler?.invoke()
    }
}
