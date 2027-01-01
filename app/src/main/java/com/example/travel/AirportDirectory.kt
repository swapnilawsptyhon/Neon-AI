package com.example.travel

import java.util.Locale

data class AirportEntry(
    val code: String,
    val name: String,
    val city: String,
    val country: String
) {
    val cityCode: String get() = code
    val displayLabel: String get() = "$code • $city"
}

/**
 * Clean, non-personal public IATA airport catalog for instant offline autocomplete
 * across major global hubs. No user history, account data, or tracking identifiers.
 */
object AirportDirectory {

    val airports: List<AirportEntry> = listOf(
        AirportEntry("ATL", "Hartsfield-Jackson Atlanta", "Atlanta", "USA"),
        AirportEntry("AUS", "Austin-Bergstrom Intl", "Austin", "USA"),
        AirportEntry("BOS", "Logan International", "Boston", "USA"),
        AirportEntry("ORD", "O'Hare International", "Chicago", "USA"),
        AirportEntry("DFW", "Dallas/Fort Worth Intl", "Dallas", "USA"),
        AirportEntry("DEN", "Denver International", "Denver", "USA"),
        AirportEntry("IAH", "George Bush Intercontinental", "Houston", "USA"),
        AirportEntry("LAS", "Harry Reid International", "Las Vegas", "USA"),
        AirportEntry("LAX", "Los Angeles International", "Los Angeles", "USA"),
        AirportEntry("MIA", "Miami International", "Miami", "USA"),
        AirportEntry("JFK", "John F. Kennedy Intl", "New York", "USA"),
        AirportEntry("EWR", "Newark Liberty Intl", "New York", "USA"),
        AirportEntry("MCO", "Orlando International", "Orlando", "USA"),
        AirportEntry("PHL", "Philadelphia International", "Philadelphia", "USA"),
        AirportEntry("PHX", "Phoenix Sky Harbor", "Phoenix", "USA"),
        AirportEntry("SFO", "San Francisco International", "San Francisco", "USA"),
        AirportEntry("SEA", "Seattle-Tacoma Intl", "Seattle", "USA"),
        AirportEntry("IAD", "Washington Dulles Intl", "Washington", "USA"),
        AirportEntry("DCA", "Ronald Reagan National", "Washington", "USA"),
        AirportEntry("SJU", "Luis Munoz Marin Intl", "San Juan", "Puerto Rico"),
        AirportEntry("YYZ", "Toronto Pearson Intl", "Toronto", "Canada"),
        AirportEntry("YVR", "Vancouver International", "Vancouver", "Canada"),
        AirportEntry("MEX", "Benito Juarez Intl", "Mexico City", "Mexico"),
        AirportEntry("LHR", "London Heathrow", "London", "UK"),
        AirportEntry("LGW", "London Gatwick", "London", "UK"),
        AirportEntry("CDG", "Charles de Gaulle", "Paris", "France"),
        AirportEntry("AMS", "Amsterdam Schiphol", "Amsterdam", "Netherlands"),
        AirportEntry("FRA", "Frankfurt Airport", "Frankfurt", "Germany"),
        AirportEntry("MUC", "Munich Airport", "Munich", "Germany"),
        AirportEntry("MAD", "Adolfo Suarez Madrid-Barajas", "Madrid", "Spain"),
        AirportEntry("BCN", "Barcelona-El Prat", "Barcelona", "Spain"),
        AirportEntry("FCO", "Leonardo da Vinci-Fiumicino", "Rome", "Italy"),
        AirportEntry("ZRH", "Zurich Airport", "Zurich", "Switzerland"),
        AirportEntry("IST", "Istanbul Airport", "Istanbul", "Turkey"),
        AirportEntry("DXB", "Dubai International", "Dubai", "UAE"),
        AirportEntry("DOH", "Hamad International", "Doha", "Qatar"),
        AirportEntry("DEL", "Indira Gandhi International", "New Delhi", "India"),
        AirportEntry("BOM", "Chhatrapati Shivaji Maharaj", "Mumbai", "India"),
        AirportEntry("SIN", "Singapore Changi", "Singapore", "Singapore"),
        AirportEntry("BKK", "Suvarnabhumi Airport", "Bangkok", "Thailand"),
        AirportEntry("HKG", "Hong Kong International", "Hong Kong", "China"),
        AirportEntry("ICN", "Incheon International", "Seoul", "South Korea"),
        AirportEntry("HND", "Tokyo Haneda", "Tokyo", "Japan"),
        AirportEntry("NRT", "Tokyo Narita", "Tokyo", "Japan"),
        AirportEntry("SYD", "Sydney Kingsford Smith", "Sydney", "Australia"),
        AirportEntry("GRU", "Sao Paulo-Guarulhos", "Sao Paulo", "Brazil")
    )

    fun suggest(query: String, limit: Int = 6): List<AirportEntry> {
        val clean = query.trim().lowercase(Locale.US)
        if (clean.isEmpty()) return airports.take(limit)
        val exactCode = airports.filter { it.code.lowercase(Locale.US).startsWith(clean) }
        val cityOrName = airports.filter {
            !it.code.lowercase(Locale.US).startsWith(clean) && (
                it.city.lowercase(Locale.US).contains(clean) ||
                    it.name.lowercase(Locale.US).contains(clean) ||
                    it.country.lowercase(Locale.US).contains(clean)
                )
        }
        return (exactCode + cityOrName).take(limit)
    }

    fun findByCode(code: String): AirportEntry? =
        airports.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) }

    /**
     * Resolves a user-entered city name or IATA code to a 3-letter IATA city code
     * suitable for authorized hotel inventory APIs (e.g., Amadeus).
     */
    fun resolveCityCode(destination: String): String? {
        val clean = destination.trim()
        if (clean.isEmpty()) return null
        val upper = clean.uppercase(Locale.US)
        if (upper.length == 3 && upper.all { it in 'A'..'Z' }) return upper
        val cityMap = mapOf(
            "tokyo" to "TYO",
            "new york" to "NYC",
            "nyc" to "NYC",
            "paris" to "PAR",
            "london" to "LON",
            "chicago" to "CHI",
            "los angeles" to "LAX",
            "san francisco" to "SFO",
            "miami" to "MIA",
            "dallas" to "DFW",
            "houston" to "HOU",
            "austin" to "AUS",
            "boston" to "BOS",
            "seattle" to "SEA",
            "denver" to "DEN",
            "atlanta" to "ATL",
            "las vegas" to "LAS",
            "orlando" to "ORL",
            "washington" to "WAS",
            "phoenix" to "PHX",
            "philadelphia" to "PHL",
            "toronto" to "YTO",
            "dubai" to "DXB",
            "singapore" to "SIN",
            "seoul" to "SEL",
            "bangkok" to "BKK",
            "rome" to "ROM",
            "barcelona" to "BCN",
            "madrid" to "MAD",
            "amsterdam" to "AMS",
            "frankfurt" to "FRA",
            "munich" to "MUC",
            "zurich" to "ZRH",
            "istanbul" to "IST",
            "delhi" to "DEL",
            "mumbai" to "BOM",
            "sydney" to "SYD",
            "hong kong" to "HKG"
        )
        cityMap[clean.lowercase(Locale.US)]?.let { return it }
        return suggest(clean, limit = 1).firstOrNull()?.code
    }
}
