package com.example.football

import com.example.model.FlightSortOption
import com.example.travel.FlightBookingValidator
import com.example.travel.LiveFlightOffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FootballKingdomEngineTest {

    @Test
    fun difficultyRoundsHaveDistinctQuestionsWithExplanations() {
        val starter = FootballKingdomCatalog.questionsForQuiz(QuizDifficulty.FOUNDATIONS)
        val advanced = FootballKingdomCatalog.questionsForQuiz(QuizDifficulty.ADVANCED)
        assertEquals(5, starter.size)
        assertEquals(5, advanced.size)
        assertTrue(starter.map { it.id }.intersect(advanced.map { it.id }.toSet()).isEmpty())
        assertTrue((starter + advanced).all { it.correctIndex in it.options.indices && it.explanation.isNotBlank() })
    }

    @Test
    fun rankProgression_matchesExpectedThresholds() {
        assertEquals(FootballRank.ROOKIE, FootballKingdomEngine.rankForXp(0))
        assertEquals(FootballRank.AMATEUR, FootballKingdomEngine.rankForXp(300))
        assertEquals(FootballRank.PRO, FootballKingdomEngine.rankForXp(900))
        assertEquals(FootballRank.ELITE, FootballKingdomEngine.rankForXp(1800))
        assertEquals(FootballRank.LEGEND, FootballKingdomEngine.rankForXp(3200))
        assertEquals(FootballRank.FOOTBALL_KING, FootballKingdomEngine.rankForXp(5200))
    }

    @Test
    fun dailyChallenge_isIdempotentPerDateAndUpdatesStreak() {
        val date1 = "2026-12-23"
        val date2 = "2026-12-24"
        val challenge1 = FootballKingdomCatalog.dailyChallengesForDate(date1).first()
        val challenge2 = FootballKingdomCatalog.dailyChallengesForDate(date2).first()

        val afterFirst = FootballKingdomEngine.completeDailyChallenge(
            FootballPlayerProgress(),
            challenge1,
            todayDateIso = date1,
            timestampLabel = "Dec 23"
        )
        assertEquals(1, afterFirst.streakDays)
        assertEquals(challenge1.xpReward, afterFirst.totalXp)

        // Claiming same challenge twice does not award duplicate XP
        val afterDuplicate = FootballKingdomEngine.completeDailyChallenge(
            afterFirst,
            challenge1,
            todayDateIso = date1,
            timestampLabel = "Dec 23"
        )
        assertEquals(afterFirst.totalXp, afterDuplicate.totalXp)

        val afterNextDay = FootballKingdomEngine.completeDailyChallenge(
            afterDuplicate,
            challenge2,
            todayDateIso = date2,
            timestampLabel = "Dec 24"
        )
        assertEquals(2, afterNextDay.streakDays)
    }

    @Test
    fun completeSkill_awardsXpAndUnlocksFirstSessionBadge() {
        val skill = FootballKingdomCatalog.skills.first()
        val updated = FootballKingdomEngine.completeSkill(
            FootballPlayerProgress(),
            skill,
            todayDateIso = "2026-12-24",
            timestampLabel = "Dec 24"
        )
        assertEquals(skill.xpReward, updated.totalXp)
        assertEquals(1, updated.totalSessionsLogged)
        assertEquals(1, updated.completedSkillCounts[skill.id])

        val badges = FootballKingdomEngine.evaluateBadges(updated)
        assertTrue(badges.first { it.id == "first_session" }.isUnlocked)
    }

    @Test
    fun recordQuizResult_updatesAccuracyAndAwardsGeniusXp() {
        val (updated, earnedXp) = FootballKingdomEngine.recordQuizResult(
            progress = FootballPlayerProgress(),
            correctCount = 4,
            totalQuestions = 5,
            todayDateIso = "2026-12-24",
            timestampLabel = "Dec 24"
        )
        assertEquals(130, earnedXp)
        assertEquals(80, updated.bestQuizScorePercent)
        assertEquals(1, updated.quizzesCompleted)
        assertEquals(130, updated.pathXp[ProgressionPath.FOOTBALL_GENIUS.id])

        val badges = FootballKingdomEngine.evaluateBadges(updated)
        assertTrue(badges.first { it.id == "quiz_ace" }.isUnlocked)
        assertFalse(badges.first { it.id == "rank_king" }.isUnlocked)
    }

    @Test
    fun coachContextPrompt_explicitlyStatesNoVideoAnalysis() {
        val prompt = FootballKingdomEngine.buildCoachContextPrompt(
            FootballPlayerProgress(playerName = "Jordan", totalXp = 320),
            "How do I improve my first touch?"
        )
        assertTrue(prompt.contains("Jordan"))
        assertTrue(prompt.contains("Amateur"))
        assertTrue(prompt.contains("do NOT watch or analyze video", ignoreCase = true))
    }

    @Test
    fun flightSorting_sortsByCheapestAndFastest() {
        val offers = listOf(
            LiveFlightOffer("1", "AA", "American", "AA10", "SFO", "HND", "2026-12-30", "10:00", "15:00", "12h 30m", 1, "Economy", 65000, "USD"),
            LiveFlightOffer("2", "NH", "ANA", "NH7", "SFO", "HND", "2026-12-30", "11:00", "15:15", "11h 15m", 0, "Economy", 89000, "USD"),
            LiveFlightOffer("3", "UA", "United", "UA837", "SFO", "HND", "2026-12-30", "12:00", "16:40", "11h 40m", 0, "Economy", 79000, "USD")
        )
        assertEquals("1", FlightBookingValidator.sortOffers(offers, FlightSortOption.CHEAPEST).first().offerId)
        assertEquals("2", FlightBookingValidator.sortOffers(offers, FlightSortOption.FASTEST).first().offerId)
        assertEquals("3", FlightBookingValidator.sortOffers(offers, FlightSortOption.BEST).first().offerId)
    }

    @Test
    fun buildCoachHistory_skipsWelcomeAndCapsWindow() {
        val messages = buildList {
            add(CoachChatMessage(id = "coach_welcome", isUser = false, text = "Welcome!"))
            repeat(14) { i ->
                add(CoachChatMessage(id = "m_$i", isUser = i % 2 == 0, text = "Turn $i"))
            }
        }
        val history = FootballKingdomViewModel.buildCoachHistory(messages)
        assertEquals(10, history.size)
        assertEquals("user", history.first().role)
        assertEquals("model", history.last().role)
    }
}
