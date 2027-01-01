package com.example.travel

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TravelUpgradeTest {

    @Test
    fun airportDirectory_autocompleteAndCityResolutionWork() {
        val byCode = AirportDirectory.suggest("sfo")
        assertTrue(byCode.isNotEmpty())
        assertEquals("SFO", byCode.first().code)

        val byCity = AirportDirectory.suggest("tokyo")
        assertTrue(byCity.any { it.code == "HND" })
        assertTrue(byCity.any { it.code == "NRT" })

        assertEquals("TYO", AirportDirectory.resolveCityCode("Tokyo"))
        assertEquals("PAR", AirportDirectory.resolveCityCode("PAR"))
        assertEquals("NYC", AirportDirectory.resolveCityCode("New York"))
    }

    @Test
    fun flightFilterEngine_filtersAndSortsAllModes() {
        val offers = listOf(
            LiveFlightOffer(
                offerId = "off_1", carrierCode = "UA", carrierName = "United", flightNumber = "UA 100",
                originCode = "SFO", destCode = "HND", departureDate = "2027-06-01",
                departureTime = "10:30", arrivalTime = "14:20", durationLabel = "11h 50m",
                stops = 0, cabinClass = "Economy", totalAmountCents = 120000, currency = "USD"
            ),
            LiveFlightOffer(
                offerId = "off_2", carrierCode = "NH", carrierName = "ANA", flightNumber = "NH 7",
                originCode = "SFO", destCode = "HND", departureDate = "2027-06-01",
                departureTime = "12:15", arrivalTime = "15:10", durationLabel = "10h 55m",
                stops = 0, cabinClass = "Economy", totalAmountCents = 135000, currency = "USD"
            ),
            LiveFlightOffer(
                offerId = "off_3", carrierCode = "DL", carrierName = "Delta", flightNumber = "DL 50",
                originCode = "SFO", destCode = "HND", departureDate = "2027-06-01",
                departureTime = "07:00", arrivalTime = "18:00", durationLabel = "17h 00m",
                stops = 1, cabinClass = "Economy", totalAmountCents = 89000, currency = "USD"
            )
        )

        val cheapest = TravelFlightFilterEngine.apply(offers, FlightFilterState(), TravelFlightSort.CHEAPEST)
        assertEquals("off_3", cheapest.first().offerId)

        val fastest = TravelFlightFilterEngine.apply(offers, FlightFilterState(), TravelFlightSort.FASTEST)
        assertEquals("off_2", fastest.first().offerId)

        val earliest = TravelFlightFilterEngine.apply(offers, FlightFilterState(), TravelFlightSort.EARLIEST_DEPARTURE)
        assertEquals("off_3", earliest.first().offerId)

        val latest = TravelFlightFilterEngine.apply(offers, FlightFilterState(), TravelFlightSort.LATEST_DEPARTURE)
        assertEquals("off_2", latest.first().offerId)

        val nonstopMorning = TravelFlightFilterEngine.apply(
            offers,
            FlightFilterState(stops = FlightStopsFilter.NONSTOP, departureWindow = TimeOfDayFilter.MORNING),
            TravelFlightSort.BEST
        )
        assertEquals(listOf("off_1"), nonstopMorning.map { it.offerId })
    }

    @Test
    fun hotelSearchValidator_enforcesDatesGuestsAndRooms() {
        val today = "2027-01-01"
        assertNull(
            HotelSearchValidator.validate(
                HotelSearchRequest("Tokyo", "2027-03-01", "2027-03-04", guests = 2, rooms = 1),
                todayIso = today
            )
        )
        assertNotNull(
            HotelSearchValidator.validate(
                HotelSearchRequest("Tokyo", "2027-03-04", "2027-03-04", guests = 2, rooms = 1),
                todayIso = today
            )
        )
        assertNotNull(
            HotelSearchValidator.validate(
                HotelSearchRequest("Tokyo", "2027-03-01", "2027-03-04", guests = 12, rooms = 1),
                todayIso = today
            )
        )
        assertEquals(3, HotelSearchValidator.calculateNights("2027-03-01", "2027-03-04"))
    }

    @Test
    fun hotelFilterEngine_filtersAndSortsWithoutFabricatingFields() {
        val hotels = listOf(
            HotelOffer(id = "h1", name = "Budget Inn", rating = 3.2, pricePerNightCents = 9000, distanceKm = 5.0, amenities = listOf("Wifi")),
            HotelOffer(id = "h2", name = "Sky Tower", rating = 4.7, pricePerNightCents = 24000, distanceKm = 1.2, amenities = listOf("Wifi", "Pool"), cancellationInfo = "Free cancellation"),
            HotelOffer(id = "h3", name = "Unrated Stay", rating = null, pricePerNightCents = 15000, distanceKm = null)
        )

        assertEquals("h1", HotelFilterEngine.apply(hotels, HotelFilterState(), HotelSortOption.LOWEST_PRICE).first().id)
        assertEquals("h2", HotelFilterEngine.apply(hotels, HotelFilterState(), HotelSortOption.HIGHEST_RATING).first().id)
        assertEquals("h2", HotelFilterEngine.apply(hotels, HotelFilterState(), HotelSortOption.DISTANCE).first().id)

        val filtered = HotelFilterEngine.apply(
            hotels,
            HotelFilterState(minRating = 4.0, requiredAmenities = setOf("Pool"), freeCancellationOnly = true),
            HotelSortOption.BEST_VALUE
        )
        assertEquals(listOf("h2"), filtered.map { it.id })
    }

    @Test
    fun hotelBookingClient_handlesNotConfiguredAndBlocksUnsafeUrls() = runTest {
        val unconfigured = HotelBookingClient(baseUrlProvider = { null })
        val res1 = unconfigured.searchHotels(HotelSearchRequest("Paris", "2027-06-01", "2027-06-03"))
        assertTrue(res1 is LiveFlightResult.NotConfigured)

        val client = HotelBookingClient(
            baseUrlProvider = { "https://api.example.org" },
            transport = { _, url, _, _ ->
                assertTrue(url.endsWith("/v1/hotels/search"))
                FlightHttpResponse(
                    statusCode = 200,
                    body = """
                        {
                          "provider": "amadeus",
                          "nights": 2,
                          "hotels": [
                            {
                              "id": "HTL_1",
                              "name": "Example Stay",
                              "rating": 4.5,
                              "pricePerNightCents": 18000,
                              "totalPriceCents": 36000,
                              "currency": "USD",
                              "imageUrl": "http://insecure.example.com/img.jpg",
                              "bookingUrl": "javascript:alert(1)",
                              "amenities": ["Wifi", "Breakfast"]
                            }
                          ]
                        }
                    """.trimIndent()
                )
            }
        )
        val res2 = client.searchHotels(
            HotelSearchRequest("Paris", FlightBookingValidator.defaultDepartureDate(10), FlightBookingValidator.defaultDepartureDate(12))
        )
        assertTrue(res2 is LiveFlightResult.Success)
        val data = (res2 as LiveFlightResult.Success).data
        assertEquals(1, data.offers.size)
        assertNull(data.offers.first().imageUrl)
        assertNull(data.offers.first().bookingUrl)
    }

    @Test
    fun hotelDirectory_buildsSafeGoogleHotelsUrl() {
        val url = HotelDirectory.buildGoogleHotelsUrl("Tokyo", "2027-05-01", "2027-05-04", guests = 2, rooms = 1)
        assertTrue(url.startsWith("https://www.google.com/travel/hotels?q="))
        assertTrue(url.contains("Tokyo"))
    }
}
