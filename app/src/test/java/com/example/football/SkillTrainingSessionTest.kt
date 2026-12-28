package com.example.football

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillTrainingSessionTest {

    private val foundationSkill = FootballKingdomCatalog.skills.first {
        it.difficulty == SkillDifficulty.FOUNDATION
    }

    private val eliteSkill = FootballKingdomCatalog.skills.firstOrNull {
        it.difficulty == SkillDifficulty.ELITE
    } ?: foundationSkill.copy(id = "elite_test", difficulty = SkillDifficulty.ELITE)

    @Test
    fun `default config scales with skill difficulty`() {
        val foundation = SkillTrainingEngine.defaultConfigFor(foundationSkill)
        val elite = SkillTrainingEngine.defaultConfigFor(eliteSkill)
        assertTrue(elite.totalSets >= foundation.totalSets)
        assertTrue(elite.workSeconds > foundation.workSeconds)
    }

    @Test
    fun `full guided session transitions countdown to work to rest to complete`() {
        var state = SkillTrainingEngine.initialState(foundationSkill)
        state = SkillTrainingEngine.updateConfig(state) {
            it.copy(totalSets = 2, workSeconds = 15, restSeconds = 5)
        }
        assertEquals(TrainingPhase.SETUP, state.phase)
        assertFalse(state.canFinishEarly)

        // Start -> 3s countdown
        state = SkillTrainingEngine.start(state)
        assertEquals(TrainingPhase.COUNTDOWN, state.phase)
        assertEquals(3, state.secondsRemaining)

        repeat(2) { state = SkillTrainingEngine.tickOneSecond(state) }
        assertEquals(TrainingPhase.COUNTDOWN, state.phase)
        assertEquals(1, state.secondsRemaining)

        // Enter Set 1 Work
        state = SkillTrainingEngine.tickOneSecond(state)
        assertEquals(TrainingPhase.WORK, state.phase)
        assertEquals(TrainingCueEvent.START_WORK, state.lastCueEvent)
        assertEquals(1, state.currentSet)
        assertFalse(state.canFinishEarly)

        // Pause freezes ticks
        state = SkillTrainingEngine.togglePause(state)
        state = SkillTrainingEngine.tickOneSecond(state)
        assertEquals(15, state.secondsRemaining)
        state = SkillTrainingEngine.togglePause(state)

        // Count reps
        state = SkillTrainingEngine.addReps(state, 5)
        state = SkillTrainingEngine.addReps(state, -10)
        assertEquals(0, state.currentSetReps)
        state = SkillTrainingEngine.addReps(state, 12)
        assertEquals(12, state.totalReps)

        // Finish Set 1 -> Rest
        repeat(15) { state = SkillTrainingEngine.tickOneSecond(state) }
        assertEquals(TrainingPhase.REST, state.phase)
        assertEquals(TrainingCueEvent.START_REST, state.lastCueEvent)
        assertEquals(1, state.completedSets)
        assertTrue(state.canFinishEarly)

        // Extend rest by 10s
        state = SkillTrainingEngine.addRestSeconds(state, 10)
        assertEquals(15, state.secondsRemaining)

        // Finish rest -> Set 2 Work
        repeat(15) { state = SkillTrainingEngine.tickOneSecond(state) }
        assertEquals(TrainingPhase.WORK, state.phase)
        assertEquals(2, state.currentSet)
        state = SkillTrainingEngine.addReps(state, 18)

        // Finish Set 2 -> Complete
        repeat(15) { state = SkillTrainingEngine.tickOneSecond(state) }
        assertEquals(TrainingPhase.COMPLETE, state.phase)
        assertEquals(TrainingCueEvent.SESSION_COMPLETE, state.lastCueEvent)
        assertEquals(2, state.completedSets)
        assertEquals(30, state.totalReps)
        assertEquals(30, state.elapsedWorkSeconds)

        state = SkillTrainingEngine.setEffortRating(state, 5)
        assertTrue(state.formatSummary().contains("2 sets"))
        assertTrue(state.formatSummary().contains("30 reps"))
        assertTrue(state.formatSummary().contains("5/5"))
    }

    @Test
    fun `early finish is blocked until at least one full work set finishes`() {
        var state = SkillTrainingEngine.start(SkillTrainingEngine.initialState(foundationSkill))
        state = SkillTrainingEngine.skipPhase(state) // into Set 1 Work
        assertFalse(state.canFinishEarly)
        assertEquals(TrainingPhase.WORK, SkillTrainingEngine.finishEarly(state).phase)

        state = SkillTrainingEngine.skipPhase(state) // complete Set 1 -> Rest
        assertTrue(state.canFinishEarly)
        val finished = SkillTrainingEngine.finishEarly(state)
        assertEquals(TrainingPhase.COMPLETE, finished.phase)
        assertEquals(1, finished.completedSets)
    }

    @Test
    fun `formatClock pads minutes and seconds cleanly`() {
        assertEquals("00:00", SkillTrainingEngine.formatClock(0))
        assertEquals("00:45", SkillTrainingEngine.formatClock(45))
        assertEquals("01:05", SkillTrainingEngine.formatClock(65))
        assertEquals("00:00", SkillTrainingEngine.formatClock(-5))
    }
}
