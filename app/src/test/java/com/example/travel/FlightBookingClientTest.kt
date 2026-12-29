package com.example.travel

import com.example.ai.NeonAiEngine
import com.example.ui.NeonViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FlightBookingClientTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `url validator accepts public https and blocks unsafe hosts or schemes`() {
        assertEquals(
            "https://flights.neonexample.com",
            FlightBookingValidator.normalizeBaseUrl("https://flights.neonexample.com/")
        )
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("http://flights.neonexample.com"))
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("https://localhost:8443"))
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("https://127.0.0.1/api"))
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("https://10.0.0.5/api"))
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("https://172.16.0.1/api"))
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("https://192.168.1.10/api"))
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("https://user:pass@flights.neonexample.com"))
        assertNull(FlightBookingValidator.validatePublicHttpsUrl("javascript:alert(1)"))
    }

    @Test
    fun `trusted checkout url validator allows verified payment and airline domains and blocks stripe or lookalikes`() {
        assertEquals(
            "https://www.sandbox.paypal.com/checkoutnow?token=PP_LIVE_123",
            FlightBookingValidator.validateTrustedCheckoutUrl("https://www.sandbox.paypal.com/checkoutnow?token=PP_LIVE_123")
        )
        assertEquals(
            "https://www.united.com/en/us/book-flight",
            FlightBookingValidator.validateTrustedCheckoutUrl("https://www.united.com/en/us/book-flight")
        )
        assertNull(FlightBookingValidator.validateTrustedCheckoutUrl("https://checkout.stripe.com/c/pay/cs_live_123"))
        assertNull(FlightBookingValidator.validateTrustedCheckoutUrl("https://evil-paypal.com/pay"))
        assertNull(FlightBookingValidator.validateTrustedCheckoutUrl("https://www.paypal.com.evil.com/pay"))
        assertNull(FlightBookingValidator.validateTrustedCheckoutUrl("https://www.paypal.com:8443/pay"))
        assertNull(FlightBookingValidator.validateTrustedCheckoutUrl("https://[::ffff:127.0.0.1]/pay"))
        assertNull(FlightBookingValidator.validateTrustedCheckoutUrl("http://www.paypal.com/pay"))
        assertNull(FlightBookingValidator.validateTrustedCheckoutUrl("https://user:pass@www.paypal.com/pay"))
    }

    @Test
    fun `search and traveler validators enforce route date and contact rules`() {
        val fixedToday = "2026-12-23"
        assertNull(
            FlightBookingValidator.validateSearchRequest(
                FlightSearchRequest("sfo", "hnd", "2026-12-24", "Economy", 1),
                todayIso = fixedToday
            )
        )
        assertNotNull(
            FlightBookingValidator.validateSearchRequest(
                FlightSearchRequest("SFO", "HND", "2026-12-22", "Economy", 1),
                todayIso = fixedToday
            )
        )
        assertNotNull(
            FlightBookingValidator.validateSearchRequest(
                FlightSearchRequest("SFO", "HND", "2028-02-01", "Economy", 1),
                todayIso = fixedToday
            )
        )
        assertNotNull(
            FlightBookingValidator.validateSearchRequest(
                FlightSearchRequest("SFO", "SFO", "2026-12-24", "Economy", 1),
                todayIso = fixedToday
            )
        )
        assertNotNull(
            FlightBookingValidator.validateSearchRequest(
                FlightSearchRequest("SF", "HND", "2026-12-24", "Economy", 1),
                todayIso = fixedToday
            )
        )
        assertNotNull(
            FlightBookingValidator.validateSearchRequest(
                FlightSearchRequest("SFO", "HND", "2026-02-30", "Economy", 1),
                todayIso = fixedToday
            )
        )

        assertNull(
            FlightBookingValidator.validateTraveler(
                TravelerDetails("Nova", "Sterling", "1994-05-12", "nova@example.com", "+1 415 555 0199"),
                todayIso = fixedToday
            )
        )
        assertNotNull(
            FlightBookingValidator.validateTraveler(
                TravelerDetails("Nova", "Sterling", "2026-12-25", "nova@example.com", "+1 415 555 0199"),
                todayIso = fixedToday
            )
        )
        assertNotNull(
            FlightBookingValidator.validateTraveler(
                TravelerDetails("N", "Sterling", "1994-05-12", "nova@example.com", "+1 415 555 0199"),
                todayIso = fixedToday
            )
        )
        assertNotNull(
            FlightBookingValidator.validateTraveler(
                TravelerDetails("Nova", "Sterling", "1994-05-12", "not-an-email", "+1 415 555 0199"),
                todayIso = fixedToday
            )
        )
    }

    @Test
    fun `unconfigured client returns NotConfigured without fabricating offers`() = runTest {
        val client = FlightBookingClient(rawBaseUrl = "")
        assertFalse(client.isConfigured)
        val result = client.searchOffers(FlightSearchRequest("SFO", "HND", "2026-12-24", "Economy"))
        assertTrue(result is LiveFlightResult.NotConfigured)
    }

    @Test
    fun `createCheckoutSession sends idempotency key omits price and rejects non-https checkoutUrl`() = runTest {
        var capturedBody = ""
        var capturedIdempotency = ""
        val unsafeClient = FlightBookingClient(
            rawBaseUrl = "https://flights.neonexample.com",
            transport = { method, _, headers, jsonBody ->
                assertEquals("POST", method)
                capturedIdempotency = headers["Idempotency-Key"].orEmpty()
                capturedBody = jsonBody.orEmpty()
                FlightHttpResponse(
                    statusCode = 200,
                    body = """
                        {"orderId":"ord_12345","offerId":"off_1","checkoutUrl":"http://evil.example/pay","amountCents":89000,"currency":"USD","status":"PENDING_PAYMENT"}
                    """.trimIndent()
                )
            }
        )

        val rejected = unsafeClient.createCheckoutSession(
            offerId = "off_1",
            traveler = TravelerDetails("Nova", "Sterling", "1994-05-12", "nova@example.com", "+14155550199")
        )
        assertTrue(rejected is LiveFlightResult.Failure)
        assertTrue(capturedIdempotency.isNotBlank())
        val sentJson = JSONObject(capturedBody)
        assertFalse("Client must not send authoritative price", sentJson.has("amountCents"))
        assertFalse("Client must not send raw card PAN", sentJson.has("cardNumber"))
    }

    @Test
    fun `full live flow searches offers launches checkout and saves verified live receipt on ticketed status`() = runTest {
        val futureDepartureDate = FlightBookingValidator.defaultDepartureDate(7)
        var step = 0
        val client = FlightBookingClient(
            rawBaseUrl = "https://flights.neonexample.com",
            ioDispatcher = testDispatcher,
            transport = { method, url, _, _ ->
                step++
                when {
                    method == "POST" && url.endsWith("/v1/flights/offers/search") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "offers": [{
                            "offerId": "off_ana_7",
                            "carrierCode": "NH",
                            "carrierName": "All Nippon Airways",
                            "flightNumber": "NH 7",
                            "originCode": "SFO",
                            "destCode": "HND",
                            "departureDate": "$futureDepartureDate",
                            "departureTime": "11:25",
                            "arrivalTime": "15:40+1",
                            "durationLabel": "11h 15m",
                            "stops": 0,
                            "cabinClass": "Economy",
                            "totalAmountCents": 74500,
                            "currency": "USD",
                            "baggageSummary": "2 checked bags",
                            "checkoutSupported": true
                          }]
                        }
                        """.trimIndent()
                    )
                    method == "POST" && url.endsWith("/v1/flights/checkout") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "orderId": "ord_live_900",
                          "offerId": "off_ana_7",
                          "checkoutUrl": "https://www.paypal.com/checkoutnow?token=PP_LIVE_EXAMPLE",
                          "amountCents": 74500,
                          "currency": "USD",
                          "status": "PENDING_PAYMENT"
                        }
                        """.trimIndent()
                    )
                    method == "GET" && url.endsWith("/v1/flights/orders/ord_live_900") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "orderId": "ord_live_900",
                          "status": "TICKETED",
                          "pnrCode": "ANA77X",
                          "eTicketNumber": "205-9988776655",
                          "carrierCode": "NH",
                          "carrierName": "All Nippon Airways",
                          "flightNumber": "NH 7",
                          "originCode": "SFO",
                          "destCode": "HND",
                          "departureDate": "$futureDepartureDate",
                          "departureTime": "11:25",
                          "arrivalTime": "15:40+1",
                          "cabinClass": "Economy",
                          "passengerName": "Nova Sterling",
                          "amountPaidCents": 74500,
                          "currency": "USD",
                          "paymentMethodSummary": "Google Pay • Visa 4242",
                          "paymentVerified": true,
                          "paymentStatus": "paid",
                          "expectedAmountCents": 74500,
                          "checkInUrl": "https://www.ana.co.jp/en/us/travel-information/check-in/"
                        }
                        """.trimIndent()
                    )
                    else -> FlightHttpResponse(404, """{"error":"unexpected"}""")
                }
            }
        )

        val vm = NeonViewModel(
            engine = NeonAiEngine(logWarn = { _, _ -> }),
            flightBookingClient = client
        )
        assertTrue(vm.isLiveFlightBackendConfigured)

        vm.searchLiveFlights(FlightSearchRequest("SFO", "HND", futureDepartureDate, "Economy", 1))
        advanceUntilIdle()
        val offersState = vm.liveFlightSearchState.value as LiveFlightSearchUiState.OffersLoaded
        assertEquals(1, offersState.offers.size)

        var launchedUrl = ""
        vm.startLiveFlightCheckout(
            offer = offersState.offers.first(),
            traveler = TravelerDetails("Nova", "Sterling", "1994-05-12", "nova@example.com", "+14155550199"),
            onLaunchCheckoutUrl = { launchedUrl = it.checkoutUrl }
        )
        advanceUntilIdle()
        assertEquals("https://www.paypal.com/checkoutnow?token=PP_LIVE_EXAMPLE", launchedUrl)
        assertTrue(vm.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.ReadyToVerify)

        vm.refreshPendingFlightOrderIfNeeded()
        advanceUntilIdle()
        assertTrue(vm.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Confirmed)

        val receipt = vm.orderReceipts.value.first()
        assertTrue(receipt.isLiveVerified)
        assertEquals("LIVE-ANA77X", receipt.orderId)
        assertEquals(74500, receipt.totalCents)
        assertTrue(receipt.flightTickets.first().isLiveVerified)
        assertEquals("205-9988776655", receipt.flightTickets.first().ticketNumber)
        assertEquals(3, step)
    }

    @Test
    fun `getOrderStatus rejects path traversal orderId before calling network`() = runTest {
        var called = false
        val client = FlightBookingClient(
            rawBaseUrl = "https://flights.neonexample.com",
            transport = { _, _, _, _ ->
                called = true
                FlightHttpResponse(200, "{}")
            }
        )
        val result = client.getOrderStatus("../admin")
        assertTrue(result is LiveFlightResult.Failure)
        assertFalse(called)
    }

    @Test
    fun `createCheckoutSession rejects untrusted https checkout domain`() = runTest {
        val client = FlightBookingClient(
            rawBaseUrl = "https://flights.neonexample.com",
            transport = { _, _, _, _ ->
                FlightHttpResponse(
                    200,
                    """{"orderId":"ord_evil","offerId":"off_1","checkoutUrl":"https://phishing-checkout.example/pay","amountCents":50000,"currency":"USD","status":"PENDING_PAYMENT"}"""
                )
            }
        )
        val result = client.createCheckoutSession(
            offerId = "off_1",
            traveler = TravelerDetails("Nova", "Sterling", "1994-05-12", "nova@example.com", "+14155550199")
        )
        assertTrue(result is LiveFlightResult.Failure)
    }

    @Test
    fun `verifyPendingFlightOrder is idempotent and handles pending paid_issuing retryable error and failure`() = runTest {
        var orderResponseIndex = 0
        var getOrderCalls = 0
        val responses = listOf(
            // 1) Transient network failure keeps order retryable
            FlightHttpResponse(503, """{"error":"Temporary server outage"}"""),
            // 2) Pending payment keeps trusted checkoutUrl available
            FlightHttpResponse(200, """{"orderId":"ord_flow_1","status":"PENDING_PAYMENT","amountPaidCents":0,"currency":"USD","statusMessage":"Complete payment"}"""),
            // 3) Payment received, issuing ticket hides checkoutUrl so user cannot pay twice
            FlightHttpResponse(200, """{"orderId":"ord_flow_1","status":"PAID_ISSUING","amountPaidCents":64000,"currency":"USD","statusMessage":"Issuing ticket"}"""),
            // 4) Terminal confirmed ticket
            FlightHttpResponse(200, """{"orderId":"ord_flow_1","status":"TICKETED","pnrCode":"IDM99Z","eTicketNumber":"016-1122334455","carrierCode":"UA","carrierName":"United Airlines","flightNumber":"UA 837","originCode":"SFO","destCode":"HND","departureDate":"2026-12-30","departureTime":"10:00","arrivalTime":"14:15+1","cabinClass":"Economy","passengerName":"Nova Sterling","amountPaidCents":64000,"expectedAmountCents":64000,"currency":"USD","paymentVerified":true,"paymentStatus":"paid","paymentMethodSummary":"Visa 4242"}""")
        )
        val client = FlightBookingClient(
            rawBaseUrl = "https://flights.neonexample.com",
            ioDispatcher = testDispatcher,
            transport = { method, url, _, _ ->
                when {
                    method == "POST" && url.endsWith("/v1/flights/checkout") -> FlightHttpResponse(
                        200,
                        """{"orderId":"ord_flow_1","offerId":"off_ua_1","checkoutUrl":"https://www.paypal.com/checkoutnow?token=PP_IDEMP","amountCents":64000,"currency":"USD","status":"PENDING_PAYMENT"}"""
                    )
                    method == "GET" && url.endsWith("/v1/flights/orders/ord_flow_1") -> {
                        getOrderCalls++
                        responses[orderResponseIndex++.coerceAtMost(responses.lastIndex)]
                    }
                    else -> FlightHttpResponse(404, """{"error":"unexpected"}""")
                }
            }
        )
        val vm = NeonViewModel(
            engine = NeonAiEngine(logWarn = { _, _ -> }),
            flightBookingClient = client
        )
        val offer = LiveFlightOffer(
            offerId = "off_ua_1",
            carrierCode = "UA",
            carrierName = "United Airlines",
            flightNumber = "UA 837",
            originCode = "SFO",
            destCode = "HND",
            departureDate = FlightBookingValidator.defaultDepartureDate(7),
            departureTime = "10:00",
            arrivalTime = "14:15+1",
            durationLabel = "11h 15m",
            stops = 0,
            cabinClass = "Economy",
            totalAmountCents = 64000,
            currency = "USD"
        )
        val traveler = TravelerDetails("Nova", "Sterling", "1994-05-12", "nova@example.com", "+14155550199")
        vm.startLiveFlightCheckout(offer, traveler) {}
        advanceUntilIdle()

        // 1) Transient 503 preserves pending order for retry
        vm.verifyPendingFlightOrder()
        advanceUntilIdle()
        val errState = vm.liveFlightCheckoutState.value as LiveFlightCheckoutUiState.Error
        assertTrue(errState.canRetryVerification)

        // 2) Pending payment preserves trusted checkout URL
        vm.verifyPendingFlightOrder()
        advanceUntilIdle()
        val pendingPayState = vm.liveFlightCheckoutState.value as LiveFlightCheckoutUiState.Pending
        assertEquals("https://www.paypal.com/checkoutnow?token=PP_IDEMP", pendingPayState.checkoutUrl)

        // 3) Paid issuing clears checkout URL to prevent double payment
        vm.verifyPendingFlightOrder()
        advanceUntilIdle()
        val issuingState = vm.liveFlightCheckoutState.value as LiveFlightCheckoutUiState.Pending
        assertEquals("", issuingState.checkoutUrl)

        // 4) Ticketed confirms and saves one receipt
        vm.verifyPendingFlightOrder()
        advanceUntilIdle()
        assertTrue(vm.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Confirmed)
        assertEquals(4, getOrderCalls)
        assertEquals(1, vm.orderReceipts.value.count { it.orderId == "LIVE-IDM99Z" })

        // 5) Re-verifying the same terminal order uses cached state without duplicate network call or receipt
        vm.verifyPendingFlightOrder("ord_flow_1")
        advanceUntilIdle()
        assertEquals(4, getOrderCalls)
        assertEquals(1, vm.orderReceipts.value.count { it.orderId == "LIVE-IDM99Z" })
    }

    @Test
    fun `verifyPendingFlightOrder refuses to confirm ticketed order when payment is unverified`() = runTest {
        val client = FlightBookingClient(
            rawBaseUrl = "https://flights.neonexample.com",
            ioDispatcher = testDispatcher,
            transport = { method, url, _, _ ->
                when {
                    method == "POST" && url.endsWith("/v1/flights/checkout") -> FlightHttpResponse(
                        200,
                        """{"orderId":"ord_unver_1","offerId":"off_1","checkoutUrl":"https://www.paypal.com/checkoutnow?token=PP_UNVER","amountCents":55000,"currency":"USD","status":"PENDING_PAYMENT"}"""
                    )
                    method == "GET" && url.endsWith("/v1/flights/orders/ord_unver_1") -> FlightHttpResponse(
                        200,
                        """{"orderId":"ord_unver_1","status":"TICKETED","pnrCode":"FAKE99","amountPaidCents":55000,"expectedAmountCents":55000,"currency":"USD","paymentVerified":false,"paymentStatus":"unpaid"}"""
                    )
                    else -> FlightHttpResponse(404, """{"error":"unexpected"}""")
                }
            }
        )
        val vm = NeonViewModel(
            engine = NeonAiEngine(logWarn = { _, _ -> }),
            flightBookingClient = client
        )
        val offer = LiveFlightOffer(
            offerId = "off_1",
            carrierCode = "UA",
            carrierName = "United Airlines",
            flightNumber = "UA 10",
            originCode = "AUS",
            destCode = "CDG",
            departureDate = FlightBookingValidator.defaultDepartureDate(7),
            departureTime = "10:00",
            arrivalTime = "18:00",
            durationLabel = "9h 00m",
            stops = 0,
            cabinClass = "Economy",
            totalAmountCents = 55000,
            currency = "USD"
        )
        val traveler = TravelerDetails("Ada", "Lovelace", "1992-05-14", "ada@example.com", "+14155550199")
        vm.startLiveFlightCheckout(offer, traveler) {}
        advanceUntilIdle()

        vm.verifyPendingFlightOrder()
        advanceUntilIdle()

        val state = vm.liveFlightCheckoutState.value as LiveFlightCheckoutUiState.Error
        assertTrue(state.canRetryVerification)
        assertTrue(vm.orderReceipts.value.isEmpty())
    }
}
