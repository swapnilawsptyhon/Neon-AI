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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeonAiEngineTest {

    private val engine = NeonAiEngine(logWarn = { _, _ -> })

    @Test
    fun `model constants use exact gemini-4-neon primary and gemini-4-hydrogen backup`() {
        assertEquals("gemini-4-neon", PRIMARY_MODEL_NAME)
        assertEquals("gemini-4-hydrogen", FALLBACK_MODEL_NAME)
        assertEquals(18_000L, PRIMARY_TIMEOUT_MS)
        assertEquals(12_000L, FALLBACK_TIMEOUT_MS)
        assertTrue(PRIMARY_TIMEOUT_MS + FALLBACK_TIMEOUT_MS <= 30_000L)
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
    fun `transient error does not instantly switch and recovers on gemini-4-neon within window`() = runTest {
        var primaryAttempts = 0
        var fallbackCalled = false

        val result = engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            primaryTimeoutMs = 500L,
            primaryRetryDelayMs = 25L,
            fallbackTimeoutMs = 500L,
            runPrimary = {
                primaryAttempts++
                if (primaryAttempts < 3) {
                    throw IllegalStateException("HTTP 503 Service Unavailable")
                }
                "recovered-on-gemini-4-neon"
            },
            runFallback = {
                fallbackCalled = true
                "should-not-run"
            }
        )

        assertFalse(fallbackCalled)
        assertEquals(3, primaryAttempts)
        assertEquals("recovered-on-gemini-4-neon", result.value)
        assertEquals(EngineUsed.GEMINI_4_NEON, result.engineUsed)
        assertFalse(result.fallbackTriggered)
    }

    @Test
    fun `auto failover switches to gemini-4-hydrogen only after primary timeout expires`() = runTest {
        val statusChanges = mutableListOf<Pair<EngineUsed, Boolean>>()

        val result = engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            primaryTimeoutMs = 80L,
            primaryRetryDelayMs = 20L,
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
    fun `persistent transient errors stay on gemini-4-neon until timeout then switch to gemini-4-hydrogen`() = runTest {
        var primaryAttempts = 0

        val result = engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            primaryTimeoutMs = 90L,
            primaryRetryDelayMs = 20L,
            fallbackTimeoutMs = 1_000L,
            runPrimary = {
                primaryAttempts++
                throw IOException("Temporary network blip")
            },
            runFallback = { "recovered-via-gemini-4-hydrogen" }
        )

        assertTrue(primaryAttempts >= 2)
        assertEquals("recovered-via-gemini-4-hydrogen", result.value)
        assertEquals(EngineUsed.GEMINI_4_HYDROGEN, result.engineUsed)
        assertTrue(result.fallbackTriggered)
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

    @Test
    fun `gemini-4-hydrogen backup recovers from stalled first attempt within timeout window`() = runTest {
        var backupAttempts = 0

        val result = engine.executeWithFailover(
            routingMode = RoutingMode.AUTO_FAILOVER,
            primaryTimeoutMs = 50L,
            fallbackTimeoutMs = 500L,
            primaryRetryDelayMs = 10L,
            perAttemptCapMs = 80L,
            runPrimary = {
                delay(300L)
                "late-primary"
            },
            runFallback = {
                backupAttempts++
                if (backupAttempts == 1) {
                    delay(200L) // Exceeds perAttemptCapMs (80ms) so triggers backup retry
                }
                "recovered-after-hydrogen-stall"
            }
        )

        assertEquals(2, backupAttempts)
        assertEquals("recovered-after-hydrogen-stall", result.value)
        assertEquals(EngineUsed.GEMINI_4_HYDROGEN, result.engineUsed)
        assertTrue(result.fallbackTriggered)
    }

    @Test
    fun `json extractor recovers fenced and prose wrapped payloads with nested braces in strings`() {
        val wrappedBlueprint = """
            Sure, here is the structured output:
            ```json
            {
              "title": "Formatter {v2}",
              "category": "Coding",
              "complexity": "Medium",
              "summary": "Handles {braces} safely inside string literals.",
              "highlights": ["Balanced extraction", "Zero key exposure"],
              "actionSteps": ["Parse cleanly", "Render card"]
            }
            ```
            Let me know if you want edits!
        """.trimIndent()

        val extracted = NeonAiEngine.extractJsonObjectString(wrappedBlueprint)
        assertTrue(extracted.startsWith("{"))
        assertTrue(extracted.endsWith("}"))
        assertTrue(extracted.contains("\"Formatter {v2}\""))

        val blueprint = engine.parseBlueprintJson(
            rawJson = wrappedBlueprint,
            engineUsed = EngineUsed.GEMINI_4_NEON,
            fallbackTriggered = false,
            fallbackReason = null,
            latencyMs = 45L
        )
        assertEquals("Formatter {v2}", blueprint.title)
        assertEquals(2, blueprint.actionSteps.size)

        val wrappedIntent = """
            Result:
            ```json
            {"summary":"Research {topic}","wantsResearch":true,"researchTopic":"Kotlin flows","wantsCheckout":false}
            ```
        """.trimIndent()
        val plan = NeonAiEngine.parseAgentIntentJson(wrappedIntent)
        assertEquals("Research {topic}", plan.summary)
        assertEquals("Kotlin flows", plan.research?.topic)
    }
}
