package com.example.travel

/**
 * Models for live backend-backed flight search, hosted real-payment checkout,
 * and confirmed airline order verification.
 *
 * Security design:
 * - Raw payment card numbers (PAN) and CVCs are never stored in or sent through these models.
 * - Real payments run on a PCI-compliant hosted checkout session (e.g. PayPal Checkout or
 *   Duffel Payments Links) opened in a Chrome Custom Tab.
 */
data class FlightSearchRequest(
    val originCode: String,
    val destCode: String,
    val departureDate: String,
    val cabinClass: String,
    val adults: Int = 1,
    val preferredCarrierCode: String? = null,
    val returnDate: String? = null,
    val tripType: String = if (returnDate.isNullOrBlank()) "one_way" else "round_trip"
)

data class LiveFlightOffer(
    val offerId: String,
    val carrierCode: String,
    val carrierName: String,
    val flightNumber: String,
    val originCode: String,
    val destCode: String,
    val departureDate: String,
    val departureTime: String,
    val arrivalTime: String,
    val durationLabel: String,
    val stops: Int,
    val cabinClass: String,
    val totalAmountCents: Int,
    val currency: String,
    val baggageSummary: String = "Check fare rules",
    val expiresAtIso: String = "",
    val checkoutSupported: Boolean = true,
    val returnDate: String = "",
    val returnDepartureTime: String = "",
    val returnArrivalTime: String = ""
)

data class TravelerDetails(
    val firstName: String,
    val lastName: String,
    val dateOfBirth: String,
    val email: String,
    val phone: String
)

enum class LiveFlightOrderStatus(val label: String, val isTerminal: Boolean) {
    PENDING_PAYMENT("Awaiting Payment", false),
    PAID_ISSUING("Payment Received • Issuing Ticket", false),
    TICKETED("Confirmed & Ticketed", true),
    FAILED("Payment Failed", true),
    EXPIRED("Session Expired", true),
    CANCELLED("Cancelled", true);

    companion object {
        fun fromWireValue(raw: String): LiveFlightOrderStatus = when (raw.trim().uppercase()) {
            "PENDING_PAYMENT", "REQUIRES_PAYMENT", "OPEN", "PENDING" -> PENDING_PAYMENT
            "PAID", "PAID_ISSUING", "PROCESSING", "ISSUING" -> PAID_ISSUING
            "TICKETED", "CONFIRMED", "BOOKED", "SUCCEEDED" -> TICKETED
            "FAILED", "PAYMENT_FAILED" -> FAILED
            "EXPIRED" -> EXPIRED
            "CANCELLED", "CANCELED" -> CANCELLED
            else -> PENDING_PAYMENT
        }
    }
}

data class HostedCheckoutSession(
    val orderId: String,
    val offerId: String,
    val checkoutUrl: String,
    val amountCents: Int,
    val currency: String,
    val expiresAtIso: String = "",
    val status: LiveFlightOrderStatus = LiveFlightOrderStatus.PENDING_PAYMENT
)

data class LiveFlightOrder(
    val orderId: String,
    val status: LiveFlightOrderStatus,
    val pnrCode: String,
    val eTicketNumber: String,
    val carrierCode: String,
    val carrierName: String,
    val flightNumber: String,
    val originCode: String,
    val destCode: String,
    val departureDate: String,
    val departureTime: String,
    val arrivalTime: String,
    val cabinClass: String,
    val passengerName: String,
    val amountPaidCents: Int,
    val currency: String,
    val paymentMethodSummary: String,
    val checkInUrl: String? = null,
    val statusMessage: String = "",
    val paymentVerified: Boolean? = null,
    val paymentStatus: String = "",
    val paymentTransactionId: String = "",
    val expectedAmountCents: Int = 0
)

sealed interface LiveFlightResult<out T> {
    data class Success<T>(val data: T) : LiveFlightResult<T>
    data class NotConfigured(val message: String) : LiveFlightResult<Nothing>
    data class Failure(val message: String) : LiveFlightResult<Nothing>
}

sealed interface LiveFlightSearchUiState {
    data object Idle : LiveFlightSearchUiState
    data object Searching : LiveFlightSearchUiState
    data class OffersLoaded(val offers: List<LiveFlightOffer>) : LiveFlightSearchUiState
    data class Empty(val message: String) : LiveFlightSearchUiState
    data class Error(val message: String) : LiveFlightSearchUiState
}

sealed interface LiveFlightCheckoutUiState {
    data object Idle : LiveFlightCheckoutUiState
    data object CreatingSession : LiveFlightCheckoutUiState
    data class ReadyToVerify(val session: HostedCheckoutSession, val message: String) : LiveFlightCheckoutUiState
    data object VerifyingOrder : LiveFlightCheckoutUiState
    data class Pending(
        val order: LiveFlightOrder,
        val checkoutUrl: String,
        val message: String
    ) : LiveFlightCheckoutUiState
    data class Confirmed(val order: LiveFlightOrder) : LiveFlightCheckoutUiState
    data class PaymentFailed(
        val orderId: String,
        val status: LiveFlightOrderStatus,
        val message: String
    ) : LiveFlightCheckoutUiState
    data class Error(
        val message: String,
        val canRetryVerification: Boolean = false
    ) : LiveFlightCheckoutUiState
}
