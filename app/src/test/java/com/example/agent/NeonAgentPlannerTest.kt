package com.example.agent

import com.example.ai.NeonAiEngine
import com.example.travel.AirlineDirectory
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpResponse
import com.example.travel.FlightHttpTransport
import com.example.travel.HostedCheckoutSession
import com.example.travel.LiveFlightOrder
import com.example.travel.LiveFlightOrderStatus
import com.example.ui.NeonViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeonAgentPlannerTest {

    @Test
    fun buildPlanFromIntent_explicitFlightRoute_createsSearchAndGatedCheckout() {
        val run = NeonAgentPlanner.buildPlanFromIntent(
            goal = "Book a flight from Austin to Paris on Dec 30",
            intent = AgentIntentPlan(
                summary = "Search and prepare checkout for AUS → CDG.",
                flight = AgentFlightIntent(
                    originCode = "aus",
                    destCode = "cdg",
                    departureDateIso = "2026-12-30",
                    cabinClass = "Economy",
                    wantsCheckout = true
                )
            ),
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
        assertEquals("AUS", searchStep.payload["origin"])
        assertEquals("CDG", searchStep.payload["dest"])
        assertEquals("2026-12-30", searchStep.payload["dateIso"])

        val paymentStep = run.steps.first { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }
        assertTrue(paymentStep.requiresApproval)
    }

    @Test
    fun buildPlanFromIntent_missingFlightRoute_neverDefaultsToSfoHnd_andPromptsForInput() {
        val run = NeonAgentPlanner.buildPlanFromIntent(
            goal = "Book me a flight next week",
            intent = AgentIntentPlan(
                summary = "Needs departure and arrival airports.",
                flight = AgentFlightIntent(
                    originCode = null,
                    destCode = null,
                    wantsCheckout = true
                ),
                missingInfoPrompt = "Which airports are you flying between?"
            ),
            enabledMemoryCount = 0,
            requireActionConfirmation = true,
            defaultDateIso = "2026-12-31"
        )

        assertEquals(AgentRunStatus.NEEDS_INPUT, run.status)
        val flightStep = run.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }
        assertEquals(AgentStepStatus.NEEDS_INPUT, flightStep.status)
        assertNull(flightStep.payload["origin"])
        assertNull(flightStep.payload["dest"])
        assertTrue(run.steps.none { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT })

        val (_, sameErr) = NeonAgentPlanner.resolveFlightRoute(run, flightStep.id, "LAX", "LAX", "2026-12-31")
        assertNotNull(sameErr)

        val (_, shortErr) = NeonAgentPlanner.resolveFlightRoute(run, flightStep.id, "LA", "CDG", "2026-12-31")
        assertNotNull(shortErr)

        val (resolved, okErr) = NeonAgentPlanner.resolveFlightRoute(run, flightStep.id, "aus", "cdg", "2026-12-31")
        assertNull(okErr)
        assertEquals(AgentRunStatus.RUNNING, resolved.status)
        val updatedSearch = resolved.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }
        assertEquals(AgentStepStatus.PENDING, updatedSearch.status)
        assertEquals("AUS", updatedSearch.payload["origin"])
        assertEquals("CDG", updatedSearch.payload["dest"])
        val checkout = resolved.steps.first { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }
        assertTrue(checkout.requiresApproval)
    }

    @Test
    fun roundTripWaitsForReturnDateAndPreservesAdultCount() {
        val run = NeonAgentPlanner.buildPlanFromIntent(
            goal = "Find round-trip flights for three adults from AUS to CDG",
            intent = AgentIntentPlan(
                summary = "Round trip",
                flight = AgentFlightIntent("AUS", "CDG", "2027-01-02", "Business", true,
                    wantsRoundTrip = true, adults = 3)
            ),
            enabledMemoryCount = 0,
            requireActionConfirmation = false,
            defaultDateIso = "2026-12-31",
            todayIso = "2026-12-25"
        )
        assertEquals(AgentRunStatus.NEEDS_INPUT, run.status)
        val search = run.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }
        val (_, error) = NeonAgentPlanner.resolveFlightRoute(run, search.id, "AUS", "CDG", "2027-01-02", "2027-01-01")
        assertNotNull(error)
        val (ready, valid) = NeonAgentPlanner.resolveFlightRoute(run, search.id, "AUS", "CDG", "2027-01-02", "2027-01-16")
        assertNull(valid)
        assertEquals("3", ready.steps.first { it.id == search.id }.payload["adults"])
        assertEquals("2027-01-16", ready.steps.first { it.id == search.id }.payload["returnDateIso"])
        assertTrue(ready.steps.first { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }.requiresApproval)
    }

    @Test
    fun parseAgentIntentJson_keepsMissingAirportsNullAndExtractsStructuredIntents() {
        val engine = NeonAiEngine(logWarn = { _, _ -> })
        val plan = engine.parseAgentIntentJson(
            """
            {
              "summary": "User wants to find a flight and remember a seat preference.",
              "wantsFlight": true,
              "flightOriginCode": null,
              "flightDestCode": "null",
              "flightDateIso": "2027-01-10",
              "flightCabin": "Business",
              "wantsCheckout": false,
              "wantsPlannerTask": true,
              "plannerTitle": "Pack travel documents",
              "plannerDateIso": "2027-01-09",
              "plannerCategory": "Travel",
              "wantsFootballKingdom": true,
              "footballTab": "SKILLS",
              "wantsSaveMemory": true,
              "memoryText": "Prefer aisle seats",
              "wantsResearch": true,
              "researchTopic": "Best carry-on luggage",
              "missingInfoPrompt": "Please provide origin and destination airport codes."
            }
            """.trimIndent()
        )

        assertNotNull(plan.flight)
        assertNull(plan.flight?.originCode)
        assertNull(plan.flight?.destCode)
        assertEquals("Business", plan.flight?.cabinClass)
        assertEquals("Pack travel documents", plan.planner?.title)
        assertEquals("Travel", plan.planner?.category)
        assertEquals("SKILLS", plan.football?.targetTab)
        assertEquals("Prefer aisle seats", plan.memory?.memoryText)
        assertEquals("Best carry-on luggage", plan.research?.topic)
    }

    @Test
    fun buildGoogleFlightsUrl_neverDefaultsMissingRouteToSfoHnd() {
        val blankUrl = AirlineDirectory.buildGoogleFlightsUrl("", "", "2026-12-30", "Economy")
        assertEquals("https://www.google.com/travel/flights", blankUrl)
        assertFalse(blankUrl.contains("SFO"))
        assertFalse(blankUrl.contains("HND"))

        val explicitUrl = AirlineDirectory.buildGoogleFlightsUrl("AUS", "CDG", "2026-12-30", "Economy")
        assertTrue(explicitUrl.contains("AUS"))
        assertTrue(explicitUrl.contains("CDG"))
    }

    @Test
    fun buildPlanFromIntent_memoryAndResearchApprovalGates_andFailedAnalysis() {
        val run = NeonAgentPlanner.buildPlanFromIntent(
            goal = "Remember I like quiet study rooms and research battery tech",
            intent = AgentIntentPlan(
                summary = "Save preference and run research council.",
                memory = AgentMemoryIntent("I like quiet study rooms"),
                research = AgentResearchIntent("battery tech")
            ),
            enabledMemoryCount = 1,
            requireActionConfirmation = true,
            defaultDateIso = "2026-12-25"
        )
        assertTrue(run.steps.first { it.toolType == AgentToolType.SAVE_MEMORY }.requiresApproval)
        assertTrue(run.steps.first { it.toolType == AgentToolType.RESEARCH_COUNCIL }.requiresApproval)

        val failed = NeonAgentPlanner.buildFailedAnalysisRun(
            goal = "Help me plan something",
            errorMessage = "Network offline",
            enabledMemoryCount = 0
        )
        assertEquals(AgentRunStatus.PARTIAL_FAILURE, failed.status)
        assertEquals(AgentStepStatus.FAILED, failed.steps.single().status)
        assertEquals("Network offline", failed.steps.single().errorMessage)
    }

    @Test
    fun verifyOrderPaymentIntegrity_blocksUnverifiedOrMismatchedTransactions() {
        val session = HostedCheckoutSession(
            orderId = "ord_100",
            offerId = "off_100",
            checkoutUrl = "https://www.paypal.com/checkoutnow?token=PP_100",
            amountCents = 74500,
            currency = "USD"
        )
        val validOrder = LiveFlightOrder(
            orderId = "ord_100",
            status = LiveFlightOrderStatus.TICKETED,
            pnrCode = "ABC123",
            eTicketNumber = "016-1234567890",
            carrierCode = "UA",
            carrierName = "United",
            flightNumber = "UA 100",
            originCode = "AUS",
            destCode = "CDG",
            departureDate = "2026-12-30",
            departureTime = "10:00",
            arrivalTime = "18:00",
            cabinClass = "Economy",
            passengerName = "Ada Lovelace",
            amountPaidCents = 74500,
            currency = "USD",
            paymentMethodSummary = "Visa 4242",
            paymentVerified = true,
            paymentStatus = "paid",
            paymentTransactionId = "pi_100",
            expectedAmountCents = 74500
        )

        assertNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder, session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(paymentVerified = false), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(paymentVerified = null), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(paymentStatus = "processing"), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(amountPaidCents = 0), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(amountPaidCents = 50000), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(currency = "EUR"), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(pnrCode = ""), session))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun agentIntentClient_callsBackendStructuredIntentAndHandlesStates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var capturedUrl = ""
        var capturedBody = ""

        val okClient = AgentIntentClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = FlightHttpTransport { method, url, _, body ->
                assertEquals("POST", method)
                capturedUrl = url
                capturedBody = body.orEmpty()
                FlightHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "source": "backend_gemini",
                          "model": "gemini-2.5-flash",
                          "intent": {
                            "summary": "User wants a flight but did not give airports.",
                            "wantsFlight": true,
                            "flightOriginCode": null,
                            "flightDestCode": null,
                            "wantsCheckout": true,
                            "wantsPlannerTask": false,
                            "plannerCategory": "Travel",
                            "wantsFootballKingdom": false,
                            "footballTab": "HOME",
                            "wantsSaveMemory": false,
                            "wantsResearch": false,
                            "missingInfoPrompt": "Enter departure and arrival airports."
                          }
                        }
                    """.trimIndent()
                )
            },
            ioDispatcher = dispatcher
        )
        val okResult = okClient.classifyIntent("Book a flight", listOf("Window seat"), "2026-12-24")
        assertTrue(okResult is BackendIntentResult.Success)
        okResult as BackendIntentResult.Success
        assertEquals("https://api.neonai.example/v1/ai/intent", capturedUrl)
        assertTrue(capturedBody.contains("Window seat"))
        assertEquals("gemini-2.5-flash", okResult.model)
        assertNotNull(okResult.plan.flight)
        assertNull(okResult.plan.flight?.originCode)
        assertNull(okResult.plan.flight?.destCode)

        val unconfiguredClient = AgentIntentClient(
            rawBaseUrl = "",
            transport = FlightHttpTransport { _, _, _, _ -> error("Should not call network") },
            ioDispatcher = dispatcher
        )
        assertTrue(
            unconfiguredClient.classifyIntent("Book a flight", emptyList(), "2026-12-24")
                is BackendIntentResult.NotConfigured
        )

        val server503Client = AgentIntentClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = FlightHttpTransport { _, _, _, _ ->
                FlightHttpResponse(503, """{"error":"GEMINI_API_KEY is not configured"}""")
            },
            ioDispatcher = dispatcher
        )
        assertTrue(
            server503Client.classifyIntent("Book a flight", emptyList(), "2026-12-24")
                is BackendIntentResult.NotConfigured
        )

        val errClient = AgentIntentClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = FlightHttpTransport { _, _, _, _ ->
                FlightHttpResponse(502, """{"error":"Upstream Gemini failed"}""")
            },
            ioDispatcher = dispatcher
        )
        val failResult = errClient.classifyIntent("Book a flight", emptyList(), "2026-12-24")
        assertTrue(failResult is BackendIntentResult.Failure)
        assertEquals("Upstream Gemini failed", (failResult as BackendIntentResult.Failure).message)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun neonViewModel_startAgentTask_usesBackendStructuredIntentAndPromptsForMissingAirports() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val client = AgentIntentClient(
                rawBaseUrl = "https://api.neonai.example",
                transport = FlightHttpTransport { _, _, _, _ ->
                    FlightHttpResponse(
                        statusCode = 200,
                        body = """
                            {
                              "source": "backend_gemini",
                              "model": "gemini-2.5-flash",
                              "intent": {
                                "summary": "Needs airports before searching.",
                                "wantsFlight": true,
                                "flightOriginCode": null,
                                "flightDestCode": null,
                                "wantsCheckout": true,
                                "wantsPlannerTask": false,
                                "plannerCategory": "Travel",
                                "wantsFootballKingdom": false,
                                "footballTab": "HOME",
                                "wantsSaveMemory": false,
                                "wantsResearch": false,
                                "missingInfoPrompt": "Which airports are you flying between?"
                              }
                            }
                        """.trimIndent()
                    )
                },
                ioDispatcher = dispatcher
            )
            val vm = NeonViewModel(
                engine = NeonAiEngine(logWarn = { _, _ -> }),
                agentIntentClient = client
            )
            vm.startAgentTask("Book me a flight tomorrow")
            advanceUntilIdle()

            val run = vm.activeAgentRun.value
            assertNotNull(run)
            assertEquals(AgentRunStatus.NEEDS_INPUT, run!!.status)
            val ctxStep = run.steps.first { it.toolType == AgentToolType.ANALYZE_CONTEXT }
            assertTrue(ctxStep.resultSummary.orEmpty().contains("Backend Gemini"))
            val flightStep = run.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }
            assertEquals(AgentStepStatus.NEEDS_INPUT, flightStep.status)
            assertNull(flightStep.payload["origin"])
            assertNull(flightStep.payload["dest"])
            assertTrue(run.steps.none { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun bookFlightToLondon_routesThroughNeedsInputThenApprovalBeforeCheckout() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val client = AgentIntentClient(
                rawBaseUrl = "https://api.neonai.example",
                transport = FlightHttpTransport { _, _, _, _ ->
                    FlightHttpResponse(
                        statusCode = 200,
                        body = """
                            {
                              "source": "backend_gemini",
                              "model": "gemini-2.5-flash",
                              "intent": {
                                "summary": "User wants to book a flight to London.",
                                "wantsFlight": true,
                                "flightOriginCode": null,
                                "flightDestCode": "LHR",
                                "flightDateIso": null,
                                "wantsCheckout": true,
                                "wantsPlannerTask": false,
                                "plannerCategory": "Travel",
                                "wantsFootballKingdom": false,
                                "footballTab": "HOME",
                                "wantsSaveMemory": false,
                                "wantsResearch": false,
                                "missingInfoPrompt": null
                              },
                              "routing": {
                                "status": "NEEDS_INPUT",
                                "missingFields": ["origin", "departureDate"],
                                "requiresApproval": true,
                                "nextAction": "REQUEST_MISSING_FLIGHT_DETAILS"
                              }
                            }
                        """.trimIndent()
                    )
                },
                ioDispatcher = dispatcher
            )
            val vm = NeonViewModel(
                engine = NeonAiEngine(logWarn = { _, _ -> }),
                agentIntentClient = client
            )

            // 1. User says "Book me a flight to London."
            vm.startAgentTask("Book me a flight to London.")
            advanceUntilIdle()

            val needsInputRun = vm.activeAgentRun.value!!
            assertEquals(AgentRunStatus.NEEDS_INPUT, needsInputRun.status)
            val ctxStep = needsInputRun.steps.first { it.toolType == AgentToolType.ANALYZE_CONTEXT }
            assertTrue(ctxStep.resultSummary.orEmpty().contains("NEEDS_INPUT"))

            val flightStep = needsInputRun.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }
            assertEquals(AgentStepStatus.NEEDS_INPUT, flightStep.status)
            assertNull(flightStep.payload["origin"])
            assertEquals("LHR", flightStep.payload["dest"])
            assertNull(flightStep.payload["dateIso"])
            assertEquals("origin,departureDate", flightStep.payload["missingFields"])
            assertTrue(flightStep.description.contains("departure city/airport"))
            assertTrue(flightStep.description.contains("departure date"))
            assertTrue(needsInputRun.steps.none { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT })

            // 2. User provides missing departure city & future date -> search runs, checkout stops at WAITING_APPROVAL
            val futureDate = FlightBookingValidator.defaultDepartureDate(14)
            val err = vm.submitAgentFlightRoute(flightStep.id, "aus", "LHR", futureDate)
            assertNull(err)
            advanceUntilIdle()

            val pausedRun = vm.activeAgentRun.value!!
            assertEquals(AgentRunStatus.PAUSED_FOR_APPROVAL, pausedRun.status)
            val searchAfter = pausedRun.steps.first { it.toolType == AgentToolType.SEARCH_FLIGHTS }
            assertEquals(AgentStepStatus.SUCCEEDED, searchAfter.status)
            val checkoutStep = pausedRun.steps.first { it.toolType == AgentToolType.OPEN_FLIGHT_CHECKOUT }
            assertTrue(checkoutStep.requiresApproval)
            assertEquals(AgentStepStatus.WAITING_APPROVAL, checkoutStep.status)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun specializedAgents_planAndBuildSynthesisContextForCollaboration() {
        val parsed = NeonAiEngine.parseAgentIntentJson(
            """
            {
              "summary": "Architect API and draft stakeholder memo.",
              "wantsCoding": true,
              "codingTask": "Design idempotent PayPal webhook handler",
              "wantsDocument": true,
              "documentTopic": "Q1 rollout memo"
            }
            """.trimIndent()
        )
        assertEquals("Design idempotent PayPal webhook handler", parsed.coding?.task)
        assertEquals("Q1 rollout memo", parsed.document?.topic)

        val run = NeonAgentPlanner.buildPlanFromIntent(
            goal = "Design webhook handler and write Q1 memo",
            intent = parsed,
            enabledMemoryCount = 0,
            requireActionConfirmation = true,
            defaultDateIso = "2027-01-10"
        )
        assertTrue(run.steps.any { it.toolType == AgentToolType.CODE_ARCHITECT })
        assertTrue(run.steps.any { it.toolType == AgentToolType.DOCUMENT_SYNTHESIS })

        val codeStep = run.steps.first { it.toolType == AgentToolType.CODE_ARCHITECT }
        val briefStep = run.steps.first { it.toolType == AgentToolType.AI_BRIEF }
        val updated = NeonAgentPlanner.updateStep(run, codeStep.id) {
            it.copy(status = AgentStepStatus.SUCCEEDED, resultSummary = "Architecture uses atomic event ledger.")
        }
        val handoff = NeonAgentPlanner.buildSynthesisContext(updated, excludeStepId = briefStep.id)
        assertTrue(handoff.contains("Code Architect"))
        assertTrue(handoff.contains("atomic event ledger"))
    }

    @Test
    fun parallelBatch_runsIndependentSpecialistsAndRespectsBarriers() {
        val run = NeonAgentPlanner.buildPlanFromIntent(
            goal = "Research PayPal webhooks, design code, write memo, and save preference",
            intent = AgentIntentPlan(
                summary = "Parallel workflow",
                research = AgentResearchIntent("PayPal webhooks"),
                coding = AgentCodingIntent("Idempotent webhook handler"),
                document = AgentDocumentIntent("Rollout memo"),
                memory = AgentMemoryIntent("Prefer concise bullet points")
            ),
            enabledMemoryCount = 0,
            requireActionConfirmation = false,
            defaultDateIso = "2027-01-10"
        )

        val firstBatch = NeonAgentPlanner.parallelBatch(run.steps)
        assertEquals(3, firstBatch.size)
        assertTrue(firstBatch.any { it.toolType == AgentToolType.RESEARCH_COUNCIL })
        assertTrue(firstBatch.any { it.toolType == AgentToolType.CODE_ARCHITECT })
        assertTrue(firstBatch.any { it.toolType == AgentToolType.DOCUMENT_SYNTHESIS })

        // Mark parallel specialists done -> next batch must isolate the approval-gated SAVE_MEMORY step
        val afterSpecialists = run.steps.map { step ->
            if (step.id in firstBatch.map { it.id }.toSet()) step.copy(status = AgentStepStatus.SUCCEEDED) else step
        }
        val approvalBatch = NeonAgentPlanner.parallelBatch(afterSpecialists)
        assertEquals(1, approvalBatch.size)
        assertEquals(AgentToolType.SAVE_MEMORY, approvalBatch.first().toolType)
        assertTrue(approvalBatch.first().requiresApproval)

        // With a NEEDS_INPUT step present, parallelBatch must return empty so nothing races ahead
        val blocked = afterSpecialists.map { step ->
            if (step.toolType == AgentToolType.SAVE_MEMORY) step.copy(status = AgentStepStatus.NEEDS_INPUT) else step
        }
        assertTrue(NeonAgentPlanner.parallelBatch(blocked).isEmpty())
    }

    @Test
    fun parseAgentIntentJson_handlesNumericFlightAdultsAndMatchesTab() {
        val raw = """
            {
              "summary": "Find Premier League matches and flights for 2 adults",
              "wantsFlight": true,
              "flightOriginCode": "SFO",
              "flightDestCode": "LHR",
              "flightDateIso": "2027-02-10",
              "flightAdults": 2.0,
              "wantsCheckout": false,
              "wantsPlannerTask": false,
              "wantsFootballKingdom": true,
              "footballTab": "MATCHES",
              "wantsSaveMemory": false,
              "wantsResearch": false,
              "wantsCoding": false,
              "wantsDocument": false
            }
        """.trimIndent()

        val plan = NeonAiEngine.parseAgentIntentJson(raw)
        assertEquals(2, plan.flight?.adults)
        assertEquals("SFO", plan.flight?.originCode)
        assertEquals("LHR", plan.flight?.destCode)
        assertEquals("MATCHES", plan.football?.targetTab)

        val rawInt = raw.replace("2.0", "3")
        val planInt = NeonAiEngine.parseAgentIntentJson(rawInt)
        assertEquals(3, planInt.flight?.adults)
    }
}
