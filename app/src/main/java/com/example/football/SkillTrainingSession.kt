package com.example.football

/**
 * Pure state machine for a real, guided pitch-side football training session.
 * Drives countdown, work/rest intervals, rep tracking, rotating step cues,
 * effort rating, and earned-completion gating (no instant XP claiming).
 */
enum class TrainingPhase(val label: String) {
    SETUP("GET READY"),
    COUNTDOWN("STARTING"),
    WORK("TRAIN"),
    REST("RECOVER"),
    COMPLETE("COMPLETE")
}

enum class TrainingPacePreset(
    val label: String,
    val workSeconds: Int,
    val restSeconds: Int
) {
    QUICK("Quick", workSeconds = 30, restSeconds = 15),
    STANDARD("Standard", workSeconds = 45, restSeconds = 20),
    PRO("Pro", workSeconds = 60, restSeconds = 20)
}

enum class TrainingCueEvent {
    COUNTDOWN_TICK,
    START_WORK,
    TEN_SECONDS_LEFT,
    START_REST,
    SESSION_COMPLETE
}

data class TrainingSessionConfig(
    val totalSets: Int,
    val workSeconds: Int,
    val restSeconds: Int,
    val voiceCoachEnabled: Boolean = true,
    val soundEnabled: Boolean = true
)

data class SkillTrainingSessionState(
    val skill: FootballSkill,
    val config: TrainingSessionConfig,
    val phase: TrainingPhase = TrainingPhase.SETUP,
    val currentSet: Int = 1,
    val secondsRemaining: Int = 3,
    val phaseTotalSeconds: Int = 3,
    val isPaused: Boolean = false,
    val completedSets: Int = 0,
    val currentSetReps: Int = 0,
    val totalReps: Int = 0,
    val elapsedWorkSeconds: Int = 0,
    val effortRating: Int = 4,
    val lastCueEvent: TrainingCueEvent? = null
) {
    val canFinishEarly: Boolean
        get() = completedSets >= 1 && phase != TrainingPhase.SETUP && phase != TrainingPhase.COMPLETE

    val phaseProgress: Float
        get() = if (phaseTotalSeconds <= 0) 0f
        else (1f - (secondsRemaining.toFloat() / phaseTotalSeconds.toFloat())).coerceIn(0f, 1f)

    val activeStepIndex: Int
        get() {
            if (skill.steps.isEmpty()) return 0
            val idx = when (phase) {
                TrainingPhase.SETUP, TrainingPhase.COUNTDOWN -> 0
                TrainingPhase.WORK -> {
                    val elapsedInSet = (phaseTotalSeconds - secondsRemaining).coerceAtLeast(0)
                    val perStep = (phaseTotalSeconds / skill.steps.size.coerceAtLeast(1)).coerceAtLeast(1)
                    val stepWithinSet = (elapsedInSet / perStep)
                    (currentSet - 1 + stepWithinSet) % skill.steps.size
                }
                TrainingPhase.REST -> currentSet % skill.steps.size
                TrainingPhase.COMPLETE -> skill.steps.lastIndex
            }
            return idx.coerceIn(0, skill.steps.lastIndex)
        }

    val activeStepText: String
        get() = skill.steps.getOrNull(activeStepIndex) ?: skill.summary

    val nextStepText: String?
        get() = if (skill.steps.isEmpty()) null else skill.steps[currentSet % skill.steps.size]

    fun formatSummary(): String {
        val mins = elapsedWorkSeconds / 60
        val secs = elapsedWorkSeconds % 60
        val timeLabel = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
        val repsPart = if (totalReps > 0) ", $totalReps reps" else ""
        return "$completedSets set${if (completedSets == 1) "" else "s"}$repsPart, $timeLabel trained ($effortRating/5)"
    }
}

object SkillTrainingEngine {

    const val PRE_COUNTDOWN_SECONDS = 3

    fun defaultConfigFor(skill: FootballSkill): TrainingSessionConfig = when (skill.difficulty) {
        SkillDifficulty.FOUNDATION -> TrainingSessionConfig(totalSets = 3, workSeconds = 30, restSeconds = 15)
        SkillDifficulty.INTERMEDIATE -> TrainingSessionConfig(totalSets = 3, workSeconds = 45, restSeconds = 20)
        SkillDifficulty.ADVANCED -> TrainingSessionConfig(totalSets = 4, workSeconds = 45, restSeconds = 20)
        SkillDifficulty.ELITE -> TrainingSessionConfig(totalSets = 4, workSeconds = 60, restSeconds = 20)
    }

    fun initialState(skill: FootballSkill): SkillTrainingSessionState {
        val config = defaultConfigFor(skill)
        return SkillTrainingSessionState(
            skill = skill,
            config = config,
            phase = TrainingPhase.SETUP,
            secondsRemaining = PRE_COUNTDOWN_SECONDS,
            phaseTotalSeconds = PRE_COUNTDOWN_SECONDS
        )
    }

    fun updateConfig(
        state: SkillTrainingSessionState,
        transform: (TrainingSessionConfig) -> TrainingSessionConfig
    ): SkillTrainingSessionState {
        if (state.phase != TrainingPhase.SETUP) return state
        val raw = transform(state.config)
        val safe = raw.copy(
            totalSets = raw.totalSets.coerceIn(1, 6),
            workSeconds = raw.workSeconds.coerceIn(15, 180),
            restSeconds = raw.restSeconds.coerceIn(5, 90)
        )
        return state.copy(config = safe)
    }

    fun toggleVoiceCoach(state: SkillTrainingSessionState): SkillTrainingSessionState =
        state.copy(config = state.config.copy(voiceCoachEnabled = !state.config.voiceCoachEnabled))

    fun toggleSound(state: SkillTrainingSessionState): SkillTrainingSessionState =
        state.copy(config = state.config.copy(soundEnabled = !state.config.soundEnabled))

    fun start(state: SkillTrainingSessionState): SkillTrainingSessionState = state.copy(
        phase = TrainingPhase.COUNTDOWN,
        currentSet = 1,
        secondsRemaining = PRE_COUNTDOWN_SECONDS,
        phaseTotalSeconds = PRE_COUNTDOWN_SECONDS,
        isPaused = false,
        completedSets = 0,
        currentSetReps = 0,
        totalReps = 0,
        elapsedWorkSeconds = 0,
        lastCueEvent = TrainingCueEvent.COUNTDOWN_TICK
    )

    fun togglePause(state: SkillTrainingSessionState): SkillTrainingSessionState {
        if (state.phase == TrainingPhase.SETUP || state.phase == TrainingPhase.COMPLETE) return state
        return state.copy(isPaused = !state.isPaused, lastCueEvent = null)
    }

    fun addReps(state: SkillTrainingSessionState, delta: Int): SkillTrainingSessionState {
        if (state.phase == TrainingPhase.SETUP || state.phase == TrainingPhase.COMPLETE) return state
        val nextSetReps = (state.currentSetReps + delta).coerceAtLeast(0)
        val appliedDelta = nextSetReps - state.currentSetReps
        return state.copy(
            currentSetReps = nextSetReps,
            totalReps = (state.totalReps + appliedDelta).coerceAtLeast(0),
            lastCueEvent = null
        )
    }

    fun addRestSeconds(state: SkillTrainingSessionState, extraSeconds: Int = 10): SkillTrainingSessionState {
        if (state.phase != TrainingPhase.REST) return state
        val nextRemaining = (state.secondsRemaining + extraSeconds).coerceAtMost(120)
        val nextTotal = maxOf(state.phaseTotalSeconds, nextRemaining)
        return state.copy(
            secondsRemaining = nextRemaining,
            phaseTotalSeconds = nextTotal,
            lastCueEvent = null
        )
    }

    fun setEffortRating(state: SkillTrainingSessionState, rating: Int): SkillTrainingSessionState =
        state.copy(effortRating = rating.coerceIn(1, 5), lastCueEvent = null)

    fun tickOneSecond(state: SkillTrainingSessionState): SkillTrainingSessionState {
        if (state.isPaused) return state.copy(lastCueEvent = null)
        return when (state.phase) {
            TrainingPhase.SETUP, TrainingPhase.COMPLETE -> state.copy(lastCueEvent = null)
            TrainingPhase.COUNTDOWN -> {
                val nextSec = state.secondsRemaining - 1
                if (nextSec > 0) {
                    state.copy(secondsRemaining = nextSec, lastCueEvent = TrainingCueEvent.COUNTDOWN_TICK)
                } else {
                    enterWorkSet(state, setNumber = 1)
                }
            }
            TrainingPhase.WORK -> {
                val nextSec = state.secondsRemaining - 1
                val nextElapsed = state.elapsedWorkSeconds + 1
                when {
                    nextSec > 0 -> state.copy(
                        secondsRemaining = nextSec,
                        elapsedWorkSeconds = nextElapsed,
                        lastCueEvent = if (nextSec == 10 && state.phaseTotalSeconds > 15) {
                            TrainingCueEvent.TEN_SECONDS_LEFT
                        } else {
                            null
                        }
                    )
                    else -> completeCurrentWorkSet(state.copy(elapsedWorkSeconds = nextElapsed))
                }
            }
            TrainingPhase.REST -> {
                val nextSec = state.secondsRemaining - 1
                if (nextSec > 0) {
                    state.copy(
                        secondsRemaining = nextSec,
                        lastCueEvent = if (nextSec in 1..3) TrainingCueEvent.COUNTDOWN_TICK else null
                    )
                } else {
                    enterWorkSet(state, setNumber = state.currentSet + 1)
                }
            }
        }
    }

    fun skipPhase(state: SkillTrainingSessionState): SkillTrainingSessionState = when (state.phase) {
        TrainingPhase.COUNTDOWN -> enterWorkSet(state, setNumber = 1)
        TrainingPhase.WORK -> completeCurrentWorkSet(state)
        TrainingPhase.REST -> enterWorkSet(state, setNumber = state.currentSet + 1)
        else -> state
    }

    fun finishEarly(state: SkillTrainingSessionState): SkillTrainingSessionState {
        if (!state.canFinishEarly) return state
        return state.copy(
            phase = TrainingPhase.COMPLETE,
            secondsRemaining = 0,
            isPaused = false,
            lastCueEvent = TrainingCueEvent.SESSION_COMPLETE
        )
    }

    fun reset(state: SkillTrainingSessionState): SkillTrainingSessionState =
        initialState(state.skill).copy(config = state.config)

    private fun enterWorkSet(state: SkillTrainingSessionState, setNumber: Int): SkillTrainingSessionState =
        state.copy(
            phase = TrainingPhase.WORK,
            currentSet = setNumber,
            secondsRemaining = state.config.workSeconds,
            phaseTotalSeconds = state.config.workSeconds,
            currentSetReps = 0,
            isPaused = false,
            lastCueEvent = TrainingCueEvent.START_WORK
        )

    private fun completeCurrentWorkSet(state: SkillTrainingSessionState): SkillTrainingSessionState {
        val nextCompleted = state.completedSets + 1
        return if (nextCompleted >= state.config.totalSets) {
            state.copy(
                phase = TrainingPhase.COMPLETE,
                completedSets = nextCompleted,
                secondsRemaining = 0,
                isPaused = false,
                lastCueEvent = TrainingCueEvent.SESSION_COMPLETE
            )
        } else {
            state.copy(
                phase = TrainingPhase.REST,
                completedSets = nextCompleted,
                secondsRemaining = state.config.restSeconds,
                phaseTotalSeconds = state.config.restSeconds,
                isPaused = false,
                lastCueEvent = TrainingCueEvent.START_REST
            )
        }
    }

    fun formatClock(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val mins = safe / 60
        val secs = safe % 60
        return "%02d:%02d".format(mins, secs)
    }
}
