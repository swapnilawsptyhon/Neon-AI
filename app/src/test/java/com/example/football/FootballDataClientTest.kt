package com.example.football

import com.example.travel.FlightHttpResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FootballDataClientTest {

    @Test
    fun unconfiguredBackendReturnsNotConfiguredWhenPublicProvidersDisabled() = runTest {
        val client = FootballDataClient(
            rawBaseUrl = "",
            enablePublicProviders = false,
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
        assertTrue(client.getMatches("PL", season = "1999-00") is FootballDataResult.Failure)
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

    @Test
    fun zeroKeyWorldCup26PrimaryOpenFootballSecondaryCachingAndEventsWorkEndToEnd() = runTest {
        var nowMs = 1_766_707_200_000L
        var networkCalls = 0
        val client = FootballDataClient(
            baseUrlProvider = { null },
            enablePublicProviders = true,
            clockMsProvider = { nowMs },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            transport = { _, url, _, _ ->
                networkCalls += 1
                when {
                    url.endsWith("/get/soccer/meta") -> FlightHttpResponse(
                        200,
                        """{"lastSuccessfulSyncAt":"2026-12-26T00:48:54.901Z"}"""
                    )
                    url.endsWith("/get/soccer/eng.1/standings") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "name": "English Premier League",
                          "season": 2026,
                          "children": [{
                            "standings": {
                              "entries": [{
                                "rank": 1,
                                "team": { "id": "359", "displayName": "Arsenal", "shortDisplayName": "Arsenal", "abbreviation": "ARS", "logo": "https://worldcup26.ir/media/clubs/ars.png" },
                                "stats": [
                                  { "name": "gamesPlayed", "displayValue": "16" },
                                  { "name": "wins", "displayValue": "11" },
                                  { "name": "ties", "displayValue": "4" },
                                  { "name": "losses", "displayValue": "1" },
                                  { "name": "pointsFor", "displayValue": "28" },
                                  { "name": "pointsAgainst", "displayValue": "14" },
                                  { "name": "pointDifferential", "displayValue": "14" },
                                  { "name": "points", "displayValue": "37" }
                                ]
                              }]
                            }
                          }]
                        }
                        """.trimIndent()
                    )
                    url.endsWith("/get/soccer/eng.fa/standings") -> FlightHttpResponse(
                        200,
                        """{"name":"English FA Cup","children":[]}"""
                    )
                    url.endsWith("/get/soccer/eng.1/scoreboard") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "events": [
                            {
                              "id": "401878737",
                              "date": "2026-12-26T12:30:00.000Z",
                              "competitions": [{
                                "id": "401878737",
                                "venue": "Villa Park",
                                "status": { "displayClock": "0'", "type": { "state": "pre", "completed": false } },
                                "competitors": [
                                  { "homeAway": "home", "score": "0", "team": { "id": "362", "shortDisplayName": "Aston Villa", "abbreviation": "AVL" } },
                                  { "homeAway": "away", "score": "0", "team": { "id": "357", "shortDisplayName": "Leeds", "abbreviation": "LEE" } }
                                ]
                              }]
                            },
                            {
                              "id": "401878999",
                              "date": "2026-12-26T15:00:00.000Z",
                              "competitions": [{
                                "id": "401878999",
                                "venue": "Emirates Stadium",
                                "status": { "displayClock": "42'", "type": { "state": "in", "completed": false } },
                                "competitors": [
                                  { "homeAway": "home", "score": "1", "team": { "id": "359", "shortDisplayName": "Arsenal", "abbreviation": "ARS" } },
                                  { "homeAway": "away", "score": "0", "team": { "id": "364", "shortDisplayName": "Liverpool", "abbreviation": "LIV" } }
                                ]
                              }]
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                    url.endsWith("/get/soccer/eng.1/fixtures?page=1") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "pageIndex": 1,
                          "pageCount": 1,
                          "events": [
                            {
                              "id": "401879240",
                              "date": "2026-11-08T16:30:00.000Z",
                              "competitions": [{
                                "id": "401879240",
                                "venue": { "fullName": "Old Trafford" },
                                "status": { "displayClock": "90'+5'", "type": { "state": "post", "completed": true } },
                                "competitors": [
                                  { "homeAway": "home", "score": "1", "team": { "id": "360", "shortDisplayName": "Man United", "abbreviation": "MUN" } },
                                  { "homeAway": "away", "score": "2", "team": { "id": "362", "shortDisplayName": "Aston Villa", "abbreviation": "AVL" } }
                                ]
                              }]
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                    url.endsWith("/get/soccer/eng.1/events/401879240") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "gameInfo": { "venue": { "fullName": "Old Trafford" } },
                          "header": {
                            "competitions": [{
                              "status": { "displayClock": "90'+5'", "type": { "state": "post", "completed": true } },
                              "competitors": [
                                { "homeAway": "home", "team": { "id": "360", "shortDisplayName": "Man United" } },
                                { "homeAway": "away", "team": { "id": "362", "shortDisplayName": "Aston Villa" } }
                              ],
                              "details": [{
                                "type": { "text": "Goal" },
                                "clock": { "displayValue": "4'" },
                                "team": { "id": "362" },
                                "scoringPlay": true,
                                "athletesInvolved": [{ "shortName": "N. Jackson" }]
                              }]
                            }]
                          }
                        }
                        """.trimIndent()
                    )
                    url.contains("/get/soccer/esp.1/") -> FlightHttpResponse(502, """{"error":"Down"}""")
                    url.endsWith("/2026-27/es.1.json") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "name": "Primera División 2026/27",
                          "matches": [
                            { "round": "Matchday 17", "date": "2026-12-27", "time": "20:00", "team1": "Real Madrid", "team2": "FC Barcelona" }
                          ]
                        }
                        """.trimIndent()
                    )
                    url.endsWith("/2024-25/uefa.cl.json") -> FlightHttpResponse(
                        200,
                        """
                        {
                          "name": "Champions League 2024/25",
                          "matches": [
                            { "round": "Final", "date": "2025-05-31", "time": "20:00", "team1": "Paris SG", "team2": "Inter", "score": { "ft": [5, 0] } }
                          ]
                        }
                        """.trimIndent()
                    )
                    else -> FlightHttpResponse(404, """{"error":"Not found"}""")
                }
            }
        )

        // 1. WorldCup26 standings + cache
        val st1 = client.getStandings("PL") as FootballDataResult.Success
        assertEquals("worldcup26.ir", st1.data.source)
        assertEquals("2026-12-26T00:48:54.901Z", st1.data.freshnessIso)
        assertEquals(37, st1.data.table.first().points)
        val callsAfterFirstStandings = networkCalls
        val st2 = client.getStandings("PL") as FootballDataResult.Success
        assertTrue(st2.data.cached)
        assertEquals(callsAfterFirstStandings, networkCalls)

        // 2. Live scores & scheduled fixtures keep unplayed scores null
        val live = client.getMatches("PL", status = "LIVE") as FootballDataResult.Success
        assertEquals(1, live.data.matches.size)
        assertEquals("42'", live.data.matches[0].clock)
        assertEquals(1, live.data.matches[0].homeScore)

        val scheduled = client.getMatches("PL", status = "SCHEDULED") as FootballDataResult.Success
        assertEquals("Aston Villa", scheduled.data.matches[0].homeTeam)
        assertNull(scheduled.data.matches[0].homeScore)
        assertNull(scheduled.data.matches[0].awayScore)

        // 3. Real match events
        val events = client.getMatchEvents("PL", 401879240) as FootballDataResult.Success
        assertEquals("worldcup26.ir", events.data.source)
        assertEquals(1, events.data.events.size)
        assertEquals("N. Jackson", events.data.events[0].playerName)

        // 4. OpenFootball fallback on WorldCup26 502 error
        val pdFallback = client.getMatches("PD", status = "SCHEDULED") as FootballDataResult.Success
        assertEquals("openfootball.github.io (2026-27 fallback)", pdFallback.data.source)
        assertEquals("Real Madrid", pdFallback.data.matches[0].homeTeam)

        // 5. OpenFootball historical archive (2024-25 CL)
        val clHist = client.getMatches("CL", status = "FINISHED", season = "2024-25") as FootballDataResult.Success
        assertEquals("openfootball.github.io (2024-25)", clHist.data.source)
        assertEquals(5, clHist.data.matches[0].homeScore)

        // 6. Cup empty standings & unavailable CL current standings handled gracefully
        val fac = client.getStandings("FAC") as FootballDataResult.Success
        assertTrue(fac.data.table.isEmpty())
        assertTrue(fac.data.note.contains("No standings table"))
        assertTrue(client.getStandings("CL") is FootballDataResult.NotConfigured)
    }
}
