package com.zenith.assistant.ui.navigation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

object ZenithNavigationBus {
    private val _routes = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val routes: SharedFlow<String> = _routes.asSharedFlow()

    private val _pendingWakeWordActivation = MutableStateFlow(false)
    val pendingWakeWordActivation: StateFlow<Boolean> = _pendingWakeWordActivation.asStateFlow()

    fun navigateTo(route: String): Boolean {
        return _routes.tryEmit(route)
    }

    fun triggerWakeWordSession() {
        _pendingWakeWordActivation.value = true
        _routes.tryEmit(ZenithRoutes.VOICE)
    }

    fun consumeWakeWordSession(): Boolean {
        val had = _pendingWakeWordActivation.value
        _pendingWakeWordActivation.value = false
        return had
    }
}
