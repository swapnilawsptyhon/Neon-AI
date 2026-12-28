package com.example.travel

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

data class AirlineCarrier(
    val code: String,
    val name: String,
    val alliance: String,
    val hubs: String,
    val bookingUrl: String,
    val checkInUrl: String
)

object AirlineDirectory {

    val carriers: List<AirlineCarrier> = listOf(
        AirlineCarrier(
            code = "UA",
            name = "United Airlines",
            alliance = "Star Alliance",
            hubs = "SFO • EWR • ORD",
            bookingUrl = "https://www.united.com/en/us/book-flight",
            checkInUrl = "https://www.united.com/en/us/checkin"
        ),
        AirlineCarrier(
            code = "DL",
            name = "Delta Air Lines",
            alliance = "SkyTeam",
            hubs = "ATL • JFK • LAX",
            bookingUrl = "https://www.delta.com/flight-search/book-a-flight",
            checkInUrl = "https://www.delta.com/PCCO/checkIn"
        ),
        AirlineCarrier(
            code = "AA",
            name = "American Airlines",
            alliance = "oneworld",
            hubs = "DFW • MIA • CLT",
            bookingUrl = "https://www.aa.com/booking/find-flights",
            checkInUrl = "https://www.aa.com/reservation/flightCheckInViewAccess.do"
        ),
        AirlineCarrier(
            code = "NH",
            name = "All Nippon Airways (ANA)",
            alliance = "Star Alliance",
            hubs = "HND • NRT",
            bookingUrl = "https://www.ana.co.jp/en/us/",
            checkInUrl = "https://www.ana.co.jp/en/us/travel-information/check-in/"
        ),
        AirlineCarrier(
            code = "BA",
            name = "British Airways",
            alliance = "oneworld",
            hubs = "LHR • LGW",
            bookingUrl = "https://www.britishairways.com/travel/fx/public/en_us",
            checkInUrl = "https://www.britishairways.com/travel/olcilandingpage/public/en_us"
        ),
        AirlineCarrier(
            code = "LH",
            name = "Lufthansa",
            alliance = "Star Alliance",
            hubs = "FRA • MUC",
            bookingUrl = "https://www.lufthansa.com/us/en/homepage",
            checkInUrl = "https://www.lufthansa.com/us/en/online-check-in"
        ),
        AirlineCarrier(
            code = "AF",
            name = "Air France",
            alliance = "SkyTeam",
            hubs = "CDG • ORY",
            bookingUrl = "https://wwws.airfrance.us/",
            checkInUrl = "https://wwws.airfrance.us/check-in"
        ),
        AirlineCarrier(
            code = "EK",
            name = "Emirates",
            alliance = "Emirates Network",
            hubs = "DXB",
            bookingUrl = "https://www.emirates.com/us/english/book/",
            checkInUrl = "https://www.emirates.com/us/english/manage-booking/online-check-in/"
        )
    )

    fun findByCode(code: String): AirlineCarrier =
        carriers.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: carriers.first()

    fun buildGoogleFlightsUrl(
        originCode: String,
        destCode: String,
        departureDate: String,
        cabinClass: String,
        carrierCode: String? = null,
        returnDate: String? = null,
        adults: Int = 1
    ): String {
        val origin = originCode.filter { it.isLetter() }.uppercase().take(3)
        val dest = destCode.filter { it.isLetter() }.uppercase().take(3)
        if (origin.length != 3 || dest.length != 3 || origin == dest) {
            return "https://www.google.com/travel/flights"
        }
        val date = departureDate.filter { it.isDigit() || it == '-' }.take(10)
            .takeIf { FlightBookingValidator.validateDepartureDate(it) == null }
            ?: FlightBookingValidator.defaultDepartureDate(7)
        val cleanReturn = returnDate?.filter { it.isDigit() || it == '-' }?.take(10)
            ?.takeIf { FlightBookingValidator.validateDepartureDate(it) == null && it >= date }
        val safeAdults = adults.coerceIn(1, 6)
        val returnSegment = if (cleanReturn != null) " returning $cleanReturn" else ""
        val passengerSegment = if (safeAdults > 1) " for $safeAdults adults" else ""
        val carrierSuffix = carrierCode?.takeIf { it.isNotBlank() }?.let { " on ${findByCode(it).name}" }.orEmpty()
        val rawQuery = "Flights from $origin to $dest on $date$returnSegment $cabinClass$passengerSegment$carrierSuffix"
        return "https://www.google.com/travel/flights?q=${percentEncode(rawQuery)}"
    }

    fun openHttpsUrl(context: Context, url: String): Boolean {
        if (!url.startsWith("https://")) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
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
