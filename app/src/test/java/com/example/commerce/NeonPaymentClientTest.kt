package com.example.commerce

import com.example.travel.FlightHttpResponse
import com.example.travel.FlightHttpTransport
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NeonPaymentClientTest {

    @Test
    fun parsesDollarsStrictlyToIntegerCentsWithoutFloats() {
        assertEquals(4999, NeonPaymentClient.parseDollarsToCents("49.99"))
        assertEquals(1999, NeonPaymentClient.parseDollarsToCents("$19.99"))
        assertEquals(2500, NeonPaymentClient.parseDollarsToCents("25"))
        assertNull(NeonPaymentClient.parseDollarsToCents("0"))
        assertNull(NeonPaymentClient.parseDollarsToCents("-5.00"))
        assertNull(NeonPaymentClient.parseDollarsToCents("12.345"))
        assertNull(NeonPaymentClient.parseDollarsToCents("abc"))
    }

    @Test
    fun submitsApprovedPaymentWithIdempotencyKeyAndParsesReceipt() = runTest {
        var capturedBody = ""
        var capturedHeader = ""
        val transport = object : FlightHttpTransport {
            override fun execute(
                method: String,
                url: String,
                headers: Map<String, String>,
                jsonBody: String?
            ): FlightHttpResponse {
                capturedBody = jsonBody.orEmpty()
                capturedHeader = headers["Idempotency-Key"].orEmpty()
                return FlightHttpResponse(
                    statusCode = 200,
                    body = """{"ok":true,"status":"APPROVED","approval_code":"00","transaction_id":"txn_123","receipt_id":"rcp_456","buyer_id":"buyer_1","merchant_id":"neon_store_sandbox","amount_cents":2500,"currency":"USD","message":"Approved","receipt_signature":"NP2.rcp_456.sig","timestamp":"2026-12-30T16:00:00Z","replayed":false}"""
                )
            }
        }
        val client = NeonPaymentClient(
            baseUrlProvider = { "https://example.org" },
            authTokenProvider = { "nt1.fake.sig" },
            transport = transport
        )

        val outcome = client.submitInternalWalletPayment(
            merchantId = "neon_store_sandbox",
            amountCents = 2500,
            idempotencyKey = "idem_android_test_1"
        )
        assertTrue(outcome is PaymentSubmissionOutcome.Approved)
        val receipt = (outcome as PaymentSubmissionOutcome.Approved).receipt
        assertEquals("00", receipt.responseCode)
        assertEquals("rcp_456", receipt.receiptId)
        assertEquals("idem_android_test_1", capturedHeader)
        assertEquals(2500, JSONObject(capturedBody).getInt("amount_cents"))
    }

    @Test
    fun handlesDeclineInsufficientFundsAndConflictResponses() = runTest {
        val declineClient = NeonPaymentClient(
            baseUrlProvider = { "https://example.org" },
            authTokenProvider = { "nt1.fake.sig" },
            transport = object : FlightHttpTransport {
                override fun execute(method: String, url: String, headers: Map<String, String>, jsonBody: String?) =
                    FlightHttpResponse(
                        statusCode = 402,
                        body = """{"ok":false,"status":"DECLINED","decline_code":"51","transaction_id":"txn_dec","receipt_id":"rcp_dec","message":"Insufficient funds.","retryable":false}"""
                    )
            }
        )
        val dec = declineClient.submitInternalWalletPayment("neon_store_sandbox", 9900, idempotencyKey = "idem_dec_12345")
        assertTrue(dec is PaymentSubmissionOutcome.Declined)
        assertEquals("51", (dec as PaymentSubmissionOutcome.Declined).declineCode)

        val retryClient = NeonPaymentClient(
            baseUrlProvider = { "https://example.org" },
            authTokenProvider = { "nt1.fake.sig" },
            transport = object : FlightHttpTransport {
                override fun execute(method: String, url: String, headers: Map<String, String>, jsonBody: String?): FlightHttpResponse {
                    throw RuntimeException("Connection reset")
                }
            }
        )
        val err = retryClient.submitInternalWalletPayment("neon_store_sandbox", 2500, idempotencyKey = "idem_net_12345")
        assertTrue(err is PaymentSubmissionOutcome.Error)
        assertTrue((err as PaymentSubmissionOutcome.Error).retryWithSameKey)
    }
}
