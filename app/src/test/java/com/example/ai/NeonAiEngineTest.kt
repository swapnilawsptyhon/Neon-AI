package com.example.ai

import com.example.model.EngineUsed
import com.example.model.RoutingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NeonAiEngineTest {

    private val engine = NeonAiEngine(logWarn = { _, _ -> })

    @Test
    fun `model constants use exact gemini-4-hydrogen and gemini-4-neon`() {
        assertEquals("gemini-4-hydrogen", PRIMARY_MODEL_NAME)
        assertEquals("gemini-4-neon", FALLBACK_MODEL_NAME)
        assertEquals("gemini-4-neon", EngineUsed.GEMINI_4_NEON.modelId)
    }

    @Test
    fun `auto failover succeeds on primary when healthy`() = runTest {
        val result = engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            runPrimary = { "primary-ok" },
            runFallback = { "fallback-should-not-run" }
        )

        assertEquals("primary-ok", result.value)
        assertEquals(EngineUsed.GEMINI_4_HYDROGEN, result.engineUsed)
        assertFalse(result.fallbackTriggered)
    }

    @Test
    fun `auto failover switches to gemini-4-neon on primary timeout`() = runTest {
        val statusChanges = mutableListOf<Pair<EngineUsed, Boolean>>()

        val result = engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            primaryTimeoutMs = 50L,
            fallbackTimeoutMs = 1_000L,
            onAttemptEngine = { used, isFallback, _ -> statusChanges.add(used to isFallback) },
            runPrimary = {
                delay(500L)
                "late-primary"
            },
            runFallback = { "gemini-4-neon-backup" }
        )

        assertEquals("gemini-4-neon-backup", result.value)
        assertEquals(EngineUsed.GEMINI_4_NEON, result.engineUsed)
        assertTrue(result.fallbackTriggered)
        assertEquals(
            listOf(
                EngineUsed.GEMINI_4_HYDROGEN to false,
                EngineUsed.GEMINI_4_NEON to true
            ),
            statusChanges
        )
    }

    @Test
    fun `auto failover switches to gemini-4-neon on transient 503 or 429 or IO errors`() = runTest {
        val transientErrors = listOf(
            IllegalStateException("HTTP 503 Service Unavailable"),
            IllegalStateException("HTTP 429 quota exceeded"),
            IOException("Connection reset")
        )

        for (error in transientErrors) {
            val result = engine.executeWithFailover(
                routingMode = RoutingMode.AUTO_FAILOVER,
                runPrimary = { throw error },
                runFallback = { "recovered-via-gemini-4-neon" }
            )
            assertEquals("recovered-via-gemini-4-neon", result.value)
            assertEquals(EngineUsed.GEMINI_4_NEON, result.engineUsed)
            assertTrue(result.fallbackTriggered)
        }
    }

    @Test(expected = IllegalStateException::class)
    fun `auto failover does not swallow non-transient 403 app check errors`() = runTest {
        engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            runPrimary = { throw IllegalStateException("HTTP 403 App Check token invalid") },
            runFallback = { "should-not-mask-403" }
        )
    }

    @Test(expected = CancellationException::class)
    fun `auto failover rethrows cooperative CancellationException`() = runTest {
        engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            runPrimary = { throw CancellationException("User cancelled") },
            runFallback = { "should-not-run" }
        )
    }

    @Test
    fun `direct backup mode routes directly to gemini-4-neon`() = runTest {
        var primaryCalled = false
        val result = engine.executeWithFailover(
            routingMode = RoutingMode.TURBO_BACKUP,
            runPrimary = {
                primaryCalled = true
                "primary"
            },
            runFallback = { "direct-neon" }
        )

        assertFalse(primaryCalled)
        assertEquals("direct-neon", result.value)
        assertEquals(EngineUsed.GEMINI_4_NEON, result.engineUsed)
        assertFalse(result.fallbackTriggered)
    }
}
