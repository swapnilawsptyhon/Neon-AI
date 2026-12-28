package com.example.travel

import com.example.model.DemoFlightTicket
import com.example.model.NeonOrderReceipt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * External dependencies injected into [FlightBookingDelegate] so live travel search,
 * hosted checkout, and order-verification invariants can be unit-tested on the JVM
 * without Android or network dependencies.
 */
data class FlightBookingCallbacks(
    val isBackendConfigured: () -> Boolean,
    val searchOffers: suspend (FlightSearchRequest) -> LiveFlightResult<List<LiveFlightOffer>>,
    val createCheckoutSession: suspend (
        offerId: String,
        traveler: TravelerDetails,
        idempotencyKey: String
    ) -> LiveFlightResult<HostedCheckoutSession>,
    val getOrderStatus: suspend (String) -> LiveFlightResult<LiveFlightOrder>,
    val currentTimestamp: () -> String,
    val hasReceipt: (String) -> Boolean,
    val onVerifiedReceipt: (NeonOrderReceipt) -> Unit,
    val idempotencyKeyGenerator: () -> String = { UUID.randomUUID().toString() },
    val createCheckoutSessionForOffer: (suspend (
        offer: LiveFlightOffer,
        traveler: TravelerDetails,
        idempotencyKey: String
    ) -> LiveFlightResult<HostedCheckoutSession>)? = null
)

/**
 * Owns live flight search, offer selection, idempotent hosted checkout creation,
 * trusted-URL enforcement, payment-integrity verification, and terminal-order caching.
 */
class FlightBookingDelegate(
    private val scope: CoroutineScope,
    private val callbacks: FlightBookingCallbacks
) {
    val isBackendConfigured: Boolean
        get() = callbacks.isBackendConfigured()

    private val _liveFlightSearchState =
        MutableStateFlow<LiveFlightSearchUiState>(LiveFlightSearchUiState.Idle)
    val liveFlightSearchState: StateFlow<LiveFlightSearchUiState> =
        _liveFlightSearchState.asStateFlow()

    private val _selectedLiveOffer = MutableStateFlow<LiveFlightOffer?>(null)
    val selectedLiveOffer: StateFlow<LiveFlightOffer?> = _selectedLiveOffer.asStateFlow()

    private val _liveFlightCheckoutState =
        MutableStateFlow<LiveFlightCheckoutUiState>(LiveFlightCheckoutUiState.Idle)
    val liveFlightCheckoutState: StateFlow<LiveFlightCheckoutUiState> =
        _liveFlightCheckoutState.asStateFlow()

    private var pendingFlightOrderId: String? = null
    private var pendingCheckoutSession: HostedCheckoutSession? = null
    private var activeCheckoutIdempotencyKey: Pair<String, String>? = null
    private var searchJob: Job? = null
    private var checkoutJob: Job? = null
    private var verifyOrderJob: Job? = null
    private var verifyingOrderId: String? = null
    private val verifiedTerminalOrders = mutableMapOf<String, LiveFlightOrder>()
    private val savedLiveOrderIds = mutableSetOf<String>()

    fun searchLiveFlights(request: FlightSearchRequest) {
        if (!callbacks.isBackendConfigured()) {
            _liveFlightSearchState.value =
                LiveFlightSearchUiState.Error(FlightBookingClient.NOT_CONFIGURED_MESSAGE)
            return
        }
        val validationError = FlightBookingValidator.validateSearchRequest(request)
        if (validationError != null) {
            _liveFlightSearchState.value = LiveFlightSearchUiState.Error(validationError)
            return
        }
        searchJob?.cancel()
        checkoutJob?.cancel()
        verifyOrderJob?.cancel()
        verifyingOrderId = null
        pendingFlightOrderId = null
        pendingCheckoutSession = null
        activeCheckoutIdempotencyKey = null
        _selectedLiveOffer.value = null
        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Idle
        _liveFlightSearchState.value = LiveFlightSearchUiState.Searching
        searchJob = scope.launch {
            val result = callbacks.searchOffers(request)
            ensureActive()
            when (result) {
                is LiveFlightResult.Success -> {
                    _liveFlightSearchState.value = if (result.data.isEmpty()) {
                        LiveFlightSearchUiState.Empty("No live bookable fares matched that route and date.")
                    } else {
                        LiveFlightSearchUiState.OffersLoaded(result.data)
                    }
                }
                is LiveFlightResult.NotConfigured -> {
                    _liveFlightSearchState.value = LiveFlightSearchUiState.Error(result.message)
                }
                is LiveFlightResult.Failure -> {
                    _liveFlightSearchState.value = LiveFlightSearchUiState.Error(result.message)
                }
            }
        }
    }

    fun selectLiveFlightOffer(offer: LiveFlightOffer?) {
        val previous = _selectedLiveOffer.value
        _selectedLiveOffer.value = offer
        if (offer != null && offer.offerId != previous?.offerId) {
            activeCheckoutIdempotencyKey = null
        }
        if (offer != null &&
            _liveFlightCheckoutState.value !is LiveFlightCheckoutUiState.ReadyToVerify &&
            _liveFlightCheckoutState.value !is LiveFlightCheckoutUiState.Pending
        ) {
            _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Idle
        }
    }

    fun startLiveFlightCheckout(
        offer: LiveFlightOffer,
        traveler: TravelerDetails,
        onLaunchCheckoutUrl: (HostedCheckoutSession) -> Unit
    ) {
        if (_liveFlightCheckoutState.value is LiveFlightCheckoutUiState.CreatingSession) {
            return
        }
        if (!offer.checkoutSupported) {
            _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                "This offer does not support hosted in-app checkout. Book directly on the airline site."
            )
            return
        }
        val travelerError = FlightBookingValidator.validateTraveler(traveler)
        if (travelerError != null) {
            _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(travelerError)
            return
        }
        val attemptFingerprint = "${offer.offerId}|${traveler.email.trim().lowercase(Locale.US)}"
        val idempotencyKey = activeCheckoutIdempotencyKey
            ?.takeIf { it.first == attemptFingerprint }
            ?.second
            ?: callbacks.idempotencyKeyGenerator().also { generated ->
                activeCheckoutIdempotencyKey = attemptFingerprint to generated
            }

        checkoutJob?.cancel()
        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.CreatingSession
        checkoutJob = scope.launch {
            val result = callbacks.createCheckoutSessionForOffer?.invoke(
                offer,
                traveler,
                idempotencyKey
            ) ?: callbacks.createCheckoutSession(
                offer.offerId,
                traveler,
                idempotencyKey
            )
            ensureActive()
            when (result) {
                is LiveFlightResult.Success -> {
                    val session = result.data
                    val trustedUrl = FlightBookingValidator.validateTrustedCheckoutUrl(
                        session.checkoutUrl
                    )
                    if (trustedUrl == null) {
                        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                            "Blocked untrusted checkout URL. Only verified payment-processor and airline HTTPS domains are allowed."
                        )
                        return@launch
                    }
                    val safeSession = session.copy(checkoutUrl = trustedUrl)
                    pendingFlightOrderId = safeSession.orderId
                    pendingCheckoutSession = safeSession
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.ReadyToVerify(
                        session = safeSession,
                        message = "Complete payment securely in the checkout tab, then return to verify your airline PNR."
                    )
                    onLaunchCheckoutUrl(safeSession)
                }
                is LiveFlightResult.NotConfigured -> {
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(result.message)
                }
                is LiveFlightResult.Failure -> {
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(result.message)
                }
            }
        }
    }

    fun verifyPendingFlightOrder(
        explicitOrderId: String? = null,
        forceRefresh: Boolean = false
    ) {
        val targetOrderId = (explicitOrderId ?: pendingFlightOrderId)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return

        // Idempotency guard 1: if this exact order is already being verified, don't fire a duplicate request.
        if (verifyOrderJob?.isActive == true && verifyingOrderId == targetOrderId) {
            return
        }

        // Idempotency guard 2: if this order already reached a terminal state, return cached result.
        val cachedTerminal = verifiedTerminalOrders[targetOrderId]
        if (cachedTerminal != null && !forceRefresh) {
            applyTerminalOrderState(cachedTerminal)
            return
        }

        verifyOrderJob?.cancel()
        verifyingOrderId = targetOrderId
        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.VerifyingOrder
        verifyOrderJob = scope.launch {
            try {
                val result = callbacks.getOrderStatus(targetOrderId)
                ensureActive()
                when (result) {
                    is LiveFlightResult.Success -> {
                        val order = result.data
                        when (order.status) {
                            LiveFlightOrderStatus.TICKETED -> {
                                val expectedSession =
                                    pendingCheckoutSession?.takeIf { it.orderId == order.orderId }
                                val integrityError =
                                    FlightBookingValidator.verifyOrderPaymentIntegrity(
                                        order = order,
                                        expectedSession = expectedSession
                                    )
                                if (integrityError != null) {
                                    pendingFlightOrderId = order.orderId
                                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                                        message = integrityError,
                                        canRetryVerification = true
                                    )
                                } else {
                                    verifiedTerminalOrders[order.orderId] = order
                                    pendingFlightOrderId = null
                                    pendingCheckoutSession = null
                                    activeCheckoutIdempotencyKey = null
                                    _selectedLiveOffer.value = null
                                    saveVerifiedLiveFlightOrder(order)
                                    _liveFlightCheckoutState.value =
                                        LiveFlightCheckoutUiState.Confirmed(order)
                                }
                            }
                            LiveFlightOrderStatus.PENDING_PAYMENT -> {
                                pendingFlightOrderId = order.orderId
                                val preservedUrl = pendingCheckoutSession
                                    ?.takeIf { it.orderId == order.orderId }
                                    ?.checkoutUrl
                                    ?.let { FlightBookingValidator.validateTrustedCheckoutUrl(it) }
                                    .orEmpty()
                                _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Pending(
                                    order = order,
                                    checkoutUrl = preservedUrl,
                                    message = order.statusMessage.ifBlank {
                                        "Payment is still pending. Complete checkout or check status again in a moment."
                                    }
                                )
                            }
                            LiveFlightOrderStatus.PAID_ISSUING -> {
                                pendingFlightOrderId = order.orderId
                                // Never expose Reopen Checkout after payment has been captured.
                                pendingCheckoutSession = null
                                _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Pending(
                                    order = order,
                                    checkoutUrl = "",
                                    message = order.statusMessage.ifBlank {
                                        "Payment received. Waiting for the airline to finish issuing your e-ticket."
                                    }
                                )
                            }
                            LiveFlightOrderStatus.FAILED,
                            LiveFlightOrderStatus.EXPIRED,
                            LiveFlightOrderStatus.CANCELLED -> {
                                verifiedTerminalOrders[order.orderId] = order
                                pendingFlightOrderId = null
                                pendingCheckoutSession = null
                                activeCheckoutIdempotencyKey = null
                                _liveFlightCheckoutState.value =
                                    LiveFlightCheckoutUiState.PaymentFailed(
                                        orderId = order.orderId,
                                        status = order.status,
                                        message = order.statusMessage.ifBlank {
                                            "Order ${order.orderId}: ${order.status.label}. You can safely start a new checkout."
                                        }
                                    )
                            }
                        }
                    }
                    is LiveFlightResult.NotConfigured -> {
                        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                            message = result.message,
                            canRetryVerification = false
                        )
                    }
                    is LiveFlightResult.Failure -> {
                        // Preserve pendingFlightOrderId so the user can idempotently retry verification.
                        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                            message = result.message,
                            canRetryVerification = pendingFlightOrderId != null
                        )
                    }
                }
            } finally {
                if (verifyingOrderId == targetOrderId) {
                    verifyingOrderId = null
                }
            }
        }
    }

    private fun applyTerminalOrderState(order: LiveFlightOrder) {
        when (order.status) {
            LiveFlightOrderStatus.TICKETED -> {
                val integrityError = FlightBookingValidator.verifyOrderPaymentIntegrity(order)
                if (integrityError != null) {
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                        message = integrityError,
                        canRetryVerification = true
                    )
                } else {
                    _selectedLiveOffer.value = null
                    saveVerifiedLiveFlightOrder(order)
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Confirmed(order)
                }
            }
            LiveFlightOrderStatus.FAILED,
            LiveFlightOrderStatus.EXPIRED,
            LiveFlightOrderStatus.CANCELLED -> {
                _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.PaymentFailed(
                    orderId = order.orderId,
                    status = order.status,
                    message = order.statusMessage.ifBlank {
                        "Order ${order.orderId}: ${order.status.label}."
                    }
                )
            }
            else -> Unit
        }
    }

    fun refreshPendingFlightOrderIfNeeded() {
        val orderId = pendingFlightOrderId ?: return
        val current = _liveFlightCheckoutState.value
        if (current is LiveFlightCheckoutUiState.ReadyToVerify ||
            current is LiveFlightCheckoutUiState.Pending
        ) {
            verifyPendingFlightOrder(orderId)
        }
    }

    fun dismissLiveFlightCheckoutState() {
        val current = _liveFlightCheckoutState.value
        if (current !is LiveFlightCheckoutUiState.VerifyingOrder &&
            current !is LiveFlightCheckoutUiState.CreatingSession
        ) {
            if (current is LiveFlightCheckoutUiState.PaymentFailed ||
                current is LiveFlightCheckoutUiState.Confirmed
            ) {
                pendingFlightOrderId = null
                pendingCheckoutSession = null
                activeCheckoutIdempotencyKey = null
            }
            _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Idle
        }
    }

    private fun saveVerifiedLiveFlightOrder(order: LiveFlightOrder) {
        val receiptId = "LIVE-${order.pnrCode.ifBlank { order.orderId }}"
        if (!savedLiveOrderIds.add(order.orderId) && callbacks.hasReceipt(receiptId)) {
            return
        }
        if (callbacks.hasReceipt(receiptId)) return
        savedLiveOrderIds.add(order.orderId)
        val carrier = AirlineDirectory.findByCode(order.carrierCode)
        val ticket = DemoFlightTicket(
            ticketNumber = order.eTicketNumber.ifBlank { "${order.carrierCode}-ORD-${order.orderId}" },
            pnrCode = order.pnrCode.ifBlank { order.orderId },
            passengerName = order.passengerName.ifBlank { "Passenger" },
            airlineName = order.carrierName.ifBlank { carrier.name },
            flightNumber = order.flightNumber.ifBlank { "${order.carrierCode} Flight" },
            originCode = order.originCode,
            originCity = order.originCode,
            destCode = order.destCode,
            destCity = order.destCode,
            departureDate = order.departureDate,
            departureTime = order.departureTime.ifBlank { "Scheduled" },
            arrivalTime = order.arrivalTime.ifBlank { "Confirmed" },
            boardingTime = "See Airline",
            terminal = "Check",
            gate = "Airline",
            seat = "Assigned",
            cabinClass = order.cabinClass,
            isBookedConfirmation = true,
            isLiveVerified = true,
            officialCheckInUrl = order.checkInUrl ?: carrier.checkInUrl
        )
        val receipt = NeonOrderReceipt(
            orderId = receiptId,
            itemsSummary = "${ticket.airlineName} ${ticket.flightNumber} (${order.originCode} → ${order.destCode})",
            totalCents = order.amountPaidCents,
            cardNetwork = order.paymentMethodSummary,
            maskedLast4 = "PNR ${ticket.pnrCode}",
            binPrefix = order.carrierCode,
            timestamp = callbacks.currentTimestamp(),
            flightTickets = listOf(ticket),
            isLiveVerified = true,
            currency = order.currency
        )
        callbacks.onVerifiedReceipt(receipt)
    }
}
