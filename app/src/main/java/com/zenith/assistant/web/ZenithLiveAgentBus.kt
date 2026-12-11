package com.zenith.assistant.web

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class WebSourceChip(
    val title: String,
    val domain: String,
    val url: String
)

data class LiveAgentProgress(
    val isActive: Boolean = false,
    val modeLabel: String = "Thinking",
    val headline: String = "",
    val steps: List<String> = emptyList(),
    val sources: List<WebSourceChip> = emptyList()
)

data class HudPillState(
    val tag: String = "",
    val text: String = "",
    val isLiveStream: Boolean = false
)

object ZenithLiveAgentBus {
    private val _searchModeEnabled = MutableStateFlow(false)
    val searchModeEnabled: StateFlow<Boolean> = _searchModeEnabled.asStateFlow()

    private val _deepThinkEnabled = MutableStateFlow(false)
    val deepThinkEnabled: StateFlow<Boolean> = _deepThinkEnabled.asStateFlow()

    private val _liveProgress = MutableStateFlow(LiveAgentProgress())
    val liveProgress: StateFlow<LiveAgentProgress> = _liveProgress.asStateFlow()

    private val _hudPillText = MutableStateFlow("")
    val hudPillText: StateFlow<String> = _hudPillText.asStateFlow()

    private val _hudPillState = MutableStateFlow(HudPillState())
    val hudPillState: StateFlow<HudPillState> = _hudPillState.asStateFlow()

    fun toggleSearchMode() {
        _searchModeEnabled.value = !_searchModeEnabled.value
    }

    fun setSearchMode(enabled: Boolean) {
        _searchModeEnabled.value = enabled
    }

    fun toggleDeepThinkMode() {
        _deepThinkEnabled.value = !_deepThinkEnabled.value
    }

    fun setDeepThinkMode(enabled: Boolean) {
        _deepThinkEnabled.value = enabled
    }

    fun setHudText(text: String) {
        _hudPillText.value = text
        _hudPillState.value = if (text.isBlank()) {
            HudPillState()
        } else {
            HudPillState(tag = "ZENITH", text = text, isLiveStream = false)
        }
    }

    fun setHudStream(tag: String, text: String, isLiveStream: Boolean = true) {
        _hudPillText.value = text
        _hudPillState.value = if (text.isBlank()) {
            HudPillState()
        } else {
            HudPillState(tag = tag, text = text, isLiveStream = isLiveStream)
        }
    }

    fun clearHud() {
        _hudPillText.value = ""
        _hudPillState.value = HudPillState()
    }

    fun startProgress(modeLabel: String, headline: String) {
        _liveProgress.value = LiveAgentProgress(
            isActive = true,
            modeLabel = modeLabel,
            headline = headline,
            steps = listOf(headline),
            sources = emptyList()
        )
        setHudStream(modeLabel.uppercase(), headline, isLiveStream = false)
    }

    fun addStep(step: String) {
        _liveProgress.update { cur ->
            val nextSteps = (cur.steps + step).distinct().takeLast(6)
            cur.copy(isActive = true, headline = step, steps = nextSteps)
        }
        setHudStream("WORKING", step, isLiveStream = false)
    }

    fun addSources(newSources: List<WebSourceChip>) {
        if (newSources.isEmpty()) return
        _liveProgress.update { cur ->
            val merged = (cur.sources + newSources).distinctBy { it.url }.take(10)
            cur.copy(sources = merged)
        }
    }

    fun finishProgress() {
        _liveProgress.update { it.copy(isActive = false) }
    }
}
