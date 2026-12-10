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

object ZenithLiveAgentBus {
    private val _searchModeEnabled = MutableStateFlow(false)
    val searchModeEnabled: StateFlow<Boolean> = _searchModeEnabled.asStateFlow()

    private val _deepThinkEnabled = MutableStateFlow(false)
    val deepThinkEnabled: StateFlow<Boolean> = _deepThinkEnabled.asStateFlow()

    private val _liveProgress = MutableStateFlow(LiveAgentProgress())
    val liveProgress: StateFlow<LiveAgentProgress> = _liveProgress.asStateFlow()

    private val _hudPillText = MutableStateFlow("")
    val hudPillText: StateFlow<String> = _hudPillText.asStateFlow()

    fun toggleSearchMode() {
        _searchModeEnabled.value = !_searchModeEnabled.value
    }

    fun toggleDeepThinkMode() {
        _deepThinkEnabled.value = !_deepThinkEnabled.value
    }

    fun setHudText(text: String) {
        _hudPillText.value = text
    }

    fun startProgress(modeLabel: String, headline: String) {
        _liveProgress.value = LiveAgentProgress(
            isActive = true,
            modeLabel = modeLabel,
            headline = headline,
            steps = listOf(headline),
            sources = emptyList()
        )
        _hudPillText.value = headline
    }

    fun addStep(step: String) {
        _liveProgress.update { cur ->
            val nextSteps = (cur.steps + step).distinct().takeLast(6)
            cur.copy(isActive = true, headline = step, steps = nextSteps)
        }
        _hudPillText.value = step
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
