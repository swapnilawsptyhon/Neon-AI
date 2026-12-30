package com.example.ai

import com.example.model.MuseApprovalItem
import com.example.model.MuseApprovalKind
import com.example.model.MuseChatMessage
import com.example.model.MuseEmailPriority
import com.example.model.MuseGoal
import com.example.model.MuseIdea
import com.example.model.MuseMemoryItem
import com.example.model.MuseScene
import com.example.model.MuseSpace
import com.example.model.MuseSpaceItem
import com.example.model.MuseStep
import com.example.model.MuseStoryboard
import com.example.model.MuseSubscriptionAudit
import com.example.model.MuseSubscriptionItem
import com.example.model.MuseSubscriptionStatus
import com.example.model.MuseTriagedEmail
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class MuseGoalPlanResult(
    val goal: MuseGoal,
    val approvals: List<MuseApprovalItem>
)

private const val MUSE_PRIMARY_MODEL = "gemini-4-hydrogen"
private const val MUSE_FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val MUSE_PRIMARY_TIMEOUT_MS = 18_000L
private const val MUSE_FALLBACK_TIMEOUT_MS = 12_000L
private val MUSE_NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val MUSE_TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|500|502|503|504)\\b")

class MuseAgentEngine {

    private val goalSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string(description = "Actionable concise goal title"),
                "category" to Schema.string(description = "Short tag like Travel, Career, Health, Launch, Finance, or Study"),
                "timeframe" to Schema.string(description = "Realistic horizon such as 7 days, 4 weeks, or 30 days"),
                "summary" to Schema.string(description = "Concise 1-2 sentence execution overview"),
                "proactiveTip" to Schema.string(description = "One smart proactive check-in recommendation"),
                "steps" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "title" to Schema.string(description = "Clear step verb phrase"),
                            "detail" to Schema.string(description = "Short practical tip for completing this step")
                        )
                    ),
                    description = "4 to 6 ordered steps"
                ),
                "approvals" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "title" to Schema.string(description = "Short action requiring user approval"),
                            "detail" to Schema.string(description = "Draft email text, calendar note, or booking detail"),
                            "kind" to Schema.enumeration(
                                values = listOf("EMAIL", "CALENDAR", "TRAVEL", "PURCHASE", "GENERAL"),
                                description = "Type of sensitive external action"
                            ),
                            "actionPayload" to Schema.string(description = "Optional concise subject/route/title for launching the native connector")
                        )
                    ),
                    description = "1 to 3 sensitive external actions that MUST wait for user approval"
                )
            )
        )
    }

    private val spaceSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string(description = "Short mini-app tracker title"),
                "subtitle" to Schema.string(description = "One-line purpose of this tracker Space"),
                "isCounterMode" to Schema.boolean(description = "True for numeric progress trackers like calories/water/budget, false for checklists"),
                "unit" to Schema.string(description = "Unit label such as glasses, kcal, mins, or empty for checklist"),
                "items" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "label" to Schema.string(description = "Tracker item name"),
                            "target" to Schema.integer(description = "Target count when isCounterMode is true, otherwise 1")
                        )
                    ),
                    description = "4 to 6 tracker items"
                )
            )
        )
    }

    private val storyboardSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string(description = "Punchy title for the creative storyboard"),
                "style" to Schema.string(description = "Visual style tag e.g. Cinematic Neon, Minimal Editorial, Handheld Documentary"),
                "summary" to Schema.string(description = "One-sentence narrative arc"),
                "scenes" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "sceneNumber" to Schema.integer(description = "1-based scene number"),
                            "durationSec" to Schema.integer(description = "Duration in seconds (total across scenes <= 30)"),
                            "visualPrompt" to Schema.string(description = "Detailed generation prompt for this scene"),
                            "cameraMotion" to Schema.string(description = "Short camera cue e.g. Slow dolly in, Drone orbit"),
                            "audioCue" to Schema.string(description = "Synchronized voiceover, SFX, or music cue")
                        )
                    ),
                    description = "3 to 5 scenes totaling up to 30 seconds"
                )
            )
        )
    }

    private val primaryGoalModel by lazy {
        createJsonModel(MUSE_PRIMARY_MODEL, ThinkingLevel.LOW, goalSchema, GOAL_SYSTEM_INSTRUCTION)
    }
    private val fallbackGoalModel by lazy {
        createJsonModel(MUSE_FALLBACK_MODEL, ThinkingLevel.MINIMAL, goalSchema, GOAL_SYSTEM_INSTRUCTION)
    }

    private val primarySpaceModel by lazy {
        createJsonModel(MUSE_PRIMARY_MODEL, ThinkingLevel.LOW, spaceSchema, SPACE_SYSTEM_INSTRUCTION)
    }
    private val fallbackSpaceModel by lazy {
        createJsonModel(MUSE_FALLBACK_MODEL, ThinkingLevel.MINIMAL, spaceSchema, SPACE_SYSTEM_INSTRUCTION)
    }

    private val primaryStoryboardModel by lazy {
        createJsonModel(MUSE_PRIMARY_MODEL, ThinkingLevel.LOW, storyboardSchema, STORYBOARD_SYSTEM_INSTRUCTION)
    }
    private val fallbackStoryboardModel by lazy {
        createJsonModel(MUSE_FALLBACK_MODEL, ThinkingLevel.MINIMAL, storyboardSchema, STORYBOARD_SYSTEM_INSTRUCTION)
    }

    private val ideasSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "ideas" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "title" to Schema.string(description = "Short punchy proactive idea title"),
                            "rationale" to Schema.string(description = "1-2 sentence explanation referencing user context when present"),
                            "category" to Schema.string(description = "Short category like Next Step, Save Time, Wellness, Creator, or Travel"),
                            "suggestedAction" to Schema.string(description = "Concrete goal prompt the user can turn into a plan with one tap")
                        )
                    ),
                    description = "3 to 4 proactive ideas"
                )
            )
        )
    }

    private val primaryIdeasModel by lazy {
        createJsonModel(MUSE_PRIMARY_MODEL, ThinkingLevel.LOW, ideasSchema, IDEAS_SYSTEM_INSTRUCTION)
    }
    private val fallbackIdeasModel by lazy {
        createJsonModel(MUSE_FALLBACK_MODEL, ThinkingLevel.MINIMAL, ideasSchema, IDEAS_SYSTEM_INSTRUCTION)
    }

    private val primaryChatModel by lazy {
        createTextModel(MUSE_PRIMARY_MODEL, ThinkingLevel.LOW, THREAD_SYSTEM_INSTRUCTION)
    }
    private val fallbackChatModel by lazy {
        createTextModel(MUSE_FALLBACK_MODEL, ThinkingLevel.MINIMAL, THREAD_SYSTEM_INSTRUCTION)
    }

    private val primaryBriefModel by lazy {
        createTextModel(MUSE_PRIMARY_MODEL, ThinkingLevel.LOW, HEARTBEAT_SYSTEM_INSTRUCTION)
    }
    private val fallbackBriefModel by lazy {
        createTextModel(MUSE_FALLBACK_MODEL, ThinkingLevel.MINIMAL, HEARTBEAT_SYSTEM_INSTRUCTION)
    }

    private val emailTriageSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "sender" to Schema.string(description = "Detected sender name or address"),
                "subject" to Schema.string(description = "Concise email subject line"),
                "priority" to Schema.enumeration(
                    values = listOf("URGENT", "ACTION", "SUBSCRIPTION", "FYI"),
                    description = "Triage category"
                ),
                "summary" to Schema.string(description = "1-2 sentence crisp summary"),
                "actionItems" to Schema.array(
                    items = Schema.string(description = "Short concrete action item"),
                    description = "0 to 4 action items"
                ),
                "suggestedReply" to Schema.string(description = "Helpful draft reply or empty string if no reply needed"),
                "detectedSubscriptionName" to Schema.string(description = "Recurring service/subscription name if this is a billing/receipt/renewal email, otherwise empty"),
                "detectedAmount" to Schema.double(description = "Recurring charge amount as a number if present, otherwise 0")
            )
        )
    }

    private val subscriptionAuditSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "headline" to Schema.string(description = "1-sentence audit summary"),
                "estimatedMonthlySavings" to Schema.double(description = "Conservative estimated monthly savings in dollars"),
                "recommendations" to Schema.array(
                    items = Schema.string(description = "Specific cancel/downgrade/consolidate suggestion"),
                    description = "2 to 5 actionable savings suggestions"
                ),
                "flaggedNames" to Schema.array(
                    items = Schema.string(description = "Exact names of subscriptions worth cancelling or reviewing"),
                    description = "0 to 6 flagged subscription names"
                )
            )
        )
    }

    private val primaryEmailModel by lazy {
        createJsonModel(MUSE_PRIMARY_MODEL, ThinkingLevel.LOW, emailTriageSchema, EMAIL_TRIAGE_INSTRUCTION)
    }
    private val fallbackEmailModel by lazy {
        createJsonModel(MUSE_FALLBACK_MODEL, ThinkingLevel.MINIMAL, emailTriageSchema, EMAIL_TRIAGE_INSTRUCTION)
    }

    private val primarySubAuditModel by lazy {
        createJsonModel(MUSE_PRIMARY_MODEL, ThinkingLevel.LOW, subscriptionAuditSchema, SUB_AUDIT_INSTRUCTION)
    }
    private val fallbackSubAuditModel by lazy {
        createJsonModel(MUSE_FALLBACK_MODEL, ThinkingLevel.MINIMAL, subscriptionAuditSchema, SUB_AUDIT_INSTRUCTION)
    }

    private fun createJsonModel(
        modelName: String,
        level: ThinkingLevel,
        schema: Schema,
        systemInstructionText: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            temperature = 0.45f
            maxOutputTokens = 8192
            responseMimeType = "application/json"
            responseSchema = schema
            thinkingConfig = thinkingConfig { thinkingLevel = level }
        },
        systemInstruction = content { text(systemInstructionText) }
    )

    private fun createTextModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstructionText: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            temperature = 0.55f
            maxOutputTokens = 4096
            thinkingConfig = thinkingConfig { thinkingLevel = level }
        },
        systemInstruction = content { text(systemInstructionText) }
    )

    suspend fun planGoal(
        goalPrompt: String,
        memories: List<MuseMemoryItem>
    ): MuseGoalPlanResult {
        val fullPrompt = buildString {
            append(formatMemoriesBlock(memories))
            append("Goal: ")
            append(goalPrompt.trim())
        }
        val (rawJson, modelUsed) = executeWithFallback(
            primary = primaryGoalModel,
            fallback = fallbackGoalModel,
            prompt = fullPrompt
        )
        return parseGoalPlan(rawJson, modelUsed)
    }

    suspend fun generateSpace(
        spacePrompt: String,
        memories: List<MuseMemoryItem>
    ): MuseSpace {
        val fullPrompt = buildString {
            append(formatMemoriesBlock(memories))
            append("Create a custom interactive tracker Space for: ")
            append(spacePrompt.trim())
        }
        val (rawJson, _) = executeWithFallback(
            primary = primarySpaceModel,
            fallback = fallbackSpaceModel,
            prompt = fullPrompt
        )
        return parseSpace(rawJson)
    }

    suspend fun generateStoryboard(
        creativePrompt: String,
        memories: List<MuseMemoryItem>
    ): MuseStoryboard {
        val fullPrompt = buildString {
            append(formatMemoriesBlock(memories))
            append("Create a 30-second multi-scene video & image storyboard plan for: ")
            append(creativePrompt.trim())
        }
        val (rawJson, modelUsed) = executeWithFallback(
            primary = primaryStoryboardModel,
            fallback = fallbackStoryboardModel,
            prompt = fullPrompt
        )
        return parseStoryboard(rawJson, modelUsed)
    }

    suspend fun generateProactiveIdeas(
        goals: List<MuseGoal>,
        spaces: List<MuseSpace>,
        memories: List<MuseMemoryItem>
    ): List<MuseIdea> {
        val fullPrompt = buildString {
            append(formatMemoriesBlock(memories))
            if (goals.isNotEmpty()) {
                append("Active Goals:\n")
                goals.take(6).forEach { g ->
                    append("- ${g.title} (${g.completedCount}/${g.steps.size} steps done)\n")
                }
                append('\n')
            }
            if (spaces.isNotEmpty()) {
                append("Custom Spaces:\n")
                spaces.take(5).forEach { sp ->
                    append("- ${sp.title}: ${sp.subtitle}\n")
                }
                append('\n')
            }
            append("Generate 3-4 timely, actionable proactive ideas the user can launch right now.")
        }
        val (rawJson, modelUsed) = executeWithFallback(
            primary = primaryIdeasModel,
            fallback = fallbackIdeasModel,
            prompt = fullPrompt
        )
        return parseIdeas(rawJson, modelUsed)
    }

    suspend fun replySideThread(
        threadTitle: String,
        contextGoalTitle: String,
        history: List<MuseChatMessage>,
        userMessage: String,
        memories: List<MuseMemoryItem>
    ): Pair<String, String> {
        val fullPrompt = buildString {
            append(formatMemoriesBlock(memories))
            append("Side Chat Topic: $threadTitle\n")
            if (contextGoalTitle.isNotBlank()) {
                append("Linked Goal: $contextGoalTitle\n")
            }
            val recent = history.takeLast(8)
            if (recent.isNotEmpty()) {
                append("\nRecent messages:\n")
                recent.forEach { msg ->
                    append(if (msg.isUser) "User: " else "Muse: ")
                    append(msg.text.trim())
                    append('\n')
                }
            }
            append("\nUser: ")
            append(userMessage.trim())
            append("\nMuse:")
        }
        return executeWithFallback(
            primary = primaryChatModel,
            fallback = fallbackChatModel,
            prompt = fullPrompt
        )
    }

    suspend fun generateHeartbeatBrief(
        heartbeatTitle: String,
        heartbeatPrompt: String,
        goals: List<MuseGoal>,
        approvals: List<MuseApprovalItem>,
        spaces: List<MuseSpace>,
        memories: List<MuseMemoryItem>
    ): Pair<String, String> {
        val fullPrompt = buildString {
            append(formatMemoriesBlock(memories))
            append("Routine Name: $heartbeatTitle\n")
            append("Focus: $heartbeatPrompt\n\n")
            append("Workspace Snapshot:\n")
            append("- Active goals: ${goals.size}\n")
            goals.take(5).forEach { g ->
                append("  * ${g.title} (${g.completedCount}/${g.steps.size} done)\n")
            }
            val pending = approvals.filter { it.status == com.example.model.MuseApprovalStatus.PENDING }
            append("- Pending approvals: ${pending.size}\n")
            pending.take(4).forEach { a ->
                append("  * ${a.title} [${a.kind.label}]\n")
            }
            append("- Custom Spaces: ${spaces.size}\n")
            append("\nWrite a crisp, encouraging check-in brief with 2-3 immediate priority actions.")
        }
        return executeWithFallback(
            primary = primaryBriefModel,
            fallback = fallbackBriefModel,
            prompt = fullPrompt
        )
    }

    private fun isTransientMuseError(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException || e is IOException) {
            return true
        }
        val msg = e.message.orEmpty().lowercase(Locale.US)
        if ("app check" in msg || MUSE_NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) {
            return false
        }
        return e is ServerException ||
            MUSE_TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
            "timeout" in msg ||
            "unavailable" in msg ||
            "overloaded" in msg ||
            "rate limit" in msg ||
            "resource exhausted" in msg
    }

    private suspend fun executeWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        prompt: String
    ): Pair<String, String> {
        return try {
            val text = withTimeout(MUSE_PRIMARY_TIMEOUT_MS) {
                primary.generateContent(prompt).text.orEmpty()
            }
            if (text.isBlank()) error("Empty response from primary Muse planner")
            text to MUSE_PRIMARY_MODEL
        } catch (ce: CancellationException) {
            if (ce !is TimeoutCancellationException) throw ce
            val text = withTimeout(MUSE_FALLBACK_TIMEOUT_MS) {
                fallback.generateContent(prompt).text.orEmpty()
            }
            if (text.isBlank()) error("Empty response from fallback Muse planner")
            text to MUSE_FALLBACK_MODEL
        } catch (e: Exception) {
            if (!isTransientMuseError(e)) throw e
            val text = withTimeout(MUSE_FALLBACK_TIMEOUT_MS) {
                fallback.generateContent(prompt).text.orEmpty()
            }
            if (text.isBlank()) error("Empty response from fallback Muse planner")
            text to MUSE_FALLBACK_MODEL
        }
    }

    private fun formatMemoriesBlock(memories: List<MuseMemoryItem>): String {
        val active = memories.filter { it.isActive && it.text.isNotBlank() }
        if (active.isEmpty()) return ""
        return buildString {
            append("Active User Memory & Preferences (tailor your output to honor these):\n")
            active.forEach { m ->
                append("- [")
                append(m.category)
                append("] ")
                append(m.text)
                append('\n')
            }
            append('\n')
        }
    }

    private fun parseGoalPlan(rawJson: String, modelUsed: String): MuseGoalPlanResult {
        val json = JSONObject(NeonAiEngine.extractJsonObjectString(rawJson))
        val now = timestamp()
        val goalId = UUID.randomUUID().toString()
        val stepsArr = json.optJSONArray("steps") ?: JSONArray()
        val steps = buildList {
            for (i in 0 until stepsArr.length()) {
                val obj = stepsArr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isNotEmpty()) {
                    add(
                        MuseStep(
                            id = UUID.randomUUID().toString(),
                            title = title,
                            detail = obj.optString("detail").trim()
                        )
                    )
                }
            }
        }
        val goal = MuseGoal(
            id = goalId,
            title = json.optString("title").ifBlank { "New Goal Plan" },
            category = json.optString("category").ifBlank { "Personal" },
            timeframe = json.optString("timeframe").ifBlank { "14 days" },
            summary = json.optString("summary"),
            proactiveTip = json.optString("proactiveTip"),
            steps = steps,
            modelUsed = modelUsed,
            createdAt = now
        )
        val approvalsArr = json.optJSONArray("approvals") ?: JSONArray()
        val approvals = buildList {
            for (i in 0 until approvalsArr.length()) {
                val obj = approvalsArr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isEmpty()) continue
                val kind = runCatching {
                    MuseApprovalKind.valueOf(obj.optString("kind").uppercase(Locale.US))
                }.getOrDefault(MuseApprovalKind.GENERAL)
                add(
                    MuseApprovalItem(
                        id = UUID.randomUUID().toString(),
                        goalId = goalId,
                        title = title,
                        detail = obj.optString("detail").trim(),
                        kind = kind,
                        actionPayload = obj.optString("actionPayload").trim(),
                        createdAt = now
                    )
                )
            }
        }
        return MuseGoalPlanResult(goal = goal, approvals = approvals)
    }

    private fun parseSpace(rawJson: String): MuseSpace {
        val json = JSONObject(NeonAiEngine.extractJsonObjectString(rawJson))
        val isCounter = json.optBoolean("isCounterMode", false)
        val itemsArr = json.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until itemsArr.length()) {
                val obj = itemsArr.optJSONObject(i) ?: continue
                val label = obj.optString("label").trim()
                if (label.isEmpty()) continue
                add(
                    MuseSpaceItem(
                        id = UUID.randomUUID().toString(),
                        label = label,
                        target = obj.optInt("target", if (isCounter) 1 else 0).coerceAtLeast(0)
                    )
                )
            }
        }
        return MuseSpace(
            id = UUID.randomUUID().toString(),
            title = json.optString("title").ifBlank { "Custom Space" },
            subtitle = json.optString("subtitle"),
            isCounterMode = isCounter,
            unit = json.optString("unit"),
            items = items
        )
    }

    private fun parseStoryboard(rawJson: String, modelUsed: String): MuseStoryboard {
        val json = JSONObject(NeonAiEngine.extractJsonObjectString(rawJson))
        val scenesArr = json.optJSONArray("scenes") ?: JSONArray()
        val scenes = buildList {
            for (i in 0 until scenesArr.length()) {
                val obj = scenesArr.optJSONObject(i) ?: continue
                add(
                    MuseScene(
                        sceneNumber = obj.optInt("sceneNumber", i + 1),
                        durationSec = obj.optInt("durationSec", 6).coerceIn(3, 30),
                        visualPrompt = obj.optString("visualPrompt").trim(),
                        cameraMotion = obj.optString("cameraMotion").trim(),
                        audioCue = obj.optString("audioCue").trim()
                    )
                )
            }
        }
        return MuseStoryboard(
            id = UUID.randomUUID().toString(),
            title = json.optString("title").ifBlank { "Muse Creative Brief" },
            style = json.optString("style").ifBlank { "Cinematic" },
            totalDurationSec = scenes.sumOf { it.durationSec }.coerceAtMost(30),
            summary = json.optString("summary"),
            scenes = scenes,
            modelUsed = modelUsed,
            createdAt = timestamp()
        )
    }

    private fun parseIdeas(rawJson: String, modelUsed: String): List<MuseIdea> {
        val json = JSONObject(NeonAiEngine.extractJsonObjectString(rawJson))
        val now = timestamp()
        val arr = json.optJSONArray("ideas") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                if (title.isEmpty()) continue
                add(
                    MuseIdea(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        rationale = obj.optString("rationale").trim(),
                        category = obj.optString("category").ifBlank { "Next Step" },
                        suggestedAction = obj.optString("suggestedAction").ifBlank { title },
                        modelUsed = modelUsed,
                        createdAt = now
                    )
                )
            }
        }
    }

    suspend fun triageEmail(
        rawEmailText: String,
        memories: List<MuseMemoryItem>
    ): MuseTriagedEmail {
        val fullPrompt = buildString {
            append(formatMemoriesBlock(memories))
            append("Email content to triage:\n")
            append(rawEmailText.trim().take(5000))
        }
        val (rawJson, modelUsed) = executeWithFallback(
            primary = primaryEmailModel,
            fallback = fallbackEmailModel,
            prompt = fullPrompt
        )
        return parseTriagedEmail(rawJson, modelUsed)
    }

    suspend fun auditSubscriptions(
        subscriptions: List<MuseSubscriptionItem>,
        memories: List<MuseMemoryItem>
    ): MuseSubscriptionAudit {
        val active = subscriptions.filter { it.status != MuseSubscriptionStatus.CANCELLED }
        val fullPrompt = buildString {
            append(formatMemoriesBlock(memories))
            append("Current subscriptions:\n")
            active.forEach { sub ->
                append("- ${sub.name}: $${String.format(Locale.US, "%.2f", sub.amount)} / ${sub.cycle.label} [${sub.category}] (${sub.status.label})")
                if (sub.renewalNote.isNotBlank()) append(" — ${sub.renewalNote}")
                append('\n')
            }
            append("\nAudit for duplicates, overlap, and easy cancellations to save money.")
        }
        val (rawJson, modelUsed) = executeWithFallback(
            primary = primarySubAuditModel,
            fallback = fallbackSubAuditModel,
            prompt = fullPrompt
        )
        return parseSubscriptionAudit(rawJson, modelUsed)
    }

    private fun parseTriagedEmail(rawJson: String, modelUsed: String): MuseTriagedEmail {
        val json = JSONObject(NeonAiEngine.extractJsonObjectString(rawJson))
        val itemsArr = json.optJSONArray("actionItems") ?: JSONArray()
        val actionItems = buildList {
            for (i in 0 until itemsArr.length()) {
                val txt = itemsArr.optString(i).trim()
                if (txt.isNotEmpty()) add(txt)
            }
        }
        return MuseTriagedEmail(
            id = UUID.randomUUID().toString(),
            sender = json.optString("sender").ifBlank { "Unknown Sender" },
            subject = json.optString("subject").ifBlank { "Triaged Email" },
            priority = runCatching {
                MuseEmailPriority.valueOf(json.optString("priority").uppercase(Locale.US))
            }.getOrDefault(MuseEmailPriority.FYI),
            summary = json.optString("summary"),
            actionItems = actionItems,
            suggestedReply = json.optString("suggestedReply"),
            detectedSubscriptionName = json.optString("detectedSubscriptionName").trim(),
            detectedAmount = json.optDouble("detectedAmount", 0.0).let { if (it.isNaN() || it < 0.0) 0.0 else it },
            modelUsed = modelUsed,
            createdAt = timestamp()
        )
    }

    private fun parseSubscriptionAudit(rawJson: String, modelUsed: String): MuseSubscriptionAudit {
        val json = JSONObject(NeonAiEngine.extractJsonObjectString(rawJson))
        val recsArr = json.optJSONArray("recommendations") ?: JSONArray()
        val recs = buildList {
            for (i in 0 until recsArr.length()) {
                val txt = recsArr.optString(i).trim()
                if (txt.isNotEmpty()) add(txt)
            }
        }
        val flagArr = json.optJSONArray("flaggedNames") ?: JSONArray()
        val flagged = buildList {
            for (i in 0 until flagArr.length()) {
                val txt = flagArr.optString(i).trim()
                if (txt.isNotEmpty()) add(txt)
            }
        }
        return MuseSubscriptionAudit(
            headline = json.optString("headline").ifBlank { "Subscription audit ready" },
            estimatedMonthlySavings = json.optDouble("estimatedMonthlySavings", 0.0)
                .let { if (it.isNaN() || it < 0.0) 0.0 else it },
            recommendations = recs,
            flaggedNames = flagged,
            modelUsed = modelUsed,
            createdAt = timestamp()
        )
    }

    private fun timestamp(): String =
        SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()).format(Date())

    companion object {
        private const val GOAL_SYSTEM_INSTRUCTION = """
            You are Muse Agent inside Neon AI, an autonomous-style personal planning assistant running via Firebase AI Logic.
            Break the user's goal into 4-6 crisp sequential steps plus 1-3 sensitive external actions (EMAIL, CALENDAR, TRAVEL, PURCHASE, GENERAL) that must wait for explicit human approval before execution.
            Return strictly valid JSON matching the requested schema.
        """
        private const val SPACE_SYSTEM_INSTRUCTION = """
            You are Muse Spaces builder inside Neon AI. Generate a compact interactive tracker or checklist mini-app schema with 4-6 clear items tailored to the user's request and active preferences.
            Set isCounterMode=true only when numeric counters make sense (e.g., water glasses, reps, calories, budget). Return strictly valid JSON.
        """
        private const val STORYBOARD_SYSTEM_INSTRUCTION = """
            You are Muse Creative Studio planner inside Neon AI. Plan a cohesive multi-scene video & image creative storyboard totaling at most 30 seconds with vivid visual prompts, camera motion cues, and synchronized audio cues.
            Return strictly valid JSON matching the requested schema.
        """
        private const val IDEAS_SYSTEM_INSTRUCTION = """
            You are Muse Proactive Feed inside Neon AI. Analyze the user's active goals, custom spaces, and memory preferences to propose 3-4 timely, high-leverage next-step ideas.
            Each suggestedAction must be a crisp goal prompt ready to run immediately. Return strictly valid JSON matching the schema.
        """
        private const val THREAD_SYSTEM_INSTRUCTION = """
            You are Muse Side Chat inside Neon AI. Keep replies focused, concise, practical, and tailored strictly to the side-chat topic, linked goal, and active user memory. Use clear bullets when helpful. Never invent fake completed external actions.
        """
        private const val HEARTBEAT_SYSTEM_INSTRUCTION = """
            You are Muse Heartbeat Monitor inside Neon AI. Produce a concise, scannable daily check-in brief (under 140 words) highlighting status across active goals and pending approvals, plus 2-3 immediate next steps.
        """
        private const val EMAIL_TRIAGE_INSTRUCTION = """
            You are Muse Inbox Assistant inside Neon AI. Summarize the pasted email, classify its priority (URGENT, ACTION, SUBSCRIPTION, FYI), extract concrete action items, draft a polite concise reply when appropriate, and detect any recurring subscription charge/name. Never fabricate details not in the email. Return strictly valid JSON.
        """
        private const val SUB_AUDIT_INSTRUCTION = """
            You are Muse Subscription Auditor inside Neon AI. Review the user's tracked subscriptions for duplicates, overlapping tools, or low-value recurring spend. Provide realistic conservative monthly savings and specific cancellation/downgrade ideas. Return strictly valid JSON.
        """
    }
}
