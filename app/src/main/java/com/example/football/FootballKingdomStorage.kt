package com.example.football

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Storage contract for local Neon Football Kingdom progression.
 */
interface FootballKingdomRepository {
    fun loadProgress(): FootballPlayerProgress
    fun saveProgress(progress: FootballPlayerProgress)
    fun resetProgress()
}

class SharedPreferencesFootballKingdomStorage(
    context: Context
) : FootballKingdomRepository {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadProgress(): FootballPlayerProgress {
        val raw = prefs.getString(KEY_PROGRESS, null) ?: return FootballPlayerProgress()
        return runCatching {
            val obj = JSONObject(raw)
            val pathXpObj = obj.optJSONObject("pathXp") ?: JSONObject()
            val pathXp = buildMap {
                pathXpObj.keys().forEach { key ->
                    put(key, pathXpObj.optInt(key, 0).coerceAtLeast(0))
                }
            }
            val skillObj = obj.optJSONObject("completedSkillCounts") ?: JSONObject()
            val skillCounts = buildMap {
                skillObj.keys().forEach { key ->
                    put(key, skillObj.optInt(key, 0).coerceAtLeast(0))
                }
            }
            val claimedArr = obj.optJSONArray("claimedChallengeKeys") ?: JSONArray()
            val claimedKeys = buildSet {
                for (i in 0 until claimedArr.length()) {
                    val value = claimedArr.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
            val historyArr = obj.optJSONArray("history") ?: JSONArray()
            val history = buildList {
                for (i in 0 until historyArr.length()) {
                    val h = historyArr.optJSONObject(i) ?: continue
                    val id = h.optString("id").trim()
                    val title = h.optString("title").trim()
                    if (id.isEmpty() || title.isEmpty()) continue
                    val path = ProgressionPath.fromId(h.optString("path")) ?: ProgressionPath.FOOTBALL_KING
                    add(
                        ProgressHistoryEntry(
                            id = id,
                            title = title,
                            subtitle = h.optString("subtitle"),
                            xpDelta = h.optInt("xpDelta", 0),
                            path = path,
                            timestampLabel = h.optString("timestampLabel")
                        )
                    )
                }
            }
            FootballPlayerProgress(
                playerName = obj.optString("playerName", "Rising Star").ifBlank { "Rising Star" },
                preferredPosition = obj.optString("preferredPosition", "Midfielder").ifBlank { "Midfielder" },
                preferredFoot = obj.optString("preferredFoot", "Right").ifBlank { "Right" },
                totalXp = obj.optInt("totalXp", 0).coerceAtLeast(0),
                pathXp = pathXp,
                completedSkillCounts = skillCounts,
                claimedChallengeKeys = claimedKeys,
                totalSessionsLogged = obj.optInt("totalSessionsLogged", 0).coerceAtLeast(0),
                streakDays = obj.optInt("streakDays", 0).coerceAtLeast(0),
                lastActiveDateIso = obj.optString("lastActiveDateIso", ""),
                quizzesCompleted = obj.optInt("quizzesCompleted", 0).coerceAtLeast(0),
                bestQuizScorePercent = obj.optInt("bestQuizScorePercent", 0).coerceIn(0, 100),
                totalQuizCorrect = obj.optInt("totalQuizCorrect", 0).coerceAtLeast(0),
                totalQuizAnswered = obj.optInt("totalQuizAnswered", 0).coerceAtLeast(0),
                equippedTitleId = obj.optString("equippedTitleId", "title_challenger").ifBlank { "title_challenger" },
                history = history
            )
        }.getOrElse {
            FootballPlayerProgress()
        }
    }

    override fun saveProgress(progress: FootballPlayerProgress) {
        val obj = JSONObject().apply {
            put("playerName", progress.playerName.trim().take(28))
            put("preferredPosition", progress.preferredPosition.trim().take(24))
            put("preferredFoot", progress.preferredFoot.trim().take(12))
            put("totalXp", progress.totalXp.coerceAtLeast(0))
            put("pathXp", JSONObject().apply {
                progress.pathXp.forEach { (k, v) -> put(k, v.coerceAtLeast(0)) }
            })
            put("completedSkillCounts", JSONObject().apply {
                progress.completedSkillCounts.forEach { (k, v) -> put(k, v.coerceAtLeast(0)) }
            })
            put("claimedChallengeKeys", JSONArray().apply {
                progress.claimedChallengeKeys.take(200).forEach { put(it) }
            })
            put("totalSessionsLogged", progress.totalSessionsLogged.coerceAtLeast(0))
            put("streakDays", progress.streakDays.coerceAtLeast(0))
            put("lastActiveDateIso", progress.lastActiveDateIso)
            put("quizzesCompleted", progress.quizzesCompleted.coerceAtLeast(0))
            put("bestQuizScorePercent", progress.bestQuizScorePercent.coerceIn(0, 100))
            put("totalQuizCorrect", progress.totalQuizCorrect.coerceAtLeast(0))
            put("totalQuizAnswered", progress.totalQuizAnswered.coerceAtLeast(0))
            put("equippedTitleId", progress.equippedTitleId)
            put("history", JSONArray().apply {
                progress.history.take(MAX_HISTORY_ENTRIES).forEach { entry ->
                    put(
                        JSONObject().apply {
                            put("id", entry.id)
                            put("title", entry.title)
                            put("subtitle", entry.subtitle)
                            put("xpDelta", entry.xpDelta)
                            put("path", entry.path.id)
                            put("timestampLabel", entry.timestampLabel)
                        }
                    )
                }
            })
        }
        prefs.edit().putString(KEY_PROGRESS, obj.toString()).apply()
    }

    override fun resetProgress() {
        prefs.edit().remove(KEY_PROGRESS).apply()
    }

    companion object {
        private const val PREFS_NAME = "neon_football_kingdom_prefs"
        private const val KEY_PROGRESS = "player_progress_v1"
        private const val MAX_HISTORY_ENTRIES = 40
    }
}

class InMemoryFootballKingdomStorage(
    initial: FootballPlayerProgress = FootballPlayerProgress()
) : FootballKingdomRepository {
    private var snapshot: FootballPlayerProgress = initial
    override fun loadProgress(): FootballPlayerProgress = snapshot
    override fun saveProgress(progress: FootballPlayerProgress) {
        snapshot = progress
    }
    override fun resetProgress() {
        snapshot = FootballPlayerProgress()
    }
}
