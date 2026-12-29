package com.example.travel

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * End-to-end mock contract test mirroring exact `backend/src/server.mjs` responses
 * (`toPublicOffer`, `/v1/flights/checkout`, and `toPublicOrder`) plus round-trip
 * Google Flights URL generation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FlightBookingEndToEndMockTest {

    private class RecordingFlightTransport(
        private val handler: (method: String, url: String, headers: Map<String, String>, jsonBody: String?) -> FlightHttpResponse
    ) : FlightHttpTransport {
        val calls = mutableListOf<Triple<String, String, Map<String, String>>>()
        var lastBody: String? = null

        override fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            jsonBody: String?
        ): FlightHttpResponse {
            calls.add(Triple(method, url, headers))
            lastBody = jsonBody
            return handler(method, url, headers, jsonBody)
        }
    }

    @Test
    fun `full live flight booking contract matches backend search checkout and ticketed order`() = runTest {
        var pollCount = 0
        val transport = RecordingFlightTransport { method, url, headers, body ->
            when {
                method == "POST" && url == "https://api.neonai.example/v1/flights/offers/search" -> {
                    assertEquals("Bearer nt1.test.token", headers["Authorization"])
                    val parsed = JSONObject(body!!)
                    assertEquals("AUS", parsed.getString("originCode"))
                    assertEquals("CDG", parsed.getString("destCode"))
                    assertEquals("2027-02-10", parsed.getString("departureDate"))
                    assertEquals("2027-02-18", parsed.getString("returnDate"))
                    assertEquals(2, parsed.getInt("adults"))
                    FlightHttpResponse(
                        statusCode = 200,
                        body = """
                            {
                              "offers": [
                                {
                                  "offerId": "off_real_101",
                                  "carrierCode": "AF",
                                  "carrierName": "Air France",
                                  "flightNumber": "AF69",
                                  "originCode": "AUS",
                                  "destCode": "CDG",
                                  "departureDate": "2027-02-10",
                                  "departureTime": "16:20",
                                  "arrivalTime": "08:50",
                                  "durationLabel": "9h 30m",
                                  "stops": 0,
                                  "cabinClass": "Economy",
                                  "totalAmountCents": 148500,
                                  "currency": "USD",
                                  "baggageSummary": "1 checked bag",
                                  "expiresAtIso": "2027-02-01T12:00:00Z",
                                  "checkoutSupported": true,
                                  "returnDate": "2027-02-18",
                                  "returnDepartureTime": "10:15",
                                  "returnArrivalTime": "14:40"
                                }
                              ],
                              "cached": false
                            }
                        """.trimIndent()
                    )
                }
                method == "POST" && url == "https://api.neonai.example/v1/flights/checkout" -> {
                    assertEquals("Bearer nt1.test.token", headers["Authorization"])
                    assertEquals("idem-key-flight-1", headers["Idempotency-Key"])
                    val parsed = JSONObject(body!!)
                    val reviewed = parsed.getJSONObject("reviewedFare")
                    assertEquals(148500, reviewed.getInt("amountCents"))
                    assertEquals("USD", reviewed.getString("currency"))
                    FlightHttpResponse(
                        statusCode = 201,
                        body = """
                            {
                              "orderId": "ord_live_e2e_1",
                              "offerId": "off_real_101",
                              "checkoutUrl": "https://www.paypal.com/checkoutnow?token=PP_LIVE_123",
                              "amountCents": 148500,
                              "currency": "USD",
                              "expiresAtIso": "2027-02-01T12:30:00Z",
                              "status": "PENDING_PAYMENT"
                            }
                        """.trimIndent()
                    )
                }
                method == "GET" && url == "https://api.neonai.example/v1/flights/orders/ord_live_e2e_1" -> {
                    pollCount++
                    if (pollCount == 1) {
                        FlightHttpResponse(
                            statusCode = 200,
                            body = """
                                {
                                  "orderId": "ord_live_e2e_1",
                                  "status": "PENDING_PAYMENT",
                                  "pnrCode": "",
                                  "eTicketNumber": "",
                                  "carrierCode": "AF",
                                  "carrierName": "Air France",
                                  "flightNumber": "AF69",
                                  "originCode": "AUS",
                                  "destCode": "CDG",
                                  "departureDate": "2027-02-10",
                                  "departureTime": "16:20",
                                  "arrivalTime": "08:50",
                                  "cabinClass": "Economy",
                                  "passengerName": "Jordan Patel",
                                  "amountPaidCents": 0,
                                  "expectedAmountCents": 148500,
                                  "currency": "USD",
                                  "paymentMethodSummary": "PayPal Hosted Checkout",
                                  "paymentVerified": false,
                                  "paymentStatus": "unpaid",
                                  "paymentTransactionId": "",
                                  "statusMessage": "Complete payment in the secure PayPal Checkout window."
                                }
                            """.trimIndent()
                        )
                    } else {
                        FlightHttpResponse(
                            statusCode = 200,
                            body = """
                                {
                                  "orderId": "ord_live_e2e_1",
                                  "status": "TICKETED",
                                  "pnrCode": "KX9Q4M",
                                  "eTicketNumber": "057-2198443310",
                                  "carrierCode": "AF",
                                  "carrierName": "Air France",
                                  "flightNumber": "AF69",
                                  "originCode": "AUS",
                                  "destCode": "CDG",
                                  "departureDate": "2027-02-10",
                                  "departureTime": "16:20",
                                  "arrivalTime": "08:50",
                                  "cabinClass": "Economy",
                                  "passengerName": "Jordan Patel",
                                  "amountPaidCents": 148500,
                                  "expectedAmountCents": 148500,
                                  "currency": "USD",
                                  "paymentMethodSummary": "PayPal Hosted Checkout",
                                  "paymentVerified": true,
                                  "paymentStatus": "paid",
                                  "paymentTransactionId": "pi_real_verified_123",
                                  "checkInUrl": "https://wwws.airfrance.us/check-in",
                                  "statusMessage": "Ticket confirmed with airline."
                                }
                            """.trimIndent()
                        )
                    }
                }
                else -> FlightHttpResponse(statusCode = 404, body = """{"error":"unexpected"}""")
            }
        }

        val client = FlightBookingClient(
            baseUrlProvider = { "https://api.neonai.example" },
            authTokenProvider = { "nt1.test.token" },
            transport = transport
        )

        val offersRes = client.searchOffers(
            FlightSearchRequest(
                originCode = "AUS",
                destCode = "CDG",
                departureDate = "2027-02-10",
                returnDate = "2027-02-18",
                cabinClass = "Economy",
                adults = 2
            )
        )
        assertTrue(offersRes is LiveFlightResult.Success)
        val offer = (offersRes as LiveFlightResult.Success).data.single()
        assertEquals("2027-02-18", offer.returnDate)

        val checkoutRes = client.createCheckoutSession(
            offerId = offer.offerId,
            traveler = TravelerDetails(
                firstName = "Jordan",
                lastName = "Patel",
                dateOfBirth = "1994-05-12",
                email = "jordan@example.com",
                phone = "+15125550199"
            ),
            idempotencyKey = "idem-key-flight-1",
            reviewedFare = offer
        )
        assertTrue(checkoutRes is LiveFlightResult.Success)
        val session = (checkoutRes as LiveFlightResult.Success).data
        assertEquals("https://www.paypal.com/checkoutnow?token=PP_LIVE_123", session.checkoutUrl)

        val pending = (client.getOrderStatus(session.orderId) as LiveFlightResult.Success).data
        assertEquals(LiveFlightOrderStatus.PENDING_PAYMENT, pending.status)

        val ticketed = (client.getOrderStatus(session.orderId) as LiveFlightResult.Success).data
        assertEquals(LiveFlightOrderStatus.TICKETED, ticketed.status)
        assertEquals("KX9Q4M", ticketed.pnrCode)
        assertEquals("057-2198443310", ticketed.eTicketNumber)
        assertEquals(true, ticketed.paymentVerified)
        assertEquals("https://wwws.airfrance.us/check-in", ticketed.checkInUrl)
        assertEquals(null, FlightBookingValidator.verifyOrderPaymentIntegrity(ticketed, session))
    }

    @Test
    fun `buildGoogleFlightsUrl includes validated return date and adults count`() {
        val url = AirlineDirectory.buildGoogleFlightsUrl(
            originCode = "AUS",
            destCode = "CDG",
            departureDate = "2027-02-10",
            cabinClass = "Business",
            carrierCode = "AF",
            returnDate = "2027-02-18",
            adults = 2
        )
        assertTrue(url.startsWith("https://www.google.com/travel/flights?q="))
        assertTrue(url.contains("AUS"))
        assertTrue(url.contains("CDG"))
        assertTrue(url.contains("returning%202027-02-18"))
        assertTrue(url.contains("for%202%20adults"))
        assertNotNull(FlightBookingValidator.validatePublicHttpsUrl(url))
    }
}
