package com.example.research

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NeonResearchClientTest {

    @Test
    fun parsesAllSseResearchEventsCorrectly() {
        val client = NeonResearchClient(
            baseUrlProvider = { "https://example.org" },
            authTokenProvider = { "tok_test" }
        )
        val events = mutableListOf<ResearchStreamEvent>()

        client.dispatchSseEvent(
            eventName = "stage",
            rawJson = """{"stage":"searching","detail":"Querying open APIs","atMs":42}""",
            onEvent = events::add
        )
        client.dispatchSseEvent(
            eventName = "sources",
            rawJson = """{"plan":{"queries":["kotlin coroutines"]},"sources":[{"id":1,"title":"Kotlin Docs","url":"https://kotlinlang.org/docs/coroutines-overview.html","domain":"kotlinlang.org","snippet":"Structured concurrency","provider":"hn_algolia","reliabilityTier":"high","reliabilityLabel":"Primary Docs"}]}""",
            onEvent = events::add
        )
        client.dispatchSseEvent(
            eventName = "delta",
            rawJson = """{"delta":"Coroutines support structured concurrency [1]."}""",
            onEvent = events::add
        )
        client.dispatchSseEvent(
            eventName = "consensus",
            rawJson = """{"enabled":true,"comparedProvider":"openai","comparedModel":"gpt-4o-mini","summary":"Agrees on key points.","disclaimer":"Agreement across models does not prove truth."}""",
            onEvent = events::add
        )
        client.dispatchSseEvent(
            eventName = "done",
            rawJson = """{"answer":"Coroutines support structured concurrency [1].","sources":[{"id":1,"title":"Kotlin Docs","url":"https://kotlinlang.org/docs/coroutines-overview.html","domain":"kotlinlang.org","snippet":"Structured concurrency","provider":"hn_algolia","reliabilityTier":"high","reliabilityLabel":"Primary Docs"}],"plan":{"queries":["kotlin coroutines"]},"citations":{"totalSources":1,"referencedCount":1,"validCitations":[1],"invalidCitations":[],"allValid":true},"providerName":"Gemini","model":"gemini-2.5-flash","latencyMs":120}""",
            onEvent = events::add
        )
        client.dispatchSseEvent(
            eventName = "error",
            rawJson = """{"code":"STREAM_FAILED","error":"Temporary outage"}""",
            onEvent = events::add
        )

        assertEquals(6, events.size)
        val stage = events[0] as ResearchStreamEvent.Stage
        assertEquals("searching", stage.event.stage)
        val sources = events[1] as ResearchStreamEvent.Sources
        assertEquals(1, sources.sources.size)
        assertEquals(listOf("kotlin coroutines"), sources.plannedQueries)
        val delta = events[2] as ResearchStreamEvent.Delta
        assertTrue(delta.text.contains("[1]"))
        val consensus = events[3] as ResearchStreamEvent.Consensus
        assertTrue(consensus.consensus.enabled)
        assertEquals("openai", consensus.consensus.comparedProvider)
        val done = events[4] as ResearchStreamEvent.Completed
        assertTrue(done.citations.allValid)
        assertEquals(1, done.citations.validCitations.size)
        assertNotNull(done.sources.firstOrNull())
        val failed = events[5] as ResearchStreamEvent.Failed
        assertEquals("STREAM_FAILED", failed.code)
        assertEquals("Temporary outage", failed.message)
    }

    @Test
    fun streamResearchReportsBackendNotConfiguredWhenUnset() = runTest {
        val client = NeonResearchClient(
            baseUrlProvider = { null },
            authTokenProvider = { null }
        )
        assertFalse(client.isReady)
        val events = mutableListOf<ResearchStreamEvent>()
        client.streamResearch(
            question = "Compare SSE vs WebSockets",
            mode = ResearchMode.QUICK,
            vertical = ResearchVertical.ENGINEERING,
            consensus = false,
            onEvent = events::add
        )
        assertEquals(1, events.size)
        val failed = events.single() as ResearchStreamEvent.Failed
        assertEquals("BACKEND_NOT_CONFIGURED", failed.code)
    }
}
