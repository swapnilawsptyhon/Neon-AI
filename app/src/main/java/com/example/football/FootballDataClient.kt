package com.example.football

import com.example.BuildConfig
import com.example.net.BackendConnectionManager
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale

data class FootballCompetition(
    val code: String,
    val name: String,
    val area: String,
    val wcSlug: String = "",
    val ofSlug: String = "",
    val hasStandings: Boolean = true
)

data class LeagueStandingRow(
    val position: Int,
    val teamId: Int,
    val teamName: String,
    val shortName: String,
    val tla: String,
    val crestUrl: String,
    val played: Int,
    val won: Int,
    val draw: Int,
    val lost: Int,
    val goalsFor: Int,
    val goalsAgainst: Int,
    val goalDifference: Int,
    val points: Int
)

data class FootballMatchItem(
    val matchId: Int,
    val utcDate: String,
    val status: String,
    val matchday: Int?,
    val stage: String,
    val homeTeam: String,
    val homeTla: String,
    val homeCrestUrl: String,
    val awayTeam: String,
    val awayTla: String,
    val awayCrestUrl: String,
    val homeScore: Int?,
    val awayScore: Int?,
    val winner: String,
    val clock: String = "",
    val venue: String = ""
)

data class FootballMatchEventItem(
    val eventId: String,
    val minute: String,
    val type: String,
    val label: String,
    val teamSide: String,
    val playerName: String,
    val detail: String
)

data class FootballMatchEventsPayload(
    val competitionCode: String,
    val matchId: Int,
    val homeTeam: String,
    val awayTeam: String,
    val venue: String,
    val status: String,
    val clock: String,
    val events: List<FootballMatchEventItem>,
    val source: String,
    val cached: Boolean = false
)

data class FootballStandingsPayload(
    val competition: FootballCompetition,
    val season: String,
    val matchday: Int?,
    val table: List<LeagueStandingRow>,
    val source: String,
    val cached: Boolean,
    val freshnessIso: String = "",
    val note: String = ""
)

data class FootballMatchesPayload(
    val competition: FootballCompetition,
    val statusFilter: String,
    val matches: List<FootballMatchItem>,
    val source: String,
    val cached: Boolean,
    val season: String = "current",
    val freshnessIso: String = ""
)

sealed interface FootballDataResult<out T> {
    data class Success<T>(val data: T) : FootballDataResult<T>
    data class NotConfigured(val message: String) : FootballDataResult<Nothing>
    data class Failure(val message: String, val statusCode: Int? = null) : FootballDataResult<Nothing>
}

sealed interface FootballMatchesUiState {
    data object Idle : FootballMatchesUiState
    data object Loading : FootballMatchesUiState
    data class NotConfigured(val message: String) : FootballMatchesUiState
    data class Error(val message: String) : FootballMatchesUiState
    data class LoadedMatches(val payload: FootballMatchesPayload) : FootballMatchesUiState
    data class LoadedStandings(val payload: FootballStandingsPayload) : FootballMatchesUiState
}

sealed interface MatchEventsUiState {
    data object Idle : MatchEventsUiState
    data class Loading(val matchId: Int) : MatchEventsUiState
    data class Loaded(val payload: FootballMatchEventsPayload) : MatchEventsUiState
    data class Error(val matchId: Int, val message: String) : MatchEventsUiState
}

/**
 * Unified football data client supporting:
 * 1) Optional Neon HTTPS backend proxy (`/v1/football/...`) when configured.
 * 2) Zero-key primary public provider: WorldCup26 Football API (`https://worldcup26.ir`)
 *    for live scores, fixtures, results, standings, and play-by-play/key match events.
 * 3) Zero-key secondary & historical archive provider: OpenFootball JSON (`openfootball.github.io`)
 *    for fixtures, historical seasons (`2025-26`, `2024-25`), and primary failover.
 *
 * Strictly HTTPS-only, caches responses to avoid excessive upstream calls, attaches clear
 * source attribution on every payload, and never invents scores, tables, or match events.
 */
class FootballDataClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String? = { null },
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val enablePublicProviders: Boolean = true,
    private val worldcup26BaseUrl: String = WORLDCUP26_BASE_URL,
    private val openFootballBaseUrl: String = OPENFOOTBALL_BASE_URL,
    private val clockMsProvider: () -> Long = { System.currentTimeMillis() }
) {
    constructor(
        rawBaseUrl: String = BuildConfig.FLIGHT_BACKEND_BASE_URL,
        transport: FlightHttpTransport = HttpsFlightTransport,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        enablePublicProviders: Boolean = true
    ) : this(
        baseUrlProvider = { FlightBookingValidator.normalizeBaseUrl(rawBaseUrl) },
        authTokenProvider = { null },
        transport = transport,
        ioDispatcher = ioDispatcher,
        enablePublicProviders = enablePublicProviders
    )

    private data class CacheEntry(val savedAtMs: Long, val value: Any)
    private val cache: MutableMap<String, CacheEntry> =
        Collections.synchronizedMap(object : LinkedHashMap<String, CacheEntry>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
                size > 96
        })

    val isConfigured: Boolean
        get() = activeBaseUrl() != null || enablePublicProviders

    private fun activeBaseUrl(): String? =
        baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }

    @Suppress("UNCHECKED_CAST")
    private fun <T> getCached(key: String, ttlMs: Long): T? {
        val entry = cache[key] ?: return null
        if (clockMsProvider() - entry.savedAtMs >= ttlMs) {
            cache.remove(key)
            return null
        }
        return entry.value as? T
    }

    private fun putCached(key: String, value: Any) {
        cache[key] = CacheEntry(clockMsProvider(), value)
    }

    suspend fun getStandings(
        competitionCode: String,
        forceRefresh: Boolean = false
    ): FootballDataResult<FootballStandingsPayload> {
        val code = competitionCode.trim().uppercase(Locale.US)
        val comp = COMPETITION_BY_CODE[code]
            ?: return FootballDataResult.Failure("Unsupported competition code: $code.")
        val cacheKey = "standings:$code"
        if (!forceRefresh) {
            getCached<FootballStandingsPayload>(cacheKey, STANDINGS_CACHE_TTL_MS)?.let {
                return FootballDataResult.Success(it.copy(cached = true))
            }
        }

        val activeBase = activeBaseUrl()
        if (activeBase != null) {
            val backendResult = executeBackendGet("$activeBase/v1/football/competitions/$code/standings") { body ->
                parseBackendStandings(body)
            }
            if (backendResult is FootballDataResult.Success) {
                putCached(cacheKey, backendResult.data)
                return backendResult
            }
            if (!enablePublicProviders || comp.wcSlug.isEmpty() || backendResult is FootballDataResult.Failure && backendResult.statusCode == 429) {
                return backendResult
            }
        }

        if (!enablePublicProviders) {
            return FootballDataResult.NotConfigured(NOT_CONFIGURED_MESSAGE)
        }
        if (comp.wcSlug.isEmpty()) {
            return FootballDataResult.NotConfigured(
                "${comp.name} live 2026-27 standings are unavailable on no-key public providers. Connect a backend with FOOTBALL_DATA_API_KEY at /setup, or choose an archive season under Fixtures/Results."
            )
        }

        return withContext(ioDispatcher) {
            val freshness = fetchWorldCup26MetaFreshness()
            val url = "${worldcup26BaseUrl.trimEnd('/')}/get/soccer/${comp.wcSlug}/standings"
            val result = executePublicJsonGet(url) { rawJson ->
                parseWorldCup26Standings(rawJson, comp, freshness)
            }
            if (result is FootballDataResult.Success) {
                putCached(cacheKey, result.data)
            }
            result
        }
    }

    suspend fun getMatches(
        competitionCode: String,
        status: String = "",
        season: String = "current",
        forceRefresh: Boolean = false
    ): FootballDataResult<FootballMatchesPayload> {
        val code = competitionCode.trim().uppercase(Locale.US)
        val comp = COMPETITION_BY_CODE[code]
            ?: return FootballDataResult.Failure("Unsupported competition code: $code.")
        val cleanStatus = status.trim().uppercase(Locale.US)
        if (cleanStatus.isNotEmpty() && cleanStatus !in ALLOWED_STATUSES) {
            return FootballDataResult.Failure("Unsupported match status filter: $cleanStatus.")
        }
        val cleanSeason = normalizeSeasonParam(season)
            ?: return FootballDataResult.Failure("Unsupported season filter: $season.")

        val isLiveFilter = cleanStatus == "LIVE" || cleanStatus == "IN_PLAY" || cleanStatus == "PAUSED"
        val ttlMs = when {
            isLiveFilter -> LIVE_CACHE_TTL_MS
            cleanSeason != "current" -> HISTORICAL_CACHE_TTL_MS
            else -> FIXTURES_CACHE_TTL_MS
        }
        val cacheKey = "matches:$code:$cleanSeason:$cleanStatus"
        if (!forceRefresh) {
            getCached<FootballMatchesPayload>(cacheKey, ttlMs)?.let {
                return FootballDataResult.Success(it.copy(cached = true))
            }
        }

        val activeBase = activeBaseUrl()
        if (activeBase != null) {
            val params = buildList {
                if (cleanStatus.isNotEmpty()) add("status=${URLEncoder.encode(cleanStatus, "UTF-8")}")
                if (cleanSeason != "current") add("season=${URLEncoder.encode(cleanSeason, "UTF-8")}")
            }
            val query = if (params.isEmpty()) "" else "?${params.joinToString("&")}"
            val backendResult = executeBackendGet("$activeBase/v1/football/competitions/$code/matches$query") { body ->
                parseBackendMatches(body)
            }
            if (backendResult is FootballDataResult.Success) {
                putCached(cacheKey, backendResult.data)
                return backendResult
            }
            if (!enablePublicProviders ||
                (comp.wcSlug.isEmpty() && comp.ofSlug.isEmpty()) ||
                (backendResult is FootballDataResult.Failure && backendResult.statusCode == 429)
            ) {
                return backendResult
            }
        }

        if (!enablePublicProviders) {
            return FootballDataResult.NotConfigured(NOT_CONFIGURED_MESSAGE)
        }

        // Historical archive path -> OpenFootball secondary JSON
        if (cleanSeason != "current") {
            if (comp.ofSlug.isEmpty()) {
                return FootballDataResult.Failure(
                    "Historical season $cleanSeason is unavailable for ${comp.name} in OpenFootball JSON."
                )
            }
            if (isLiveFilter) {
                return FootballDataResult.Success(
                    FootballMatchesPayload(
                        competition = comp,
                        statusFilter = cleanStatus,
                        matches = emptyList(),
                        source = "openfootball.github.io ($cleanSeason)",
                        cached = false,
                        season = cleanSeason
                    )
                )
            }
            return withContext(ioDispatcher) {
                val url = "${openFootballBaseUrl.trimEnd('/')}/$cleanSeason/${comp.ofSlug}.json"
                val ofResult = executePublicJsonGet(url) { rawJson ->
                    parseOpenFootballMatches(
                        rawJson = rawJson,
                        comp = comp,
                        statusFilter = cleanStatus,
                        season = cleanSeason,
                        sourceLabel = "openfootball.github.io ($cleanSeason)"
                    )
                }
                if (ofResult is FootballDataResult.Success) {
                    putCached(cacheKey, ofResult.data)
                }
                ofResult
            }
        }

        return withContext(ioDispatcher) {
            // 1. Primary zero-key: WorldCup26
            var primaryError: FootballDataResult.Failure? = null
            if (comp.wcSlug.isNotEmpty()) {
                val wcResult = if (isLiveFilter) {
                    fetchWorldCup26LiveScoreboard(comp, cleanStatus)
                } else {
                    fetchWorldCup26SeasonMatches(comp, cleanStatus, forceRefresh)
                }
                when (wcResult) {
                    is FootballDataResult.Success -> {
                        if (wcResult.data.matches.isNotEmpty() || comp.ofSlug.isEmpty() || comp.code == "CL") {
                            putCached(cacheKey, wcResult.data)
                            return@withContext wcResult
                        }
                    }
                    is FootballDataResult.Failure -> primaryError = wcResult
                    is FootballDataResult.NotConfigured -> Unit
                }
            }

            // 2. Secondary fallback: OpenFootball 2026-27 JSON (not live scores, not CL 2026-27)
            if (!isLiveFilter && comp.ofSlug.isNotEmpty() && comp.code != "CL") {
                val ofUrl = "${openFootballBaseUrl.trimEnd('/')}/2026-27/${comp.ofSlug}.json"
                val ofResult = executePublicJsonGet(ofUrl) { rawJson ->
                    parseOpenFootballMatches(
                        rawJson = rawJson,
                        comp = comp,
                        statusFilter = cleanStatus,
                        season = "2026-27",
                        sourceLabel = "openfootball.github.io (2026-27 fallback)"
                    )
                }
                if (ofResult is FootballDataResult.Success) {
                    putCached(cacheKey, ofResult.data)
                    return@withContext ofResult
                }
                if (primaryError != null) return@withContext primaryError
                return@withContext ofResult
            }

            primaryError ?: FootballDataResult.NotConfigured(
                "${comp.name} live 2026-27 fixtures are unavailable on no-key providers. Select 2024-25 Archive or add FOOTBALL_DATA_API_KEY in Controls → Backend."
            )
        }
    }

    suspend fun getMatchEvents(
        competitionCode: String,
        matchId: Int,
        forceRefresh: Boolean = false
    ): FootballDataResult<FootballMatchEventsPayload> {
        val code = competitionCode.trim().uppercase(Locale.US)
        val comp = COMPETITION_BY_CODE[code]
            ?: return FootballDataResult.Failure("Unsupported competition code: $code.")
        if (matchId <= 0) {
            return FootballDataResult.Failure("Match events are unavailable for archive/unindexed fixtures without a provider event ID.")
        }

        val cacheKey = "events:$code:$matchId"
        if (!forceRefresh) {
            getCached<FootballMatchEventsPayload>(cacheKey, EVENTS_CACHE_TTL_MS)?.let {
                return FootballDataResult.Success(it.copy(cached = true))
            }
        }

        val activeBase = activeBaseUrl()
        if (activeBase != null) {
            val backendResult = executeBackendGet(
                "$activeBase/v1/football/competitions/$code/matches/$matchId/events"
            ) { body ->
                parseBackendMatchEvents(body)
            }
            if (backendResult is FootballDataResult.Success) {
                putCached(cacheKey, backendResult.data)
                return backendResult
            }
            if (!enablePublicProviders || comp.wcSlug.isEmpty()) {
                return backendResult
            }
        }

        if (!enablePublicProviders || comp.wcSlug.isEmpty()) {
            return FootballDataResult.Failure("Match events are unavailable for ${comp.name}.")
        }

        return withContext(ioDispatcher) {
            val base = worldcup26BaseUrl.trimEnd('/')
            val summaryRes = runCatching {
                transport.execute(
                    method = "GET",
                    url = "$base/get/soccer/${comp.wcSlug}/events/$matchId",
                    headers = PUBLIC_JSON_HEADERS,
                    jsonBody = null
                )
            }.getOrElse { ex ->
                return@withContext FootballDataResult.Failure(
                    ex.localizedMessage ?: "Unable to reach WorldCup26 match events."
                )
            }

            if (summaryRes.statusCode !in 200..299) {
                return@withContext FootballDataResult.Failure(
                    "Match events request failed (HTTP ${summaryRes.statusCode}).",
                    summaryRes.statusCode
                )
            }

            val summaryJson = runCatching { JSONObject(summaryRes.body) }.getOrNull()
                ?: return@withContext FootballDataResult.Failure("Unexpected match event payload from WorldCup26.")

            val headerComp = summaryJson.optJSONObject("header")
                ?.optJSONArray("competitions")
                ?.optJSONObject(0)
            val detailsEmpty = (headerComp?.optJSONArray("details")?.length() ?: 0) == 0 &&
                (summaryJson.optJSONArray("keyEvents")?.length() ?: 0) == 0

            val playsJson: JSONObject? = if (detailsEmpty) {
                runCatching {
                    val playsRes = transport.execute(
                        method = "GET",
                        url = "$base/get/soccer/${comp.wcSlug}/events/$matchId/plays",
                        headers = PUBLIC_JSON_HEADERS,
                        jsonBody = null
                    )
                    if (playsRes.statusCode in 200..299) JSONObject(playsRes.body) else null
                }.getOrNull()
            } else {
                null
            }

            val parsed = parseWorldCup26MatchEvents(summaryJson, playsJson, code, matchId)
            putCached(cacheKey, parsed)
            FootballDataResult.Success(parsed)
        }
    }

    private fun fetchWorldCup26MetaFreshness(): String {
        getCached<String>("wc:meta", FIXTURES_CACHE_TTL_MS)?.let { return it }
        val url = "${worldcup26BaseUrl.trimEnd('/')}/get/soccer/meta"
        val freshness = runCatching {
            val res = transport.execute("GET", url, PUBLIC_JSON_HEADERS, null)
            if (res.statusCode in 200..299) {
                val json = JSONObject(res.body)
                json.optString("lastSuccessfulSyncAt", "").trim()
                    .ifBlank { json.optString("generatedAt", "").trim() }
            } else {
                ""
            }
        }.getOrDefault("")
        if (freshness.isNotEmpty()) putCached("wc:meta", freshness)
        return freshness
    }

    private fun fetchWorldCup26LiveScoreboard(
        comp: FootballCompetition,
        statusFilter: String
    ): FootballDataResult<FootballMatchesPayload> {
        val freshness = fetchWorldCup26MetaFreshness()
        val url = "${worldcup26BaseUrl.trimEnd('/')}/get/soccer/${comp.wcSlug}/scoreboard"
        return executePublicJsonGet(url) { rawJson ->
            val root = JSONObject(rawJson)
            val events = root.optJSONArray("events") ?: JSONArray()
            normalizeWorldCup26Events(events, comp, statusFilter, freshness)
        }
    }

    private fun fetchWorldCup26SeasonMatches(
        comp: FootballCompetition,
        statusFilter: String,
        forceRefresh: Boolean
    ): FootballDataResult<FootballMatchesPayload> {
        val seasonCacheKey = "wc:season_raw:${comp.wcSlug}"
        if (!forceRefresh) {
            getCached<Pair<String, JSONArray>>(seasonCacheKey, FIXTURES_CACHE_TTL_MS)?.let { (freshness, cachedEvents) ->
                return FootballDataResult.Success(
                    normalizeWorldCup26Events(cachedEvents, comp, statusFilter, freshness).copy(cached = true)
                )
            }
        }

        val freshness = fetchWorldCup26MetaFreshness()
        val base = worldcup26BaseUrl.trimEnd('/')
        val allEvents = JSONArray()

        // Include live scoreboard events first for freshest matchday state
        runCatching {
            val sbRes = transport.execute("GET", "$base/get/soccer/${comp.wcSlug}/scoreboard", PUBLIC_JSON_HEADERS, null)
            if (sbRes.statusCode in 200..299) {
                val sbEvents = JSONObject(sbRes.body).optJSONArray("events")
                if (sbEvents != null) {
                    for (i in 0 until sbEvents.length()) {
                        allEvents.put(sbEvents.get(i))
                    }
                }
            }
        }

        val page1Res = runCatching {
            transport.execute("GET", "$base/get/soccer/${comp.wcSlug}/fixtures?page=1", PUBLIC_JSON_HEADERS, null)
        }.getOrElse { ex ->
            return FootballDataResult.Failure(ex.localizedMessage ?: "Unable to reach WorldCup26 fixtures.")
        }

        if (page1Res.statusCode == 429) {
            return FootballDataResult.Failure("WorldCup26 rate limit reached. Wait a moment and retry.", 429)
        }
        if (page1Res.statusCode !in 200..299) {
            return FootballDataResult.Failure(
                "WorldCup26 fixtures request failed (HTTP ${page1Res.statusCode}).",
                page1Res.statusCode
            )
        }

        val page1Json = runCatching { JSONObject(page1Res.body) }.getOrNull()
            ?: return FootballDataResult.Failure("Unexpected WorldCup26 fixtures payload.")
        val page1Events = page1Json.optJSONArray("events") ?: JSONArray()
        for (i in 0 until page1Events.length()) {
            allEvents.put(page1Events.get(i))
        }

        val totalPages = page1Json.optInt("pageCount", 1).coerceIn(1, 6)
        for (page in 2..totalPages) {
            runCatching {
                val nextRes = transport.execute(
                    "GET",
                    "$base/get/soccer/${comp.wcSlug}/fixtures?page=$page",
                    PUBLIC_JSON_HEADERS,
                    null
                )
                if (nextRes.statusCode in 200..299) {
                    val nextEvents = JSONObject(nextRes.body).optJSONArray("events")
                    if (nextEvents != null) {
                        for (i in 0 until nextEvents.length()) {
                            allEvents.put(nextEvents.get(i))
                        }
                    }
                }
            }
        }

        putCached(seasonCacheKey, freshness to allEvents)
        return FootballDataResult.Success(
            normalizeWorldCup26Events(allEvents, comp, statusFilter, freshness)
        )
    }

    private suspend fun <T> executeBackendGet(
        url: String,
        parser: (String) -> T?
    ): FootballDataResult<T> = withContext(ioDispatcher) {
        val headers = BackendConnectionManager.authHeadersFor(authTokenProvider())
        runCatching {
            val response = transport.execute(
                method = "GET",
                url = url,
                headers = headers,
                jsonBody = null
            )
            if (response.statusCode == 503) {
                val msg = extractError(response.body, KEY_MISSING_MESSAGE)
                return@withContext FootballDataResult.NotConfigured(msg)
            }
            if (response.statusCode == 429) {
                return@withContext FootballDataResult.Failure(
                    message = extractError(response.body, "Football data rate limit reached. Wait a moment and retry."),
                    statusCode = 429
                )
            }
            if (response.statusCode !in 200..299) {
                return@withContext FootballDataResult.Failure(
                    message = extractError(response.body, "Football data request failed (HTTP ${response.statusCode})."),
                    statusCode = response.statusCode
                )
            }
            val parsed = parser(response.body)
                ?: return@withContext FootballDataResult.Failure("Server returned an unexpected football data payload.")
            FootballDataResult.Success(parsed)
        }.getOrElse { ex ->
            FootballDataResult.Failure(ex.localizedMessage ?: "Unable to reach football data backend.")
        }
    }

    private fun <T> executePublicJsonGet(
        url: String,
        parser: (String) -> T?
    ): FootballDataResult<T> {
        return runCatching {
            val response = transport.execute(
                method = "GET",
                url = url,
                headers = PUBLIC_JSON_HEADERS,
                jsonBody = null
            )
            if (response.statusCode == 429) {
                return FootballDataResult.Failure(
                    message = "Public football data rate limit reached. Wait a moment and retry.",
                    statusCode = 429
                )
            }
            if (response.statusCode == 404) {
                return FootballDataResult.Failure(
                    message = "Requested league or season is unavailable from this provider (HTTP 404).",
                    statusCode = 404
                )
            }
            if (response.statusCode !in 200..299) {
                return FootballDataResult.Failure(
                    message = "Public football data request failed (HTTP ${response.statusCode}).",
                    statusCode = response.statusCode
                )
            }
            val parsed = parser(response.body)
                ?: return FootballDataResult.Failure("Football provider returned an unexpected JSON payload.")
            FootballDataResult.Success(parsed)
        }.getOrElse { ex ->
            FootballDataResult.Failure(ex.localizedMessage ?: "Unable to reach public football data provider.")
        }
    }

    private fun extractError(rawBody: String, fallback: String): String =
        runCatching {
            JSONObject(rawBody).optString("error").takeIf { it.isNotBlank() } ?: fallback
        }.getOrDefault(fallback)

    private fun normalizeSeasonParam(raw: String): String? {
        val clean = raw.trim().lowercase(Locale.US)
        return when (clean) {
            "", "current", "2026-27" -> "current"
            "2025-26", "2024-25" -> clean
            else -> null
        }
    }

    private fun parseCompetition(obj: JSONObject?): FootballCompetition {
        val code = obj?.optString("code").orEmpty().trim().uppercase(Locale.US)
        val default = COMPETITION_BY_CODE[code]
        return FootballCompetition(
            code = code.ifBlank { "PL" },
            name = obj?.optString("name")?.takeIf { it.isNotBlank() } ?: default?.name ?: code,
            area = obj?.optString("area")?.takeIf { it.isNotBlank() } ?: default?.area ?: "",
            wcSlug = default?.wcSlug.orEmpty(),
            ofSlug = default?.ofSlug.orEmpty(),
            hasStandings = default?.hasStandings ?: true
        )
    }

    private fun safeHttps(raw: String): String =
        if (raw.isNotBlank()) FlightBookingValidator.validatePublicHttpsUrl(raw).orEmpty() else ""

    private fun parseBackendStandings(rawJson: String): FootballStandingsPayload? = runCatching {
        val root = JSONObject(rawJson)
        val competition = parseCompetition(root.optJSONObject("competition"))
        val array = root.optJSONArray("table") ?: return null
        val rows = buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val teamName = obj.optString("teamName").trim()
                if (teamName.isEmpty()) continue
                add(
                    LeagueStandingRow(
                        position = obj.optInt("position", i + 1).coerceAtLeast(1),
                        teamId = obj.optInt("teamId", 0),
                        teamName = teamName,
                        shortName = obj.optString("shortName", teamName).trim().ifBlank { teamName },
                        tla = obj.optString("tla", "").trim().uppercase(Locale.US),
                        crestUrl = safeHttps(obj.optString("crestUrl", "").trim()),
                        played = obj.optInt("played", 0).coerceAtLeast(0),
                        won = obj.optInt("won", 0).coerceAtLeast(0),
                        draw = obj.optInt("draw", 0).coerceAtLeast(0),
                        lost = obj.optInt("lost", 0).coerceAtLeast(0),
                        goalsFor = obj.optInt("goalsFor", 0).coerceAtLeast(0),
                        goalsAgainst = obj.optInt("goalsAgainst", 0).coerceAtLeast(0),
                        goalDifference = obj.optInt("goalDifference", 0),
                        points = obj.optInt("points", 0).coerceAtLeast(0)
                    )
                )
            }
        }
        FootballStandingsPayload(
            competition = competition,
            season = root.optString("season", "").trim(),
            matchday = if (root.has("matchday") && !root.isNull("matchday")) root.optInt("matchday") else null,
            table = rows,
            source = root.optString("source", "football-data.org").trim(),
            cached = root.optBoolean("cached", false),
            freshnessIso = root.optString("freshnessIso", "").trim(),
            note = root.optString("note", "").trim()
        )
    }.getOrNull()

    private fun parseBackendMatches(rawJson: String): FootballMatchesPayload? = runCatching {
        val root = JSONObject(rawJson)
        val competition = parseCompetition(root.optJSONObject("competition"))
        val array = root.optJSONArray("matches") ?: return null
        val matches = buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val homeTeam = obj.optString("homeTeam").trim()
                val awayTeam = obj.optString("awayTeam").trim()
                if (homeTeam.isEmpty() || awayTeam.isEmpty()) continue
                add(
                    FootballMatchItem(
                        matchId = obj.optInt("matchId", i),
                        utcDate = obj.optString("utcDate", "").trim(),
                        status = obj.optString("status", "SCHEDULED").trim().uppercase(Locale.US),
                        matchday = if (obj.has("matchday") && !obj.isNull("matchday")) obj.optInt("matchday") else null,
                        stage = obj.optString("stage", "").trim(),
                        homeTeam = homeTeam,
                        homeTla = obj.optString("homeTla", "").trim().uppercase(Locale.US),
                        homeCrestUrl = safeHttps(obj.optString("homeCrestUrl", "").trim()),
                        awayTeam = awayTeam,
                        awayTla = obj.optString("awayTla", "").trim().uppercase(Locale.US),
                        awayCrestUrl = safeHttps(obj.optString("awayCrestUrl", "").trim()),
                        homeScore = if (obj.has("homeScore") && !obj.isNull("homeScore")) obj.optInt("homeScore") else null,
                        awayScore = if (obj.has("awayScore") && !obj.isNull("awayScore")) obj.optInt("awayScore") else null,
                        winner = obj.optString("winner", "").trim().uppercase(Locale.US),
                        clock = obj.optString("clock", "").trim(),
                        venue = obj.optString("venue", "").trim()
                    )
                )
            }
        }
        FootballMatchesPayload(
            competition = competition,
            statusFilter = root.optString("statusFilter", "").trim(),
            matches = matches,
            source = root.optString("source", "football-data.org").trim(),
            cached = root.optBoolean("cached", false),
            season = root.optString("season", "current").trim(),
            freshnessIso = root.optString("freshnessIso", "").trim()
        )
    }.getOrNull()

    private fun parseBackendMatchEvents(rawJson: String): FootballMatchEventsPayload? = runCatching {
        val root = JSONObject(rawJson)
        val array = root.optJSONArray("events") ?: JSONArray()
        val events = buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                add(
                    FootballMatchEventItem(
                        eventId = obj.optString("eventId", "ev_$i"),
                        minute = obj.optString("minute", "").trim(),
                        type = obj.optString("type", "EVENT").trim(),
                        label = obj.optString("label", "").trim(),
                        teamSide = obj.optString("teamSide", "").trim(),
                        playerName = obj.optString("playerName", "").trim(),
                        detail = obj.optString("detail", "").trim()
                    )
                )
            }
        }
        FootballMatchEventsPayload(
            competitionCode = root.optString("competitionCode", "").trim(),
            matchId = root.optInt("matchId", 0),
            homeTeam = root.optString("homeTeam", "").trim(),
            awayTeam = root.optString("awayTeam", "").trim(),
            venue = root.optString("venue", "").trim(),
            status = root.optString("status", "").trim(),
            clock = root.optString("clock", "").trim(),
            events = events,
            source = root.optString("source", "worldcup26.ir").trim(),
            cached = root.optBoolean("cached", false)
        )
    }.getOrNull()

    internal fun parseWorldCup26Standings(
        rawJson: String,
        comp: FootballCompetition,
        freshnessIso: String
    ): FootballStandingsPayload? = runCatching {
        val root = JSONObject(rawJson)
        val children = root.optJSONArray("children")
        val entries = children?.optJSONObject(0)?.optJSONObject("standings")?.optJSONArray("entries")
        val rows = mutableListOf<LeagueStandingRow>()
        if (entries != null) {
            for (i in 0 until entries.length()) {
                val entry = entries.optJSONObject(i) ?: continue
                val team = entry.optJSONObject("team") ?: continue
                val teamName = team.optString("displayName", "").trim()
                    .ifBlank { team.optString("name", "").trim() }
                if (teamName.isEmpty()) continue

                val stats = readStatMap(entry.optJSONArray("stats"))
                val played = (stats["gamesPlayed"] ?: 0).coerceAtLeast(0)
                val won = (stats["wins"] ?: 0).coerceAtLeast(0)
                val draw = (stats["ties"] ?: 0).coerceAtLeast(0)
                val lost = (stats["losses"] ?: 0).coerceAtLeast(0)
                val gf = (stats["pointsFor"] ?: 0).coerceAtLeast(0)
                val ga = (stats["pointsAgainst"] ?: 0).coerceAtLeast(0)
                val gd = stats["pointDifferential"] ?: (gf - ga)
                val pts = (stats["points"] ?: 0).coerceAtLeast(0)
                val rank = entry.optInt("rank", stats["rank"] ?: (i + 1)).coerceAtLeast(1)

                rows += LeagueStandingRow(
                    position = rank,
                    teamId = team.optString("id", "0").toIntOrNull() ?: 0,
                    teamName = teamName,
                    shortName = team.optString("shortDisplayName", teamName).trim().ifBlank { teamName },
                    tla = team.optString("abbreviation", "").trim().uppercase(Locale.US).take(4),
                    crestUrl = safeHttps(team.optString("logo", "").trim()),
                    played = played,
                    won = won,
                    draw = draw,
                    lost = lost,
                    goalsFor = gf,
                    goalsAgainst = ga,
                    goalDifference = gd,
                    points = pts
                )
            }
        }
        rows.sortBy { it.position }
        FootballStandingsPayload(
            competition = comp.copy(name = root.optString("name", comp.name).ifBlank { comp.name }),
            season = root.optString("season", "").trim(),
            matchday = rows.maxOfOrNull { it.played },
            table = rows,
            source = "worldcup26.ir",
            cached = false,
            freshnessIso = freshnessIso,
            note = if (rows.isEmpty()) {
                "No standings table published for ${comp.name} (knockout cup or season not started)."
            } else {
                ""
            }
        )
    }.getOrNull()

    private fun readStatMap(statsArray: JSONArray?): Map<String, Int> {
        if (statsArray == null) return emptyMap()
        val map = HashMap<String, Int>(statsArray.length())
        for (i in 0 until statsArray.length()) {
            val item = statsArray.optJSONObject(i) ?: continue
            val key = item.optString("name", "").trim()
                .ifBlank { item.optString("abbreviation", "").trim() }
            if (key.isEmpty()) continue
            val num = item.optString("displayValue", "").toIntOrNull()
                ?: item.optDouble("value", Double.NaN).takeIf { !it.isNaN() }?.toInt()
                ?: 0
            map[key] = num
        }
        return map
    }

    internal fun normalizeWorldCup26Events(
        rawEvents: JSONArray,
        comp: FootballCompetition,
        statusFilter: String,
        freshnessIso: String
    ): FootballMatchesPayload {
        val byId = LinkedHashMap<String, FootballMatchItem>()
        for (i in 0 until rawEvents.length()) {
            val ev = rawEvents.optJSONObject(i) ?: continue
            val idStr = ev.optString("id", "").trim()
            if (idStr.isEmpty()) continue
            val comp0 = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val competitors = comp0.optJSONArray("competitors") ?: continue

            var homeObj: JSONObject? = null
            var awayObj: JSONObject? = null
            for (cIdx in 0 until competitors.length()) {
                val c = competitors.optJSONObject(cIdx) ?: continue
                when (c.optString("homeAway", "").lowercase(Locale.US)) {
                    "home" -> homeObj = c
                    "away" -> awayObj = c
                }
            }
            if (homeObj == null && competitors.length() > 0) homeObj = competitors.optJSONObject(0)
            if (awayObj == null && competitors.length() > 1) awayObj = competitors.optJSONObject(1)
            val homeTeamJson = homeObj?.optJSONObject("team") ?: continue
            val awayTeamJson = awayObj?.optJSONObject("team") ?: continue

            val homeName = homeTeamJson.optString("shortDisplayName", "")
                .ifBlank { homeTeamJson.optString("displayName", "") }
                .ifBlank { homeTeamJson.optString("name", "") }
                .trim()
            val awayName = awayTeamJson.optString("shortDisplayName", "")
                .ifBlank { awayTeamJson.optString("displayName", "") }
                .ifBlank { awayTeamJson.optString("name", "") }
                .trim()
            if (homeName.isEmpty() || awayName.isEmpty()) continue

            val statusObj = comp0.optJSONObject("status") ?: ev.optJSONObject("status")
            val mappedStatus = mapWorldCup26Status(statusObj)
            val isStarted = mappedStatus == "LIVE" || mappedStatus == "PAUSED" ||
                mappedStatus == "IN_PLAY" || mappedStatus == "FINISHED"

            // WorldCup26 defaults unplayed fixture scores to "0"; keep them null until match starts
            val homeScore = if (isStarted) homeObj.optString("score", "").toIntOrNull()?.takeIf { it >= 0 } else null
            val awayScore = if (isStarted) awayObj.optString("score", "").toIntOrNull()?.takeIf { it >= 0 } else null

            val winner = if (mappedStatus == "FINISHED" && homeScore != null && awayScore != null) {
                when {
                    homeScore > awayScore -> "HOME_TEAM"
                    awayScore > homeScore -> "AWAY_TEAM"
                    else -> "DRAW"
                }
            } else {
                ""
            }

            val venueRaw = comp0.opt("venue")
            val venueName = if (venueRaw is String) {
                venueRaw.trim()
            } else if (venueRaw is JSONObject) {
                venueRaw.optString("fullName", "").trim()
            } else {
                ev.optJSONObject("venue")?.optString("fullName", "")?.trim().orEmpty()
            }
            val clock = if (mappedStatus == "LIVE" || mappedStatus == "PAUSED") {
                statusObj?.optString("displayClock", "")?.trim().orEmpty()
            } else {
                ""
            }

            byId[idStr] = FootballMatchItem(
                matchId = idStr.toIntOrNull() ?: (i + 1),
                utcDate = ev.optString("date", comp0.optString("date", "")).trim(),
                status = mappedStatus,
                matchday = null,
                stage = ev.optJSONObject("season")?.optString("slug", "")?.replace('-', ' ')?.trim().orEmpty(),
                homeTeam = homeName,
                homeTla = homeTeamJson.optString("abbreviation", "").trim().uppercase(Locale.US).take(4),
                homeCrestUrl = safeHttps(homeTeamJson.optString("logo", "").trim()),
                awayTeam = awayName,
                awayTla = awayTeamJson.optString("abbreviation", "").trim().uppercase(Locale.US).take(4),
                awayCrestUrl = safeHttps(awayTeamJson.optString("logo", "").trim()),
                homeScore = homeScore,
                awayScore = awayScore,
                winner = winner,
                clock = clock,
                venue = venueName
            )
        }

        val all = byId.values.toList()
        val filtered = when (statusFilter) {
            "LIVE", "IN_PLAY", "PAUSED" ->
                all.filter { it.status == "LIVE" || it.status == "PAUSED" || it.status == "IN_PLAY" }
                    .sortedBy { it.utcDate }
            "FINISHED" ->
                all.filter { it.status == "FINISHED" }
                    .sortedByDescending { it.utcDate }
            "SCHEDULED", "TIMED" ->
                all.filter { it.status == "SCHEDULED" || it.status == "TIMED" }
                    .sortedBy { it.utcDate }
            else -> all.sortedByDescending { it.utcDate }
        }.take(40)

        return FootballMatchesPayload(
            competition = comp,
            statusFilter = statusFilter,
            matches = filtered,
            source = "worldcup26.ir",
            cached = false,
            season = "current",
            freshnessIso = freshnessIso
        )
    }

    private fun mapWorldCup26Status(statusObj: JSONObject?): String {
        val type = statusObj?.optJSONObject("type") ?: return "SCHEDULED"
        val state = type.optString("state", "").trim().lowercase(Locale.US)
        val name = type.optString("name", "").trim().uppercase(Locale.US)
        val completed = type.optBoolean("completed", false) || state == "post"
        return when {
            completed -> "FINISHED"
            state == "in" && (name.contains("HALFTIME") || name.contains("PAUSED")) -> "PAUSED"
            state == "in" -> "LIVE"
            else -> "SCHEDULED"
        }
    }

    internal fun parseOpenFootballMatches(
        rawJson: String,
        comp: FootballCompetition,
        statusFilter: String,
        season: String,
        sourceLabel: String
    ): FootballMatchesPayload? = runCatching {
        val root = JSONObject(rawJson)
        val rawMatches = root.optJSONArray("matches") ?: return null
        val list = buildList {
            for (i in 0 until rawMatches.length()) {
                val m = rawMatches.optJSONObject(i) ?: continue
                val home = m.optString("team1", "").trim()
                val away = m.optString("team2", "").trim()
                if (home.isEmpty() || away.isEmpty()) continue

                val datePart = m.optString("date", "").trim()
                val timePart = m.optString("time", "").trim().ifBlank { "00:00" }
                val utcDate = if (datePart.isNotEmpty()) "${datePart}T$timePart:00Z" else ""

                val scoreObj = m.opt("score")
                var homeScore: Int? = null
                var awayScore: Int? = null
                when (scoreObj) {
                    is JSONArray -> if (scoreObj.length() >= 2) {
                        homeScore = scoreObj.optInt(0, -1).takeIf { it >= 0 }
                        awayScore = scoreObj.optInt(1, -1).takeIf { it >= 0 }
                    }
                    is JSONObject -> {
                        val tuple = scoreObj.optJSONArray("ft") ?: scoreObj.optJSONArray("et")
                        if (tuple != null && tuple.length() >= 2) {
                            homeScore = tuple.optInt(0, -1).takeIf { it >= 0 }
                            awayScore = tuple.optInt(1, -1).takeIf { it >= 0 }
                        }
                    }
                }
                val finished = homeScore != null && awayScore != null
                val roundText = m.optString("round", "").trim()
                val md = Regex("(\\d+)").find(roundText)?.groupValues?.getOrNull(1)?.toIntOrNull()

                add(
                    FootballMatchItem(
                        matchId = -(i + 1), // Archive OpenFootball items have no WorldCup26 eventId
                        utcDate = utcDate,
                        status = if (finished) "FINISHED" else "SCHEDULED",
                        matchday = md,
                        stage = roundText,
                        homeTeam = home,
                        homeTla = "",
                        homeCrestUrl = "",
                        awayTeam = away,
                        awayTla = "",
                        awayCrestUrl = "",
                        homeScore = homeScore,
                        awayScore = awayScore,
                        winner = if (homeScore != null && awayScore != null) {
                            when {
                                homeScore > awayScore -> "HOME_TEAM"
                                awayScore > homeScore -> "AWAY_TEAM"
                                else -> "DRAW"
                            }
                        } else {
                            ""
                        }
                    )
                )
            }
        }

        val filtered = when (statusFilter) {
            "LIVE", "IN_PLAY", "PAUSED" -> emptyList()
            "FINISHED" -> list.filter { it.status == "FINISHED" }.sortedByDescending { it.utcDate }
            "SCHEDULED", "TIMED" -> list.filter { it.status == "SCHEDULED" }.sortedBy { it.utcDate }
            else -> list.sortedBy { it.utcDate }
        }.take(40)

        FootballMatchesPayload(
            competition = comp.copy(name = root.optString("name", comp.name).ifBlank { comp.name }),
            statusFilter = statusFilter,
            matches = filtered,
            source = sourceLabel,
            cached = false,
            season = season
        )
    }.getOrNull()

    private fun parseWorldCup26MatchEvents(
        summary: JSONObject,
        plays: JSONObject?,
        competitionCode: String,
        matchId: Int
    ): FootballMatchEventsPayload {
        val headerComp = summary.optJSONObject("header")?.optJSONArray("competitions")?.optJSONObject(0)
        val competitors = headerComp?.optJSONArray("competitors") ?: JSONArray()
        var homeObj: JSONObject? = null
        var awayObj: JSONObject? = null
        for (i in 0 until competitors.length()) {
            val c = competitors.optJSONObject(i) ?: continue
            if (c.optString("homeAway") == "home") homeObj = c
            if (c.optString("homeAway") == "away") awayObj = c
        }
        val homeId = homeObj?.optJSONObject("team")?.optString("id", "").orEmpty()
        val awayId = awayObj?.optJSONObject("team")?.optString("id", "").orEmpty()

        val details = headerComp?.optJSONArray("details")?.takeIf { it.length() > 0 }
            ?: summary.optJSONArray("keyEvents")

        val events = mutableListOf<FootballMatchEventItem>()
        if (details != null && details.length() > 0) {
            for (i in 0 until details.length()) {
                val item = details.optJSONObject(i) ?: continue
                val rawType = item.optJSONObject("type")?.optString("text", "")?.trim().orEmpty()
                val lower = rawType.lowercase(Locale.US)
                val type = when {
                    item.optBoolean("redCard") || lower.contains("red card") -> "RED_CARD"
                    item.optBoolean("yellowCard") || lower.contains("yellow card") -> "YELLOW_CARD"
                    item.optBoolean("ownGoal") || lower.contains("own goal") -> "OWN_GOAL"
                    item.optBoolean("penaltyKick") || lower.contains("penalty") -> "PENALTY"
                    item.optBoolean("scoringPlay") || lower.contains("goal") -> "GOAL"
                    lower.contains("substitut") -> "SUBSTITUTION"
                    else -> "EVENT"
                }
                val athletes = item.optJSONArray("athletesInvolved") ?: JSONArray()
                val names = buildList {
                    for (aIdx in 0 until athletes.length()) {
                        val a = athletes.optJSONObject(aIdx) ?: continue
                        val n = a.optString("shortName", "").ifBlank { a.optString("displayName", "") }.trim()
                        if (n.isNotEmpty()) add(n)
                    }
                }.joinToString(" • ")
                val teamId = item.optJSONObject("team")?.optString("id", "").orEmpty()
                val side = when {
                    teamId.isNotEmpty() && teamId == homeId -> "HOME"
                    teamId.isNotEmpty() && teamId == awayId -> "AWAY"
                    else -> ""
                }
                val minute = item.optJSONObject("clock")?.optString("displayValue", "")?.trim().orEmpty()
                events += FootballMatchEventItem(
                    eventId = "${matchId}_d_$i",
                    minute = minute,
                    type = type,
                    label = rawType.ifBlank { type },
                    teamSide = side,
                    playerName = names,
                    detail = if (names.isNotEmpty()) "${rawType.ifBlank { type }}: $names" else rawType.ifBlank { type }
                )
            }
        } else if (plays != null) {
            val playItems = plays.optJSONArray("items") ?: JSONArray()
            for (i in 0 until playItems.length()) {
                if (events.size >= 40) break
                val item = playItems.optJSONObject(i) ?: continue
                val isKey = item.optBoolean("scoringPlay") || item.optBoolean("yellowCard") ||
                    item.optBoolean("redCard") || item.optBoolean("substitution")
                if (!isKey) continue
                val rawType = item.optJSONObject("type")?.optString("text", "")?.trim().orEmpty()
                val type = when {
                    item.optBoolean("redCard") -> "RED_CARD"
                    item.optBoolean("yellowCard") -> "YELLOW_CARD"
                    item.optBoolean("ownGoal") -> "OWN_GOAL"
                    item.optBoolean("penaltyKick") -> "PENALTY"
                    item.optBoolean("scoringPlay") -> "GOAL"
                    item.optBoolean("substitution") -> "SUBSTITUTION"
                    else -> "EVENT"
                }
                val sideRaw = item.optJSONObject("team")?.optString("side", "")?.lowercase(Locale.US).orEmpty()
                val side = when (sideRaw) {
                    "home" -> "HOME"
                    "away" -> "AWAY"
                    else -> ""
                }
                events += FootballMatchEventItem(
                    eventId = item.optString("id", "${matchId}_p_$i"),
                    minute = item.optJSONObject("clock")?.optString("displayValue", "")?.trim().orEmpty(),
                    type = type,
                    label = rawType.ifBlank { type },
                    teamSide = side,
                    playerName = "",
                    detail = item.optString("text", "").ifBlank { item.optString("alternativeText", rawType) }.trim()
                )
            }
        }

        val statusObj = headerComp?.optJSONObject("status")
        return FootballMatchEventsPayload(
            competitionCode = competitionCode,
            matchId = matchId,
            homeTeam = homeObj?.optJSONObject("team")?.let {
                it.optString("shortDisplayName", "").ifBlank { it.optString("displayName", "") }.trim()
            }.orEmpty(),
            awayTeam = awayObj?.optJSONObject("team")?.let {
                it.optString("shortDisplayName", "").ifBlank { it.optString("displayName", "") }.trim()
            }.orEmpty(),
            venue = summary.optJSONObject("gameInfo")?.optJSONObject("venue")?.optString("fullName", "")?.trim().orEmpty(),
            status = mapWorldCup26Status(statusObj),
            clock = statusObj?.optString("displayClock", "")?.trim().orEmpty(),
            events = events,
            source = "worldcup26.ir",
            cached = false
        )
    }

    companion object {
        const val WORLDCUP26_BASE_URL = "https://worldcup26.ir"
        const val OPENFOOTBALL_BASE_URL = "https://raw.githubusercontent.com/openfootball/football.json/master"

        private const val LIVE_CACHE_TTL_MS = 30_000L
        private const val FIXTURES_CACHE_TTL_MS = 120_000L
        private const val STANDINGS_CACHE_TTL_MS = 90_000L
        private const val EVENTS_CACHE_TTL_MS = 60_000L
        private const val HISTORICAL_CACHE_TTL_MS = 300_000L

        private val PUBLIC_JSON_HEADERS = mapOf("Accept" to "application/json")

        val DEFAULT_COMPETITIONS: List<FootballCompetition> = listOf(
            FootballCompetition("PL", "Premier League", "England", wcSlug = "eng.1", ofSlug = "en.1"),
            FootballCompetition("PD", "La Liga", "Spain", wcSlug = "esp.1", ofSlug = "es.1"),
            FootballCompetition("SA", "Serie A", "Italy", wcSlug = "ita.1", ofSlug = "it.1"),
            FootballCompetition("BL1", "Bundesliga", "Germany", wcSlug = "ger.1", ofSlug = "de.1"),
            FootballCompetition("FL1", "Ligue 1", "France", wcSlug = "fra.1", ofSlug = "fr.1"),
            FootballCompetition("CL", "Champions League", "Europe", wcSlug = "", ofSlug = "uefa.cl"),
            FootballCompetition("DED", "Eredivisie", "Netherlands", wcSlug = "ned.1"),
            FootballCompetition("PPL", "Primeira Liga", "Portugal", wcSlug = "por.1"),
            FootballCompetition("MLS", "MLS", "United States", wcSlug = "usa.1"),
            FootballCompetition("BRA", "Brasileirão", "Brazil", wcSlug = "bra.1"),
            FootballCompetition("ARG", "Liga Profesional", "Argentina", wcSlug = "arg.1"),
            FootballCompetition("TUR", "Süper Lig", "Turkey", wcSlug = "tur.1"),
            FootballCompetition("KSA", "Saudi Pro League", "Saudi Arabia", wcSlug = "ksa.1"),
            FootballCompetition("JPN", "J.League", "Japan", wcSlug = "jpn.1"),
            FootballCompetition("FAC", "FA Cup", "England", wcSlug = "eng.fa", hasStandings = false)
        )
        private val COMPETITION_BY_CODE = DEFAULT_COMPETITIONS.associateBy { it.code }
        private val ALLOWED_STATUSES = setOf("SCHEDULED", "TIMED", "IN_PLAY", "PAUSED", "LIVE", "FINISHED")

        val SUPPORTED_SEASONS: List<Pair<String, String>> = listOf(
            "current" to "2026-27 Live",
            "2025-26" to "2025-26 Archive",
            "2024-25" to "2024-25 Archive"
        )

        const val NOT_CONFIGURED_MESSAGE =
            "Connect your Neon HTTPS backend in Controls → Backend and add FOOTBALL_DATA_API_KEY at /setup for live fixtures, results, and league tables."
        const val KEY_MISSING_MESSAGE =
            "Your backend is connected, but FOOTBALL_DATA_API_KEY is not configured yet. Add a free key from football-data.org in /setup."
    }
}
