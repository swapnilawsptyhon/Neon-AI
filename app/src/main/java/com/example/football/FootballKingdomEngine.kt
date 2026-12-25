package com.example.football

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Pure domain logic for XP, levels, ranks, streaks, badges, titles, and AI coach context.
 */
object FootballKingdomEngine {
    const val XP_PER_LEVEL = 200
    const val XP_PER_PATH_LEVEL = 150
    const val XP_PER_CORRECT_QUIZ_ANSWER = 25
    const val QUIZ_COMPLETION_BONUS_XP = 30
    private const val MAX_HISTORY_SIZE = 40

    fun todayIso(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun nowLabel(): String =
        SimpleDateFormat("MMM d • HH:mm", Locale.US).format(Date())

    fun rankForXp(totalXp: Int): FootballRank {
        val safeXp = totalXp.coerceAtLeast(0)
        return FootballRank.ordered.lastOrNull { safeXp >= it.minXp } ?: FootballRank.ROOKIE
    }

    fun nextRankFor(rank: FootballRank): FootballRank? {
        val ordered = FootballRank.ordered
        val idx = ordered.indexOf(rank)
        return if (idx in 0 until ordered.lastIndex) ordered[idx + 1] else null
    }

    fun levelForXp(totalXp: Int): Int =
        (totalXp.coerceAtLeast(0) / XP_PER_LEVEL) + 1

    fun pathLevelForXp(xp: Int): Int =
        (xp.coerceAtLeast(0) / XP_PER_PATH_LEVEL) + 1

    fun pathProgressFraction(xp: Int): Float =
        ((xp.coerceAtLeast(0) % XP_PER_PATH_LEVEL).toFloat() / XP_PER_PATH_LEVEL.toFloat())
            .coerceIn(0f, 1f)

    fun rankSummaryFor(totalXp: Int): KingdomRankSummary {
        val safeXp = totalXp.coerceAtLeast(0)
        val current = rankForXp(safeXp)
        val next = nextRankFor(current)
        val level = levelForXp(safeXp)
        val xpIntoLevel = safeXp % XP_PER_LEVEL
        val levelFraction = (xpIntoLevel.toFloat() / XP_PER_LEVEL.toFloat()).coerceIn(0f, 1f)

        val rankFraction: Float
        val toNext: Int
        if (next == null) {
            rankFraction = 1f
            toNext = 0
        } else {
            val span = (next.minXp - current.minXp).coerceAtLeast(1)
            rankFraction = ((safeXp - current.minXp).toFloat() / span.toFloat()).coerceIn(0f, 1f)
            toNext = (next.minXp - safeXp).coerceAtLeast(0)
        }
        return KingdomRankSummary(
            currentRank = current,
            nextRank = next,
            level = level,
            levelProgressFraction = levelFraction,
            xpIntoLevel = xpIntoLevel,
            xpPerLevel = XP_PER_LEVEL,
            rankProgressFraction = rankFraction,
            xpToNextRank = toNext
        )
    }

    fun challengeClaimKey(challenge: DailyChallenge): String =
        "${challenge.dateIso}_${challenge.id}"

    fun isChallengeClaimed(progress: FootballPlayerProgress, challenge: DailyChallenge): Boolean =
        challengeClaimKey(challenge) in progress.claimedChallengeKeys

    fun updateStreak(lastDateIso: String, currentStreak: Int, todayDateIso: String): Int {
        if (lastDateIso == todayDateIso) {
            return currentStreak.coerceAtLeast(1)
        }
        if (isPreviousDay(lastDateIso, todayDateIso)) {
            return currentStreak.coerceAtLeast(0) + 1
        }
        return 1
    }

    private fun isPreviousDay(earlierIso: String, laterIso: String): Boolean {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val earlier = runCatching { fmt.parse(earlierIso) }.getOrNull() ?: return false
        val later = runCatching { fmt.parse(laterIso) }.getOrNull() ?: return false
        val cal = Calendar.getInstance().apply {
            time = earlier
            add(Calendar.DAY_OF_YEAR, 1)
        }
        return fmt.format(cal.time) == fmt.format(later)
    }

    fun evaluateBadges(progress: FootballPlayerProgress): List<FootballBadge> {
        val rank = rankForXp(progress.totalXp)
        return FootballKingdomCatalog.badgeDefinitions.map { (id, title, req) ->
            val unlocked = when (id) {
                "first_session" -> progress.totalSessionsLogged >= 1
                "five_sessions" -> progress.totalSessionsLogged >= 5
                "fifteen_sessions" -> progress.totalSessionsLogged >= 15
                "streak_three" -> progress.streakDays >= 3
                "streak_seven" -> progress.streakDays >= 7
                "quiz_first" -> progress.quizzesCompleted >= 1
                "quiz_ace" -> progress.bestQuizScorePercent >= 80
                "path_mastery" -> (progress.pathXp[ProgressionPath.BALL_MASTERY.id] ?: 0) >= 250
                "path_dribble" -> (progress.pathXp[ProgressionPath.DRIBBLE_KING.id] ?: 0) >= 250
                "path_goal" -> (progress.pathXp[ProgressionPath.GOAL_MACHINE.id] ?: 0) >= 250
                "path_genius" -> (progress.pathXp[ProgressionPath.FOOTBALL_GENIUS.id] ?: 0) >= 250
                "rank_king" -> rank == FootballRank.FOOTBALL_KING
                else -> false
            }
            FootballBadge(
                id = id,
                title = title,
                description = req,
                requirementLabel = req,
                isUnlocked = unlocked
            )
        }
    }

    fun evaluateTitles(progress: FootballPlayerProgress): List<UnlockableTitle> {
        val rank = rankForXp(progress.totalXp)
        return FootballKingdomCatalog.titleDefinitions.map { (id, label, req) ->
            val unlocked = when (id) {
                "title_challenger" -> true
                "title_technician" -> progress.totalSessionsLogged >= 3
                "title_tactician" -> progress.bestQuizScorePercent >= 70
                "title_finisher" -> (progress.pathXp[ProgressionPath.GOAL_MACHINE.id] ?: 0) >= 250
                "title_maestro" -> rank.ordinal >= FootballRank.ELITE.ordinal
                "title_monarch" -> rank == FootballRank.FOOTBALL_KING
                else -> false
            }
            UnlockableTitle(
                id = id,
                label = label,
                requirementLabel = req,
                isUnlocked = unlocked
            )
        }
    }

    fun equippedTitleLabel(progress: FootballPlayerProgress): String {
        val titles = evaluateTitles(progress)
        return titles.firstOrNull { it.id == progress.equippedTitleId && it.isUnlocked }?.label
            ?: "Pitch Challenger"
    }

    fun completeSkill(
        progress: FootballPlayerProgress,
        skill: FootballSkill,
        todayDateIso: String = todayIso(),
        timestampLabel: String = nowLabel()
    ): FootballPlayerProgress {
        val updatedPathXp = progress.pathXp.toMutableMap().apply {
            put(skill.path.id, (get(skill.path.id) ?: 0) + skill.xpReward)
        }
        val updatedCounts = progress.completedSkillCounts.toMutableMap().apply {
            put(skill.id, (get(skill.id) ?: 0) + 1)
        }
        val entry = ProgressHistoryEntry(
            id = "hist_${UUID.randomUUID().toString().take(8)}",
            title = skill.name,
            subtitle = "${skill.path.title} • ${skill.durationMinutes} min drill",
            xpDelta = skill.xpReward,
            path = skill.path,
            timestampLabel = timestampLabel
        )
        return progress.copy(
            totalXp = progress.totalXp + skill.xpReward,
            pathXp = updatedPathXp,
            completedSkillCounts = updatedCounts,
            totalSessionsLogged = progress.totalSessionsLogged + 1,
            streakDays = updateStreak(progress.lastActiveDateIso, progress.streakDays, todayDateIso),
            lastActiveDateIso = todayDateIso,
            history = (listOf(entry) + progress.history).take(MAX_HISTORY_SIZE)
        )
    }

    fun completeDailyChallenge(
        progress: FootballPlayerProgress,
        challenge: DailyChallenge,
        todayDateIso: String = todayIso(),
        timestampLabel: String = nowLabel()
    ): FootballPlayerProgress {
        val key = challengeClaimKey(challenge)
        if (key in progress.claimedChallengeKeys) return progress
        val updatedPathXp = progress.pathXp.toMutableMap().apply {
            put(challenge.path.id, (get(challenge.path.id) ?: 0) + challenge.xpReward)
        }
        val entry = ProgressHistoryEntry(
            id = "hist_${UUID.randomUUID().toString().take(8)}",
            title = "Daily: ${challenge.title}",
            subtitle = "${challenge.path.title} challenge cleared",
            xpDelta = challenge.xpReward,
            path = challenge.path,
            timestampLabel = timestampLabel
        )
        return progress.copy(
            totalXp = progress.totalXp + challenge.xpReward,
            pathXp = updatedPathXp,
            claimedChallengeKeys = progress.claimedChallengeKeys + key,
            totalSessionsLogged = progress.totalSessionsLogged + 1,
            streakDays = updateStreak(progress.lastActiveDateIso, progress.streakDays, todayDateIso),
            lastActiveDateIso = todayDateIso,
            history = (listOf(entry) + progress.history).take(MAX_HISTORY_SIZE)
        )
    }

    fun recordQuizResult(
        progress: FootballPlayerProgress,
        correctCount: Int,
        totalQuestions: Int,
        todayDateIso: String = todayIso(),
        timestampLabel: String = nowLabel()
    ): Pair<FootballPlayerProgress, Int> {
        val safeTotal = totalQuestions.coerceAtLeast(1)
        val safeCorrect = correctCount.coerceIn(0, safeTotal)
        val percent = ((safeCorrect * 100f) / safeTotal).toInt().coerceIn(0, 100)
        val earnedXp = (safeCorrect * XP_PER_CORRECT_QUIZ_ANSWER) + QUIZ_COMPLETION_BONUS_XP
        val geniusPathId = ProgressionPath.FOOTBALL_GENIUS.id
        val updatedPathXp = progress.pathXp.toMutableMap().apply {
            put(geniusPathId, (get(geniusPathId) ?: 0) + earnedXp)
        }
        val entry = ProgressHistoryEntry(
            id = "hist_${UUID.randomUUID().toString().take(8)}",
            title = "Football Quiz ($safeCorrect/$safeTotal)",
            subtitle = "$percent% accuracy • Football Genius",
            xpDelta = earnedXp,
            path = ProgressionPath.FOOTBALL_GENIUS,
            timestampLabel = timestampLabel
        )
        val updated = progress.copy(
            totalXp = progress.totalXp + earnedXp,
            pathXp = updatedPathXp,
            quizzesCompleted = progress.quizzesCompleted + 1,
            bestQuizScorePercent = maxOf(progress.bestQuizScorePercent, percent),
            totalQuizCorrect = progress.totalQuizCorrect + safeCorrect,
            totalQuizAnswered = progress.totalQuizAnswered + safeTotal,
            streakDays = updateStreak(progress.lastActiveDateIso, progress.streakDays, todayDateIso),
            lastActiveDateIso = todayDateIso,
            history = (listOf(entry) + progress.history).take(MAX_HISTORY_SIZE)
        )
        return updated to earnedXp
    }

    fun buildCoachContextPrompt(
        progress: FootballPlayerProgress,
        userQuestion: String,
        preferences: List<String> = emptyList()
    ): String {
        val summary = rankSummaryFor(progress.totalXp)
        val strongest = ProgressionPath.entries
            .maxByOrNull { progress.pathXp[it.id] ?: 0 }
            ?.title ?: "Ball Mastery"
        return """
            You are the AI Football Coach inside Neon Football Kingdom (text coaching only; you do NOT watch or analyze video footage, so never claim to inspect video).
            Player Profile:
            - Name: ${progress.playerName}
            - Position: ${progress.preferredPosition} (${progress.preferredFoot}-footed)
            - Rank: ${summary.currentRank.title} (Level ${summary.level}, ${progress.totalXp} XP)
            - Sessions Logged: ${progress.totalSessionsLogged}, Streak: ${progress.streakDays} day(s)
            - Strongest Path: $strongest
            - Quiz Best: ${progress.bestQuizScorePercent}%

            Saved training preferences (context only):
            ${preferences.joinToString("\n") { "- $it" }.ifBlank { "None." }}

            Answer with practical, encouraging coaching cues, realistic drill durations/reps, and honest text-only advice.

            PLAYER QUESTION:
            $userQuestion
        """.trimIndent()
    }
}
