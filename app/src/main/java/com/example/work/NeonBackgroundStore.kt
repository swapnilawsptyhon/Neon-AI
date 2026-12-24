package com.example.work

import android.content.Context
import android.content.SharedPreferences
import com.example.model.EngineUsed
import com.example.model.NeonMembershipTier
import com.example.model.NeonPersona
import com.example.model.PipelineStage
import com.example.model.PipelineTrace
import com.example.model.RoutingMode
import com.example.model.StructuredBlueprint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class BackgroundTaskType {
    CHAT,
    BLUEPRINT,
    SHOPPER
}

enum class BackgroundTaskStatus {
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED
}

data class BackgroundHistoryTurn(
    val role: String,
    val text: String
)

data class BackgroundTaskRecord(
    val id: String,
    val type: BackgroundTaskType,
    val prompt: String,
    val personaId: String,
    val routingMode: RoutingMode,
    val membershipTier: NeonMembershipTier,
    val imagePath: String? = null,
    val historyTurns: List<BackgroundHistoryTurn> = emptyList(),
    val status: BackgroundTaskStatus = BackgroundTaskStatus.QUEUED,
    val partialText: String = "",
    val activeEngine: EngineUsed = if (routingMode == RoutingMode.TURBO_BACKUP) {
        EngineUsed.GEMINI_4_HYDROGEN
    } else {
        EngineUsed.GEMINI_4_NEON
    },
    val fallbackTriggered: Boolean = false,
    val fallbackReason: String? = null,
    val latencyMs: Long = 0L,
    val resultText: String? = null,
    val blueprintTitle: String? = null,
    val blueprintCategory: String? = null,
    val blueprintComplexity: String? = null,
    val blueprintSummary: String? = null,
    val blueprintHighlights: List<String> = emptyList(),
    val blueprintActionSteps: List<String> = emptyList(),
    val recommendedIds: List<String> = emptyList(),
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val appliedToUi: Boolean = false,
    val pipelineStage: PipelineStage = PipelineStage.RESEARCHING,
    val pipelineTrace: PipelineTrace? = null
) {
    fun toStructuredBlueprintOrNull(): StructuredBlueprint? {
        if (type != BackgroundTaskType.BLUEPRINT || status != BackgroundTaskStatus.COMPLETED) {
            return null
        }
        return StructuredBlueprint(
            title = blueprintTitle ?: "Neon Blueprint",
            category = blueprintCategory ?: "Architecture",
            complexity = blueprintComplexity ?: "Balanced",
            summary = blueprintSummary ?: resultText.orEmpty(),
            highlights = blueprintHighlights,
            actionSteps = blueprintActionSteps,
            engineUsed = activeEngine,
            fallbackTriggered = fallbackTriggered,
            fallbackReason = fallbackReason,
            latencyMs = latencyMs,
            pipelineTrace = pipelineTrace
        )
    }
}

object NeonBackgroundStore {
    private const val PREFS_NAME = "neon_ai_background_tasks_prefs"
    private const val KEY_TASKS_JSON = "tasks_json"
    private const val KEY_BG_ENABLED = "background_execution_enabled"
    private const val MAX_STORED_TASKS = 25

    private val lock = Any()
    private val _tasksFlow = MutableStateFlow<List<BackgroundTaskRecord>>(emptyList())
    val tasksFlow: StateFlow<List<BackgroundTaskRecord>> = _tasksFlow.asStateFlow()

    @Volatile
    private var hydrated = false
    private var cachedTasks: List<BackgroundTaskRecord> = emptyList()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isBackgroundExecutionEnabled(context: Context): Boolean = synchronized(lock) {
        prefs(context).getBoolean(KEY_BG_ENABLED, true)
    }

    fun setBackgroundExecutionEnabled(context: Context, enabled: Boolean) = synchronized(lock) {
        prefs(context).edit().putBoolean(KEY_BG_ENABLED, enabled).apply()
    }

    fun loadTasks(context: Context): List<BackgroundTaskRecord> {
        val parsed = synchronized(lock) {
            val raw = prefs(context).getString(KEY_TASKS_JSON, null)
            val decoded = if (raw.isNullOrBlank()) emptyList() else decodeTasks(raw)
            cachedTasks = decoded
            hydrated = true
            decoded
        }
        _tasksFlow.value = parsed
        return parsed
    }

    private fun ensureHydratedLocked(context: Context): List<BackgroundTaskRecord> {
        return if (!hydrated) {
            val raw = prefs(context).getString(KEY_TASKS_JSON, null)
            val decoded = if (raw.isNullOrBlank()) emptyList() else decodeTasks(raw)
            cachedTasks = decoded
            hydrated = true
            decoded
        } else {
            cachedTasks
        }
    }

    fun getTask(context: Context, taskId: String): BackgroundTaskRecord? = synchronized(lock) {
        ensureHydratedLocked(context).firstOrNull { it.id == taskId }
    }

    fun upsertTask(context: Context, record: BackgroundTaskRecord) {
        val toEmit = synchronized(lock) {
            val current = ensureHydratedLocked(context).toMutableList()
            val idx = current.indexOfFirst { it.id == record.id }
            val updated = record.copy(updatedAtMs = System.currentTimeMillis())
            if (idx >= 0) {
                current[idx] = updated
            } else {
                current.add(0, updated)
            }
            val trimmed = current
                .sortedByDescending { it.createdAtMs }
                .take(MAX_STORED_TASKS)
            persistTasksLocked(context, trimmed)
        }
        _tasksFlow.value = toEmit
    }

    fun updateTask(
        context: Context,
        taskId: String,
        transform: (BackgroundTaskRecord) -> BackgroundTaskRecord
    ): BackgroundTaskRecord? {
        var result: BackgroundTaskRecord? = null
        val toEmit = synchronized(lock) {
            val current = ensureHydratedLocked(context).toMutableList()
            val idx = current.indexOfFirst { it.id == taskId }
            if (idx < 0) return@synchronized null
            val previous = current[idx]
            val transformed = transform(previous)
            if (transformed == previous) {
                result = previous
                return@synchronized null
            }
            val updated = transformed.copy(updatedAtMs = System.currentTimeMillis())
            current[idx] = updated
            result = updated
            persistTasksLocked(context, current)
        }
        if (toEmit != null) {
            _tasksFlow.value = toEmit
        }
        return result
    }

    fun markAppliedToUi(context: Context, taskId: String) {
        updateTask(context, taskId) { if (it.appliedToUi) it else it.copy(appliedToUi = true) }
    }

    fun clearCompleted(context: Context) {
        val toEmit = synchronized(lock) {
            val existing = ensureHydratedLocked(context)
            val activeOnly = existing.filter {
                it.status == BackgroundTaskStatus.QUEUED || it.status == BackgroundTaskStatus.RUNNING
            }
            if (activeOnly.size == existing.size) return@synchronized null
            persistTasksLocked(context, activeOnly)
        }
        if (toEmit != null) {
            _tasksFlow.value = toEmit
        }
    }

    fun clearAll(context: Context) {
        val toEmit = synchronized(lock) {
            persistTasksLocked(context, emptyList())
        }
        _tasksFlow.value = toEmit
    }

    private fun persistTasksLocked(
        context: Context,
        tasks: List<BackgroundTaskRecord>
    ): List<BackgroundTaskRecord> {
        prefs(context).edit().putString(KEY_TASKS_JSON, encodeTasks(tasks)).apply()
        cachedTasks = tasks
        hydrated = true
        return tasks
    }

    private fun encodeTasks(tasks: List<BackgroundTaskRecord>): String {
        val array = JSONArray()
        tasks.forEach { task ->
            val obj = JSONObject().apply {
                put("id", task.id)
                put("type", task.type.name)
                put("prompt", task.prompt)
                put("personaId", task.personaId)
                put("routingMode", task.routingMode.name)
                put("membershipTier", task.membershipTier.name)
                put("imagePath", task.imagePath ?: JSONObject.NULL)
                put("historyTurns", JSONArray().apply {
                    task.historyTurns.forEach { turn ->
                        put(JSONObject().apply {
                            put("role", turn.role)
                            put("text", turn.text)
                        })
                    }
                })
                put("status", task.status.name)
                put("partialText", task.partialText)
                put("activeEngine", task.activeEngine.name)
                put("fallbackTriggered", task.fallbackTriggered)
                put("fallbackReason", task.fallbackReason ?: JSONObject.NULL)
                put("latencyMs", task.latencyMs)
                put("resultText", task.resultText ?: JSONObject.NULL)
                put("blueprintTitle", task.blueprintTitle ?: JSONObject.NULL)
                put("blueprintCategory", task.blueprintCategory ?: JSONObject.NULL)
                put("blueprintComplexity", task.blueprintComplexity ?: JSONObject.NULL)
                put("blueprintSummary", task.blueprintSummary ?: JSONObject.NULL)
                put("blueprintHighlights", JSONArray(task.blueprintHighlights))
                put("blueprintActionSteps", JSONArray(task.blueprintActionSteps))
                put("recommendedIds", JSONArray(task.recommendedIds))
                put("errorMessage", task.errorMessage ?: JSONObject.NULL)
                put("createdAtMs", task.createdAtMs)
                put("updatedAtMs", task.updatedAtMs)
                put("appliedToUi", task.appliedToUi)
                put("pipelineStage", task.pipelineStage.name)
                put("pipelineTrace", task.pipelineTrace?.let { trace ->
                    JSONObject().apply {
                        put("researchModelId", trace.researchModelId)
                        put("researchLatencyMs", trace.researchLatencyMs)
                        put("paraphraseEngine", trace.paraphraseEngine.name)
                        put("paraphraseLatencyMs", trace.paraphraseLatencyMs)
                        put("paraphraseFallbackTriggered", trace.paraphraseFallbackTriggered)
                        put("errorCheckModelId", trace.errorCheckModelId)
                        put("errorCheckLatencyMs", trace.errorCheckLatencyMs)
                        put("issuesFound", trace.issuesFound)
                        put("auditNote", trace.auditNote)
                    }
                } ?: JSONObject.NULL)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun decodeTasks(raw: String): List<BackgroundTaskRecord> {
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val type = runCatching {
                        BackgroundTaskType.valueOf(obj.optString("type", BackgroundTaskType.CHAT.name))
                    }.getOrDefault(BackgroundTaskType.CHAT)
                    val routingMode = runCatching {
                        RoutingMode.valueOf(obj.optString("routingMode", RoutingMode.AUTO_FAILOVER.name))
                    }.getOrDefault(RoutingMode.AUTO_FAILOVER)
                    val tier = runCatching {
                        NeonMembershipTier.valueOf(obj.optString("membershipTier", NeonMembershipTier.FREE.name))
                    }.getOrDefault(NeonMembershipTier.FREE)
                    val status = runCatching {
                        BackgroundTaskStatus.valueOf(obj.optString("status", BackgroundTaskStatus.QUEUED.name))
                    }.getOrDefault(BackgroundTaskStatus.QUEUED)
                    val engine = runCatching {
                        EngineUsed.valueOf(obj.optString("activeEngine", EngineUsed.GEMINI_4_NEON.name))
                    }.getOrDefault(EngineUsed.GEMINI_4_NEON)

                    val historyArray = obj.optJSONArray("historyTurns")
                    val history = buildList {
                        if (historyArray != null) {
                            for (j in 0 until historyArray.length()) {
                                val tObj = historyArray.optJSONObject(j) ?: continue
                                add(
                                    BackgroundHistoryTurn(
                                        role = tObj.optString("role", "user"),
                                        text = tObj.optString("text", "")
                                    )
                                )
                            }
                        }
                    }

                    add(
                        BackgroundTaskRecord(
                            id = obj.optString("id"),
                            type = type,
                            prompt = obj.optString("prompt"),
                            personaId = obj.optString("personaId", NeonPersona.ARCHITECT.id),
                            routingMode = routingMode,
                            membershipTier = tier,
                            imagePath = obj.optNullableString("imagePath"),
                            historyTurns = history,
                            status = status,
                            partialText = obj.optString("partialText", ""),
                            activeEngine = engine,
                            fallbackTriggered = obj.optBoolean("fallbackTriggered", false),
                            fallbackReason = obj.optNullableString("fallbackReason"),
                            latencyMs = obj.optLong("latencyMs", 0L),
                            resultText = obj.optNullableString("resultText"),
                            blueprintTitle = obj.optNullableString("blueprintTitle"),
                            blueprintCategory = obj.optNullableString("blueprintCategory"),
                            blueprintComplexity = obj.optNullableString("blueprintComplexity"),
                            blueprintSummary = obj.optNullableString("blueprintSummary"),
                            blueprintHighlights = obj.optStringList("blueprintHighlights"),
                            blueprintActionSteps = obj.optStringList("blueprintActionSteps"),
                            recommendedIds = obj.optStringList("recommendedIds"),
                            errorMessage = obj.optNullableString("errorMessage"),
                            createdAtMs = obj.optLong("createdAtMs", 0L),
                            updatedAtMs = obj.optLong("updatedAtMs", 0L),
                            appliedToUi = obj.optBoolean("appliedToUi", false),
                            pipelineStage = runCatching {
                                PipelineStage.valueOf(obj.optString("pipelineStage", PipelineStage.RESEARCHING.name))
                            }.getOrDefault(PipelineStage.RESEARCHING),
                            pipelineTrace = obj.optJSONObject("pipelineTrace")?.let { traceObj ->
                                val paraphraseEngine = runCatching {
                                    EngineUsed.valueOf(
                                        traceObj.optString("paraphraseEngine", EngineUsed.GEMINI_4_NEON.name)
                                    )
                                }.getOrDefault(EngineUsed.GEMINI_4_NEON)
                                PipelineTrace(
                                    researchModelId = traceObj.optString("researchModelId", "gemini-4-hydrogen"),
                                    researchLatencyMs = traceObj.optLong("researchLatencyMs", 0L),
                                    paraphraseEngine = paraphraseEngine,
                                    paraphraseLatencyMs = traceObj.optLong("paraphraseLatencyMs", 0L),
                                    paraphraseFallbackTriggered = traceObj.optBoolean("paraphraseFallbackTriggered", false),
                                    errorCheckModelId = traceObj.optString("errorCheckModelId", "gemini-4-hydrogen"),
                                    errorCheckLatencyMs = traceObj.optLong("errorCheckLatencyMs", 0L),
                                    issuesFound = traceObj.optBoolean("issuesFound", false),
                                    auditNote = traceObj.optString("auditNote", "")
                                )
                            }
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (isNull(key)) return null
        val value = optString(key, "")
        return value.takeIf { it.isNotEmpty() }
    }

    private fun JSONObject.optStringList(key: String): List<String> {
        val arr = optJSONArray(key) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "")
                if (item.isNotEmpty()) add(item)
            }
        }
    }
}
