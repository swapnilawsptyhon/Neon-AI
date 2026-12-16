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
    fun `model constants use exact gemini-4-neon primary and gemini-4-hydrogen backup`() {
        assertEquals("gemini-4-neon", PRIMARY_MODEL_NAME)
        assertEquals("gemini-4-hydrogen", FALLBACK_MODEL_NAME)
        assertEquals("gemini-4-neon", EngineUsed.GEMINI_4_NEON.modelId)
        assertEquals("gemini-4-hydrogen", EngineUsed.GEMINI_4_HYDROGEN.modelId)
        assertFalse(EngineUsed.GEMINI_4_NEON.isBackup)
        assertTrue(EngineUsed.GEMINI_4_HYDROGEN.isBackup)
    }

    @Test
    fun `auto failover succeeds on primary gemini-4-neon when healthy`() = runTest {
        val result = engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            runPrimary = { "primary-ok" },
            runFallback = { "fallback-should-not-run" }
        )

        assertEquals("primary-ok", result.value)
        assertEquals(EngineUsed.GEMINI_4_NEON, result.engineUsed)
        assertFalse(result.fallbackTriggered)
    }

    @Test
    fun `auto failover switches to gemini-4-hydrogen on primary timeout`() = runTest {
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
            runFallback = { "gemini-4-hydrogen-backup" }
        )

        assertEquals("gemini-4-hydrogen-backup", result.value)
        assertEquals(EngineUsed.GEMINI_4_HYDROGEN, result.engineUsed)
        assertTrue(result.fallbackTriggered)
        assertEquals(
            listOf(
                EngineUsed.GEMINI_4_NEON to false,
                EngineUsed.GEMINI_4_HYDROGEN to true
            ),
            statusChanges
        )
    }

    @Test
    fun `auto failover switches to gemini-4-hydrogen on transient 503 or 429 or IO errors`() = runTest {
        val transientErrors = listOf(
            IllegalStateException("HTTP 503 Service Unavailable"),
            IllegalStateException("HTTP 429 quota exceeded"),
            IOException("Connection reset")
        )

        for (error in transientErrors) {
            val result = engine.executeWithFailover(
                routingMode = RoutingMode.AUTO_FAILOVER,
                runPrimary = { throw error },
                runFallback = { "recovered-via-gemini-4-hydrogen" }
            )
            assertEquals("recovered-via-gemini-4-hydrogen", result.value)
            assertEquals(EngineUsed.GEMINI_4_HYDROGEN, result.engineUsed)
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
    fun `direct backup mode routes directly to gemini-4-hydrogen`() = runTest {
        var primaryCalled = false
        val result = engine.executeWithFailover(
            routingMode = RoutingMode.TURBO_BACKUP,
            runPrimary = {
                primaryCalled = true
                "primary"
            },
            runFallback = { "direct-hydrogen" }
        )

        assertFalse(primaryCalled)
        assertEquals("direct-hydrogen", result.value)
        assertEquals(EngineUsed.GEMINI_4_HYDROGEN, result.engineUsed)
        assertFalse(result.fallbackTriggered)
    }
}
