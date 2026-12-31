package com.example.research

import com.example.net.BackendConnectionManager
import com.example.travel.FlightBookingValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Real-time SSE client for `POST /v1/research/stream`.
 * Strictly enforces validated public HTTPS backend URLs and cancellable coroutine streaming.
 */
class NeonResearchClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String?,
    private val accountIdProvider: () -> String? = { null },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    val isReady: Boolean
        get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) } != null

    suspend fun streamResearch(
        question: String,
        mode: ResearchMode,
        vertical: ResearchVertical,
        consensus: Boolean,
        history: List<Pair<String, String>> = emptyList(),
        requestId: String = "res_${UUID.randomUUID().toString().take(12)}",
        onEvent: (ResearchStreamEvent) -> Unit
    ) {
        val base = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }
        if (base == null) {
            onEvent(
                ResearchStreamEvent.Failed(
                    message = "Connect your Neon AI HTTPS backend in Controls → Backend to run live web research.",
                    code = "BACKEND_NOT_CONFIGURED"
                )
            )
            return
        }

        val payload = JSONObject().apply {
            put("question", question.trim().take(2_000))
            put("mode", mode.apiValue)
            put("vertical", vertical.apiValue)
            put("consensus", consensus)
            put("requestId", requestId)
            if (history.isNotEmpty()) {
                val arr = JSONArray()
                history.takeLast(6).forEach { (role, text) ->
                    arr.put(JSONObject().apply {
                        put("role", role)
                        put("text", text.take(1_200))
                    })
                }
                put("history", arr)
            }
        }.toString()

        withContext(ioDispatcher) {
            var connection: HttpURLConnection? = null
            try {
                val url = URL("$base/v1/research/stream")
                connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "text/event-stream")
                    BackendConnectionManager.quotaHeadersFor(
                        token = authTokenProvider(),
                        accountId = accountIdProvider(),
                        requestId = requestId
                    ).forEach { (k, v) -> setRequestProperty(k, v) }
                }

                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload)
                    writer.flush()
                }

                val code = connection.responseCode
                if (code !in 200..299) {
                    val errBody = runCatching {
                        connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    }.getOrDefault("")
                    val serverMsg = runCatching { JSONObject(errBody).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: "Research request failed (HTTP $code)."
                    onEvent(ResearchStreamEvent.Failed(serverMsg, code = "HTTP_$code"))
                    return@withContext
                }

                BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                    var currentEvent = ""
                    val dataBuilder = StringBuilder()
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        when {
                            line.startsWith("event:") -> {
                                currentEvent = line.removePrefix("event:").trim()
                            }
                            line.startsWith("data:") -> {
                                if (dataBuilder.isNotEmpty()) dataBuilder.append('\n')
                                dataBuilder.append(line.removePrefix("data:").trim())
                            }
                            line.isBlank() -> {
                                if (dataBuilder.isNotEmpty()) {
                                    dispatchSseEvent(currentEvent, dataBuilder.toString(), onEvent)
                                    dataBuilder.clear()
                                    currentEvent = ""
                                }
                            }
                        }
                    }
                    if (dataBuilder.isNotEmpty()) {
                        dispatchSseEvent(currentEvent, dataBuilder.toString(), onEvent)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                onEvent(
                    ResearchStreamEvent.Failed(
                        message = ex.localizedMessage ?: "Unable to stream research response."
                    )
                )
            } finally {
                connection?.disconnect()
            }
        }
    }

    internal fun dispatchSseEvent(
        eventName: String,
        rawJson: String,
        onEvent: (ResearchStreamEvent) -> Unit
    ) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        when (eventName) {
            "stage" -> {
                onEvent(
                    ResearchStreamEvent.Stage(
                        ResearchStageEvent(
                            stage = obj.optString("stage"),
                            detail = obj.optString("detail"),
                            atMs = obj.optLong("atMs", 0L)
                        )
                    )
                )
            }
            "sources" -> {
                val sources = parseSourcesArray(obj.optJSONArray("sources"))
                val queries = parseQueriesArray(obj.optJSONObject("plan")?.optJSONArray("queries"))
                onEvent(ResearchStreamEvent.Sources(sources, queries))
            }
            "delta" -> {
                val delta = obj.optString("delta")
                if (delta.isNotEmpty()) onEvent(ResearchStreamEvent.Delta(delta))
            }
            "consensus" -> {
                parseConsensusJson(obj)?.let { onEvent(ResearchStreamEvent.Consensus(it)) }
            }
            "done" -> {
                onEvent(
                    ResearchStreamEvent.Completed(
                        answer = obj.optString("answer"),
                        sources = parseSourcesArray(obj.optJSONArray("sources")),
                        plannedQueries = parseQueriesArray(obj.optJSONObject("plan")?.optJSONArray("queries")),
                        citations = parseCitationCheck(obj.optJSONObject("citations")),
                        consensus = obj.optJSONObject("consensus")?.let(::parseConsensusJson),
                        providerName = obj.optString("providerName"),
                        model = obj.optString("model"),
                        latencyMs = obj.optLong("latencyMs", 0L),
                        zeroCostNotice = obj.optString("zeroCostNotice", "$0 default configuration")
                    )
                )
            }
            "error" -> {
                onEvent(
                    ResearchStreamEvent.Failed(
                        message = obj.optString("error", "Research stream interrupted."),
                        code = obj.optString("code")
                    )
                )
            }
        }
    }

    private fun parseSourcesArray(arr: JSONArray?): List<ResearchSource> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                add(
                    ResearchSource(
                        id = s.optInt("id", i + 1),
                        title = s.optString("title"),
                        url = s.optString("url"),
                        domain = s.optString("domain"),
                        snippet = s.optString("snippet"),
                        publishedAt = s.optString("publishedAt"),
                        provider = s.optString("provider"),
                        reliabilityTier = s.optString("reliabilityTier", "standard"),
                        reliabilityLabel = s.optString("reliabilityLabel", "Web")
                    )
                )
            }
        }
    }

    private fun parseQueriesArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val q = arr.optString(i).trim()
                if (q.isNotEmpty()) add(q)
            }
        }
    }

    private fun parseCitationCheck(obj: JSONObject?): ResearchCitationCheck {
        if (obj == null) return ResearchCitationCheck()
        val validIds = buildList {
            val a = obj.optJSONArray("validCitations")
            if (a != null) for (i in 0 until a.length()) add(a.optInt(i))
        }
        val invalidIds = buildList {
            val a = obj.optJSONArray("invalidCitations")
            if (a != null) for (i in 0 until a.length()) add(a.optInt(i))
        }
        return ResearchCitationCheck(
            totalSources = obj.optInt("totalSources", 0),
            referencedCount = obj.optInt("referencedCount", validIds.size),
            validCitations = validIds,
            invalidCitations = invalidIds,
            allValid = obj.optBoolean("allValid", invalidIds.isEmpty()),
            unsupportedClaimWarning = obj.optString("unsupportedClaimWarning").takeIf { it.isNotBlank() && it != "null" }
        )
    }

    private fun parseConsensusJson(obj: JSONObject): ResearchConsensus? {
        return ResearchConsensus(
            enabled = obj.optBoolean("enabled", false),
            comparedProvider = obj.optString("comparedProvider"),
            comparedModel = obj.optString("comparedModel"),
            summary = obj.optString("summary"),
            disclaimer = obj.optString("disclaimer"),
            error = obj.optString("error").takeIf { it.isNotBlank() && it != "null" },
            note = obj.optString("note").takeIf { it.isNotBlank() && it != "null" }
        )
    }
}
