package com.example.football

import com.example.travel.FlightHttpResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FootballDataClientTest {

    @Test
    fun unconfiguredBackendReturnsNotConfigured() = runTest {
        val client = FootballDataClient(
            rawBaseUrl = "",
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        val result = client.getStandings("PL")
        assertTrue(result is FootballDataResult.NotConfigured)
    }

    @Test
    fun rejectsUnsupportedCompetitionAndStatusBeforeNetworkCall() = runTest {
        var called = false
        val client = FootballDataClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = { _, _, _, _ ->
                called = true
                FlightHttpResponse(200, "{}")
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        assertTrue(client.getStandings("FAKE") is FootballDataResult.Failure)
        assertTrue(client.getMatches("PL", status = "INVALID") is FootballDataResult.Failure)
        assertEquals(false, called)
    }

    @Test
    fun parsesStandingsAndMatchesAndAttachesAuthHeader() = runTest {
        val capturedHeaders = mutableListOf<Map<String, String>>()
        val capturedUrls = mutableListOf<String>()
        val client = FootballDataClient(
            baseUrlProvider = { "https://api.neonai.example" },
            authTokenProvider = { "session-secret-token" },
            transport = { _, url, headers, _ ->
                capturedUrls.add(url)
                capturedHeaders.add(headers)
                val body = if (url.endsWith("/standings")) {
                    """
                    {
                      "competition": { "code": "PL", "name": "Premier League", "area": "England" },
                      "season": "2026",
                      "matchday": 18,
                      "source": "football-data.org",
                      "cached": true,
                      "table": [
                        {
                          "position": 1,
                          "teamId": 57,
                          "teamName": "Arsenal FC",
                          "shortName": "Arsenal",
                          "tla": "ARS",
                          "crestUrl": "https://crests.football-data.org/57.png",
                          "played": 18, "won": 13, "draw": 3, "lost": 2,
                          "goalsFor": 40, "goalsAgainst": 15, "goalDifference": 25, "points": 42
                        },
                        {
                          "position": 2,
                          "teamId": 64,
                          "teamName": "Unsafe Crest FC",
                          "crestUrl": "http://insecure.example/crest.png",
                          "played": 18, "won": 12, "draw": 4, "lost": 2,
                          "goalsFor": 36, "goalsAgainst": 16, "goalDifference": 20, "points": 40
                        }
                      ]
                    }
                    """.trimIndent()
                } else {
                    """
                    {
                      "competition": { "code": "PL", "name": "Premier League", "area": "England" },
                      "statusFilter": "SCHEDULED",
                      "source": "football-data.org",
                      "cached": false,
                      "matches": [
                        {
                          "matchId": 5001,
                          "utcDate": "2026-12-26T15:00:00Z",
                          "status": "SCHEDULED",
                          "matchday": 19,
                          "homeTeam": "Arsenal",
                          "homeTla": "ARS",
                          "awayTeam": "Liverpool",
                          "awayTla": "LIV",
                          "homeScore": null,
                          "awayScore": null
                        }
                      ]
                    }
                    """.trimIndent()
                }
                FlightHttpResponse(200, body)
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        val standings = client.getStandings("PL")
        assertTrue(standings is FootballDataResult.Success)
        val table = (standings as FootballDataResult.Success).data.table
        assertEquals(2, table.size)
        assertEquals("Arsenal", table[0].shortName)
        assertEquals("https://crests.football-data.org/57.png", table[0].crestUrl)
        assertEquals("", table[1].crestUrl) // Non-HTTPS crest URL stripped

        val matches = client.getMatches("PL", status = "SCHEDULED")
        assertTrue(matches is FootballDataResult.Success)
        assertEquals(1, (matches as FootballDataResult.Success).data.matches.size)
        assertEquals(
            "https://api.neonai.example/v1/football/competitions/PL/matches?status=SCHEDULED",
            capturedUrls.last()
        )
        assertTrue(capturedHeaders.all { it["Authorization"] == "Bearer session-secret-token" })
    }

    @Test
    fun mapsHttp503ToNotConfiguredAnd429ToRateLimitFailure() = runTest {
        val unconfigured = FootballDataClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = { _, _, _, _ -> FlightHttpResponse(503, """{"error":"Missing API key"}""") },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        assertTrue(unconfigured.getStandings("CL") is FootballDataResult.NotConfigured)

        val rateLimited = FootballDataClient(
            rawBaseUrl = "https://api.neonai.example",
            transport = { _, _, _, _ -> FlightHttpResponse(429, """{"error":"Rate limit"}""") },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        val result = rateLimited.getMatches("CL")
        assertTrue(result is FootballDataResult.Failure)
        assertEquals(429, (result as FootballDataResult.Failure).statusCode)
    }
}
