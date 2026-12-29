package com.example.travel

import com.example.model.NeonOrderReceipt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure JVM unit tests for [FlightBookingDelegate], verifying search validation,
 * idempotent checkout-key reuse, untrusted checkout URL blocking, payment-integrity
 * enforcement, PAID_ISSUING URL stripping, terminal-order caching, receipt deduplication,
 * stale job cancellation, and dismiss guards.
 */
class FlightBookingDelegateTest {

    private fun futureIsoDate(daysAhead: Int = 21): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, daysAhead)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    private fun sampleRequest(
        origin: String = "SFO",
        dest: String = "LHR",
        date: String = futureIsoDate()
    ) = FlightSearchRequest(
        originCode = origin,
        destCode = dest,
        departureDate = date,
        cabinClass = "Economy",
        adults = 1
    )

    private fun sampleOffer(
        offerId: String = "off_123",
        checkoutSupported: Boolean = true,
        amountCents: Int = 65000,
        currency: String = "USD"
    ) = LiveFlightOffer(
        offerId = offerId,
        carrierCode = "UA",
        carrierName = "United Airlines",
        flightNumber = "UA901",
        originCode = "SFO",
        destCode = "LHR",
        departureDate = futureIsoDate(),
        departureTime = "14:00",
        arrivalTime = "08:30+1",
        durationLabel = "10h 30m",
        stops = 0,
        cabinClass = "Economy",
        totalAmountCents = amountCents,
        currency = currency,
        checkoutSupported = checkoutSupported
    )

    private fun sampleTraveler(email: String = "Alice@Example.com") = TravelerDetails(
        firstName = "Alice",
        lastName = "Smith",
        dateOfBirth = "1992-05-14",
        email = email,
        phone = "+14155551234"
    )

    private fun sampleSession(
        orderId: String = "ord_100",
        offerId: String = "off_123",
        checkoutUrl: String = "https://www.paypal.com/checkoutnow?token=PP_TEST_123",
        amountCents: Int = 65000,
        currency: String = "USD"
    ) = HostedCheckoutSession(
        orderId = orderId,
        offerId = offerId,
        checkoutUrl = checkoutUrl,
        amountCents = amountCents,
        currency = currency
    )

    private fun sampleOrder(
        orderId: String = "ord_100",
        status: LiveFlightOrderStatus = LiveFlightOrderStatus.TICKETED,
        pnrCode: String = "ABC123",
        amountPaidCents: Int = 65000,
        expectedAmountCents: Int = 65000,
        currency: String = "USD",
        paymentVerified: Boolean? = true,
        paymentStatus: String = "paid"
    ) = LiveFlightOrder(
        orderId = orderId,
        status = status,
        pnrCode = pnrCode,
        eTicketNumber = "016-1234567890",
        carrierCode = "UA",
        carrierName = "United Airlines",
        flightNumber = "UA901",
        originCode = "SFO",
        destCode = "LHR",
        departureDate = futureIsoDate(),
        departureTime = "14:00",
        arrivalTime = "08:30+1",
        cabinClass = "Economy",
        passengerName = "Alice Smith",
        amountPaidCents = amountPaidCents,
        currency = currency,
        paymentMethodSummary = "PayPal Checkout",
        paymentVerified = paymentVerified,
        paymentStatus = paymentStatus,
        expectedAmountCents = expectedAmountCents
    )

    private fun createScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun awaitUntil(timeoutMs: Long = 2_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            delay(10)
        }
        assertTrue("Condition was not met within ${timeoutMs}ms", condition())
    }

    @Test
    fun searchLiveFlights_reportsNotConfiguredError() {
        val scope = createScope()
        try {
            val delegate = FlightBookingDelegate(
                scope = scope,
                callbacks = FlightBookingCallbacks(
                    isBackendConfigured = { false },
                    searchOffers = { error("Should not be called") },
                    createCheckoutSession = { _, _, _ -> error("Should not be called") },
                    getOrderStatus = { error("Should not be called") },
                    currentTimestamp = { "12:00" },
                    hasReceipt = { false },
                    onVerifiedReceipt = {}
                )
            )
            delegate.searchLiveFlights(sampleRequest())
            val state = delegate.liveFlightSearchState.value
            assertTrue(state is LiveFlightSearchUiState.Error)
            assertEquals(FlightBookingClient.NOT_CONFIGURED_MESSAGE, (state as LiveFlightSearchUiState.Error).message)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun searchLiveFlights_rejectsInvalidRouteBeforeNetworkCall() {
        val scope = createScope()
        try {
            var searchCalled = false
            val delegate = FlightBookingDelegate(
                scope = scope,
                callbacks = FlightBookingCallbacks(
                    isBackendConfigured = { true },
                    searchOffers = {
                        searchCalled = true
                        LiveFlightResult.Success(emptyList())
                    },
                    createCheckoutSession = { _, _, _ -> error("Unused") },
                    getOrderStatus = { error("Unused") },
                    currentTimestamp = { "12:00" },
                    hasReceipt = { false },
                    onVerifiedReceipt = {}
                )
            )
            delegate.searchLiveFlights(sampleRequest(origin = "SFO", dest = "SFO"))
            assertFalse(searchCalled)
            assertTrue(delegate.liveFlightSearchState.value is LiveFlightSearchUiState.Error)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun searchLiveFlights_loadsOffersEmptyAndCancelsStaleSearch() = runBlocking {
        val scope = createScope()
        try {
            val firstGate = CompletableDeferred<Unit>()
            val calls = AtomicInteger(0)
            val delegate = FlightBookingDelegate(
                scope = scope,
                callbacks = FlightBookingCallbacks(
                    isBackendConfigured = { true },
                    searchOffers = {
                        val callNum = calls.incrementAndGet()
                        if (callNum == 1) {
                            firstGate.await()
                            LiveFlightResult.Success(listOf(sampleOffer(offerId = "stale_offer")))
                        } else {
                            LiveFlightResult.Success(emptyList())
                        }
                    },
                    createCheckoutSession = { _, _, _ -> error("Unused") },
                    getOrderStatus = { error("Unused") },
                    currentTimestamp = { "12:00" },
                    hasReceipt = { false },
                    onVerifiedReceipt = {}
                )
            )
            delegate.searchLiveFlights(sampleRequest())
            awaitUntil { calls.get() == 1 }
            // Launch a newer search before the first finishes.
            delegate.searchLiveFlights(sampleRequest(dest = "JFK"))
            awaitUntil { delegate.liveFlightSearchState.value is LiveFlightSearchUiState.Empty }
            firstGate.complete(Unit)
            delay(50)
            assertTrue(delegate.liveFlightSearchState.value is LiveFlightSearchUiState.Empty)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startLiveFlightCheckout_blocksUnsupportedOfferAndUntrustedUrl() = runBlocking {
        val scope = createScope()
        try {
            var launched = false
            val delegate = FlightBookingDelegate(
                scope = scope,
                callbacks = FlightBookingCallbacks(
                    isBackendConfigured = { true },
                    searchOffers = { LiveFlightResult.Success(emptyList()) },
                    createCheckoutSession = { _, _, _ ->
                        LiveFlightResult.Success(
                            sampleSession(checkoutUrl = "https://evil.attacker.example/pay")
                        )
                    },
                    getOrderStatus = { error("Unused") },
                    currentTimestamp = { "12:00" },
                    hasReceipt = { false },
                    onVerifiedReceipt = {}
                )
            )
            delegate.startLiveFlightCheckout(
                offer = sampleOffer(checkoutSupported = false),
                traveler = sampleTraveler(),
                onLaunchCheckoutUrl = { launched = true }
            )
            assertFalse(launched)
            assertTrue(delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Error)

            delegate.startLiveFlightCheckout(
                offer = sampleOffer(checkoutSupported = true),
                traveler = sampleTraveler(),
                onLaunchCheckoutUrl = { launched = true }
            )
            awaitUntil {
                val s = delegate.liveFlightCheckoutState.value
                s is LiveFlightCheckoutUiState.Error && s.message.contains("untrusted", ignoreCase = true)
            }
            assertFalse(launched)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startLiveFlightCheckout_reusesIdempotencyKeyForSameAttemptAndResetsOnOfferChange() = runBlocking {
        val scope = createScope()
        try {
            val keyCounter = AtomicInteger(0)
            val seenKeys = mutableListOf<String>()
            val delegate = FlightBookingDelegate(
                scope = scope,
                callbacks = FlightBookingCallbacks(
                    isBackendConfigured = { true },
                    searchOffers = { LiveFlightResult.Success(emptyList()) },
                    createCheckoutSession = { _, _, idempotencyKey ->
                        synchronized(seenKeys) { seenKeys.add(idempotencyKey) }
                        LiveFlightResult.Failure("Temporary timeout")
                    },
                    getOrderStatus = { error("Unused") },
                    currentTimestamp = { "12:00" },
                    hasReceipt = { false },
                    onVerifiedReceipt = {},
                    idempotencyKeyGenerator = { "idem-${keyCounter.incrementAndGet()}" }
                )
            )
            val offerA = sampleOffer(offerId = "offer_A")
            val offerB = sampleOffer(offerId = "offer_B")
            delegate.selectLiveFlightOffer(offerA)
            delegate.startLiveFlightCheckout(offerA, sampleTraveler("Alice@Example.com")) {}
            awaitUntil { seenKeys.size == 1 && delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Error }
            // Retry with case-insensitive email match reuses the same key.
            delegate.startLiveFlightCheckout(offerA, sampleTraveler("alice@example.com")) {}
            awaitUntil { seenKeys.size == 2 && delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Error }
            assertEquals(seenKeys[0], seenKeys[1])

            // Selecting a different offer resets the idempotency key.
            delegate.selectLiveFlightOffer(offerB)
            delegate.startLiveFlightCheckout(offerB, sampleTraveler("alice@example.com")) {}
            awaitUntil { seenKeys.size == 3 }
            assertNotEquals(seenKeys[1], seenKeys[2])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun verifyPendingFlightOrder_blocksUnverifiedTicketAndConfirmsVerifiedOnceWithReceiptDedup() = runBlocking {
        val scope = createScope()
        try {
            val receipts = mutableListOf<NeonOrderReceipt>()
            val statusCalls = AtomicInteger(0)
            var currentOrder = sampleOrder(paymentVerified = false, paymentStatus = "unpaid")

            val delegate = FlightBookingDelegate(
                scope = scope,
                callbacks = FlightBookingCallbacks(
                    isBackendConfigured = { true },
                    searchOffers = { LiveFlightResult.Success(emptyList()) },
                    createCheckoutSession = { _, _, _ -> LiveFlightResult.Success(sampleSession()) },
                    getOrderStatus = {
                        statusCalls.incrementAndGet()
                        LiveFlightResult.Success(currentOrder)
                    },
                    currentTimestamp = { "12:05" },
                    hasReceipt = { id -> receipts.any { it.orderId == id } },
                    onVerifiedReceipt = { receipts.add(it) }
                )
            )

            val offer = sampleOffer()
            delegate.selectLiveFlightOffer(offer)
            var launchedSession: HostedCheckoutSession? = null
            delegate.startLiveFlightCheckout(offer, sampleTraveler()) { launchedSession = it }
            awaitUntil {
                delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.ReadyToVerify &&
                    launchedSession != null
            }
            assertEquals("https://www.paypal.com/checkoutnow?token=PP_TEST_123", launchedSession?.checkoutUrl)

            // Unverified TICKETED payload must be rejected with canRetryVerification = true.
            delegate.refreshPendingFlightOrderIfNeeded()
            awaitUntil {
                val s = delegate.liveFlightCheckoutState.value
                s is LiveFlightCheckoutUiState.Error && s.canRetryVerification
            }
            assertEquals(0, receipts.size)

            // Now provider confirms verified payment matching quoted session amount/currency.
            currentOrder = sampleOrder(paymentVerified = true, paymentStatus = "paid")
            delegate.verifyPendingFlightOrder()
            awaitUntil { delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Confirmed }
            assertNull(delegate.selectedLiveOffer.value)
            assertEquals(1, receipts.size)
            assertTrue(receipts.first().isLiveVerified)
            assertEquals(2, statusCalls.get())

            // Subsequent verification of the terminal order hits cache and never duplicates receipts.
            delegate.verifyPendingFlightOrder(explicitOrderId = "ord_100")
            assertEquals(2, statusCalls.get())
            assertEquals(1, receipts.size)
            assertTrue(delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Confirmed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun verifyPendingFlightOrder_paidIssuingStripsCheckoutUrlAndPendingPaymentPreservesTrustedUrl() = runBlocking {
        val scope = createScope()
        try {
            var orderToReturn = sampleOrder(status = LiveFlightOrderStatus.PENDING_PAYMENT, paymentVerified = false)
            val delegate = FlightBookingDelegate(
                scope = scope,
                callbacks = FlightBookingCallbacks(
                    isBackendConfigured = { true },
                    searchOffers = { LiveFlightResult.Success(emptyList()) },
                    createCheckoutSession = { _, _, _ -> LiveFlightResult.Success(sampleSession()) },
                    getOrderStatus = { LiveFlightResult.Success(orderToReturn) },
                    currentTimestamp = { "12:10" },
                    hasReceipt = { false },
                    onVerifiedReceipt = {}
                )
            )
            delegate.startLiveFlightCheckout(sampleOffer(), sampleTraveler()) {}
            awaitUntil { delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.ReadyToVerify }

            delegate.verifyPendingFlightOrder()
            awaitUntil { delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Pending }
            val pending = delegate.liveFlightCheckoutState.value as LiveFlightCheckoutUiState.Pending
            assertEquals("https://www.paypal.com/checkoutnow?token=PP_TEST_123", pending.checkoutUrl)

            orderToReturn = sampleOrder(status = LiveFlightOrderStatus.PAID_ISSUING, paymentVerified = true)
            delegate.verifyPendingFlightOrder()
            awaitUntil {
                val s = delegate.liveFlightCheckoutState.value
                s is LiveFlightCheckoutUiState.Pending && s.checkoutUrl.isEmpty()
            }
            val issuing = delegate.liveFlightCheckoutState.value as LiveFlightCheckoutUiState.Pending
            assertEquals("", issuing.checkoutUrl)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun verifyPendingFlightOrder_transientFailurePreservesRetryAndTerminalFailureCachesAndDismissBlocksInFlight() = runBlocking {
        val scope = createScope()
        try {
            val verifyGate = CompletableDeferred<Unit>()
            val mode = AtomicInteger(0) // 0 = transient failure, 1 = expired
            val calls = AtomicInteger(0)
            val delegate = FlightBookingDelegate(
                scope = scope,
                callbacks = FlightBookingCallbacks(
                    isBackendConfigured = { true },
                    searchOffers = { LiveFlightResult.Success(emptyList()) },
                    createCheckoutSession = { _, _, _ -> LiveFlightResult.Success(sampleSession()) },
                    getOrderStatus = {
                        calls.incrementAndGet()
                        when (mode.get()) {
                            0 -> {
                                verifyGate.await()
                                LiveFlightResult.Failure("502 Bad Gateway")
                            }
                            else -> LiveFlightResult.Success(sampleOrder(status = LiveFlightOrderStatus.EXPIRED))
                        }
                    },
                    currentTimestamp = { "12:15" },
                    hasReceipt = { false },
                    onVerifiedReceipt = {}
                )
            )
            delegate.startLiveFlightCheckout(sampleOffer(), sampleTraveler()) {}
            awaitUntil { delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.ReadyToVerify }

            delegate.verifyPendingFlightOrder()
            awaitUntil { delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.VerifyingOrder }
            // Dismiss is blocked while verifying.
            delegate.dismissLiveFlightCheckoutState()
            assertTrue(delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.VerifyingOrder)
            // Duplicate verify call for the same in-flight order is ignored.
            delegate.verifyPendingFlightOrder()
            assertEquals(1, calls.get())

            verifyGate.complete(Unit)
            awaitUntil { delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Error }
            assertTrue((delegate.liveFlightCheckoutState.value as LiveFlightCheckoutUiState.Error).canRetryVerification)

            // Retry now sees terminal EXPIRED status and caches it.
            mode.set(1)
            delegate.verifyPendingFlightOrder()
            awaitUntil { delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.PaymentFailed }
            assertEquals(2, calls.get())

            // Re-verifying the cached expired order does not call network again.
            delegate.verifyPendingFlightOrder(explicitOrderId = "ord_100")
            assertEquals(2, calls.get())

            // Dismissing PaymentFailed resets back to Idle cleanly.
            delegate.dismissLiveFlightCheckoutState()
            assertTrue(delegate.liveFlightCheckoutState.value is LiveFlightCheckoutUiState.Idle)
        } finally {
            scope.cancel()
        }
    }
}
