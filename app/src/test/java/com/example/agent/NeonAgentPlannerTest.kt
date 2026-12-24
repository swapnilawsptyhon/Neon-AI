package com.example.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeonAgentPlannerTest {

    @Test
    fun buildPlan_flightGoal_createsSearchAndGatedPaymentAuthorization() {
        val run = NeonAgentPlanner.buildPlan(
            goal = "Book flight SFO to HND on 2026-12-30",
            enabledMemoryCount = 2,
            requireActionConfirmation = false,
            defaultDateIso = "2026-12-25",
            nowLabel = "10:15"
        )

        assertEquals(AgentRunStatus.RUNNING, run.status)
        assertEquals(2, run.memoryCountUsed)
        assertEquals("10:15", run.startedAtLabel)

        val toolTypes = run.steps.map { it.toolType }
        assertEquals(
            listOf(
                AgentToolType.ANALYZE_CONTEXT,
                AgentToolType.SEARCH_FLIGHTS,
                AgentToolType.OPEN_FLIGHT_CHECKOUT,
                AgentToolType.AI_BRIEF
            ),
            toolTypes
        )

        val searchStep = run.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }
        assertFalse(searchStep.requiresApproval)
        assertEquals("SFO", searchStep.payload["origin"])
        assertEquals("HND", searchStep.payload["dest"])
        assertEquals("2026-12-30", searchStep.payload["dateIso"])

        val paymentStep = run.steps.first { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }
        assertTrue(paymentStep.requiresApproval)
    }

    @Test
    fun buildPlan_memoryGoal_alwaysRequiresApprovalAndExtractsMemoryText() {
        val run = NeonAgentPlanner.buildPlan(
            goal = "Please remember that I prefer aisle seats",
            enabledMemoryCount = 1,
            requireActionConfirmation = false,
            defaultDateIso = "2026-12-25"
        )

        val memoryStep = run.steps.first { it.toolType == AgentToolType.SAVE_MEMORY }
        assertTrue(memoryStep.requiresApproval)
        assertEquals("I prefer aisle seats", memoryStep.payload["memoryText"])
    }

    @Test
    fun buildPlan_footballAndPlannerGoal_createsSoccerTaskAndKingdomLaunch() {
        val run = NeonAgentPlanner.buildPlan(
            goal = "Schedule soccer dribble drill tomorrow",
            enabledMemoryCount = 0,
            requireActionConfirmation = true,
            defaultDateIso = "2026-12-25"
        )

        val plannerStep = run.steps.first { it.toolType == AgentToolType.ADD_PLANNER_TASK }
        assertEquals("Soccer", plannerStep.payload["category"])
        assertEquals("2026-12-25", plannerStep.payload["dateIso"])

        val kingdomStep = run.steps.first { it.toolType == AgentToolType.OPEN_FOOTBALL_KINGDOM }
        assertEquals("SKILLS", kingdomStep.payload["tab"])
    }

    @Test
    fun buildPlan_researchGoal_respectsRequireActionConfirmation() {
        val gatedRun = NeonAgentPlanner.buildPlan(
            goal = "Research latest battery technology news",
            enabledMemoryCount = 0,
            requireActionConfirmation = true,
            defaultDateIso = "2026-12-25"
        )
        assertTrue(
            gatedRun.steps.first { it.toolType == AgentToolType.RESEARCH_COUNCIL }.requiresApproval
        )

        val ungatedRun = NeonAgentPlanner.buildPlan(
            goal = "Research latest battery technology news",
            enabledMemoryCount = 0,
            requireActionConfirmation = false,
            defaultDateIso = "2026-12-25"
        )
        assertFalse(
            ungatedRun.steps.first { it.toolType == AgentToolType.RESEARCH_COUNCIL }.requiresApproval
        )
    }

    @Test
    fun updateStep_andDeriveRunStatus_tracksApprovalFailureCompletionAndProgress() {
        val initial = NeonAgentPlanner.buildPlan(
            goal = "Remember I like quiet study rooms",
            enabledMemoryCount = 0,
            requireActionConfirmation = true,
            defaultDateIso = "2026-12-25"
        )
        val ctxId = initial.steps[0].id
        val memId = initial.steps[1].id
        val briefId = initial.steps[2].id

        val paused = NeonAgentPlanner.updateStep(
            NeonAgentPlanner.updateStep(initial, ctxId) { it.copy(status = AgentStepStatus.SUCCEEDED) },
            memId
        ) { it.copy(status = AgentStepStatus.WAITING_APPROVAL) }
        assertEquals(AgentRunStatus.PAUSED_FOR_APPROVAL, paused.status)
        assertEquals(1, paused.completedStepCount)
        assertEquals(1f / 3f, paused.progressFraction, 0.001f)
        assertEquals(1, paused.activeStepIndex)

        val partialFailure = NeonAgentPlanner.updateStep(
            NeonAgentPlanner.updateStep(paused, memId) { it.copy(status = AgentStepStatus.SKIPPED) },
            briefId
        ) { it.copy(status = AgentStepStatus.FAILED, errorMessage = "Offline") }
        assertEquals(AgentRunStatus.PARTIAL_FAILURE, partialFailure.status)
        assertEquals(2, partialFailure.completedStepCount)

        val completed = NeonAgentPlanner.updateStep(partialFailure, briefId) {
            it.copy(status = AgentStepStatus.SUCCEEDED, errorMessage = null)
        }
        assertEquals(AgentRunStatus.COMPLETED, completed.status)
        assertEquals(1f, completed.progressFraction, 0.001f)
    }
}
