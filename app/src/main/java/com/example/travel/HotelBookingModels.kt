package com.example.travel

import java.util.Locale

data class HotelSearchRequest(
    val destination: String,
    val checkIn: String,
    val checkOut: String,
    val guests: Int = 2,
    val rooms: Int = 1,
    val cityCode: String? = null,
    val currency: String = "USD"
)

data class HotelOffer(
    val id: String,
    val name: String,
    val location: String? = null,
    val cityCode: String? = null,
    val rating: Double? = null,
    val pricePerNightCents: Int? = null,
    val totalPriceCents: Int? = null,
    val currency: String? = null,
    val nights: Int = 1,
    val amenities: List<String> = emptyList(),
    val roomInfo: String? = null,
    val cancellationInfo: String? = null,
    val propertyType: String? = null,
    val distanceKm: Double? = null,
    val imageUrl: String? = null,
    val bookingUrl: String? = null,
    val provider: String = ""
)

enum class HotelSortOption(val label: String) {
    LOWEST_PRICE("Lowest price"),
    HIGHEST_RATING("Highest rating"),
    BEST_VALUE("Best value"),
    DISTANCE("Distance")
}

data class HotelFilterState(
    val maxPricePerNightDollars: Int? = null,
    val minRating: Double? = null,
    val selectedPropertyType: String? = null,
    val requiredAmenities: Set<String> = emptySet(),
    val freeCancellationOnly: Boolean = false
) {
    val activeCount: Int
        get() = listOf(
            maxPricePerNightDollars != null,
            minRating != null,
            !selectedPropertyType.isNullOrBlank(),
            requiredAmenities.isNotEmpty(),
            freeCancellationOnly
        ).count { it }
}

sealed interface HotelSearchUiState {
    data object Idle : HotelSearchUiState
    data object Searching : HotelSearchUiState
    data class OffersLoaded(
        val offers: List<HotelOffer>,
        val provider: String,
        val nights: Int,
        val cached: Boolean = false
    ) : HotelSearchUiState
    data class Empty(val message: String) : HotelSearchUiState
    data class NotConfigured(val message: String) : HotelSearchUiState
    data class Error(val message: String) : HotelSearchUiState
}

object HotelDirectory {

    val commonAmenities: List<String> = listOf(
        "Wifi",
        "Breakfast",
        "Pool",
        "Parking",
        "Fitness",
        "Air Conditioning",
        "Spa"
    )

    val propertyTypes: List<String> = listOf(
        "HOTEL",
        "RESORT",
        "APARTMENT",
        "HOSTEL"
    )

    fun buildGoogleHotelsUrl(
        destination: String,
        checkIn: String,
        checkOut: String,
        guests: Int = 2,
        rooms: Int = 1
    ): String {
        val cleanDest = destination.trim().take(80)
        if (cleanDest.isEmpty()) return "https://www.google.com/travel/hotels"
        val parts = buildList {
            add("Hotels in $cleanDest")
            if (FlightBookingValidator.isValidIsoDate(checkIn)) add("check in $checkIn")
            if (FlightBookingValidator.isValidIsoDate(checkOut)) add("check out $checkOut")
            add("${guests.coerceIn(1, 9)} guests")
            if (rooms > 1) add("${rooms.coerceIn(1, 6)} rooms")
        }
        val query = parts.joinToString(" ")
        return "https://www.google.com/travel/hotels?q=${percentEncode(query)}"
    }

    private fun percentEncode(input: String): String = buildString {
        for (byte in input.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            val isUnreserved = (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (isUnreserved) {
                append(c.toChar())
            } else {
                append('%')
                append(HEX_CHARS[c ushr 4])
                append(HEX_CHARS[c and 0x0F])
            }
        }
    }

    private const val HEX_CHARS = "0123456789ABCDEF"
}

/**
 * Pure filtering and sorting logic operating strictly on provider-supplied hotel data.
 * Ratings, prices, distances, and images are never invented when absent.
 */
object HotelFilterEngine {

    fun apply(
        offers: List<HotelOffer>,
        filter: HotelFilterState,
        sort: HotelSortOption
    ): List<HotelOffer> {
        val filtered = offers.filter { hotel ->
            val priceOk = filter.maxPricePerNightDollars == null ||
                (hotel.pricePerNightCents != null &&
                    hotel.pricePerNightCents <= filter.maxPricePerNightDollars * 100)
            val ratingOk = filter.minRating == null ||
                (hotel.rating != null && hotel.rating >= filter.minRating)
            val typeOk = filter.selectedPropertyType.isNullOrBlank() ||
                hotel.propertyType.equals(filter.selectedPropertyType, ignoreCase = true)
            val amenitiesOk = filter.requiredAmenities.isEmpty() ||
                filter.requiredAmenities.all { req ->
                    hotel.amenities.any { it.contains(req, ignoreCase = true) }
                }
            val cancelOk = !filter.freeCancellationOnly ||
                (hotel.cancellationInfo?.contains("refund", ignoreCase = true) == true ||
                    hotel.cancellationInfo?.contains("free cancel", ignoreCase = true) == true)
            priceOk && ratingOk && typeOk && amenitiesOk && cancelOk
        }

        return when (sort) {
            HotelSortOption.LOWEST_PRICE -> filtered.sortedWith(
                compareBy({ it.pricePerNightCents ?: Int.MAX_VALUE }, { -(it.rating ?: 0.0) })
            )
            HotelSortOption.HIGHEST_RATING -> filtered.sortedWith(
                compareByDescending<HotelOffer> { it.rating ?: -1.0 }
                    .thenBy { it.pricePerNightCents ?: Int.MAX_VALUE }
            )
            HotelSortOption.BEST_VALUE -> filtered.sortedWith(
                compareBy(
                    { valueScore(it) },
                    { it.pricePerNightCents ?: Int.MAX_VALUE }
                )
            )
            HotelSortOption.DISTANCE -> filtered.sortedWith(
                compareBy({ it.distanceKm ?: Double.MAX_VALUE }, { it.pricePerNightCents ?: Int.MAX_VALUE })
            )
        }
    }

    private fun valueScore(hotel: HotelOffer): Double {
        val price = hotel.pricePerNightCents?.toDouble() ?: return Double.MAX_VALUE
        val rating = hotel.rating?.takeIf { it > 0.0 } ?: return price
        return price / rating
    }

    fun formatNightlyLabel(hotel: HotelOffer): String {
        val cents = hotel.pricePerNightCents ?: return "Price unavailable"
        val currency = hotel.currency ?: "USD"
        val amount = String.format(Locale.US, "%.2f", cents / 100.0)
        return "$currency $amount / night"
    }
}
