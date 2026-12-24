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
        val buffer = StringBuilder()
        var totalChars = 0
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            val chunk = CharArray(4096)
            while (true) {
                val read = reader.read(chunk)
                if (read == -1) break
                totalChars += read
                if (totalChars > MAX_RESPONSE_BYTES) {
                    throw IllegalStateException("Flight server response exceeded safe size limit.")
                }
                buffer.append(chunk, 0, read)
            }
        }
        return buffer.toString()
    }
}

object FlightBookingValidator {
    private val IATA_REGEX = Regex("^[A-Z]{3}$")
    private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$")
    private val PHONE_REGEX = Regex("^\\+?[0-9()\\-\\s]{7,20}$")
    private val ORDER_ID_REGEX = Regex("^[A-Za-z0-9_\\-]{3,80}$")

    /**
     * Ensures a URL uses `https://`, has no embedded credentials, and does not target
     * loopback, private, link-local, or cloud-metadata hosts.
     */
    fun validatePublicHttpsUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.userInfo != null) return null
        val host = uri.host?.trim()?.lowercase(Locale.US)?.trim('[', ']') ?: return null
        if (host.isEmpty()) return null
        if (isDisallowedHost(host)) return null
        return trimmed
    }

    fun normalizeBaseUrl(rawBaseUrl: String): String? {
        val valid = validatePublicHttpsUrl(rawBaseUrl) ?: return null
        return valid.trimEnd('/')
    }

    private fun isDisallowedHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
        if (host == "::1" || host == "0:0:0:0:0:0:0:1" || host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) {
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

    fun validateSearchRequest(request: FlightSearchRequest): String? {
        val origin = request.originCode.trim().uppercase(Locale.US)
        val dest = request.destCode.trim().uppercase(Locale.US)
        if (!IATA_REGEX.matches(origin) || !IATA_REGEX.matches(dest)) {
            return "Use 3-letter airport IATA codes (for example, SFO and HND)."
        }
        if (origin == dest) {
            return "Origin and destination airports must be different."
        }
        if (!isValidIsoDate(request.departureDate.trim())) {
            return "Enter a valid departure date in YYYY-MM-DD format."
        }
        if (request.adults !in 1..6) {
            return "Passengers must be between 1 and 6."
        }
        return null
    }

    fun validateTraveler(traveler: TravelerDetails): String? {
        val first = traveler.firstName.trim()
        val last = traveler.lastName.trim()
        if (first.length < 2 || !first.any { it.isLetter() }) {
            return "Enter the traveler's legal first name."
        }
        if (last.length < 2 || !last.any { it.isLetter() }) {
            return "Enter the traveler's legal last name."
        }
        if (!isValidIsoDate(traveler.dateOfBirth.trim())) {
            return "Enter date of birth in YYYY-MM-DD format."
        }
        if (!EMAIL_REGEX.matches(traveler.email.trim())) {
            return "Enter a valid email address for the airline e-ticket."
        }
        if (!PHONE_REGEX.matches(traveler.phone.trim())) {
            return "Enter a valid phone number (include country code if international)."
        }
        return null
    }

    fun isValidOrderId(orderId: String): Boolean = ORDER_ID_REGEX.matches(orderId.trim())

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
    rawBaseUrl: String = com.example.BuildConfig.FLIGHT_BACKEND_BASE_URL,
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    val baseUrl: String? = FlightBookingValidator.normalizeBaseUrl(rawBaseUrl)
    val isConfigured: Boolean get() = baseUrl != null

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
            request.preferredCarrierCode?.trim()?.uppercase(Locale.US)
                ?.takeIf { it.isNotEmpty() }
                ?.let { put("preferredCarrierCode", it) }
        }.toString()

        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$activeBase/v1/flights/offers/search",
                    headers = emptyMap(),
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
        idempotencyKey: String = UUID.randomUUID().toString()
    ): LiveFlightResult<HostedCheckoutSession> {
        val activeBase = baseUrl ?: return LiveFlightResult.NotConfigured(NOT_CONFIGURED_MESSAGE)
        val cleanOfferId = offerId.trim()
        if (cleanOfferId.isEmpty() || cleanOfferId.length > 160) {
            return LiveFlightResult.Failure("Selected flight offer ID is invalid.")
        }
        FlightBookingValidator.validateTraveler(traveler)?.let { error ->
            return LiveFlightResult.Failure(error)
        }

        // Price/currency are intentionally omitted so the backend enforces the verified offer fare.
        val payload = JSONObject().apply {
            put("offerId", cleanOfferId)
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
                    headers = mapOf("Idempotency-Key" to idempotencyKey),
                    jsonBody = payload
                )
                if (response.statusCode !in 200..299) {
                    return@withContext LiveFlightResult.Failure(
                        extractErrorMessage(response.body, "Checkout session creation failed (HTTP ${response.statusCode}).")
                    )
                }
                val session = parseCheckoutSession(response.body)
                    ?: return@withContext LiveFlightResult.Failure(
                        "Server returned an invalid or non-HTTPS checkout link."
                    )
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
                    headers = emptyMap(),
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
        val array: JSONArray = root.optJSONArray("offers") ?: return emptyList()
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
                        checkoutSupported = obj.optBoolean("checkoutSupported", true)
                    )
                )
            }
        }
    }

    private fun parseCheckoutSession(rawJson: String): HostedCheckoutSession? {
        val obj = JSONObject(rawJson)
        val orderId = obj.optString("orderId").trim()
        val offerId = obj.optString("offerId").trim()
        val safeCheckoutUrl = FlightBookingValidator.validatePublicHttpsUrl(obj.optString("checkoutUrl"))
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
            statusMessage = obj.optString("statusMessage", "").trim()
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
