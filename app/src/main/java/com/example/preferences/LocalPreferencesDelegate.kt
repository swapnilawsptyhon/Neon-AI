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
 * (with deduplication, sanitization on load, and in-place editing), custom personas,
 * and Daily Planner tasks.
 */
class LocalPreferencesDelegate(
    private var store: NeonPreferencesBacking? = null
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

    init {
        store?.let(::hydrateFromStore)
    }

    fun attachStore(preferencesStore: NeonPreferencesBacking): Boolean {
        if (store != null) return false
        store = preferencesStore
        hydrateFromStore(preferencesStore)
        return true
    }

    private fun hydrateFromStore(preferencesStore: NeonPreferencesBacking) {
        _isDarkTheme.value = preferencesStore.isDarkTheme()
        _autoSpeakEnabled.value = preferencesStore.isAutoSpeakEnabled()
        _memoryEnabled.value = preferencesStore.isMemoryEnabled()
        _requireActionConfirmation.value = preferencesStore.isActionConfirmationRequired()

        val rawMemories = preferencesStore.loadMemories()
        val cleanMemories = sanitizeLoadedMemories(rawMemories)
        _memories.value = cleanMemories
        if (cleanMemories.size != rawMemories.size) {
            preferencesStore.saveMemories(cleanMemories)
        }

        val cleanPersonas = preferencesStore.loadCustomPersonas()
            .filter { it.id.isNotBlank() && it.name.isNotBlank() && it.instruction.isNotBlank() }
            .distinctBy { it.id }
            .map {
                it.copy(
                    name = it.name.trim().take(MAX_PERSONA_NAME_LEN),
                    instruction = it.instruction.trim().take(MAX_PERSONA_INSTRUCTION_LEN)
                )
            }
            .take(MAX_CUSTOM_PERSONAS)
        _customPersonas.value = cleanPersonas

        val loadedActiveId = preferencesStore.loadActiveCustomPersonaId()
        val validActiveId = loadedActiveId?.takeIf { id -> cleanPersonas.any { it.id == id } }
        _activeCustomPersonaId.value = validActiveId
        if (loadedActiveId != validActiveId) {
            preferencesStore.setActiveCustomPersonaId(validActiveId)
        }

        _plannerTasks.value = preferencesStore.loadPlannerTasks()
            .filter { it.id.isNotBlank() && it.title.isNotBlank() }
            .distinctBy { it.id }
            .map {
                it.copy(
                    title = it.title.trim().take(MAX_TASK_TITLE_LEN),
                    dateIso = it.dateIso.trim().takeIf(ISO_DATE_REGEX::matches).orEmpty(),
                    timeLabel = it.timeLabel.trim().ifBlank { DEFAULT_TIME_LABEL },
                    category = it.category.trim().ifBlank { DEFAULT_CATEGORY }
                )
            }
            .take(MAX_PLANNER_TASKS)
    }

    private fun sanitizeLoadedMemories(items: List<NeonMemoryItem>): List<NeonMemoryItem> {
        val seenKeys = mutableSetOf<String>()
        val result = mutableListOf<NeonMemoryItem>()
        for (item in items) {
            val cleanText = item.text.trim()
            if (item.id.isBlank() || NeonMemoryContext.validationError(cleanText) != null) continue
            val dedupKey = NeonMemoryContext.normalizeForDedup(cleanText)
            if (seenKeys.add(dedupKey)) {
                result += item.copy(text = cleanText)
                if (result.size >= MAX_MEMORIES) break
            }
        }
        return result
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
        val updated = (listOf(
            NeonMemoryItem(id = "mem_${UUID.randomUUID().toString().take(8)}", text = clean)
        ) + _memories.value).take(MAX_MEMORIES)
        _memories.value = updated
        store?.saveMemories(updated)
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
        if (_memories.value.none { it.id == id }) return
        val updated = _memories.value.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
        _memories.value = updated
        store?.saveMemories(updated)
    }

    fun deleteMemory(id: String) {
        val updated = _memories.value.filterNot { it.id == id }
        if (updated.size == _memories.value.size) return
        _memories.value = updated
        store?.saveMemories(updated)
    }

    fun addCustomPersona(name: String, instruction: String) {
        val cleanName = name.trim().take(MAX_PERSONA_NAME_LEN)
        val cleanInstr = instruction.trim().take(MAX_PERSONA_INSTRUCTION_LEN)
        if (cleanName.isEmpty() || cleanInstr.isEmpty()) return
        val item = CustomPersona(
            id = "cp_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            instruction = cleanInstr
        )
        val updated = (listOf(item) + _customPersonas.value).take(MAX_CUSTOM_PERSONAS)
        _customPersonas.value = updated
        _activeCustomPersonaId.value = item.id
        store?.saveCustomPersonas(updated)
        store?.setActiveCustomPersonaId(item.id)
    }

    fun selectCustomPersona(id: String?) {
        if (id != null && _customPersonas.value.none { it.id == id }) return
        _activeCustomPersonaId.value = id
        store?.setActiveCustomPersonaId(id)
    }

    fun deleteCustomPersona(id: String) {
        val updated = _customPersonas.value.filterNot { it.id == id }
        if (updated.size == _customPersonas.value.size) return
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
        val cleanTitle = title.trim().take(MAX_TASK_TITLE_LEN)
        if (cleanTitle.isEmpty()) return
        val cleanDate = dateIso.trim().takeIf(ISO_DATE_REGEX::matches).orEmpty()
        val cleanTime = timeLabel.trim().ifBlank { DEFAULT_TIME_LABEL }
        val cleanCategory = category.trim().ifBlank { DEFAULT_CATEGORY }
        val task = PlannerTask(
            id = "task_${UUID.randomUUID().toString().take(8)}",
            title = cleanTitle,
            dateIso = cleanDate,
            timeLabel = cleanTime,
            category = cleanCategory,
            reminderEnabled = reminderEnabled,
            completed = false
        )
        val updated = (listOf(task) + _plannerTasks.value).take(MAX_PLANNER_TASKS)
        _plannerTasks.value = updated
        store?.savePlannerTasks(updated)
    }

    fun togglePlannerTask(id: String) {
        if (_plannerTasks.value.none { it.id == id }) return
        val updated = _plannerTasks.value.map {
            if (it.id == id) it.copy(completed = !it.completed) else it
        }
        _plannerTasks.value = updated
        store?.savePlannerTasks(updated)
    }

    fun deletePlannerTask(id: String) {
        val updated = _plannerTasks.value.filterNot { it.id == id }
        if (updated.size == _plannerTasks.value.size) return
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
        store?.setAutoSpeakEnabled(_autoSpeakEnabled.value)
        store?.setMemoryEnabled(_memoryEnabled.value)
    }

    companion object {
        private const val MAX_MEMORIES = 25
        private const val MAX_CUSTOM_PERSONAS = 12
        private const val MAX_PERSONA_NAME_LEN = 36
        private const val MAX_PERSONA_INSTRUCTION_LEN = 400
        private const val MAX_PLANNER_TASKS = 50
        private const val MAX_TASK_TITLE_LEN = 120
        private const val DEFAULT_TIME_LABEL = "09:00"
        private const val DEFAULT_CATEGORY = "Daily"
        private val ISO_DATE_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")
    }
}
