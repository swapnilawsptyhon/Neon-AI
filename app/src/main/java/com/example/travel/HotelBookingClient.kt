package com.example.travel

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class HotelSearchResponseData(
    val offers: List<HotelOffer>,
    val provider: String,
    val nights: Int,
    val cached: Boolean
)

object HotelSearchValidator {
    private const val MAX_STAY_NIGHTS = 30
    private const val MS_PER_DAY = 86_400_000L

    fun calculateNights(checkIn: String, checkOut: String): Int {
        val start = FlightBookingValidator.parseIsoDateToUtcMillis(checkIn) ?: return 0
        val end = FlightBookingValidator.parseIsoDateToUtcMillis(checkOut) ?: return 0
        if (end <= start) return 0
        return ((end - start) / MS_PER_DAY).toInt()
    }

    fun validate(
        request: HotelSearchRequest,
        todayIso: String = FlightBookingValidator.todayIsoDate()
    ): String? {
        if (request.destination.trim().length < 2) {
            return "Enter a destination city or 3-letter IATA city code."
        }
        FlightBookingValidator.validateDepartureDate(request.checkIn, todayIso)?.let {
            return it.replace("Departure date", "Check-in date")
        }
        FlightBookingValidator.validateDepartureDate(request.checkOut, todayIso)?.let {
            return it.replace("Departure date", "Check-out date")
        }
        if (request.checkOut.trim() <= request.checkIn.trim()) {
            return "Check-out date must be after check-in date."
        }
        val nights = calculateNights(request.checkIn, request.checkOut)
        if (nights !in 1..MAX_STAY_NIGHTS) {
            return "Stay length must be between 1 and $MAX_STAY_NIGHTS nights."
        }
        if (request.guests !in 1..9) {
            return "Guests must be between 1 and 9."
        }
        if (request.rooms !in 1..6) {
            return "Rooms must be between 1 and 6."
        }
        return null
    }
}

/**
 * Backend proxy client for official hotel inventory search (`POST /v1/hotels/search`).
 * Reuses the strict HTTPS-only transport and credential-free client boundary.
 */
class HotelBookingClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String? = { null },
    private val accountIdProvider: () -> String? = { null },
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    val baseUrl: String? get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }
    val isConfigured: Boolean get() = baseUrl != null

    private fun authHeaders(): Map<String, String> =
        com.example.net.BackendConnectionManager.quotaHeadersFor(
            token = authTokenProvider(),
            accountId = accountIdProvider()
        )

    suspend fun searchHotels(request: HotelSearchRequest): LiveFlightResult<HotelSearchResponseData> {
        val activeBase = baseUrl ?: return LiveFlightResult.NotConfigured(NOT_CONFIGURED_MESSAGE)
        HotelSearchValidator.validate(request)?.let { error ->
            return LiveFlightResult.Failure(error)
        }
        val resolvedCityCode = request.cityCode?.trim()?.uppercase(Locale.US)?.takeIf { it.length == 3 }
            ?: AirportDirectory.resolveCityCode(request.destination)

        val payload = JSONObject().apply {
            put("destination", request.destination.trim())
            resolvedCityCode?.let { put("cityCode", it) }
            put("checkIn", request.checkIn.trim())
            put("checkOut", request.checkOut.trim())
            put("guests", request.guests)
            put("rooms", request.rooms)
            put("currency", request.currency.trim().uppercase(Locale.US).take(3).ifEmpty { "USD" })
        }.toString()

        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$activeBase/v1/hotels/search",
                    headers = authHeaders(),
                    jsonBody = payload
                )
                if (response.statusCode == 503) {
                    return@withContext LiveFlightResult.NotConfigured(
                        extractErrorMessage(response.body, NOT_CONFIGURED_MESSAGE)
                    )
                }
                if (response.statusCode !in 200..299) {
                    return@withContext LiveFlightResult.Failure(
                        extractErrorMessage(response.body, "Hotel search failed (HTTP ${response.statusCode}).")
                    )
                }
                LiveFlightResult.Success(parseResponse(response.body, request))
            }.getOrElse { ex ->
                LiveFlightResult.Failure(ex.localizedMessage ?: "Unable to reach hotel search server.")
            }
        }
    }

    private fun parseResponse(rawJson: String, request: HotelSearchRequest): HotelSearchResponseData {
        val root = JSONObject(rawJson)
        val provider = root.optString("provider", "amadeus").trim()
        val nights = root.optInt("nights", HotelSearchValidator.calculateNights(request.checkIn, request.checkOut))
            .coerceAtLeast(1)
        val cached = root.optBoolean("cached", false)
        val array: JSONArray = root.optJSONArray("hotels") ?: JSONArray()
        val offers = buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val name = obj.optString("name").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                val amenitiesArr = obj.optJSONArray("amenities")
                val amenities = buildList {
                    if (amenitiesArr != null) {
                        for (j in 0 until amenitiesArr.length()) {
                            val a = amenitiesArr.optString(j).trim()
                            if (a.isNotEmpty()) add(a)
                        }
                    }
                }
                val rawImage = obj.optNullableString("imageUrl")
                val safeImage = rawImage?.let { FlightBookingValidator.validatePublicHttpsUrl(it) }
                val rawBooking = obj.optNullableString("bookingUrl")
                val safeBooking = rawBooking?.let { FlightBookingValidator.validatePublicHttpsUrl(it) }

                add(
                    HotelOffer(
                        id = id,
                        name = name,
                        location = obj.optNullableString("location"),
                        cityCode = obj.optNullableString("cityCode"),
                        rating = obj.optNullableDouble("rating")?.takeIf { it in 0.1..5.0 },
                        pricePerNightCents = obj.optNullableInt("pricePerNightCents")?.takeIf { it > 0 },
                        totalPriceCents = obj.optNullableInt("totalPriceCents")?.takeIf { it > 0 },
                        currency = obj.optNullableString("currency")?.uppercase(Locale.US)?.take(3),
                        nights = obj.optInt("nights", nights).coerceAtLeast(1),
                        amenities = amenities,
                        roomInfo = obj.optNullableString("roomInfo"),
                        cancellationInfo = obj.optNullableString("cancellationInfo"),
                        propertyType = obj.optNullableString("propertyType"),
                        distanceKm = obj.optNullableDouble("distanceKm")?.takeIf { it >= 0.0 },
                        imageUrl = safeImage,
                        bookingUrl = safeBooking,
                        provider = obj.optString("provider", provider).trim()
                    )
                )
            }
        }
        return HotelSearchResponseData(offers = offers, provider = provider, nights = nights, cached = cached)
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).trim().takeIf { it.isNotEmpty() }
    }

    private fun JSONObject.optNullableInt(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return runCatching { getInt(key) }.getOrNull()
    }

    private fun JSONObject.optNullableDouble(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        return runCatching { getDouble(key) }.getOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }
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
            "Live hotel search requires an HTTPS backend with authorized hotel API credentials (AMADEUS_CLIENT_ID & AMADEUS_CLIENT_SECRET). Use official Google Hotels search below to check live stays."
    }
}
