package com.example.preferences

import android.content.Context
import android.content.SharedPreferences
import com.example.model.CustomPersona
import com.example.model.NeonMemoryItem
import com.example.model.PlannerTask
import org.json.JSONArray
import org.json.JSONObject

import com.example.model.NeonMembershipTier
import java.util.UUID

/**
 * Device-local preference store for non-sensitive UI, memory, custom personality,
 * unified Free Plan quota tracking, and daily planner settings.
 *
 * Security boundary: Never store API keys, auth tokens, raw card numbers, or CVCs here.
 */
interface NeonPreferencesBacking {
    fun isDarkTheme(): Boolean
    fun setDarkTheme(dark: Boolean)
    fun isAutoSpeakEnabled(): Boolean
    fun setAutoSpeakEnabled(enabled: Boolean)
    fun isMemoryEnabled(): Boolean
    fun setMemoryEnabled(enabled: Boolean)
    fun isActionConfirmationRequired(): Boolean
    fun setActionConfirmationRequired(required: Boolean)
    fun loadMemories(): List<NeonMemoryItem>
    fun saveMemories(items: List<NeonMemoryItem>)
    fun loadCustomPersonas(): List<CustomPersona>
    fun saveCustomPersonas(items: List<CustomPersona>)
    fun loadActiveCustomPersonaId(): String?
    fun setActiveCustomPersonaId(id: String?)
    fun loadPlannerTasks(): List<PlannerTask>
    fun savePlannerTasks(items: List<PlannerTask>)
    fun loadBackendBaseUrl(): String?
    fun saveBackendBaseUrl(url: String?)
    fun loadOrCreateQuotaAccountId(): String
    fun loadMembershipTier(): NeonMembershipTier
    fun saveMembershipTier(tier: NeonMembershipTier)
    fun loadQuotaDayKeyUtc(): String
    fun loadQuotaUsedToday(): Int
    fun loadQuotaConsumedIds(): List<String>
    fun saveQuotaSnapshot(dayKeyUtc: String, usedToday: Int, consumedIds: List<String>)
    fun clearAllLocalData()
}

class NeonPreferencesStore(context: Context) : NeonPreferencesBacking {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun isDarkTheme(): Boolean = prefs.getBoolean(KEY_DARK_THEME, true)
    override fun setDarkTheme(dark: Boolean) = prefs.edit().putBoolean(KEY_DARK_THEME, dark).apply()

    override fun isAutoSpeakEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_SPEAK, false)
    override fun setAutoSpeakEnabled(enabled: Boolean) = prefs.edit().putBoolean(KEY_AUTO_SPEAK, enabled).apply()

    override fun isMemoryEnabled(): Boolean = prefs.getBoolean(KEY_MEMORY_ENABLED, true)
    override fun setMemoryEnabled(enabled: Boolean) = prefs.edit().putBoolean(KEY_MEMORY_ENABLED, enabled).apply()

    override fun isActionConfirmationRequired(): Boolean =
        prefs.getBoolean(KEY_REQUIRE_ACTION_CONFIRMATION, true)

    override fun setActionConfirmationRequired(required: Boolean) =
        prefs.edit().putBoolean(KEY_REQUIRE_ACTION_CONFIRMATION, required).apply()

    override fun loadMemories(): List<NeonMemoryItem> {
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

    override fun saveMemories(items: List<NeonMemoryItem>) {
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

    override fun loadCustomPersonas(): List<CustomPersona> {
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

    override fun saveCustomPersonas(items: List<CustomPersona>) {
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

    override fun loadActiveCustomPersonaId(): String? =
        prefs.getString(KEY_ACTIVE_CUSTOM_PERSONA_ID, null)?.takeIf { it.isNotBlank() }

    override fun setActiveCustomPersonaId(id: String?) {
        prefs.edit().putString(KEY_ACTIVE_CUSTOM_PERSONA_ID, id.orEmpty()).apply()
    }

    override fun loadPlannerTasks(): List<PlannerTask> {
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

    override fun savePlannerTasks(items: List<PlannerTask>) {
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

    override fun loadBackendBaseUrl(): String? =
        prefs.getString(KEY_BACKEND_BASE_URL, null)?.trim()?.takeIf { it.isNotEmpty() }

    override fun saveBackendBaseUrl(url: String?) {
        val clean = url?.trim().orEmpty()
        prefs.edit().putString(KEY_BACKEND_BASE_URL, clean).apply()
    }

    override fun loadOrCreateQuotaAccountId(): String {
        val existing = prefs.getString(KEY_QUOTA_ACCOUNT_ID, null)?.trim()?.takeIf { it.isNotEmpty() }
        if (existing != null) return existing
        val generated = "neon_${UUID.randomUUID().toString().replace("-", "")}"
        prefs.edit().putString(KEY_QUOTA_ACCOUNT_ID, generated).apply()
        return generated
    }

    override fun loadMembershipTier(): NeonMembershipTier {
        val raw = prefs.getString(KEY_MEMBERSHIP_TIER, null)?.trim().orEmpty()
        return NeonMembershipTier.entries.firstOrNull { it.name == raw } ?: NeonMembershipTier.FREE
    }

    override fun saveMembershipTier(tier: NeonMembershipTier) {
        prefs.edit().putString(KEY_MEMBERSHIP_TIER, tier.name).apply()
    }

    override fun loadQuotaDayKeyUtc(): String =
        prefs.getString(KEY_QUOTA_DAY_UTC, null)?.trim().orEmpty()

    override fun loadQuotaUsedToday(): Int =
        prefs.getInt(KEY_QUOTA_USED_TODAY, 0).coerceAtLeast(0)

    override fun loadQuotaConsumedIds(): List<String> {
        val raw = prefs.getString(KEY_QUOTA_CONSUMED_IDS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i).trim()
                    if (id.isNotEmpty()) add(id)
                }
            }
        }.getOrDefault(emptyList())
    }

    override fun saveQuotaSnapshot(dayKeyUtc: String, usedToday: Int, consumedIds: List<String>) {
        val arr = JSONArray()
        consumedIds.takeLast(MAX_QUOTA_CONSUMED_IDS).forEach { id ->
            val clean = id.trim()
            if (clean.isNotEmpty()) arr.put(clean)
        }
        prefs.edit()
            .putString(KEY_QUOTA_DAY_UTC, dayKeyUtc.trim())
            .putInt(KEY_QUOTA_USED_TODAY, usedToday.coerceAtLeast(0))
            .putString(KEY_QUOTA_CONSUMED_IDS, arr.toString())
            .apply()
    }

    override fun clearAllLocalData() {
        val accountId = prefs.getString(KEY_QUOTA_ACCOUNT_ID, null)
        val tier = prefs.getString(KEY_MEMBERSHIP_TIER, null)
        val dayKey = prefs.getString(KEY_QUOTA_DAY_UTC, null)
        val used = prefs.getInt(KEY_QUOTA_USED_TODAY, 0)
        val consumedIds = prefs.getString(KEY_QUOTA_CONSUMED_IDS, null)

        val editor = prefs.edit().clear()
        if (!accountId.isNullOrBlank()) editor.putString(KEY_QUOTA_ACCOUNT_ID, accountId)
        if (!tier.isNullOrBlank()) editor.putString(KEY_MEMBERSHIP_TIER, tier)
        if (!dayKey.isNullOrBlank()) editor.putString(KEY_QUOTA_DAY_UTC, dayKey)
        if (used > 0) editor.putInt(KEY_QUOTA_USED_TODAY, used)
        if (!consumedIds.isNullOrBlank()) editor.putString(KEY_QUOTA_CONSUMED_IDS, consumedIds)
        editor.apply()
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
        private const val KEY_QUOTA_ACCOUNT_ID = "quota_account_id"
        private const val KEY_MEMBERSHIP_TIER = "membership_tier"
        private const val KEY_QUOTA_DAY_UTC = "quota_day_utc"
        private const val KEY_QUOTA_USED_TODAY = "quota_used_today"
        private const val KEY_QUOTA_CONSUMED_IDS = "quota_consumed_ids_json"
        private const val MAX_MEMORIES = 25
        private const val MAX_CUSTOM_PERSONAS = 12
        private const val MAX_PLANNER_TASKS = 50
        private const val MAX_QUOTA_CONSUMED_IDS = 120
    }
}
