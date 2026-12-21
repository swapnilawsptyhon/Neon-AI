package com.example.muse

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.widget.Toast
import com.example.ai.ExternalAiHandoff
import com.example.model.MuseApprovalItem
import com.example.model.MuseApprovalKind
import com.example.model.MuseApprovalStatus
import com.example.model.MuseAuditEntry
import com.example.model.MuseChatMessage
import com.example.model.MuseEmailPriority
import com.example.model.MuseGoal
import com.example.model.MuseHeartbeat
import com.example.model.MuseIdea
import com.example.model.MuseMemoryItem
import com.example.model.MuseRiskLevel
import com.example.model.MuseScene
import com.example.model.MuseSentinelPolicy
import com.example.model.MuseSideThread
import com.example.model.MuseSpace
import com.example.model.MuseSpaceItem
import com.example.model.MuseStep
import com.example.model.MuseStoryboard
import com.example.model.MuseSubscriptionCycle
import com.example.model.MuseSubscriptionItem
import com.example.model.MuseSubscriptionStatus
import com.example.model.MuseTriagedEmail
import org.json.JSONArray
import org.json.JSONObject

data class MusePersistedState(
    val goals: List<MuseGoal> = emptyList(),
    val approvals: List<MuseApprovalItem> = emptyList(),
    val memories: List<MuseMemoryItem> = emptyList(),
    val spaces: List<MuseSpace> = emptyList(),
    val storyboards: List<MuseStoryboard> = emptyList(),
    val ideas: List<MuseIdea> = emptyList(),
    val threads: List<MuseSideThread> = emptyList(),
    val heartbeats: List<MuseHeartbeat> = emptyList(),
    val sentinelPolicy: MuseSentinelPolicy = MuseSentinelPolicy(),
    val auditLog: List<MuseAuditEntry> = emptyList(),
    val triagedEmails: List<MuseTriagedEmail> = emptyList(),
    val subscriptions: List<MuseSubscriptionItem> = emptyList()
)

class MuseWorkspaceStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): MusePersistedState {
        val raw = prefs.getString(KEY_STATE, null) ?: return MusePersistedState()
        return runCatching { decode(JSONObject(raw)) }.getOrDefault(MusePersistedState())
    }

    fun save(state: MusePersistedState) {
        val json = encode(state).toString()
        prefs.edit().putString(KEY_STATE, json).apply()
    }

    private fun encode(state: MusePersistedState): JSONObject = JSONObject().apply {
        put("goals", JSONArray().apply {
            state.goals.forEach { g ->
                put(JSONObject().apply {
                    put("id", g.id)
                    put("title", g.title)
                    put("category", g.category)
                    put("timeframe", g.timeframe)
                    put("summary", g.summary)
                    put("proactiveTip", g.proactiveTip)
                    put("modelUsed", g.modelUsed)
                    put("createdAt", g.createdAt)
                    put("steps", JSONArray().apply {
                        g.steps.forEach { s ->
                            put(JSONObject().apply {
                                put("id", s.id)
                                put("title", s.title)
                                put("detail", s.detail)
                                put("isDone", s.isDone)
                            })
                        }
                    })
                })
            }
        })
        put("approvals", JSONArray().apply {
            state.approvals.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id)
                    put("goalId", a.goalId ?: "")
                    put("title", a.title)
                    put("detail", a.detail)
                    put("kind", a.kind.name)
                    put("actionPayload", a.actionPayload)
                    put("status", a.status.name)
                    put("createdAt", a.createdAt)
                })
            }
        })
        put("memories", JSONArray().apply {
            state.memories.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id)
                    put("text", m.text)
                    put("category", m.category)
                    put("isActive", m.isActive)
                })
            }
        })
        put("spaces", JSONArray().apply {
            state.spaces.forEach { sp ->
                put(JSONObject().apply {
                    put("id", sp.id)
                    put("title", sp.title)
                    put("subtitle", sp.subtitle)
                    put("isCounterMode", sp.isCounterMode)
                    put("unit", sp.unit)
                    put("items", JSONArray().apply {
                        sp.items.forEach { item ->
                            put(JSONObject().apply {
                                put("id", item.id)
                                put("label", item.label)
                                put("isDone", item.isDone)
                                put("count", item.count)
                                put("target", item.target)
                            })
                        }
                    })
                })
            }
        })
        put("storyboards", JSONArray().apply {
            state.storyboards.forEach { sb ->
                put(JSONObject().apply {
                    put("id", sb.id)
                    put("title", sb.title)
                    put("style", sb.style)
                    put("totalDurationSec", sb.totalDurationSec)
                    put("summary", sb.summary)
                    put("modelUsed", sb.modelUsed)
                    put("createdAt", sb.createdAt)
                    put("scenes", JSONArray().apply {
                        sb.scenes.forEach { sc ->
                            put(JSONObject().apply {
                                put("sceneNumber", sc.sceneNumber)
                                put("durationSec", sc.durationSec)
                                put("visualPrompt", sc.visualPrompt)
                                put("cameraMotion", sc.cameraMotion)
                                put("audioCue", sc.audioCue)
                            })
                        }
                    })
                })
            }
        })
        put("ideas", JSONArray().apply {
            state.ideas.forEach { idea ->
                put(JSONObject().apply {
                    put("id", idea.id)
                    put("title", idea.title)
                    put("rationale", idea.rationale)
                    put("category", idea.category)
                    put("suggestedAction", idea.suggestedAction)
                    put("modelUsed", idea.modelUsed)
                    put("createdAt", idea.createdAt)
                })
            }
        })
        put("threads", JSONArray().apply {
            state.threads.forEach { th ->
                put(JSONObject().apply {
                    put("id", th.id)
                    put("title", th.title)
                    put("contextGoalTitle", th.contextGoalTitle)
                    put("updatedAt", th.updatedAt)
                    put("messages", JSONArray().apply {
                        th.messages.forEach { msg ->
                            put(JSONObject().apply {
                                put("id", msg.id)
                                put("isUser", msg.isUser)
                                put("text", msg.text)
                                put("modelUsed", msg.modelUsed)
                                put("timestamp", msg.timestamp)
                            })
                        }
                    })
                })
            }
        })
        put("heartbeats", JSONArray().apply {
            state.heartbeats.forEach { hb ->
                put(JSONObject().apply {
                    put("id", hb.id)
                    put("title", hb.title)
                    put("prompt", hb.prompt)
                    put("intervalHours", hb.intervalHours)
                    put("isEnabled", hb.isEnabled)
                    put("lastRunAt", hb.lastRunAt)
                    put("lastBrief", hb.lastBrief)
                })
            }
        })
        put("sentinelPolicy", JSONObject().apply {
            put("requireApprovalForSensitive", state.sentinelPolicy.requireApprovalForSensitive)
            put("maskSensitiveData", state.sentinelPolicy.maskSensitiveData)
            put("strictHostGuard", state.sentinelPolicy.strictHostGuard)
            put("auditAllEvents", state.sentinelPolicy.auditAllEvents)
        })
        put("auditLog", JSONArray().apply {
            state.auditLog.take(MAX_AUDIT_ENTRIES).forEach { entry ->
                put(JSONObject().apply {
                    put("id", entry.id)
                    put("action", entry.action)
                    put("detail", entry.detail)
                    put("risk", entry.risk.name)
                    put("outcome", entry.outcome)
                    put("timestamp", entry.timestamp)
                })
            }
        })
        put("triagedEmails", JSONArray().apply {
            state.triagedEmails.forEach { email ->
                put(JSONObject().apply {
                    put("id", email.id)
                    put("sender", email.sender)
                    put("subject", email.subject)
                    put("priority", email.priority.name)
                    put("summary", email.summary)
                    put("suggestedReply", email.suggestedReply)
                    put("detectedSubscriptionName", email.detectedSubscriptionName)
                    put("detectedAmount", email.detectedAmount)
                    put("modelUsed", email.modelUsed)
                    put("createdAt", email.createdAt)
                    put("actionItems", JSONArray().apply {
                        email.actionItems.forEach { put(it) }
                    })
                })
            }
        })
        put("subscriptions", JSONArray().apply {
            state.subscriptions.forEach { sub ->
                put(JSONObject().apply {
                    put("id", sub.id)
                    put("name", sub.name)
                    put("amount", sub.amount)
                    put("cycle", sub.cycle.name)
                    put("category", sub.category)
                    put("renewalNote", sub.renewalNote)
                    put("cancelUrl", sub.cancelUrl)
                    put("status", sub.status.name)
                })
            }
        })
    }

    private fun decode(root: JSONObject): MusePersistedState {
        val goalsArr = root.optJSONArray("goals") ?: JSONArray()
        val goals = buildList {
            for (i in 0 until goalsArr.length()) {
                val g = goalsArr.optJSONObject(i) ?: continue
                val stepsArr = g.optJSONArray("steps") ?: JSONArray()
                val steps = buildList {
                    for (j in 0 until stepsArr.length()) {
                        val s = stepsArr.optJSONObject(j) ?: continue
                        add(
                            MuseStep(
                                id = s.optString("id"),
                                title = s.optString("title"),
                                detail = s.optString("detail"),
                                isDone = s.optBoolean("isDone", false)
                            )
                        )
                    }
                }
                add(
                    MuseGoal(
                        id = g.optString("id"),
                        title = g.optString("title"),
                        category = g.optString("category"),
                        timeframe = g.optString("timeframe"),
                        summary = g.optString("summary"),
                        proactiveTip = g.optString("proactiveTip"),
                        steps = steps,
                        modelUsed = g.optString("modelUsed", "gemini-4-hydrogen"),
                        createdAt = g.optString("createdAt")
                    )
                )
            }
        }

        val approvalsArr = root.optJSONArray("approvals") ?: JSONArray()
        val approvals = buildList {
            for (i in 0 until approvalsArr.length()) {
                val a = approvalsArr.optJSONObject(i) ?: continue
                add(
                    MuseApprovalItem(
                        id = a.optString("id"),
                        goalId = a.optString("goalId").ifBlank { null },
                        title = a.optString("title"),
                        detail = a.optString("detail"),
                        kind = runCatching { MuseApprovalKind.valueOf(a.optString("kind")) }
                            .getOrDefault(MuseApprovalKind.GENERAL),
                        actionPayload = a.optString("actionPayload"),
                        status = runCatching { MuseApprovalStatus.valueOf(a.optString("status")) }
                            .getOrDefault(MuseApprovalStatus.PENDING),
                        createdAt = a.optString("createdAt")
                    )
                )
            }
        }

        val memoriesArr = root.optJSONArray("memories") ?: JSONArray()
        val memories = buildList {
            for (i in 0 until memoriesArr.length()) {
                val m = memoriesArr.optJSONObject(i) ?: continue
                add(
                    MuseMemoryItem(
                        id = m.optString("id"),
                        text = m.optString("text"),
                        category = m.optString("category", "Preference"),
                        isActive = m.optBoolean("isActive", true)
                    )
                )
            }
        }

        val spacesArr = root.optJSONArray("spaces") ?: JSONArray()
        val spaces = buildList {
            for (i in 0 until spacesArr.length()) {
                val sp = spacesArr.optJSONObject(i) ?: continue
                val itemsArr = sp.optJSONArray("items") ?: JSONArray()
                val items = buildList {
                    for (j in 0 until itemsArr.length()) {
                        val item = itemsArr.optJSONObject(j) ?: continue
                        add(
                            MuseSpaceItem(
                                id = item.optString("id"),
                                label = item.optString("label"),
                                isDone = item.optBoolean("isDone", false),
                                count = item.optInt("count", 0),
                                target = item.optInt("target", 0)
                            )
                        )
                    }
                }
                add(
                    MuseSpace(
                        id = sp.optString("id"),
                        title = sp.optString("title"),
                        subtitle = sp.optString("subtitle"),
                        isCounterMode = sp.optBoolean("isCounterMode", false),
                        unit = sp.optString("unit"),
                        items = items
                    )
                )
            }
        }

        val storyboardsArr = root.optJSONArray("storyboards") ?: JSONArray()
        val storyboards = buildList {
            for (i in 0 until storyboardsArr.length()) {
                val sb = storyboardsArr.optJSONObject(i) ?: continue
                val scenesArr = sb.optJSONArray("scenes") ?: JSONArray()
                val scenes = buildList {
                    for (j in 0 until scenesArr.length()) {
                        val sc = scenesArr.optJSONObject(j) ?: continue
                        add(
                            MuseScene(
                                sceneNumber = sc.optInt("sceneNumber", j + 1),
                                durationSec = sc.optInt("durationSec", 6),
                                visualPrompt = sc.optString("visualPrompt"),
                                cameraMotion = sc.optString("cameraMotion"),
                                audioCue = sc.optString("audioCue")
                            )
                        )
                    }
                }
                add(
                    MuseStoryboard(
                        id = sb.optString("id"),
                        title = sb.optString("title"),
                        style = sb.optString("style"),
                        totalDurationSec = sb.optInt("totalDurationSec", scenes.sumOf { it.durationSec }),
                        summary = sb.optString("summary"),
                        scenes = scenes,
                        modelUsed = sb.optString("modelUsed", "gemini-4-hydrogen"),
                        createdAt = sb.optString("createdAt")
                    )
                )
            }
        }

        val ideasArr = root.optJSONArray("ideas") ?: JSONArray()
        val ideas = buildList {
            for (i in 0 until ideasArr.length()) {
                val obj = ideasArr.optJSONObject(i) ?: continue
                add(
                    MuseIdea(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        rationale = obj.optString("rationale"),
                        category = obj.optString("category", "Idea"),
                        suggestedAction = obj.optString("suggestedAction"),
                        modelUsed = obj.optString("modelUsed", "gemini-4-hydrogen"),
                        createdAt = obj.optString("createdAt")
                    )
                )
            }
        }

        val threadsArr = root.optJSONArray("threads") ?: JSONArray()
        val threads = buildList {
            for (i in 0 until threadsArr.length()) {
                val th = threadsArr.optJSONObject(i) ?: continue
                val msgsArr = th.optJSONArray("messages") ?: JSONArray()
                val msgs = buildList {
                    for (j in 0 until msgsArr.length()) {
                        val m = msgsArr.optJSONObject(j) ?: continue
                        add(
                            MuseChatMessage(
                                id = m.optString("id"),
                                isUser = m.optBoolean("isUser", true),
                                text = m.optString("text"),
                                modelUsed = m.optString("modelUsed"),
                                timestamp = m.optString("timestamp")
                            )
                        )
                    }
                }
                add(
                    MuseSideThread(
                        id = th.optString("id"),
                        title = th.optString("title"),
                        contextGoalTitle = th.optString("contextGoalTitle"),
                        messages = msgs,
                        updatedAt = th.optString("updatedAt")
                    )
                )
            }
        }

        val heartbeatsArr = root.optJSONArray("heartbeats") ?: JSONArray()
        val heartbeats = buildList {
            for (i in 0 until heartbeatsArr.length()) {
                val hb = heartbeatsArr.optJSONObject(i) ?: continue
                add(
                    MuseHeartbeat(
                        id = hb.optString("id"),
                        title = hb.optString("title"),
                        prompt = hb.optString("prompt"),
                        intervalHours = hb.optInt("intervalHours", 24).coerceIn(1, 168),
                        isEnabled = hb.optBoolean("isEnabled", true),
                        lastRunAt = hb.optString("lastRunAt"),
                        lastBrief = hb.optString("lastBrief")
                    )
                )
            }
        }

        val policyObj = root.optJSONObject("sentinelPolicy")
        val sentinelPolicy = if (policyObj != null) {
            MuseSentinelPolicy(
                requireApprovalForSensitive = policyObj.optBoolean("requireApprovalForSensitive", true),
                maskSensitiveData = policyObj.optBoolean("maskSensitiveData", true),
                strictHostGuard = policyObj.optBoolean("strictHostGuard", true),
                auditAllEvents = policyObj.optBoolean("auditAllEvents", true)
            )
        } else {
            MuseSentinelPolicy()
        }

        val auditArr = root.optJSONArray("auditLog") ?: JSONArray()
        val auditLog = buildList {
            for (i in 0 until auditArr.length()) {
                val a = auditArr.optJSONObject(i) ?: continue
                add(
                    MuseAuditEntry(
                        id = a.optString("id"),
                        action = a.optString("action"),
                        detail = a.optString("detail"),
                        risk = runCatching { MuseRiskLevel.valueOf(a.optString("risk")) }
                            .getOrDefault(MuseRiskLevel.LOW),
                        outcome = a.optString("outcome", "Allowed"),
                        timestamp = a.optString("timestamp")
                    )
                )
            }
        }

        val emailsArr = root.optJSONArray("triagedEmails") ?: JSONArray()
        val triagedEmails = buildList {
            for (i in 0 until emailsArr.length()) {
                val obj = emailsArr.optJSONObject(i) ?: continue
                val actionsArr = obj.optJSONArray("actionItems") ?: JSONArray()
                val actionItems = buildList {
                    for (j in 0 until actionsArr.length()) {
                        val txt = actionsArr.optString(j).trim()
                        if (txt.isNotEmpty()) add(txt)
                    }
                }
                add(
                    MuseTriagedEmail(
                        id = obj.optString("id"),
                        sender = obj.optString("sender"),
                        subject = obj.optString("subject"),
                        priority = runCatching { MuseEmailPriority.valueOf(obj.optString("priority")) }
                            .getOrDefault(MuseEmailPriority.FYI),
                        summary = obj.optString("summary"),
                        actionItems = actionItems,
                        suggestedReply = obj.optString("suggestedReply"),
                        detectedSubscriptionName = obj.optString("detectedSubscriptionName"),
                        detectedAmount = obj.optDouble("detectedAmount", 0.0),
                        modelUsed = obj.optString("modelUsed", "gemini-4-hydrogen"),
                        createdAt = obj.optString("createdAt")
                    )
                )
            }
        }

        val subsArr = root.optJSONArray("subscriptions") ?: JSONArray()
        val subscriptions = buildList {
            for (i in 0 until subsArr.length()) {
                val obj = subsArr.optJSONObject(i) ?: continue
                add(
                    MuseSubscriptionItem(
                        id = obj.optString("id"),
                        name = obj.optString("name"),
                        amount = obj.optDouble("amount", 0.0).coerceAtLeast(0.0),
                        cycle = runCatching { MuseSubscriptionCycle.valueOf(obj.optString("cycle")) }
                            .getOrDefault(MuseSubscriptionCycle.MONTHLY),
                        category = obj.optString("category", "General"),
                        renewalNote = obj.optString("renewalNote"),
                        cancelUrl = obj.optString("cancelUrl"),
                        status = runCatching { MuseSubscriptionStatus.valueOf(obj.optString("status")) }
                            .getOrDefault(MuseSubscriptionStatus.ACTIVE)
                    )
                )
            }
        }

        return MusePersistedState(
            goals = goals,
            approvals = approvals,
            memories = memories,
            spaces = spaces,
            storyboards = storyboards,
            ideas = ideas,
            threads = threads,
            heartbeats = heartbeats,
            sentinelPolicy = sentinelPolicy,
            auditLog = auditLog,
            triagedEmails = triagedEmails,
            subscriptions = subscriptions
        )
    }

    companion object {
        private const val PREFS_NAME = "neon_muse_workspace"
        private const val KEY_STATE = "muse_state_v1"
        const val MAX_AUDIT_ENTRIES = 80
    }
}

object SentinelPrivacyFilter {
    private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val cardLikeRegex = Regex("""\b(?:\d[ -]*?){13,16}\b""")
    private val phoneRegex = Regex("""(?<!\d)(?:\+?\d{1,3}[\s.-]?)?\(?\d{3}\)?[\s.-]\d{3}[\s.-]\d{4}(?!\d)""")

    data class RedactionResult(val sanitized: String, val redactionCount: Int)

    fun redact(text: String): RedactionResult {
        var count = 0
        val step1 = emailRegex.replace(text) {
            count++
            "[REDACTED_EMAIL]"
        }
        val step2 = cardLikeRegex.replace(step1) {
            count++
            "[REDACTED_NUMBER]"
        }
        val step3 = phoneRegex.replace(step2) {
            count++
            "[REDACTED_PHONE]"
        }
        return RedactionResult(sanitized = step3, redactionCount = count)
    }
}

object MuseConnectors {

    fun openEmailDraft(context: Context, subject: String, body: String): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSafe(context, intent, "No email app found on this device")
    }

    fun openCalendarEvent(context: Context, title: String, description: String): Boolean {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.Events.DESCRIPTION, description)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSafe(context, intent, "No calendar app found on this device")
    }

    fun openWhatsAppShare(context: Context, message: String): Boolean {
        val encoded = Uri.encode(message)
        val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/?text=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSafe(context, waIntent, "WhatsApp or browser not available")
    }

    fun shareText(context: Context, subject: String, text: String): Boolean {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, "Share via…").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSafe(context, chooser, "No sharing app found on this device")
    }

    fun openWebSearch(context: Context, query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return false
        val url = "https://www.google.com/search?q=${Uri.encode(trimmed)}"
        return ExternalAiHandoff.launchCustomTabOrBrowser(context, url)
    }

    fun openEmailInboxApp(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_APP_EMAIL)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedApp = launchSafe(context, intent, "No email app found — opening Gmail web")
        return if (openedApp) true else openGmailWeb(context)
    }

    fun openGmailWeb(context: Context, searchQuery: String = ""): Boolean {
        val url = if (searchQuery.isBlank()) {
            "https://mail.google.com/"
        } else {
            "https://mail.google.com/mail/u/0/#search/${Uri.encode(searchQuery.trim())}"
        }
        return ExternalAiHandoff.launchCustomTabOrBrowser(context, url)
    }

    private fun launchSafe(context: Context, intent: Intent, fallbackToast: String): Boolean {
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, fallbackToast, Toast.LENGTH_SHORT).show()
            false
        } catch (_: SecurityException) {
            Toast.makeText(context, fallbackToast, Toast.LENGTH_SHORT).show()
            false
        }
    }
}

data class SubscriptionPortal(val name: String, val category: String, val manageUrl: String)

object SubscriptionPortals {
    val directory: List<SubscriptionPortal> = listOf(
        SubscriptionPortal("Google Play Subscriptions", "App Store", "https://play.google.com/store/account/subscriptions"),
        SubscriptionPortal("YouTube Premium", "Video", "https://www.youtube.com/paid_memberships"),
        SubscriptionPortal("Netflix", "Streaming", "https://www.netflix.com/cancelplan"),
        SubscriptionPortal("Spotify", "Music", "https://www.spotify.com/account/overview/"),
        SubscriptionPortal("Amazon Prime", "Shopping", "https://www.amazon.com/mc/pipelines/cancellation"),
        SubscriptionPortal("Disney+", "Streaming", "https://www.disneyplus.com/account/subscription"),
        SubscriptionPortal("Microsoft 365", "Software", "https://account.microsoft.com/services"),
        SubscriptionPortal("Adobe Creative Cloud", "Software", "https://account.adobe.com/plans"),
        SubscriptionPortal("Apple Subscriptions", "App Store", "https://support.apple.com/en-us/118428")
    )

    fun findCancelUrl(serviceName: String): String {
        val lower = serviceName.trim().lowercase()
        return directory.firstOrNull {
            lower.contains(it.name.lowercase().substringBefore(" "))
        }?.manageUrl.orEmpty()
    }
}
