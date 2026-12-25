package com.example.preferences

import android.content.Context
import android.content.SharedPreferences
import com.example.model.CustomPersona
import com.example.model.NeonMemoryItem
import com.example.model.PlannerTask
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device-local preference store for non-sensitive UI, memory, custom personality,
 * privacy, and daily planner settings.
 *
 * Security boundary: Never store API keys, auth tokens, raw card numbers, or CVCs here.
 */
class NeonPreferencesStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDarkTheme(): Boolean = prefs.getBoolean(KEY_DARK_THEME, true)
    fun setDarkTheme(dark: Boolean) = prefs.edit().putBoolean(KEY_DARK_THEME, dark).apply()

    fun isAutoSpeakEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_SPEAK, false)
    fun setAutoSpeakEnabled(enabled: Boolean) = prefs.edit().putBoolean(KEY_AUTO_SPEAK, enabled).apply()

    fun isMemoryEnabled(): Boolean = prefs.getBoolean(KEY_MEMORY_ENABLED, true)
    fun setMemoryEnabled(enabled: Boolean) = prefs.edit().putBoolean(KEY_MEMORY_ENABLED, enabled).apply()

    fun isActionConfirmationRequired(): Boolean =
        prefs.getBoolean(KEY_REQUIRE_ACTION_CONFIRMATION, true)

    fun setActionConfirmationRequired(required: Boolean) =
        prefs.edit().putBoolean(KEY_REQUIRE_ACTION_CONFIRMATION, required).apply()

    fun loadMemories(): List<NeonMemoryItem> {
        val raw = prefs.getString(KEY_MEMORIES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val text = obj.optString("text").trim()
                    if (id.isNotEmpty() && text.isNotEmpty()) {
                        add(NeonMemoryItem(id = id, text = text, enabled = obj.optBoolean("enabled", true)))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveMemories(items: List<NeonMemoryItem>) {
        val arr = JSONArray()
        items.take(MAX_MEMORIES).forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("text", item.text.trim().take(240))
                put("enabled", item.enabled)
            })
        }
        prefs.edit().putString(KEY_MEMORIES, arr.toString()).apply()
    }

    fun loadCustomPersonas(): List<CustomPersona> {
        val raw = prefs.getString(KEY_CUSTOM_PERSONAS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    val instruction = obj.optString("instruction").trim()
                    if (id.isNotEmpty() && name.isNotEmpty() && instruction.isNotEmpty()) {
                        add(CustomPersona(id = id, name = name, instruction = instruction))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveCustomPersonas(items: List<CustomPersona>) {
        val arr = JSONArray()
        items.take(MAX_CUSTOM_PERSONAS).forEach { persona ->
            arr.put(JSONObject().apply {
                put("id", persona.id)
                put("name", persona.name.trim().take(36))
                put("instruction", persona.instruction.trim().take(400))
            })
        }
        prefs.edit().putString(KEY_CUSTOM_PERSONAS, arr.toString()).apply()
    }

    fun loadActiveCustomPersonaId(): String? =
        prefs.getString(KEY_ACTIVE_CUSTOM_PERSONA_ID, null)?.takeIf { it.isNotBlank() }

    fun setActiveCustomPersonaId(id: String?) {
        prefs.edit().putString(KEY_ACTIVE_CUSTOM_PERSONA_ID, id.orEmpty()).apply()
    }

    fun loadPlannerTasks(): List<PlannerTask> {
        val raw = prefs.getString(KEY_PLANNER_TASKS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val title = obj.optString("title").trim()
                    val dateIso = obj.optString("dateIso").trim()
                    if (id.isNotEmpty() && title.isNotEmpty()) {
                        add(
                            PlannerTask(
                                id = id,
                                title = title,
                                dateIso = dateIso,
                                timeLabel = obj.optString("timeLabel", "09:00"),
                                category = obj.optString("category", "Daily"),
                                reminderEnabled = obj.optBoolean("reminderEnabled", false),
                                completed = obj.optBoolean("completed", false)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePlannerTasks(items: List<PlannerTask>) {
        val arr = JSONArray()
        items.take(MAX_PLANNER_TASKS).forEach { task ->
            arr.put(JSONObject().apply {
                put("id", task.id)
                put("title", task.title.trim().take(120))
                put("dateIso", task.dateIso)
                put("timeLabel", task.timeLabel)
                put("category", task.category)
                put("reminderEnabled", task.reminderEnabled)
                put("completed", task.completed)
            })
        }
        prefs.edit().putString(KEY_PLANNER_TASKS, arr.toString()).apply()
    }

    fun loadBackendBaseUrl(): String? =
        prefs.getString(KEY_BACKEND_BASE_URL, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun saveBackendBaseUrl(url: String?) {
        val clean = url?.trim().orEmpty()
        prefs.edit().putString(KEY_BACKEND_BASE_URL, clean).apply()
    }

    fun clearAllLocalData() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "neon_ai_user_prefs"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_AUTO_SPEAK = "auto_speak_tts"
        private const val KEY_MEMORY_ENABLED = "memory_enabled"
        private const val KEY_REQUIRE_ACTION_CONFIRMATION = "require_action_confirmation"
        private const val KEY_MEMORIES = "memories_json"
        private const val KEY_CUSTOM_PERSONAS = "custom_personas_json"
        private const val KEY_ACTIVE_CUSTOM_PERSONA_ID = "active_custom_persona_id"
        private const val KEY_PLANNER_TASKS = "planner_tasks_json"
        private const val KEY_BACKEND_BASE_URL = "backend_base_url"
        private const val MAX_MEMORIES = 25
        private const val MAX_CUSTOM_PERSONAS = 12
        private const val MAX_PLANNER_TASKS = 50
    }
}
