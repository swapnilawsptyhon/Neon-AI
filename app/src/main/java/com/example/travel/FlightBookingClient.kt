package com.example.travel

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.UUID

data class FlightHttpResponse(
    val statusCode: Int,
    val body: String
)

fun interface FlightHttpTransport {
    fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        jsonBody: String?
    ): FlightHttpResponse
}

/**
 * Default HTTPS-only transport with strict connect/read timeouts, disabled auto-redirects
 * (to prevent scheme downgrade or cross-host redirect SSRF), and a bounded response size.
 */
object HttpsFlightTransport : FlightHttpTransport {
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_RESPONSE_BYTES = 1_048_576 // 1 MB

    override fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        jsonBody: String?
    ): FlightHttpResponse {
        val validated = FlightBookingValidator.validatePublicHttpsUrl(url)
            ?: throw IllegalArgumentException("Blocked unsafe URL; only public HTTPS endpoints are permitted.")
        val connection = (URL(validated).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
        }
        return try {
            if (jsonBody != null) {
                connection.outputStream.use { out ->
                    out.write(jsonBody.toByteArray(Charsets.UTF_8))
                }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.let { readBounded(it) }.orEmpty()
            FlightHttpResponse(statusCode = code, body = body)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(stream: java.io.InputStream): String {
        val output = java.io.ByteArrayOutputStream()
        var totalBytes = 0
        stream.use { input ->
            val chunk = ByteArray(8192)
            while (true) {
                val read = input.read(chunk)
                if (read == -1) break
                totalBytes += read
                if (totalBytes > MAX_RESPONSE_BYTES) {
                    throw IllegalStateException("Flight server response exceeded safe size limit.")
                }
                output.write(chunk, 0, read)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }
}

object FlightBookingValidator {
    private val IATA_REGEX = Regex("^[A-Z]{3}$")
    private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")
    private val PHONE_REGEX = Regex("^\\+?[0-9()\\-\\s]{7,20}$")
    private val ORDER_ID_REGEX = Regex("^[A-Za-z0-9_\\-]{3,80}$")
    private val ASCII_HOST_REGEX = Regex("^[a-z0-9.-]+$")
    private const val MAX_ADVANCE_BOOKING_DAYS = 365
    private const val MAX_TRAVELER_AGE_YEARS = 120
    private const val MS_PER_DAY = 86_400_000L

    /**
     * Explicit allowlist of trusted payment-processor and official airline HTTPS domains
     * permitted for opening hosted flight checkout sessions.
     */
    val TRUSTED_CHECKOUT_DOMAINS: Set<String> = setOf(
        // PCI-compliant hosted payment processors
        "checkout.stripe.com",
        "pay.stripe.com",
        "billing.stripe.com",
        "invoice.stripe.com",
        "pay.duffel.com",
        "links.duffel.com",
        "checkout.adyen.com",
        "paypal.com",
        "www.paypal.com",
        "sandbox.paypal.com",
        "www.sandbox.paypal.com",
        // Official airline booking/checkout domains
        "united.com",
        "delta.com",
        "aa.com",
        "ana.co.jp",
        "britishairways.com",
        "lufthansa.com",
        "airfrance.us",
        "emirates.com"
    )

    private val DURATION_HOURS_REGEX = Regex("(\\d+)\\s*h", RegexOption.IGNORE_CASE)
    private val DURATION_MINUTES_REGEX = Regex("(\\d+)\\s*m", RegexOption.IGNORE_CASE)

    fun parseDurationMinutes(label: String): Int {
        val hours = DURATION_HOURS_REGEX.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val mins = DURATION_MINUTES_REGEX.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val total = hours * 60 + mins
        return if (total > 0) total else Int.MAX_VALUE
    }

    fun sortOffers(
        offers: List<LiveFlightOffer>,
        sortOption: com.example.model.FlightSortOption
    ): List<LiveFlightOffer> = when (sortOption) {
        com.example.model.FlightSortOption.CHEAPEST ->
            offers.sortedWith(compareBy({ it.totalAmountCents }, { it.stops }, { parseDurationMinutes(it.durationLabel) }))
        com.example.model.FlightSortOption.FASTEST ->
            offers.sortedWith(compareBy({ parseDurationMinutes(it.durationLabel) }, { it.stops }, { it.totalAmountCents }))
        com.example.model.FlightSortOption.BEST ->
            offers.sortedWith(compareBy({ it.stops }, { it.totalAmountCents }, { parseDurationMinutes(it.durationLabel) }))
    }

    /**
     * Ensures a URL uses `https://`, has no embedded credentials, and does not target
     * loopback, private, link-local, or cloud-metadata hosts.
     */
    fun validatePublicHttpsUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) return null
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.userInfo != null) return null
        val host = uri.host?.trim()?.lowercase(Locale.US)?.trim('[', ']') ?: return null
        if (host.isEmpty()) return null
        if (isDisallowedHost(host)) return null
        return trimmed
    }

    /**
     * Strictly verifies that a checkout URL uses `https://` on default port 443 with no
     * credentials and belongs to an exact or subdomain match in [allowedDomains].
     */
    fun validateTrustedCheckoutUrl(
        rawUrl: String,
        allowedDomains: Set<String> = TRUSTED_CHECKOUT_DOMAINS
    ): String? {
        val validHttps = validatePublicHttpsUrl(rawUrl) ?: return null
        val uri = runCatching { URI(validHttps) }.getOrNull() ?: return null
        if (uri.port != -1 && uri.port != 443) return null
        val host = uri.host?.trim()?.lowercase(Locale.US)?.trimEnd('.') ?: return null
        if (!ASCII_HOST_REGEX.matches(host)) return null
        val isAllowed = allowedDomains.any { rawDomain ->
            val domain = rawDomain.trim().lowercase(Locale.US).trimEnd('.')
            domain.isNotEmpty() && (host == domain || host.endsWith(".$domain"))
        }
        return if (isAllowed) validHttps else null
    }

    fun normalizeBaseUrl(rawBaseUrl: String): String? {
        val valid = validatePublicHttpsUrl(rawBaseUrl) ?: return null
        return valid.trimEnd('/')
    }

    private fun isDisallowedHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
        if (
            host == "::1" ||
            host == "0:0:0:0:0:0:0:1" ||
            host.startsWith("::ffff:") ||
            host.startsWith("fe80:") ||
            host.startsWith("fc") ||
            host.startsWith("fd")
        ) {
            return true
        }
        val ipv4Parts = host.split(".")
        if (ipv4Parts.size == 4 && ipv4Parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            if (a == 0 || a == 10 || a == 127) return true
            if (a == 169 && b == 254) return true
            if (a == 172 && b in 16..31) return true
            if (a == 192 && b == 168) return true
        }
        return false
    }

    fun todayIsoDate(): String {
        val cal = java.util.Calendar.getInstance()
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(java.util.Calendar.YEAR),
            cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH)
        )
    }

    fun defaultDepartureDate(daysAhead: Int = 7, baseIso: String = todayIsoDate()): String {
        val baseMillis = parseIsoDateToUtcMillis(baseIso) ?: parseIsoDateToUtcMillis(todayIsoDate()) ?: return todayIsoDate()
        return formatUtcMillisToIsoDate(baseMillis + (daysAhead.coerceAtLeast(0) * MS_PER_DAY))
    }

    fun parseIsoDateToUtcMillis(raw: String): Long? {
        val trimmed = raw.trim()
        if (!isValidIsoDate(trimmed)) return null
        val year = trimmed.substring(0, 4).toIntOrNull() ?: return null
        val month = trimmed.substring(5, 7).toIntOrNull() ?: return null
        val day = trimmed.substring(8, 10).toIntOrNull() ?: return null
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            isLenient = false
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }
        return runCatching { cal.timeInMillis }.getOrNull()
    }

    fun formatUtcMillisToIsoDate(utcMillis: Long): String {
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = utcMillis
        }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(java.util.Calendar.YEAR),
            cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH)
        )
    }

    fun validateDepartureDate(raw: String, todayIso: String = todayIsoDate()): String? {
        val trimmed = raw.trim()
        if (!isValidIsoDate(trimmed)) {
            return "Select a valid departure date in YYYY-MM-DD format."
        }
        val selectedMillis = parseIsoDateToUtcMillis(trimmed)
            ?: return "Select a valid departure date."
        val todayMillis = parseIsoDateToUtcMillis(todayIso)
            ?: return "Unable to verify today's date."
        if (selectedMillis < todayMillis) {
            return "Departure date cannot be in the past. Choose $todayIso or later."
        }
        val maxMillis = todayMillis + (MAX_ADVANCE_BOOKING_DAYS * MS_PER_DAY)
        if (selectedMillis > maxMillis) {
            val maxIso = formatUtcMillisToIsoDate(maxMillis)
            return "Departure date must be within the next $MAX_ADVANCE_BOOKING_DAYS days (on or before $maxIso)."
        }
        return null
    }

    fun validateDateOfBirth(raw: String, todayIso: String = todayIsoDate()): String? {
        val trimmed = raw.trim()
        if (!isValidIsoDate(trimmed)) {
            return "Select a valid date of birth in YYYY-MM-DD format."
        }
        val dobMillis = parseIsoDateToUtcMillis(trimmed)
            ?: return "Select a valid date of birth."
        val todayMillis = parseIsoDateToUtcMillis(todayIso)
            ?: return "Unable to verify today's date."
        if (dobMillis > todayMillis) {
            return "Date of birth cannot be in the future."
        }
        val minMillis = todayMillis - (MAX_TRAVELER_AGE_YEARS * 366L * MS_PER_DAY)
        if (dobMillis < minMillis) {
            return "Enter a realistic date of birth."
        }
        return null
    }

    fun validateSearchRequest(
        request: FlightSearchRequest,
        todayIso: String = todayIsoDate()
    ): String? {
        val origin = request.originCode.trim().uppercase(Locale.US)
        val dest = request.destCode.trim().uppercase(Locale.US)
        if (!IATA_REGEX.matches(origin) || !IATA_REGEX.matches(dest)) {
            return "Use 3-letter airport IATA codes (for example, SFO and HND)."
        }
        if (origin == dest) {
            return "Origin and destination airports must be different."
        }
        validateDepartureDate(request.departureDate, todayIso)?.let { return it }
        request.returnDate?.takeIf { it.isNotBlank() }?.trim()?.let { date ->
            if (validateDepartureDate(date, todayIso) != null || date < request.departureDate.trim()) {
                return "Enter a valid return date on or after departure and within the next year."
            }
        }
        if (request.adults !in 1..6) {
            return "Passengers must be between 1 and 6."
        }
        return null
    }

    fun validateTraveler(
        traveler: TravelerDetails,
        todayIso: String = todayIsoDate()
    ): String? {
        val first = traveler.firstName.trim()
        val last = traveler.lastName.trim()
        if (first.length < 2 || !first.any { it.isLetter() }) {
            return "Enter the traveler's legal first name."
        }
        if (last.length < 2 || !last.any { it.isLetter() }) {
            return "Enter the traveler's legal last name."
        }
        validateDateOfBirth(traveler.dateOfBirth, todayIso)?.let { return it }
        if (!EMAIL_REGEX.matches(traveler.email.trim())) {
            return "Enter a valid email address for the airline e-ticket."
        }
        if (!PHONE_REGEX.matches(traveler.phone.trim())) {
            return "Enter a valid phone number (include country code if international)."
        }
        return null
    }

    fun isValidOrderId(orderId: String): Boolean = ORDER_ID_REGEX.matches(orderId.trim())

    private val PAID_PROVIDER_STATUSES = setOf("paid", "succeeded", "complete", "completed")

    /**
     * Verifies that an order claiming to be [LiveFlightOrderStatus.TICKETED] actually reflects
     * a verified, matching payment transaction from the payment provider.
     * Returns an actionable error string when verification fails, or null when verified.
     */
    fun verifyOrderPaymentIntegrity(
        order: LiveFlightOrder,
        expectedSession: HostedCheckoutSession? = null
    ): String? {
        if (order.status != LiveFlightOrderStatus.TICKETED) return null
        if (order.paymentVerified != true) {
            return "Payment provider has not verified this transaction yet. Do not treat this booking as confirmed."
        }
        val normalizedPayStatus = order.paymentStatus.trim().lowercase(Locale.US)
        if (normalizedPayStatus !in PAID_PROVIDER_STATUSES) {
            return "Payment provider reports status '${order.paymentStatus}' rather than paid."
        }
        if (order.amountPaidCents <= 0) {
            return "Order is missing a verified payment amount from the provider."
        }
        if (order.expectedAmountCents > 0 && order.amountPaidCents != order.expectedAmountCents) {
            return "Paid amount (${order.amountPaidCents}) does not match expected fare (${order.expectedAmountCents})."
        }
        if (expectedSession != null && expectedSession.orderId == order.orderId) {
            if (order.amountPaidCents != expectedSession.amountCents) {
                return "Paid amount did not match the quoted checkout amount."
            }
            if (!order.currency.equals(expectedSession.currency, ignoreCase = true)) {
                return "Paid currency (${order.currency}) did not match checkout currency (${expectedSession.currency})."
            }
        }
        if (order.pnrCode.isBlank()) {
            return "Booking is missing a confirmed airline PNR code."
        }
        return null
    }

    fun isValidIsoDate(raw: String): Boolean {
        if (!ISO_DATE_REGEX.matches(raw)) return false
        val year = raw.substring(0, 4).toIntOrNull() ?: return false
        val month = raw.substring(5, 7).toIntOrNull() ?: return false
        val day = raw.substring(8, 10).toIntOrNull() ?: return false
        if (year !in 1900..2100 || month !in 1..12) return false
        val maxDay = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
            else -> 0
        }
        return day in 1..maxDay
    }
}

/**
 * Backend proxy client for live airline offers and PCI-compliant hosted checkout.
 *
 * Expected HTTPS backend contract (keep Duffel/Amadeus/Stripe secret keys on your server only):
 * - POST /v1/flights/offers/search
 *   Body: { originCode, destCode, departureDate, cabinClass, adults, preferredCarrierCode? }
 *   Response: { offers: [ { offerId, carrierCode, carrierName, flightNumber, originCode, destCode,
 *     departureDate, departureTime, arrivalTime, durationLabel, stops, cabinClass,
 *     totalAmountCents, currency, baggageSummary, expiresAtIso, checkoutSupported } ] }
 *
 * - POST /v1/flights/checkout
 *   Header: Idempotency-Key: <uuid>
 *   Body: { offerId, traveler: { firstName, lastName, dateOfBirth, email, phone } }
 *   (Server looks up authoritative price from offerId and creates a Stripe Checkout /
 *   Duffel Payments hosted URL supporting real Cards, Google Pay, Link, PayPal, and 3DS.)
 *   Response: { orderId, offerId, checkoutUrl, amountCents, currency, expiresAtIso, status }
 *
 * - GET /v1/flights/orders/{orderId}
 *   Response: { orderId, status, pnrCode, eTicketNumber, carrierCode, carrierName, flightNumber,
 *     originCode, destCode, departureDate, departureTime, arrivalTime, cabinClass, passengerName,
 *     amountPaidCents, currency, paymentMethodSummary, checkInUrl?, statusMessage? }
 */
class FlightBookingClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String? = { null },
    private val accountIdProvider: () -> String? = { null },
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(
        rawBaseUrl: String = com.example.BuildConfig.FLIGHT_BACKEND_BASE_URL,
        transport: FlightHttpTransport = HttpsFlightTransport,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(
        baseUrlProvider = { FlightBookingValidator.normalizeBaseUrl(rawBaseUrl) },
        authTokenProvider = { null },
        accountIdProvider = { null },
        transport = transport,
        ioDispatcher = ioDispatcher
    )

    val baseUrl: String? get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }
    val isConfigured: Boolean get() = baseUrl != null

    private fun authHeaders(): Map<String, String> =
        com.example.net.BackendConnectionManager.quotaHeadersFor(
            token = authTokenProvider(),
            accountId = accountIdProvider()
        )

    suspend fun searchOffers(request: FlightSearchRequest): LiveFlightResult<List<LiveFlightOffer>> {
        val activeBase = baseUrl ?: return LiveFlightResult.NotConfigured(NOT_CONFIGURED_MESSAGE)
        FlightBookingValidator.validateSearchRequest(request)?.let { error ->
            return LiveFlightResult.Failure(error)
        }

        val payload = JSONObject().apply {
            put("originCode", request.originCode.trim().uppercase(Locale.US))
            put("destCode", request.destCode.trim().uppercase(Locale.US))
            put("departureDate", request.departureDate.trim())
            put("cabinClass", request.cabinClass.trim())
            put("adults", request.adults)
            request.returnDate?.trim()?.takeIf { it.isNotEmpty() }?.let { put("returnDate", it) }
            request.preferredCarrierCode?.trim()?.uppercase(Locale.US)
                ?.takeIf { it.isNotEmpty() }
                ?.let { put("preferredCarrierCode", it) }
        }.toString()

        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$activeBase/v1/flights/offers/search",
                    headers = authHeaders(),
                    jsonBody = payload
                )
                if (response.statusCode !in 200..299) {
                    return@withContext LiveFlightResult.Failure(
                        extractErrorMessage(response.body, "Live fare search failed (HTTP ${response.statusCode}).")
                    )
                }
                LiveFlightResult.Success(parseOffersResponse(response.body))
            }.getOrElse { ex ->
                LiveFlightResult.Failure(ex.localizedMessage ?: "Unable to reach live flight booking server.")
            }
        }
    }

    suspend fun createCheckoutSession(
        offerId: String,
        traveler: TravelerDetails,
        idempotencyKey: String = UUID.randomUUID().toString(),
        reviewedFare: LiveFlightOffer? = null,
        paymentProvider: String = "paypal"
    ): LiveFlightResult<HostedCheckoutSession> {
        val activeBase = baseUrl ?: return LiveFlightResult.NotConfigured(NOT_CONFIGURED_MESSAGE)
        val cleanOfferId = offerId.trim()
        if (cleanOfferId.isEmpty() || cleanOfferId.length > 160) {
            return LiveFlightResult.Failure("Selected flight offer ID is invalid.")
        }
        FlightBookingValidator.validateTraveler(traveler)?.let { error ->
            return LiveFlightResult.Failure(error)
        }
        val cleanProvider = if (paymentProvider.trim().equals("stripe", ignoreCase = true)) "stripe" else "paypal"

        // The reviewed fare is a guard against changes. The backend sets the actual amount from Duffel.
        val payload = JSONObject().apply {
            put("offerId", cleanOfferId)
            put("paymentProvider", cleanProvider)
            reviewedFare?.let { offer ->
                put("reviewedFare", JSONObject().apply {
                    put("amountCents", offer.totalAmountCents)
                    put("currency", offer.currency)
                })
            }
            put("traveler", JSONObject().apply {
                put("firstName", traveler.firstName.trim())
                put("lastName", traveler.lastName.trim())
                put("dateOfBirth", traveler.dateOfBirth.trim())
                put("email", traveler.email.trim())
                put("phone", traveler.phone.trim())
            })
        }.toString()

        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$activeBase/v1/flights/checkout",
                    headers = authHeaders() + ("Idempotency-Key" to idempotencyKey),
                    jsonBody = payload
                )
                if (response.statusCode !in 200..299) {
                    return@withContext LiveFlightResult.Failure(
                        extractErrorMessage(response.body, "Checkout session creation failed (HTTP ${response.statusCode}).")
                    )
                }
                val session = parseCheckoutSession(response.body)
                    ?: return@withContext LiveFlightResult.Failure(
                        "Blocked untrusted checkout URL. Only verified payment-processor and airline HTTPS domains are allowed."
                    )
                if (session.offerId != cleanOfferId || reviewedFare?.let {
                        it.totalAmountCents != session.amountCents || !it.currency.equals(session.currency, ignoreCase = true)
                    } == true
                ) {
                    return@withContext LiveFlightResult.Failure("Checkout does not match the reviewed fare. Search again before paying.")
                }
                LiveFlightResult.Success(session)
            }.getOrElse { ex ->
                LiveFlightResult.Failure(ex.localizedMessage ?: "Unable to start secure payment checkout.")
            }
        }
    }

    suspend fun getOrderStatus(orderId: String): LiveFlightResult<LiveFlightOrder> {
        val activeBase = baseUrl ?: return LiveFlightResult.NotConfigured(NOT_CONFIGURED_MESSAGE)
        val cleanOrderId = orderId.trim()
        if (!FlightBookingValidator.isValidOrderId(cleanOrderId)) {
            return LiveFlightResult.Failure("Invalid booking order identifier.")
        }

        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "GET",
                    url = "$activeBase/v1/flights/orders/$cleanOrderId",
                    headers = authHeaders(),
                    jsonBody = null
                )
                if (response.statusCode !in 200..299) {
                    return@withContext LiveFlightResult.Failure(
                        extractErrorMessage(response.body, "Could not verify booking status (HTTP ${response.statusCode}).")
                    )
                }
                val order = parseOrder(response.body)
                    ?: return@withContext LiveFlightResult.Failure("Server returned an incomplete order payload.")
                LiveFlightResult.Success(order)
            }.getOrElse { ex ->
                LiveFlightResult.Failure(ex.localizedMessage ?: "Unable to reach booking server to verify payment.")
            }
        }
    }

    private fun parseOffersResponse(rawJson: String): List<LiveFlightOffer> {
        val root = JSONObject(rawJson)
        val array: JSONArray = root.getJSONArray("offers")
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val offerId = obj.optString("offerId").trim()
                val origin = obj.optString("originCode").trim().uppercase(Locale.US)
                val dest = obj.optString("destCode").trim().uppercase(Locale.US)
                val amount = obj.optInt("totalAmountCents", -1)
                if (offerId.isEmpty() || origin.length != 3 || dest.length != 3 || amount <= 0) continue
                add(
                    LiveFlightOffer(
                        offerId = offerId,
                        carrierCode = obj.optString("carrierCode", "UA").trim().uppercase(Locale.US),
                        carrierName = obj.optString("carrierName", "Airline").trim(),
                        flightNumber = obj.optString("flightNumber", "").trim(),
                        originCode = origin,
                        destCode = dest,
                        departureDate = obj.optString("departureDate", "").trim(),
                        departureTime = obj.optString("departureTime", "").trim(),
                        arrivalTime = obj.optString("arrivalTime", "").trim(),
                        durationLabel = obj.optString("durationLabel", "").trim(),
                        stops = obj.optInt("stops", 0).coerceAtLeast(0),
                        cabinClass = obj.optString("cabinClass", "Economy").trim(),
                        totalAmountCents = amount,
                        currency = obj.optString("currency", "USD").trim().uppercase(Locale.US).take(3),
                        baggageSummary = obj.optString("baggageSummary", "Check fare rules").trim(),
                        expiresAtIso = obj.optString("expiresAtIso", "").trim(),
                        checkoutSupported = obj.optBoolean("checkoutSupported", true),
                        returnDate = obj.optString("returnDate").trim(),
                        returnDepartureTime = obj.optString("returnDepartureTime").trim(),
                        returnArrivalTime = obj.optString("returnArrivalTime").trim()
                    )
                )
            }
        }
    }

    private fun parseCheckoutSession(rawJson: String): HostedCheckoutSession? {
        val obj = JSONObject(rawJson)
        val orderId = obj.optString("orderId").trim()
        val offerId = obj.optString("offerId").trim()
        val safeCheckoutUrl = FlightBookingValidator.validateTrustedCheckoutUrl(obj.optString("checkoutUrl"))
            ?: return null
        val amount = obj.optInt("amountCents", -1)
        if (!FlightBookingValidator.isValidOrderId(orderId) || offerId.isEmpty() || amount <= 0) {
            return null
        }
        return HostedCheckoutSession(
            orderId = orderId,
            offerId = offerId,
            checkoutUrl = safeCheckoutUrl,
            amountCents = amount,
            currency = obj.optString("currency", "USD").trim().uppercase(Locale.US).take(3),
            expiresAtIso = obj.optString("expiresAtIso", "").trim(),
            status = LiveFlightOrderStatus.fromWireValue(obj.optString("status", "PENDING_PAYMENT"))
        )
    }

    private fun parseOrder(rawJson: String): LiveFlightOrder? {
        val obj = JSONObject(rawJson)
        val orderId = obj.optString("orderId").trim()
        if (!FlightBookingValidator.isValidOrderId(orderId)) return null
        val rawCheckIn = obj.optString("checkInUrl").trim()
        val safeCheckIn = if (rawCheckIn.isNotEmpty()) {
            FlightBookingValidator.validatePublicHttpsUrl(rawCheckIn)
        } else {
            null
        }
        return LiveFlightOrder(
            orderId = orderId,
            status = LiveFlightOrderStatus.fromWireValue(obj.optString("status", "PENDING_PAYMENT")),
            pnrCode = obj.optString("pnrCode", "").trim().uppercase(Locale.US),
            eTicketNumber = obj.optString("eTicketNumber", "").trim(),
            carrierCode = obj.optString("carrierCode", "UA").trim().uppercase(Locale.US),
            carrierName = obj.optString("carrierName", "Airline").trim(),
            flightNumber = obj.optString("flightNumber", "").trim(),
            originCode = obj.optString("originCode", "").trim().uppercase(Locale.US),
            destCode = obj.optString("destCode", "").trim().uppercase(Locale.US),
            departureDate = obj.optString("departureDate", "").trim(),
            departureTime = obj.optString("departureTime", "").trim(),
            arrivalTime = obj.optString("arrivalTime", "").trim(),
            cabinClass = obj.optString("cabinClass", "Economy").trim(),
            passengerName = obj.optString("passengerName", "Passenger").trim(),
            amountPaidCents = obj.optInt("amountPaidCents", 0).coerceAtLeast(0),
            currency = obj.optString("currency", "USD").trim().uppercase(Locale.US).take(3),
            paymentMethodSummary = obj.optString("paymentMethodSummary", "Hosted Checkout").trim(),
            checkInUrl = safeCheckIn,
            statusMessage = obj.optString("statusMessage", "").trim(),
            paymentVerified = if (obj.has("paymentVerified") && !obj.isNull("paymentVerified")) {
                obj.optBoolean("paymentVerified")
            } else {
                null
            },
            paymentStatus = obj.optString("paymentStatus", "").trim(),
            paymentTransactionId = obj.optString("paymentTransactionId", "").trim(),
            expectedAmountCents = obj.optInt("expectedAmountCents", 0).coerceAtLeast(0)
        )
    }

    private fun extractErrorMessage(rawBody: String, fallback: String): String {
        if (rawBody.isBlank()) return fallback
        return runCatching {
            val obj = JSONObject(rawBody)
            obj.optString("error").takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: fallback
        }.getOrDefault(fallback)
    }

    companion object {
        const val NOT_CONFIGURED_MESSAGE =
            "Live in-app flight booking requires an HTTPS backend proxy (FLIGHT_BACKEND_BASE_URL) connected to Duffel/Amadeus and Stripe Checkout or Duffel Payments. Use Direct Airline Checkout below to book real tickets now."
    }
}
