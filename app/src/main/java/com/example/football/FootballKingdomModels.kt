package com.example.football

/**
 * Domain models for NEON FOOTBALL KINGDOM.
 * Cleanly separated from Jetpack Compose UI and Android storage APIs.
 */
enum class FootballRank(
    val title: String,
    val minXp: Int,
    val badgeIcon: String,
    val tagline: String
) {
    ROOKIE(
        title = "Rookie",
        minXp = 0,
        badgeIcon = "⚽",
        tagline = "First steps on the pitch"
    ),
    AMATEUR(
        title = "Amateur",
        minXp = 300,
        badgeIcon = "🥉",
        tagline = "Consistent touch and game awareness"
    ),
    PRO(
        title = "Pro",
        minXp = 900,
        badgeIcon = "🥈",
        tagline = "Commanding tempo under pressure"
    ),
    ELITE(
        title = "Elite",
        minXp = 1800,
        badgeIcon = "🥇",
        tagline = "Match-winner in every phase"
    ),
    LEGEND(
        title = "Legend",
        minXp = 3200,
        badgeIcon = "🏆",
        tagline = "Iconic craft and tactical mastery"
    ),
    FOOTBALL_KING(
        title = "Football King",
        minXp = 5200,
        badgeIcon = "👑",
        tagline = "Ruler of the Neon Football Kingdom"
    );

    companion object {
        val ordered: List<FootballRank> = entries
    }
}

enum class ProgressionPath(
    val id: String,
    val title: String,
    val shortTitle: String,
    val description: String,
    val roleHint: String
) {
    BALL_MASTERY(
        id = "ball_mastery",
        title = "Ball Mastery",
        shortTitle = "Mastery",
        description = "First touch, sole control, weak-foot comfort, and tight-space rhythm.",
        roleHint = "Foundation"
    ),
    DRIBBLE_KING(
        id = "dribble_king",
        title = "Dribble King",
        shortTitle = "Dribble",
        description = "1v1 feints, changes of pace, shielding, and defender manipulation.",
        roleHint = "1v1 Craft"
    ),
    GOAL_MACHINE(
        id = "goal_machine",
        title = "Goal Machine",
        shortTitle = "Finishing",
        description = "Composed finishing, striking power, movement in the box, and rebounds.",
        roleHint = "Attack"
    ),
    FOOTBALL_GENIUS(
        id = "football_genius",
        title = "Football Genius",
        shortTitle = "IQ & Rules",
        description = "Scanning, positioning, pressing triggers, set pieces, and Laws of the Game.",
        roleHint = "Tactics"
    ),
    FOOTBALL_KING(
        id = "football_king",
        title = "Football King",
        shortTitle = "Royalty",
        description = "All-around leadership, clutch mentality, endurance, and complete game mastery.",
        roleHint = "Complete"
    );

    companion object {
        fun fromId(id: String): ProgressionPath? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

enum class SkillDifficulty(val label: String) {
    FOUNDATION("Foundation"),
    INTERMEDIATE("Intermediate"),
    ADVANCED("Advanced"),
    ELITE("Elite")
}

data class FootballSkill(
    val id: String,
    val name: String,
    val path: ProgressionPath,
    val difficulty: SkillDifficulty,
    val xpReward: Int,
    val durationMinutes: Int,
    val summary: String,
    val steps: List<String>,
    val coachingCue: String
)

data class DailyChallenge(
    val id: String,
    val dateIso: String,
    val title: String,
    val description: String,
    val path: ProgressionPath,
    val xpReward: Int,
    val targetLabel: String
)

data class FootballBadge(
    val id: String,
    val title: String,
    val description: String,
    val requirementLabel: String,
    val isUnlocked: Boolean
)

data class UnlockableTitle(
    val id: String,
    val label: String,
    val requirementLabel: String,
    val isUnlocked: Boolean
)

enum class QuizDifficulty(val label: String) {
    MIXED("Mixed"), FOUNDATIONS("Foundations"), ADVANCED("Advanced")
}

data class QuizQuestion(
    val id: String,
    val category: String,
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String,
    val difficulty: QuizDifficulty = QuizDifficulty.FOUNDATIONS
)

data class ProgressHistoryEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val xpDelta: Int,
    val path: ProgressionPath,
    val timestampLabel: String
)

data class FootballPlayerProgress(
    val playerName: String = "Rising Star",
    val preferredPosition: String = "Midfielder",
    val preferredFoot: String = "Right",
    val totalXp: Int = 0,
    val pathXp: Map<String, Int> = emptyMap(),
    val completedSkillCounts: Map<String, Int> = emptyMap(),
    val claimedChallengeKeys: Set<String> = emptySet(),
    val totalSessionsLogged: Int = 0,
    val streakDays: Int = 0,
    val lastActiveDateIso: String = "",
    val quizzesCompleted: Int = 0,
    val bestQuizScorePercent: Int = 0,
    val totalQuizCorrect: Int = 0,
    val totalQuizAnswered: Int = 0,
    val equippedTitleId: String = "title_challenger",
    val history: List<ProgressHistoryEntry> = emptyList()
)

data class KingdomRankSummary(
    val currentRank: FootballRank,
    val nextRank: FootballRank?,
    val level: Int,
    val levelProgressFraction: Float,
    val xpIntoLevel: Int,
    val xpPerLevel: Int,
    val rankProgressFraction: Float,
    val xpToNextRank: Int
)

enum class KingdomTab(val label: String) {
    HOME("Kingdom"),
    MATCHES("Matches"),
    PATHS("Paths"),
    CHALLENGES("Daily"),
    SKILLS("Skills"),
    QUIZ("Quiz"),
    COACH("Coach"),
    BADGES("Badges"),
    STATS("Stats")
}

data class CoachChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val engineLabel: String? = null
)

sealed interface CoachUiState {
    data object Idle : CoachUiState
    data class Thinking(val partialText: String = "") : CoachUiState
    data class Error(val message: String) : CoachUiState
}

data class QuizSessionState(
    val questions: List<QuizQuestion> = emptyList(),
    val currentIndex: Int = 0,
    val selectedOptionIndex: Int? = null,
    val correctCount: Int = 0,
    val isFinished: Boolean = false,
    val earnedXp: Int = 0,
    val difficulty: QuizDifficulty = QuizDifficulty.MIXED
)

sealed interface FootballKingdomUiState {
    data object Loading : FootballKingdomUiState
    data class Ready(
        val progress: FootballPlayerProgress,
        val rankSummary: KingdomRankSummary,
        val dailyChallenges: List<DailyChallenge>,
        val todayDateIso: String,
        val badges: List<FootballBadge>,
        val titles: List<UnlockableTitle>,
        val selectedTab: KingdomTab = KingdomTab.HOME,
        val selectedSkillFilter: ProgressionPath? = null,
        val quizSession: QuizSessionState = QuizSessionState(),
        val statusMessage: String? = null
    ) : FootballKingdomUiState
    data class Error(val message: String) : FootballKingdomUiState
}
