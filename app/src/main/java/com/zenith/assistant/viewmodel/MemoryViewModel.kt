package com.zenith.assistant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.memory.MemoryManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MemoryVaultUiState(
    val allMemories: List<MemoryItem> = emptyList(),
    val filteredMemories: List<MemoryItem> = emptyList(),
    val selectedCategory: MemoryCategory? = null,
    val searchQuery: String = "",
    val statusBanner: String? = null
)

class MemoryViewModel(
    private val memoryManager: MemoryManager
) : ViewModel() {

    private val selectedCategory = MutableStateFlow<MemoryCategory?>(null)
    private val searchQuery = MutableStateFlow("")
    private val statusBanner = MutableStateFlow<String?>(null)

    val uiState: StateFlow<MemoryVaultUiState> = combine(
        memoryManager.observeAllMemories(),
        selectedCategory,
        searchQuery,
        statusBanner
    ) { all, category, query, banner ->
        val trimmed = query.trim().lowercase()
        val filtered = all.filter { item ->
            val matchesCategory = category == null || item.category == category
            val matchesQuery = trimmed.isEmpty() ||
                item.content.lowercase().contains(trimmed) ||
                item.tags.any { it.lowercase().contains(trimmed) } ||
                item.category.displayName.lowercase().contains(trimmed)
            matchesCategory && matchesQuery
        }
        MemoryVaultUiState(
            allMemories = all,
            filteredMemories = filtered,
            selectedCategory = category,
            searchQuery = query,
            statusBanner = banner
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MemoryVaultUiState()
    )

    fun onSearchChange(query: String) {
        searchQuery.value = query
    }

    fun selectCategory(category: MemoryCategory?) {
        selectedCategory.value = category
    }

    fun addMemory(content: String, category: MemoryCategory, importance: Int, tagsRaw: String) {
        viewModelScope.launch {
            val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val result = memoryManager.saveMemory(
                content = content,
                category = category,
                importance = importance,
                tags = tags
            )
            statusBanner.value = result.message
        }
    }

    fun updateMemory(item: MemoryItem, newContent: String, newCategory: MemoryCategory, newImportance: Int, newTagsRaw: String) {
        viewModelScope.launch {
            val tags = newTagsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val result = memoryManager.updateMemory(
                item.copy(
                    content = newContent,
                    category = newCategory,
                    importance = newImportance,
                    tags = tags
                )
            )
            statusBanner.value = result.fold(
                onSuccess = { "Memory updated." },
                onFailure = { it.localizedMessage ?: "Failed to update memory." }
            )
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            memoryManager.deleteMemory(id)
            statusBanner.value = "Memory permanently deleted."
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            memoryManager.clearAllMemories()
            statusBanner.value = "All local memories permanently cleared."
        }
    }

    fun dismissBanner() {
        statusBanner.value = null
    }
}
