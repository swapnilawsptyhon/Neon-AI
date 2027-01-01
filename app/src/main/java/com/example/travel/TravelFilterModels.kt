package com.example.travel

import java.util.Locale

enum class FlightTripType(val wireValue: String, val label: String) {
    ROUND_TRIP("round_trip", "Round trip"),
    ONE_WAY("one_way", "One way")
}

/**
 * Passenger selector breakdown mapped from the reference Google Travel UI controls.
 * Live booking requests pass [adults] to existing backend contracts; children/infants
 * are tracked transparently for user planning & external search handoffs.
 */
data class PassengerBreakdown(
    val adults: Int = 1,
    val children: Int = 0,
    val infants: Int = 0
) {
    val totalCount: Int get() = adults + children + infants

    val summaryLabel: String
        get() = buildList {
            add("$adults ${if (adults == 1) "adult" else "adults"}")
            if (children > 0) add("$children ${if (children == 1) "child" else "children"}")
            if (infants > 0) add("$infants ${if (infants == 1) "infant" else "infants"}")
        }.joinToString(", ")
}

enum class TravelFlightSort(val label: String) {
    BEST("Best"),
    CHEAPEST("Cheapest"),
    FASTEST("Fastest"),
    EARLIEST_DEPARTURE("Earliest"),
    LATEST_DEPARTURE("Latest")
}

enum class FlightStopsFilter(val label: String, val maxStops: Int?) {
    ANY("Any stops", null),
    NONSTOP("Nonstop", 0),
    ONE_OR_FEWER("1 stop max", 1),
    TWO_OR_FEWER("2 stops max", 2)
}

enum class TimeOfDayFilter(val label: String, val startMinutes: Int, val endMinutes: Int) {
    ANY("Any time", 0, 24 * 60),
    MORNING("Morning (5-12)", 5 * 60, 11 * 60 + 59),
    AFTERNOON("Afternoon (12-18)", 12 * 60, 17 * 60 + 59),
    EVENING("Evening (18-24)", 18 * 60, 23 * 60 + 59),
    EARLY("Red-eye (0-5)", 0, 4 * 60 + 59);

    fun matches(minutesOfDay: Int?): Boolean {
        if (this == ANY) return true
        val m = minutesOfDay ?: return false
        return m in startMinutes..endMinutes
    }
}

data class FlightFilterState(
    val stops: FlightStopsFilter = FlightStopsFilter.ANY,
    val maxPriceDollars: Int? = null,
    val selectedAirlines: Set<String> = emptySet(),
    val departureWindow: TimeOfDayFilter = TimeOfDayFilter.ANY,
    val arrivalWindow: TimeOfDayFilter = TimeOfDayFilter.ANY,
    val maxDurationHours: Int? = null,
    val cabinFilter: String? = null
) {
    val activeCount: Int
        get() = listOf(
            stops != FlightStopsFilter.ANY,
            maxPriceDollars != null,
            selectedAirlines.isNotEmpty(),
            departureWindow != TimeOfDayFilter.ANY,
            arrivalWindow != TimeOfDayFilter.ANY,
            maxDurationHours != null,
            !cabinFilter.isNullOrBlank()
        ).count { it }
}

/**
 * Pure filtering and sorting engine operating strictly on fields actually returned
 * by authorized flight providers. Missing optional attributes are never fabricated.
 */
object TravelFlightFilterEngine {

    private val HHMM_REGEX = Regex("^(\\d{1,2}):(\\d{2})")

    fun parseTimeMinutes(raw: String?): Int? {
        val clean = raw?.trim().orEmpty()
        val match = HHMM_REGEX.find(clean) ?: return null
        val hour = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return null
        val minute = match.groupValues.getOrNull(2)?.toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    fun apply(
        offers: List<LiveFlightOffer>,
        filter: FlightFilterState,
        sort: TravelFlightSort
    ): List<LiveFlightOffer> {
        val filtered = offers.filter { offer ->
            val stopsOk = filter.stops.maxStops == null || offer.stops <= filter.stops.maxStops
            val priceOk = filter.maxPriceDollars == null ||
                offer.totalAmountCents <= filter.maxPriceDollars * 100
            val airlineOk = filter.selectedAirlines.isEmpty() ||
                filter.selectedAirlines.contains(offer.carrierCode.uppercase(Locale.US))
            val depOk = filter.departureWindow.matches(parseTimeMinutes(offer.departureTime))
            val arrOk = filter.arrivalWindow.matches(parseTimeMinutes(offer.arrivalTime))
            val durMins = FlightBookingValidator.parseDurationMinutes(offer.durationLabel)
            val durOk = filter.maxDurationHours == null ||
                (durMins < Int.MAX_VALUE && durMins <= filter.maxDurationHours * 60)
            val cabinOk = filter.cabinFilter.isNullOrBlank() ||
                offer.cabinClass.equals(filter.cabinFilter, ignoreCase = true)
            stopsOk && priceOk && airlineOk && depOk && arrOk && durOk && cabinOk
        }

        return when (sort) {
            TravelFlightSort.BEST -> filtered.sortedWith(
                compareBy(
                    { it.stops },
                    { it.totalAmountCents },
                    { FlightBookingValidator.parseDurationMinutes(it.durationLabel) }
                )
            )
            TravelFlightSort.CHEAPEST -> filtered.sortedWith(
                compareBy(
                    { it.totalAmountCents },
                    { it.stops },
                    { FlightBookingValidator.parseDurationMinutes(it.durationLabel) }
                )
            )
            TravelFlightSort.FASTEST -> filtered.sortedWith(
                compareBy(
                    { FlightBookingValidator.parseDurationMinutes(it.durationLabel) },
                    { it.stops },
                    { it.totalAmountCents }
                )
            )
            TravelFlightSort.EARLIEST_DEPARTURE -> filtered.sortedWith(
                compareBy(
                    { parseTimeMinutes(it.departureTime) ?: Int.MAX_VALUE },
                    { it.totalAmountCents }
                )
            )
            TravelFlightSort.LATEST_DEPARTURE -> filtered.sortedWith(
                compareByDescending<LiveFlightOffer> { parseTimeMinutes(it.departureTime) ?: -1 }
                    .thenBy { it.totalAmountCents }
            )
        }
    }
}
