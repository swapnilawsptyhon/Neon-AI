package com.example.agent

import com.example.ai.NeonAiEngine
import com.example.travel.AirlineDirectory
import com.example.travel.FlightBookingValidator
import com.example.travel.HostedCheckoutSession
import com.example.travel.LiveFlightOrder
import com.example.travel.LiveFlightOrderStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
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
            checkoutUrl = "https://checkout.stripe.com/c/pay/cs_100",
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
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(paymentStatus = "processing"), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(amountPaidCents = 0), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(amountPaidCents = 50000), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(currency = "EUR"), session))
        assertNotNull(FlightBookingValidator.verifyOrderPaymentIntegrity(validOrder.copy(pnrCode = ""), session))
    }
}
