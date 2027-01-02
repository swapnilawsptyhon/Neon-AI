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

    @Test
    fun `image model constants use nano banana 3 primary and nano banana 2 backup within 45s SLA`() {
        assertEquals("gemini-nano-banana-3", IMAGE_PRIMARY_MODEL_NAME)
        assertEquals("gemini-nano-banana-2.1", IMAGE_FALLBACK_MODEL_NAME)
        assertEquals(45_000L, IMAGE_TOTAL_TIMEOUT_MS)
        assertEquals(28_000L, IMAGE_PRIMARY_TIMEOUT_MS)
        assertEquals(17_000L, IMAGE_FALLBACK_TIMEOUT_MS)
        assertEquals(IMAGE_TOTAL_TIMEOUT_MS, IMAGE_PRIMARY_TIMEOUT_MS + IMAGE_FALLBACK_TIMEOUT_MS)
        assertEquals("gemini-nano-banana-3", EngineUsed.NANO_BANANA_3.modelId)
        assertEquals("gemini-nano-banana-2.1", EngineUsed.NANO_BANANA_2.modelId)
        assertFalse(EngineUsed.NANO_BANANA_3.isBackup)
        assertTrue(EngineUsed.NANO_BANANA_2.isBackup)
    }

    @Test
    fun `image generation intent detection and speed prompt optimizer`() {
        assertTrue(NeonAiEngine.isImageGenerationPrompt("make a image of a glowing neon city"))
        assertTrue(NeonAiEngine.isImageGenerationPrompt("Can you generate an image of a soccer ball in space?"))
        assertTrue(NeonAiEngine.isImageGenerationPrompt("draw a futuristic dragon"))
        assertTrue(NeonAiEngine.isImageGenerationPrompt("/image cyber samurai portrait"))
        assertFalse(NeonAiEngine.isImageGenerationPrompt("how do I create an image in Jetpack Compose?"))
        assertFalse(NeonAiEngine.isImageGenerationPrompt("write code to generate an image in Python"))
        assertFalse(NeonAiEngine.isImageGenerationPrompt("analyze this image and describe key details"))
        assertFalse(NeonAiEngine.isImageGenerationPrompt("what is the capital of France?"))

        assertEquals(
            "a glowing neon city",
            NeonAiEngine.optimizeImagePromptForSpeed("Please can you make an image of   a glowing   neon city")
        )
        assertEquals(
            "cyber samurai portrait",
            NeonAiEngine.optimizeImagePromptForSpeed("/image   cyber samurai portrait")
        )
        val longPrompt = "a ".repeat(300)
        assertTrue(NeonAiEngine.optimizeImagePromptForSpeed(longPrompt).length <= 400)
    }

    @Test
    fun `image generation succeeds on nano banana 3 when healthy`() = runTest {
        var fallbackCalled = false
        val result = engine.executeImageGenerationWithFailover(
            runPrimary = { "img-nb3" },
            runFallback = {
                fallbackCalled = true
                "img-nb2"
            }
        )

        assertFalse(fallbackCalled)
        assertEquals("img-nb3", result.value)
        assertEquals(EngineUsed.NANO_BANANA_3, result.engineUsed)
        assertFalse(result.fallbackTriggered)
    }

    @Test
    fun `image generation falls back to nano banana 2 on primary timeout`() = runTest {
        val statusChanges = mutableListOf<Pair<EngineUsed, Boolean>>()
        val result = engine.executeImageGenerationWithFailover(
            totalTimeoutMs = 500L,
            primaryTimeoutMs = 80L,
            fallbackTimeoutMs = 400L,
            onAttemptEngine = { used, isFallback, _ -> statusChanges.add(used to isFallback) },
            runPrimary = {
                delay(400L)
                "late-nb3"
            },
            runFallback = { "fast-nb2-backup" }
        )

        assertEquals("fast-nb2-backup", result.value)
        assertEquals(EngineUsed.NANO_BANANA_2, result.engineUsed)
        assertTrue(result.fallbackTriggered)
        assertEquals(
            listOf(
                EngineUsed.NANO_BANANA_3 to false,
                EngineUsed.NANO_BANANA_2 to true
            ),
            statusChanges
        )
    }

    @Test
    fun `image generation falls back to nano banana 2 on transient 503 or null image`() = runTest {
        val from503 = engine.executeImageGenerationWithFailover(
            runPrimary = { throw IllegalStateException("HTTP 503 overloaded") },
            runFallback = { "nb2-after-503" }
        )
        assertEquals("nb2-after-503", from503.value)
        assertEquals(EngineUsed.NANO_BANANA_2, from503.engineUsed)
        assertTrue(from503.fallbackTriggered)

        val fromNull = engine.executeImageGenerationWithFailover(
            runPrimary = { null },
            runFallback = { "nb2-after-null" }
        )
        assertEquals("nb2-after-null", fromNull.value)
        assertEquals(EngineUsed.NANO_BANANA_2, fromNull.engineUsed)
        assertTrue(fromNull.fallbackTriggered)
    }

    @Test(expected = IllegalStateException::class)
    fun `image generation does not swallow non-transient 403 app check errors`() = runTest {
        engine.executeImageGenerationWithFailover(
            runPrimary = { throw IllegalStateException("HTTP 403 App Check token invalid") },
            runFallback = { "should-not-mask-403" }
        )
    }

    @Test(expected = CancellationException::class)
    fun `image generation rethrows cooperative CancellationException`() = runTest {
        engine.executeImageGenerationWithFailover(
            runPrimary = { throw CancellationException("User cancelled") },
            runFallback = { "should-not-run" }
        )
    }
}
