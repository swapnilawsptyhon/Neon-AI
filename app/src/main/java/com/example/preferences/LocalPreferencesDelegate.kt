package com.example.preferences

import com.example.model.CustomPersona
import com.example.model.NeonMemoryItem
import com.example.model.PlannerTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Focused state delegate owning device-local UI preferences, validated Neon Memory
 * (with deduplication and in-place editing), custom personas, and Daily Planner tasks.
 */
class LocalPreferencesDelegate(
    private var store: NeonPreferencesStore? = null
) {
    private val _isDarkTheme = MutableStateFlow(true)
    val isDarkTheme: StateFlow<Boolean> = _isDarkTheme.asStateFlow()

    private val _autoSpeakEnabled = MutableStateFlow(false)
    val autoSpeakEnabled: StateFlow<Boolean> = _autoSpeakEnabled.asStateFlow()

    private val _memoryEnabled = MutableStateFlow(true)
    val memoryEnabled: StateFlow<Boolean> = _memoryEnabled.asStateFlow()

    private val _requireActionConfirmation = MutableStateFlow(true)
    val requireActionConfirmation: StateFlow<Boolean> = _requireActionConfirmation.asStateFlow()

    private val _memories = MutableStateFlow<List<NeonMemoryItem>>(emptyList())
    val memories: StateFlow<List<NeonMemoryItem>> = _memories.asStateFlow()

    private val _customPersonas = MutableStateFlow<List<CustomPersona>>(emptyList())
    val customPersonas: StateFlow<List<CustomPersona>> = _customPersonas.asStateFlow()

    private val _activeCustomPersonaId = MutableStateFlow<String?>(null)
    val activeCustomPersonaId: StateFlow<String?> = _activeCustomPersonaId.asStateFlow()

    private val _plannerTasks = MutableStateFlow<List<PlannerTask>>(emptyList())
    val plannerTasks: StateFlow<List<PlannerTask>> = _plannerTasks.asStateFlow()

    fun attachStore(preferencesStore: NeonPreferencesStore): Boolean {
        if (store != null) return false
        store = preferencesStore
        _isDarkTheme.value = preferencesStore.isDarkTheme()
        _autoSpeakEnabled.value = preferencesStore.isAutoSpeakEnabled()
        _memoryEnabled.value = preferencesStore.isMemoryEnabled()
        _requireActionConfirmation.value = preferencesStore.isActionConfirmationRequired()
        _memories.value = preferencesStore.loadMemories()
        _customPersonas.value = preferencesStore.loadCustomPersonas()
        _activeCustomPersonaId.value = preferencesStore.loadActiveCustomPersonaId()
        _plannerTasks.value = preferencesStore.loadPlannerTasks()
        return true
    }

    fun loadBackendBaseUrl(): String? = store?.loadBackendBaseUrl()

    fun saveBackendBaseUrl(url: String?) {
        store?.saveBackendBaseUrl(url)
    }

    fun setDarkTheme(dark: Boolean) {
        _isDarkTheme.value = dark
        store?.setDarkTheme(dark)
    }

    fun setAutoSpeakEnabled(enabled: Boolean) {
        _autoSpeakEnabled.value = enabled
        store?.setAutoSpeakEnabled(enabled)
    }

    fun setMemoryEnabled(enabled: Boolean) {
        _memoryEnabled.value = enabled
        store?.setMemoryEnabled(enabled)
    }

    fun setActionConfirmationRequired(required: Boolean) {
        _requireActionConfirmation.value = required
        store?.setActionConfirmationRequired(required)
    }

    fun relevantMemories(query: String): List<String> =
        if (_memoryEnabled.value) NeonMemoryContext.select(query, _memories.value) else emptyList()

    fun enabledMemoryTexts(): List<String> =
        if (_memoryEnabled.value) _memories.value.filter { it.enabled }.map { it.text } else emptyList()

    fun activeCustomPersona(): CustomPersona? =
        _customPersonas.value.firstOrNull { it.id == _activeCustomPersonaId.value }

    fun addMemory(text: String): String? {
        val clean = text.trim()
        val error = NeonMemoryContext.validationError(clean)
        if (error != null) return error
        if (NeonMemoryContext.isDuplicate(clean, _memories.value)) {
            return "That preference is already saved in Neon Memory."
        }
        val updated = listOf(
            NeonMemoryItem(id = "mem_${UUID.randomUUID().toString().take(8)}", text = clean)
        ) + _memories.value
        _memories.value = updated.take(MAX_MEMORIES)
        store?.saveMemories(_memories.value)
        return null
    }

    fun updateMemory(id: String, newText: String): String? {
        val clean = newText.trim()
        val error = NeonMemoryContext.validationError(clean)
        if (error != null) return error
        if (_memories.value.none { it.id == id }) return "Memory item not found."
        if (NeonMemoryContext.isDuplicate(clean, _memories.value, excludeId = id)) {
            return "Another saved preference already matches that text."
        }
        val updated = _memories.value.map { if (it.id == id) it.copy(text = clean) else it }
        _memories.value = updated
        store?.saveMemories(updated)
        return null
    }

    fun toggleMemoryItem(id: String) {
        val updated = _memories.value.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
        _memories.value = updated
        store?.saveMemories(updated)
    }

    fun deleteMemory(id: String) {
        val updated = _memories.value.filterNot { it.id == id }
        _memories.value = updated
        store?.saveMemories(updated)
    }

    fun addCustomPersona(name: String, instruction: String) {
        val cleanName = name.trim()
        val cleanInstr = instruction.trim()
        if (cleanName.isEmpty() || cleanInstr.isEmpty()) return
        val item = CustomPersona(
            id = "cp_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            instruction = cleanInstr
        )
        val updated = listOf(item) + _customPersonas.value
        _customPersonas.value = updated.take(MAX_CUSTOM_PERSONAS)
        _activeCustomPersonaId.value = item.id
        store?.saveCustomPersonas(_customPersonas.value)
        store?.setActiveCustomPersonaId(item.id)
    }

    fun selectCustomPersona(id: String?) {
        _activeCustomPersonaId.value = id
        store?.setActiveCustomPersonaId(id)
    }

    fun deleteCustomPersona(id: String) {
        val updated = _customPersonas.value.filterNot { it.id == id }
        _customPersonas.value = updated
        store?.saveCustomPersonas(updated)
        if (_activeCustomPersonaId.value == id) {
            _activeCustomPersonaId.value = null
            store?.setActiveCustomPersonaId(null)
        }
    }

    fun addPlannerTask(
        title: String,
        dateIso: String,
        timeLabel: String,
        category: String,
        reminderEnabled: Boolean
    ) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        val task = PlannerTask(
            id = "task_${UUID.randomUUID().toString().take(8)}",
            title = clean,
            dateIso = dateIso,
            timeLabel = timeLabel,
            category = category,
            reminderEnabled = reminderEnabled,
            completed = false
        )
        val updated = listOf(task) + _plannerTasks.value
        _plannerTasks.value = updated.take(MAX_PLANNER_TASKS)
        store?.savePlannerTasks(_plannerTasks.value)
    }

    fun togglePlannerTask(id: String) {
        val updated = _plannerTasks.value.map {
            if (it.id == id) it.copy(completed = !it.completed) else it
        }
        _plannerTasks.value = updated
        store?.savePlannerTasks(updated)
    }

    fun deletePlannerTask(id: String) {
        val updated = _plannerTasks.value.filterNot { it.id == id }
        _plannerTasks.value = updated
        store?.savePlannerTasks(updated)
    }

    fun clearAllLocalPreferencesData() {
        _memories.value = emptyList()
        _customPersonas.value = emptyList()
        _activeCustomPersonaId.value = null
        _plannerTasks.value = emptyList()
        store?.clearAllLocalData()
        store?.setDarkTheme(_isDarkTheme.value)
        store?.setActionConfirmationRequired(_requireActionConfirmation.value)
    }

    companion object {
        private const val MAX_MEMORIES = 25
        private const val MAX_CUSTOM_PERSONAS = 12
        private const val MAX_PLANNER_TASKS = 50
    }
}
