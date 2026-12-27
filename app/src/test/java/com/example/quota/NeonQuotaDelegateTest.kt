package com.example.quota

import com.example.model.CustomPersona
import com.example.model.NeonMembershipTier
import com.example.model.NeonMemoryItem
import com.example.model.PlannerTask
import com.example.preferences.NeonPreferencesBacking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class NeonQuotaDelegateTest {

    private class InMemoryQuotaPrefs : NeonPreferencesBacking {
        var darkThemeValue = true
        var autoSpeak = false
        var memoryEnabledValue = true
        var actionConfirmation = true
        var memories: List<NeonMemoryItem> = emptyList()
        var personas: List<CustomPersona> = emptyList()
        var activePersonaId: String? = null
        var tasks: List<PlannerTask> = emptyList()
        var backendUrl: String? = null
        var quotaAccountId: String = "neon_acct_test_123"
        var membershipTier: NeonMembershipTier = NeonMembershipTier.FREE
        var quotaDayKeyUtc: String = ""
        var quotaUsedToday: Int = 0
        var quotaConsumedIds: List<String> = emptyList()

        override fun isDarkTheme() = darkThemeValue
        override fun setDarkTheme(dark: Boolean) { darkThemeValue = dark }
        override fun isAutoSpeakEnabled() = autoSpeak
        override fun setAutoSpeakEnabled(enabled: Boolean) { autoSpeak = enabled }
        override fun isMemoryEnabled() = memoryEnabledValue
        override fun setMemoryEnabled(enabled: Boolean) { memoryEnabledValue = enabled }
        override fun isActionConfirmationRequired() = actionConfirmation
        override fun setActionConfirmationRequired(required: Boolean) { actionConfirmation = required }
        override fun loadMemories() = memories
        override fun saveMemories(items: List<NeonMemoryItem>) { memories = items }
        override fun loadCustomPersonas() = personas
        override fun saveCustomPersonas(items: List<CustomPersona>) { personas = items }
        override fun loadActiveCustomPersonaId() = activePersonaId
        override fun setActiveCustomPersonaId(id: String?) { activePersonaId = id }
        override fun loadPlannerTasks() = tasks
        override fun savePlannerTasks(items: List<PlannerTask>) { tasks = items }
        override fun loadBackendBaseUrl() = backendUrl
        override fun saveBackendBaseUrl(url: String?) { backendUrl = url }
        override fun loadOrCreateQuotaAccountId() = quotaAccountId
        override fun loadMembershipTier() = membershipTier
        override fun saveMembershipTier(tier: NeonMembershipTier) { membershipTier = tier }
        override fun loadQuotaDayKeyUtc() = quotaDayKeyUtc
        override fun loadQuotaUsedToday() = quotaUsedToday
        override fun loadQuotaConsumedIds() = quotaConsumedIds
        override fun saveQuotaSnapshot(dayKeyUtc: String, usedToday: Int, consumedIds: List<String>) {
            quotaDayKeyUtc = dayKeyUtc
            quotaUsedToday = usedToday
            quotaConsumedIds = consumedIds
        }

        override fun clearAllLocalData() {
            memories = emptyList()
            personas = emptyList()
            activePersonaId = null
            tasks = emptyList()
            backendUrl = null
        }
    }

    @Test
    fun freePlanStartsAt20DecrementsAccuratelyAcrossModulesBlocks21stAndResetsAtUtcMidnight() = runBlocking {
        // 2026-12-25T23:55:00Z
        val clockMs = AtomicLong(1_798_242_900_000L)
        val backing = InMemoryQuotaPrefs()
        val delegate = NeonQuotaDelegate(store = backing, clockMsProvider = { clockMs.get() })

        assertEquals(NeonMembershipTier.FREE, delegate.quotaState.value.tier)
        assertEquals(20, delegate.quotaState.value.dailyLimit)
        assertEquals(20, delegate.quotaState.value.remainingToday)
        assertEquals("2026-12-25", delegate.quotaState.value.dayKeyUtc)

        // 1st request in Chat -> 19 remaining
        val r1 = delegate.authorizeRequest("chat", "req_1")
        assertTrue(r1.allowed)
        assertTrue(r1.charged)
        assertEquals(19, delegate.quotaState.value.remainingToday)

        // 4 more requests across Agent, Research, Coding, Football Coach -> 15 remaining
        assertTrue(delegate.authorizeRequest("agent", "req_2").allowed)
        assertTrue(delegate.authorizeRequest("research", "req_3").allowed)
        assertTrue(delegate.authorizeRequest("coding", "req_4").allowed)
        assertTrue(delegate.authorizeRequest("football_coach", "req_5").allowed)
        assertEquals(5, delegate.quotaState.value.usedToday)
        assertEquals(15, delegate.quotaState.value.remainingToday)

        // Repeated internal step with same agent requestId is idempotent (still 15 remaining)
        val retrySameId = delegate.authorizeRequest("agent", "req_2")
        assertTrue(retrySameId.allowed)
        assertFalse(retrySameId.charged)
        assertEquals(15, delegate.quotaState.value.remainingToday)

        // Consume 5 more across Muse, Shopper, Chat -> 10 remaining
        repeat(5) { idx ->
            val mod = if (idx % 2 == 0) "muse" else "shopper"
            assertTrue(delegate.authorizeRequest(mod, "req_mid_$idx").allowed)
        }
        assertEquals(10, delegate.quotaState.value.remainingToday)

        // Consume remaining 10 -> 0 remaining
        repeat(10) { idx ->
            assertTrue(delegate.authorizeRequest("chat", "req_tail_$idx").allowed)
        }
        assertEquals(20, delegate.quotaState.value.usedToday)
        assertEquals(0, delegate.quotaState.value.remainingToday)
        assertTrue(delegate.isFreeLimitReached())

        // 21st request across ANY module is blocked
        val blocked = delegate.authorizeRequest("muse", "req_21")
        assertFalse(blocked.allowed)
        assertFalse(blocked.charged)
        assertNotNull(blocked.errorMessage)
        assertEquals(20, delegate.quotaState.value.usedToday)

        // Clearing user preferences must NOT reset Free Plan quota usage
        backing.clearAllLocalData()
        assertEquals(20, backing.loadQuotaUsedToday())

        // App restart preserves 20/20 usage on same UTC day
        val restarted = NeonQuotaDelegate(store = backing, clockMsProvider = { clockMs.get() })
        assertTrue(restarted.isFreeLimitReached())
        assertEquals(0, restarted.quotaState.value.remainingToday)

        // Advance clock 10 minutes past UTC midnight -> 2026-12-26T00:05:00Z
        clockMs.addAndGet(10 * 60_000L)
        val afterMidnight = restarted.authorizeRequest("chat", "req_day2_1")
        assertTrue(afterMidnight.allowed)
        assertEquals("2026-12-26", restarted.quotaState.value.dayKeyUtc)
        assertEquals(1, restarted.quotaState.value.usedToday)
        assertEquals(19, restarted.quotaState.value.remainingToday)
    }

    @Test
    fun concurrentRequestsStrictlyCapAt20AndFailedRequestsRefundOnceOnly() = runBlocking {
        val clockMs = 1_798_242_900_000L
        val backing = InMemoryQuotaPrefs()
        val delegate = NeonQuotaDelegate(store = backing, clockMsProvider = { clockMs })

        // Launch 25 concurrent requests simultaneously
        val outcomes = (1..25).map { idx ->
            async { delegate.authorizeRequest("chat", "race_$idx") }
        }.awaitAll()

        assertEquals(20, outcomes.count { it.allowed })
        assertEquals(5, outcomes.count { !it.allowed })
        assertEquals(20, delegate.quotaState.value.usedToday)

        // Releasing a failed request credits back exactly 1; double-release stays idempotent
        delegate.releaseRequest("race_1")
        delegate.releaseRequest("race_1")
        assertEquals(19, delegate.quotaState.value.usedToday)
        assertEquals(1, delegate.quotaState.value.remainingToday)

        // Releasing a fake ID does not grant free credits
        delegate.releaseRequest("forged_request_id")
        assertEquals(19, delegate.quotaState.value.usedToday)
    }

    @Test
    fun backendServer429ReconcilesLocalStateAndPaidTiersAreUnlimited() = runBlocking {
        val clockMs = 1_798_242_900_000L
        val backing = InMemoryQuotaPrefs()
        val consumeCalls = AtomicInteger(0)

        val fakeRemote = object : QuotaBackendClient {
            override val isConfigured: Boolean = true
            override suspend fun fetchStatus(accountId: String) = QuotaRemoteOutcome.Success(
                RemoteQuotaSnapshot(
                    tier = NeonMembershipTier.FREE,
                    dailyLimit = 20,
                    usedToday = 20,
                    remainingToday = 0,
                    dayKeyUtc = "2026-12-25",
                    resetAtIso = "2026-12-26T00:00:00Z"
                )
            )
            override suspend fun consume(accountId: String, module: String, requestId: String): QuotaRemoteOutcome {
                consumeCalls.incrementAndGet()
                return QuotaRemoteOutcome.QuotaExceeded(
                    snapshot = RemoteQuotaSnapshot(
                        tier = NeonMembershipTier.FREE,
                        dailyLimit = 20,
                        usedToday = 20,
                        remainingToday = 0,
                        dayKeyUtc = "2026-12-25",
                        resetAtIso = "2026-12-26T00:00:00Z"
                    ),
                    message = "Server enforced 20/20 Free Plan daily limit."
                )
            }
            override suspend fun release(accountId: String, requestId: String) = QuotaRemoteOutcome.NotConfigured
        }

        val delegate = NeonQuotaDelegate(
            store = backing,
            backendClient = fakeRemote,
            clockMsProvider = { clockMs }
        )

        // Server rejects even if local cache started at 0
        val denied = delegate.authorizeRequest("research", "server_req_1")
        assertEquals(1, consumeCalls.get())
        assertFalse(denied.allowed)
        assertEquals(20, delegate.quotaState.value.usedToday)
        assertTrue(delegate.quotaState.value.enforcedByServer)

        // Unverified local elevation must NOT grant paid tier
        val ignoredUpgrade = delegate.unlockMembershipTier(NeonMembershipTier.PRO)
        assertEquals(NeonMembershipTier.FREE, ignoredUpgrade.tier)

        // Server-verified upgrade to PRO grants unlimited requests across all modules
        val proState = delegate.unlockMembershipTier(NeonMembershipTier.PRO, verifiedByServer = true)
        assertEquals(NeonMembershipTier.PRO, proState.tier)
        assertNull(proState.dailyLimit)
        assertNull(proState.remainingToday)
        assertFalse(delegate.isFreeLimitReached())

        val proAuth = delegate.authorizeRequest("chat", "pro_req_1")
        assertTrue(proAuth.allowed)
        assertFalse(proAuth.charged)

        // Server sync reporting FREE (e.g., expired or canceled subscription) downgrades cleanly
        val syncedAfterExpiry = delegate.syncFromServer()
        assertEquals(NeonMembershipTier.FREE, syncedAfterExpiry.tier)
        assertEquals(20, syncedAfterExpiry.usedToday)
        assertTrue(delegate.isFreeLimitReached())
    }

    @Test
    fun configuredBackendTransientErrorFailsClosedAndRollsBackLocalReservation() = runBlocking {
        val clockMs = 1_798_242_900_000L
        val backing = InMemoryQuotaPrefs()
        val offlineRemote = object : QuotaBackendClient {
            override val isConfigured: Boolean = true
            override suspend fun fetchStatus(accountId: String) =
                QuotaRemoteOutcome.TransientError("Network timeout")
            override suspend fun consume(accountId: String, module: String, requestId: String) =
                QuotaRemoteOutcome.TransientError("Network timeout")
            override suspend fun release(accountId: String, requestId: String) =
                QuotaRemoteOutcome.TransientError("Network timeout")
        }

        val delegate = NeonQuotaDelegate(
            store = backing,
            backendClient = offlineRemote,
            clockMsProvider = { clockMs }
        )

        val result = delegate.authorizeRequest("chat", "offline_req_1")
        assertFalse(result.allowed)
        assertFalse(result.charged)
        assertEquals(0, delegate.quotaState.value.usedToday)
        assertTrue(delegate.quotaState.value.enforcedByServer)
        assertNotNull(result.errorMessage)
    }
}
