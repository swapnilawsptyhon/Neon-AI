package com.example.ui

import com.example.agent.AgentFlightIntent
import com.example.agent.AgentFootballIntent
import com.example.agent.AgentGeneratedMessage
import com.example.agent.AgentIntentPlan
import com.example.agent.AgentPlannerIntent
import com.example.agent.AgentRunStatus
import com.example.agent.AgentRunnerCallbacks
import com.example.agent.AgentRunnerDelegate
import com.example.agent.AgentStepStatus
import com.example.agent.AgentToolType
import com.example.agent.BackendIntentResult
import com.example.ai.AiCouncilUiState
import com.example.football.KingdomTab
import com.example.model.EngineUsed
import com.example.model.NeonPersona
import com.example.preferences.LocalPreferencesDelegate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests covering the extracted [LocalPreferencesDelegate] and [AgentRunnerDelegate].
 */
class NeonDelegatesTest {

    @Test
    fun localPreferencesDelegateEnforcesMemoryDedupEditAndClear() {
        val prefs = LocalPreferencesDelegate()

        assertNull(prefs.addMemory("Prefer window seats on flights"))
        assertNotNull(prefs.addMemory("  prefer   WINDOW seats on flights "))
        assertNotNull(prefs.addMemory("My password is secret"))
        assertEquals(1, prefs.memories.value.size)

        val firstId = prefs.memories.value.first().id
        assertNull(prefs.addMemory("Use concise bullet answers"))
        assertEquals(2, prefs.memories.value.size)

        // Updating to duplicate of another item fails; updating self succeeds
        assertNotNull(prefs.updateMemory(firstId, "use concise bullet answers"))
        assertNull(prefs.updateMemory(firstId, "Prefer aisle seats on long flights"))
        assertEquals("Prefer aisle seats on long flights", prefs.memories.value.first { it.id == firstId }.text)
        assertNotNull(prefs.updateMemory("missing_id", "Valid text"))

        // Custom persona lifecycle
        prefs.addCustomPersona("Concise Coach", "Reply in short actionable steps.")
        val personaId = prefs.activeCustomPersonaId.value
        assertNotNull(personaId)
        assertEquals("Concise Coach", prefs.activeCustomPersona()?.name)
        prefs.deleteCustomPersona(personaId!!)
        assertNull(prefs.activeCustomPersonaId.value)

        // Planner task lifecycle
        prefs.addPlannerTask("Review flight dates", "2027-02-01", "09:00", "Travel", reminderEnabled = true)
        val taskId = prefs.plannerTasks.value.first().id
        prefs.togglePlannerTask(taskId)
        assertTrue(prefs.plannerTasks.value.first().completed)

        // Clear all wipes content while keeping theme preference
        prefs.setDarkTheme(false)
        prefs.clearAllLocalPreferencesData()
        assertTrue(prefs.memories.value.isEmpty())
        assertTrue(prefs.customPersonas.value.isEmpty())
        assertTrue(prefs.plannerTasks.value.isEmpty())
        assertEquals(false, prefs.isDarkTheme.value)
    }

    @Test
    fun agentRunnerDelegateExecutesNeedsInputApprovalAndTraceCapture() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val prefs = LocalPreferencesDelegate()
            prefs.addMemory("Prefer window seats")
            val addedTasks = mutableListOf<String>()
            var openedTab: KingdomTab? = null
            var checkoutOpened = false
            val delivered = mutableListOf<String>()

            val runner = AgentRunnerDelegate(
                scope = scope,
                callbacks = AgentRunnerCallbacks(
                    enabledMemoryTexts = prefs::enabledMemoryTexts,
                    requireActionConfirmation = { true },
                    selectedPersona = { NeonPersona.ARCHITECT },
                    isLiveFlightBackendConfigured = { false },
                    currentTimestamp = { "12:00:00" },
                    classifyBackendIntent = { _, _, _ -> BackendIntentResult.NotConfigured },
                    classifyLocalIntent = { goal, _, _ ->
                        val plan = when {
                            goal.contains("London") -> AgentIntentPlan(
                                summary = "Flight to London plus reminder.",
                                flight = AgentFlightIntent(destCode = "LHR", wantsCheckout = true),
                                planner = AgentPlannerIntent("Check passport", dateIso = "2027-01-15", category = "Travel")
                            )
                            else -> AgentIntentPlan(
                                summary = "Open live football matches.",
                                football = AgentFootballIntent(targetTab = "MATCHES")
                            )
                        }
                        plan to "Gemini Test"
                    },
                    addMemory = prefs::addMemory,
                    addPlannerTask = { title, _, _, _, _ -> addedTasks += title },
                    openFlightsTab = {},
                    startLiveFlightSearch = {},
                    openFlightCheckoutTab = { checkoutOpened = true },
                    openFootballKingdom = { tab, _ -> openedTab = tab },
                    runResearchCouncil = { AiCouncilUiState.NotConfigured(prompt = "", message = "Not configured") },
                    runSpecialistPrompt = { _, _ ->
                        AgentGeneratedMessage(
                            idPrefix = "agent_out",
                            text = "- Ready step 1\n- Ready step 2\n- Ready step 3",
                            engineUsed = EngineUsed.GEMINI_4_NEON,
                            fallbackTriggered = false,
                            latencyMs = 5L
                        )
                    },
                    deliverMessage = { delivered += it.text }
                ),
                todayIsoProvider = { "2026-12-25" },
                defaultDateProvider = { "2027-01-20" }
            )

            // 1. Flight missing origin/date pauses at NEEDS_INPUT without running planner task yet
            runner.startAgentTask("Book me a flight to London.")
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.NEEDS_INPUT }
            assertEquals(AgentRunStatus.NEEDS_INPUT, runner.activeAgentRun.value?.status)
            assertTrue(addedTasks.isEmpty())

            val flightStepId = runner.activeAgentRun.value!!.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }.id
            // Invalid date rejected
            assertNotNull(runner.submitAgentFlightRoute(flightStepId, "AUS", "LHR", "2025-01-01"))
            // Valid route resumes execution and pauses at checkout approval gate
            assertNull(runner.submitAgentFlightRoute(flightStepId, "AUS", "LHR", "2027-03-10"))
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.PAUSED_FOR_APPROVAL }
            assertEquals(listOf("Check passport"), addedTasks)
            assertEquals(false, checkoutOpened)

            val payStep = runner.activeAgentRun.value!!.steps.first { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }
            assertEquals(AgentStepStatus.WAITING_APPROVAL, payStep.status)

            // Approving completes checkout handoff and delivers AI brief with verified trace
            runner.approveAgentStep(payStep.id)
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.COMPLETED }
            assertTrue(checkoutOpened)
            assertEquals(1, delivered.size)
            val completedPay = runner.activeAgentRun.value!!.steps.first { it.id == payStep.id }
            assertTrue(completedPay.verified)
            assertEquals(1, completedPay.attempts)

            // 2. Football MATCHES routing works end-to-end
            runner.startAgentTask("Show football matches")
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.COMPLETED }
            assertEquals(KingdomTab.MATCHES, openedTab)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun waitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            delay(15L)
        }
        assertTrue("Timed out waiting for expected agent state", predicate())
    }
}
