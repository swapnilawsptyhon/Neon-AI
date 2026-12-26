package com.example.ui

import com.example.agent.AgentCodingIntent
import com.example.agent.AgentFlightIntent
import com.example.agent.AgentFootballIntent
import com.example.agent.AgentGeneratedMessage
import com.example.agent.AgentIntentPlan
import com.example.agent.AgentPlannerIntent
import com.example.agent.AgentResearchIntent
import com.example.agent.AgentRunStatus
import com.example.agent.AgentRunnerCallbacks
import com.example.agent.AgentRunnerDelegate
import com.example.agent.AgentStepStatus
import com.example.agent.AgentToolType
import com.example.agent.BackendIntentResult
import com.example.ai.AiCouncilUiState
import com.example.football.KingdomTab
import com.example.model.CustomPersona
import com.example.model.EngineUsed
import com.example.model.NeonMemoryItem
import com.example.model.NeonPersona
import com.example.model.PlannerTask
import com.example.preferences.LocalPreferencesDelegate
import com.example.preferences.NeonPreferencesBacking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure JVM tests covering hardened [LocalPreferencesDelegate] (including restart persistence,
 * corruption recovery, and toggle consistency) and [AgentRunnerDelegate] (run-ID isolation,
 * cancellation safety, retry/skip guards, backend fallback, and trace verification).
 */
class NeonDelegatesTest {

    private class FakePreferencesStore : NeonPreferencesBacking {
        var darkThemeValue = true
        var autoSpeak = false
        var memoryEnabledValue = true
        var actionConfirmation = true
        var memories: List<NeonMemoryItem> = emptyList()
        var personas: List<CustomPersona> = emptyList()
        var activePersonaId: String? = null
        var tasks: List<PlannerTask> = emptyList()
        var backendUrl: String? = null
        var quotaAccountId: String = "test_acct_001"
        var membershipTier: com.example.model.NeonMembershipTier = com.example.model.NeonMembershipTier.FREE
        var quotaDayKeyUtc: String = ""
        var quotaUsedToday: Int = 0
        var quotaConsumedIds: List<String> = emptyList()
        var memoryWrites = 0
        var taskWrites = 0

        override fun isDarkTheme() = darkThemeValue
        override fun setDarkTheme(dark: Boolean) { darkThemeValue = dark }
        override fun isAutoSpeakEnabled() = autoSpeak
        override fun setAutoSpeakEnabled(enabled: Boolean) { autoSpeak = enabled }
        override fun isMemoryEnabled() = memoryEnabledValue
        override fun setMemoryEnabled(enabled: Boolean) { memoryEnabledValue = enabled }
        override fun isActionConfirmationRequired() = actionConfirmation
        override fun setActionConfirmationRequired(required: Boolean) { actionConfirmation = required }
        override fun loadMemories() = memories
        override fun saveMemories(items: List<NeonMemoryItem>) { memoryWrites++; memories = items }
        override fun loadCustomPersonas() = personas
        override fun saveCustomPersonas(items: List<CustomPersona>) { personas = items }
        override fun loadActiveCustomPersonaId() = activePersonaId
        override fun setActiveCustomPersonaId(id: String?) { activePersonaId = id }
        override fun loadPlannerTasks() = tasks
        override fun savePlannerTasks(items: List<PlannerTask>) { taskWrites++; tasks = items }
        override fun loadBackendBaseUrl() = backendUrl
        override fun saveBackendBaseUrl(url: String?) { backendUrl = url }
        override fun loadOrCreateQuotaAccountId() = quotaAccountId
        override fun loadMembershipTier() = membershipTier
        override fun saveMembershipTier(tier: com.example.model.NeonMembershipTier) { membershipTier = tier }
        override fun loadQuotaDayKeyUtc() = quotaDayKeyUtc
        override fun loadQuotaUsedToday() = quotaUsedToday
        override fun loadQuotaConsumedIds() = quotaConsumedIds
        override fun saveQuotaSnapshot(dayKeyUtc: String, usedToday: Int, consumedIds: List<String>) {
            quotaDayKeyUtc = dayKeyUtc
            quotaUsedToday = usedToday
            quotaConsumedIds = consumedIds
        }
        override fun clearAllLocalData() {
            darkThemeValue = true
            autoSpeak = false
            memoryEnabledValue = true
            actionConfirmation = true
            memories = emptyList()
            personas = emptyList()
            activePersonaId = null
            tasks = emptyList()
            backendUrl = null
        }
    }

    @Test
    fun localPreferencesDelegatePersistsAcrossRestartAndSanitizesCorruptedData() {
        val backing = FakePreferencesStore()
        val session1 = LocalPreferencesDelegate(backing)

        session1.setDarkTheme(false)
        session1.setAutoSpeakEnabled(true)
        session1.setMemoryEnabled(true)
        session1.setActionConfirmationRequired(false)

        assertNull(session1.addMemory("Prefer window seats on flights"))
        assertNull(session1.addMemory("Use concise bullet answers"))
        val secondId = session1.memories.value.first { it.text.contains("concise") }.id
        session1.toggleMemoryItem(secondId) // disable second memory

        // No-op operations on unknown IDs must not perform redundant disk writes
        val writesBeforeNoop = backing.memoryWrites
        session1.toggleMemoryItem("missing_id")
        session1.deleteMemory("missing_id")
        assertEquals(writesBeforeNoop, backing.memoryWrites)

        session1.addCustomPersona("Concise Coach", "Reply briefly.")
        session1.addCustomPersona("X".repeat(60), "Y".repeat(500)) // bounded cleanly
        val activePersona = session1.activeCustomPersona()!!
        assertEquals(36, activePersona.name.length)
        assertEquals(400, activePersona.instruction.length)

        session1.addPlannerTask("Review flight dates", "2027-02-01", "09:00", "Travel", reminderEnabled = true)
        session1.addPlannerTask("Bad date task", "not-a-date", "", "", reminderEnabled = false)
        session1.togglePlannerTask(session1.plannerTasks.value.last().id)

        // Simulate full app restart by creating a brand new delegate from the same store
        val session2 = LocalPreferencesDelegate(backing)
        assertEquals(false, session2.isDarkTheme.value)
        assertEquals(true, session2.autoSpeakEnabled.value)
        assertEquals(false, session2.requireActionConfirmation.value)
        assertEquals(2, session2.memories.value.size)
        assertEquals(listOf("Prefer window seats on flights"), session2.enabledMemoryTexts())
        assertFalse(session2.relevantMemories("Give concise answers").any { it.contains("concise") })
        assertEquals(activePersona.id, session2.activeCustomPersonaId.value)
        assertEquals(2, session2.plannerTasks.value.size)
        assertEquals("", session2.plannerTasks.value.first().dateIso)
        assertEquals("09:00", session2.plannerTasks.value.first().timeLabel)
        assertEquals("Daily", session2.plannerTasks.value.first().category)
        assertTrue(session2.plannerTasks.value.last().completed)

        // Selecting an unknown persona ID must be ignored
        session2.selectCustomPersona("does_not_exist")
        assertEquals(activePersona.id, session2.activeCustomPersonaId.value)

        // Clear all keeps all 4 user toggle states synced between memory and backing store
        session2.clearAllLocalPreferencesData()
        assertTrue(session2.memories.value.isEmpty())
        assertTrue(session2.customPersonas.value.isEmpty())
        assertNull(session2.activeCustomPersonaId.value)
        assertTrue(session2.plannerTasks.value.isEmpty())
        assertEquals(false, backing.darkThemeValue)
        assertEquals(true, backing.autoSpeak)
        assertEquals(true, backing.memoryEnabledValue)
        assertEquals(false, backing.actionConfirmation)

        // Corrupted backing data (sensitive secret, duplicate, blank ID, dangling persona ID) is repaired on hydrate
        backing.memories = listOf(
            NeonMemoryItem("m1", "Prefer morning flights"),
            NeonMemoryItem("m2", "  prefer  MORNING flights "),
            NeonMemoryItem("m3", "My password is leaked"),
            NeonMemoryItem("   ", "Blank ID should drop")
        )
        backing.activePersonaId = "deleted_persona"
        val session3 = LocalPreferencesDelegate(backing)
        assertEquals(1, session3.memories.value.size)
        assertEquals(1, backing.memories.size)
        assertNull(session3.activeCustomPersonaId.value)
        assertNull(backing.activePersonaId)
    }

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

        assertNotNull(prefs.updateMemory(firstId, "use concise bullet answers"))
        assertNull(prefs.updateMemory(firstId, "Prefer aisle seats on long flights"))
        assertEquals("Prefer aisle seats on long flights", prefs.memories.value.first { it.id == firstId }.text)
        assertNotNull(prefs.updateMemory("missing_id", "Valid text"))

        // Deleted memory is no longer returned
        prefs.deleteMemory(firstId)
        assertFalse(prefs.enabledMemoryTexts().any { it.contains("aisle") })
    }

    @Test
    fun agentRunnerDelegateExecutesNeedsInputApprovalRetryGuardsAndTraceCapture() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val prefs = LocalPreferencesDelegate()
            prefs.addMemory("Prefer window seats")
            val addedTasks = mutableListOf<String>()
            var openedTab: KingdomTab? = null
            var checkoutOpened = false
            val delivered = mutableListOf<String>()
            var failResearchOnce = true
            val researchCalls = AtomicInteger(0)

            val runner = AgentRunnerDelegate(
                scope = scope,
                callbacks = AgentRunnerCallbacks(
                    enabledMemoryTexts = prefs::enabledMemoryTexts,
                    requireActionConfirmation = { true },
                    selectedPersona = { NeonPersona.ARCHITECT },
                    isLiveFlightBackendConfigured = { false },
                    currentTimestamp = { "12:00:00" },
                    classifyBackendIntent = { goal, _, _ ->
                        if (goal.contains("fallback")) throw IllegalStateException("Backend offline")
                        BackendIntentResult.NotConfigured
                    },
                    classifyLocalIntent = { goal, _, _ ->
                        val plan = when {
                            goal.contains("London") -> AgentIntentPlan(
                                summary = "Flight to London plus reminder.",
                                flight = AgentFlightIntent(destCode = "LHR", wantsCheckout = true),
                                planner = AgentPlannerIntent("Check passport", dateIso = "2027-01-15", category = "Travel")
                            )
                            goal.contains("fallback") -> AgentIntentPlan(
                                summary = "Recovered via local Gemini.",
                                research = AgentResearchIntent("Neon security"),
                                coding = AgentCodingIntent("Review timeout policy")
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
                    runResearchCouncil = {
                        val call = researchCalls.incrementAndGet()
                        if (failResearchOnce && call == 1) {
                            failResearchOnce = false
                            AiCouncilUiState.Error(prompt = "Neon security", message = "Temporary 503")
                        } else {
                            AiCouncilUiState.NotConfigured(prompt = "Neon security", message = "Not configured")
                        }
                    },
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

            // 1. Flight missing origin/date pauses at NEEDS_INPUT before planner executes
            runner.startAgentTask("Book me a flight to London.")
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.NEEDS_INPUT }
            assertTrue(addedTasks.isEmpty())

            val flightStepId = runner.activeAgentRun.value!!.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }.id
            assertNotNull(runner.submitAgentFlightRoute(flightStepId, "AUS", "LHR", "2025-01-01"))
            assertNull(runner.submitAgentFlightRoute(flightStepId, "AUS", "LHR", "2027-03-10"))
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.PAUSED_FOR_APPROVAL }
            assertEquals(listOf("Check passport"), addedTasks)
            assertEquals(false, checkoutOpened)

            // Skipping or retrying an already SUCCEEDED step must be ignored (prevents double side effects)
            val plannerStep = runner.activeAgentRun.value!!.steps.first { it.toolType == AgentToolType.ADD_PLANNER_TASK }
            runner.skipAgentStep(plannerStep.id)
            runner.retryAgentStep(plannerStep.id)
            assertEquals(AgentStepStatus.SUCCEEDED, runner.activeAgentRun.value!!.steps.first { it.id == plannerStep.id }.status)
            assertEquals(1, addedTasks.size)

            val payStep = runner.activeAgentRun.value!!.steps.first { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }
            assertEquals(AgentStepStatus.WAITING_APPROVAL, payStep.status)
            runner.approveAgentStep(payStep.id)
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.COMPLETED }
            assertTrue(checkoutOpened)
            assertEquals(1, delivered.size)
            val completedPay = runner.activeAgentRun.value!!.steps.first { it.id == payStep.id }
            assertTrue(completedPay.verified)
            assertEquals(1, completedPay.attempts)

            // 2. Backend exception falls back cleanly to local intent & idempotent research retries automatically
            runner.startAgentTask("Use fallback research")
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.PAUSED_FOR_APPROVAL }
            val resStep = runner.activeAgentRun.value!!.steps.first { it.toolType == AgentToolType.RESEARCH_COUNCIL }
            runner.approveAgentStep(resStep.id)
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.COMPLETED }
            val completedRes = runner.activeAgentRun.value!!.steps.first { it.id == resStep.id }
            assertTrue(completedRes.verified)
            assertTrue(completedRes.recoveredFromRetry)
            assertEquals(2, completedRes.attempts)

            // 3. Football MATCHES routing works end-to-end
            runner.startAgentTask("Show football matches")
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.COMPLETED }
            assertEquals(KingdomTab.MATCHES, openedTab)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun agentRunnerDelegatePreventsStaleCoroutinesFromDeliveringPhantomMessages() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val staleGate = CompletableDeferred<Unit>()
            val delivered = mutableListOf<String>()

            val runner = AgentRunnerDelegate(
                scope = scope,
                callbacks = AgentRunnerCallbacks(
                    enabledMemoryTexts = { emptyList() },
                    requireActionConfirmation = { true },
                    selectedPersona = { NeonPersona.ARCHITECT },
                    isLiveFlightBackendConfigured = { false },
                    currentTimestamp = { "12:00:00" },
                    classifyBackendIntent = { _, _, _ -> null },
                    classifyLocalIntent = { goal, _, _ ->
                        AgentIntentPlan(
                            summary = goal,
                            coding = if (goal.contains("slow")) AgentCodingIntent("Slow task") else null
                        ) to "Gemini Test"
                    },
                    addMemory = { null },
                    addPlannerTask = { _, _, _, _, _ -> },
                    openFlightsTab = {},
                    startLiveFlightSearch = {},
                    openFlightCheckoutTab = {},
                    openFootballKingdom = { _, _ -> },
                    runResearchCouncil = { AiCouncilUiState.NotConfigured(prompt = "", message = "Not configured") },
                    runSpecialistPrompt = { instruction, _ ->
                        if (instruction.contains("Slow task")) {
                            staleGate.await()
                            AgentGeneratedMessage("stale", "SHOULD NOT DELIVER", EngineUsed.GEMINI_4_NEON, false, 10L)
                        } else {
                            AgentGeneratedMessage("fresh", "FRESH BRIEF", EngineUsed.GEMINI_4_NEON, false, 5L)
                        }
                    },
                    deliverMessage = { delivered += it.text }
                )
            )

            runner.startAgentTask("Run slow task")
            waitUntil {
                runner.activeAgentRun.value?.steps?.any {
                    it.toolType == AgentToolType.CODE_ARCHITECT && it.status == AgentStepStatus.RUNNING
                } == true
            }

            // Dismiss run and unblock the stale coroutine — it must not resurrect state or deliver messages
            runner.dismissAgentRun()
            staleGate.complete(Unit)
            delay(80L)
            assertNull(runner.activeAgentRun.value)
            assertTrue(delivered.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun agentRunnerDelegateConsumesSingleRequestPerMultiStepGoalAndRefundsOnStartFailure() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val backing = FakePreferencesStore()
            val quota = com.example.quota.NeonQuotaDelegate(store = backing)
            val seenRequestIds = mutableListOf<String>()

            val runner = AgentRunnerDelegate(
                scope = scope,
                callbacks = AgentRunnerCallbacks(
                    enabledMemoryTexts = { emptyList() },
                    requireActionConfirmation = { false },
                    selectedPersona = { NeonPersona.ARCHITECT },
                    isLiveFlightBackendConfigured = { false },
                    currentTimestamp = { "12:00:00" },
                    classifyBackendIntent = { _, _, _ -> null },
                    classifyLocalIntent = { goal, _, _ ->
                        if (goal.contains("fail")) throw IllegalStateException("Intent outage")
                        AgentIntentPlan(
                            summary = "Multi-step research + coding",
                            research = AgentResearchIntent("Architecture"),
                            coding = AgentCodingIntent("Implement quota")
                        ) to "Gemini Test"
                    },
                    addMemory = { null },
                    addPlannerTask = { _, _, _, _, _ -> },
                    openFlightsTab = {},
                    startLiveFlightSearch = {},
                    openFlightCheckoutTab = {},
                    openFootballKingdom = { _, _ -> },
                    runResearchCouncil = { AiCouncilUiState.NotConfigured(prompt = "", message = "Not configured") },
                    runSpecialistPrompt = { _, _ ->
                        AgentGeneratedMessage("agent", "- Verified\n- Tested\n- Done", EngineUsed.GEMINI_4_NEON, false, 4L)
                    },
                    deliverMessage = {},
                    authorizeQuotaRequest = { reqId, mod ->
                        seenRequestIds += reqId
                        val auth = quota.authorizeRequest(mod, reqId)
                        if (auth.allowed) null else auth.errorMessage
                    },
                    releaseQuotaRequest = { reqId -> quota.releaseRequest(reqId) },
                    classifyBackendIntentWithRequest = { _, _, _, reqId ->
                        seenRequestIds += reqId
                        BackendIntentResult.NotConfigured
                    },
                    runResearchCouncilWithRequest = { _, reqId ->
                        seenRequestIds += reqId
                        AiCouncilUiState.NotConfigured(prompt = "", message = "Not configured")
                    }
                )
            )

            // 1. Multi-step goal (Analyze + Research Council + Code Architect + AI Brief) uses exactly 1 request total
            runner.startAgentTask("Research and code quota")
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.COMPLETED }
            assertEquals(1, quota.quotaState.value.usedToday)
            assertEquals(19, quota.quotaState.value.remainingToday)
            assertEquals(1, seenRequestIds.distinct().size)

            // 2. Goal failing at intent stage releases its reserved request (remains 1 used)
            runner.startAgentTask("Please fail now")
            waitUntil { runner.activeAgentRun.value?.status == AgentRunStatus.PARTIAL_FAILURE }
            assertEquals(1, quota.quotaState.value.usedToday)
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
