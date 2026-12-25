package com.example.football

import com.example.BuildConfig
import com.example.net.BackendConnectionManager
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

data class FootballCompetition(
    val code: String,
    val name: String,
    val area: String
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
    val winner: String
)

data class FootballStandingsPayload(
    val competition: FootballCompetition,
    val season: String,
    val matchday: Int?,
    val table: List<LeagueStandingRow>,
    val source: String,
    val cached: Boolean
)

data class FootballMatchesPayload(
    val competition: FootballCompetition,
    val statusFilter: String,
    val matches: List<FootballMatchItem>,
    val source: String,
    val cached: Boolean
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

/**
 * Client for Neon AI backend football-data.org v4 proxy endpoints.
 * Strictly HTTPS-only, never stores `FOOTBALL_DATA_API_KEY` on Android, and never
 * fabricates fixtures, scores, or league standings.
 */
class FootballDataClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String? = { null },
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(
        rawBaseUrl: String = BuildConfig.FLIGHT_BACKEND_BASE_URL,
        transport: FlightHttpTransport = HttpsFlightTransport,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(
        baseUrlProvider = { FlightBookingValidator.normalizeBaseUrl(rawBaseUrl) },
        authTokenProvider = { null },
        transport = transport,
        ioDispatcher = ioDispatcher
    )

    val isConfigured: Boolean get() = activeBaseUrl() != null

    private fun activeBaseUrl(): String? =
        baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }

    suspend fun getStandings(competitionCode: String): FootballDataResult<FootballStandingsPayload> {
        val code = competitionCode.trim().uppercase(Locale.US)
        if (code !in ALLOWED_CODES) {
            return FootballDataResult.Failure("Unsupported competition code: $code.")
        }
        val activeBase = activeBaseUrl() ?: return FootballDataResult.NotConfigured(NOT_CONFIGURED_MESSAGE)

        return executeGet("$activeBase/v1/football/competitions/$code/standings") { body ->
            parseStandings(body)
        }
    }

    suspend fun getMatches(
        competitionCode: String,
        status: String = ""
    ): FootballDataResult<FootballMatchesPayload> {
        val code = competitionCode.trim().uppercase(Locale.US)
        if (code !in ALLOWED_CODES) {
            return FootballDataResult.Failure("Unsupported competition code: $code.")
        }
        val cleanStatus = status.trim().uppercase(Locale.US)
        if (cleanStatus.isNotEmpty() && cleanStatus !in ALLOWED_STATUSES) {
            return FootballDataResult.Failure("Unsupported match status filter: $cleanStatus.")
        }
        val activeBase = activeBaseUrl() ?: return FootballDataResult.NotConfigured(NOT_CONFIGURED_MESSAGE)
        val query = if (cleanStatus.isNotEmpty()) {
            "?status=${URLEncoder.encode(cleanStatus, "UTF-8")}"
        } else {
            ""
        }
        return executeGet("$activeBase/v1/football/competitions/$code/matches$query") { body ->
            parseMatches(body)
        }
    }

    private suspend fun <T> executeGet(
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

    private fun extractError(rawBody: String, fallback: String): String =
        runCatching {
            JSONObject(rawBody).optString("error").takeIf { it.isNotBlank() } ?: fallback
        }.getOrDefault(fallback)

    private fun parseCompetition(obj: JSONObject?): FootballCompetition {
        val code = obj?.optString("code").orEmpty().trim().uppercase(Locale.US)
        val default = DEFAULT_COMPETITIONS.firstOrNull { it.code == code }
        return FootballCompetition(
            code = code.ifBlank { "PL" },
            name = obj?.optString("name")?.takeIf { it.isNotBlank() } ?: default?.name ?: code,
            area = obj?.optString("area")?.takeIf { it.isNotBlank() } ?: default?.area ?: ""
        )
    }

    private fun safeHttps(raw: String): String =
        if (raw.isNotBlank()) FlightBookingValidator.validatePublicHttpsUrl(raw).orEmpty() else ""

    private fun parseStandings(rawJson: String): FootballStandingsPayload? = runCatching {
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
            cached = root.optBoolean("cached", false)
        )
    }.getOrNull()

    private fun parseMatches(rawJson: String): FootballMatchesPayload? = runCatching {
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
                        winner = obj.optString("winner", "").trim().uppercase(Locale.US)
                    )
                )
            }
        }
        FootballMatchesPayload(
            competition = competition,
            statusFilter = root.optString("statusFilter", "").trim(),
            matches = matches,
            source = root.optString("source", "football-data.org").trim(),
            cached = root.optBoolean("cached", false)
        )
    }.getOrNull()

    companion object {
        val DEFAULT_COMPETITIONS: List<FootballCompetition> = listOf(
            FootballCompetition("PL", "Premier League", "England"),
            FootballCompetition("PD", "La Liga", "Spain"),
            FootballCompetition("CL", "Champions League", "Europe"),
            FootballCompetition("SA", "Serie A", "Italy"),
            FootballCompetition("BL1", "Bundesliga", "Germany"),
            FootballCompetition("FL1", "Ligue 1", "France")
        )
        private val ALLOWED_CODES = DEFAULT_COMPETITIONS.map { it.code }.toSet()
        private val ALLOWED_STATUSES = setOf("SCHEDULED", "TIMED", "IN_PLAY", "PAUSED", "LIVE", "FINISHED")

        const val NOT_CONFIGURED_MESSAGE =
            "Connect your Neon HTTPS backend in Controls → Backend and add FOOTBALL_DATA_API_KEY at /setup for live fixtures, results, and league tables."
        const val KEY_MISSING_MESSAGE =
            "Your backend is connected, but FOOTBALL_DATA_API_KEY is not configured yet. Add a free key from football-data.org in /setup."
    }
}
