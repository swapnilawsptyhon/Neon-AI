package com.example.quota

import com.example.BuildConfig
import com.example.model.NeonMembershipTier
import com.example.net.BackendConnectionManager
import com.example.preferences.NeonPreferencesBacking
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class NeonQuotaState(
    val tier: NeonMembershipTier = NeonMembershipTier.FREE,
    val dailyLimit: Int? = NeonMembershipTier.FREE.freeRequestLimit,
    val usedToday: Int = 0,
    val remainingToday: Int? = NeonMembershipTier.FREE.freeRequestLimit,
    val dayKeyUtc: String = utcDayKeyFor(System.currentTimeMillis()),
    val resetAtIso: String = nextUtcResetIsoFor(System.currentTimeMillis()),
    val enforcedByServer: Boolean = false,
    val accountId: String = ""
) {
    val isExhausted: Boolean
        get() = tier == NeonMembershipTier.FREE && dailyLimit != null && usedToday >= dailyLimit

    companion object {
        const val DEFAULT_FREE_DAILY_LIMIT = 20

        fun utcDayKeyFor(epochMs: Long): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return fmt.format(Date(epochMs))
        }

        fun nextUtcResetIsoFor(epochMs: Long): String {
            val dayMs = 86_400_000L
            val nextMidnightMs = ((epochMs / dayMs) + 1L) * dayMs
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return fmt.format(Date(nextMidnightMs))
        }
    }
}

data class QuotaAuthorizationResult(
    val allowed: Boolean,
    val requestId: String,
    val charged: Boolean,
    val errorMessage: String? = null,
    val state: NeonQuotaState
)

data class RemoteQuotaSnapshot(
    val tier: NeonMembershipTier,
    val dailyLimit: Int?,
    val usedToday: Int,
    val remainingToday: Int?,
    val dayKeyUtc: String,
    val resetAtIso: String
)

sealed interface QuotaRemoteOutcome {
    data object NotConfigured : QuotaRemoteOutcome
    data class Success(val snapshot: RemoteQuotaSnapshot) : QuotaRemoteOutcome
    data class QuotaExceeded(val snapshot: RemoteQuotaSnapshot?, val message: String) : QuotaRemoteOutcome
    data class TransientError(val message: String) : QuotaRemoteOutcome
}

interface QuotaBackendClient {
    val isConfigured: Boolean
    suspend fun fetchStatus(accountId: String): QuotaRemoteOutcome
    suspend fun consume(accountId: String, module: String, requestId: String): QuotaRemoteOutcome
    suspend fun release(accountId: String, requestId: String): QuotaRemoteOutcome
}

class HttpQuotaBackendClient(
    private val baseUrlProvider: () -> String?,
    private val authTokenProvider: () -> String? = { null },
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : QuotaBackendClient {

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

    private val activeBaseUrl: String?
        get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }

    override val isConfigured: Boolean
        get() = activeBaseUrl != null

    override suspend fun fetchStatus(accountId: String): QuotaRemoteOutcome {
        val base = activeBaseUrl ?: return QuotaRemoteOutcome.NotConfigured
        return executeQuotaCall(
            method = "GET",
            url = "$base/v1/quota",
            accountId = accountId,
            requestId = null,
            jsonBody = null
        )
    }

    override suspend fun consume(accountId: String, module: String, requestId: String): QuotaRemoteOutcome {
        val base = activeBaseUrl ?: return QuotaRemoteOutcome.NotConfigured
        val body = JSONObject().apply {
            put("module", module.trim().ifEmpty { "chat" })
            put("requestId", requestId.trim())
        }.toString()
        return executeQuotaCall(
            method = "POST",
            url = "$base/v1/quota/consume",
            accountId = accountId,
            requestId = requestId,
            jsonBody = body
        )
    }

    override suspend fun release(accountId: String, requestId: String): QuotaRemoteOutcome {
        val base = activeBaseUrl ?: return QuotaRemoteOutcome.NotConfigured
        val body = JSONObject().apply {
            put("requestId", requestId.trim())
        }.toString()
        return executeQuotaCall(
            method = "POST",
            url = "$base/v1/quota/release",
            accountId = accountId,
            requestId = requestId,
            jsonBody = body
        )
    }

    private suspend fun executeQuotaCall(
        method: String,
        url: String,
        accountId: String,
        requestId: String?,
        jsonBody: String?
    ): QuotaRemoteOutcome = withContext(ioDispatcher) {
        runCatching {
            val response = transport.execute(
                method = method,
                url = url,
                headers = BackendConnectionManager.quotaHeadersFor(
                    token = authTokenProvider(),
                    accountId = accountId,
                    requestId = requestId
                ),
                jsonBody = jsonBody
            )
            val root = runCatching { JSONObject(response.body) }.getOrNull()
            val quotaJson = root?.optJSONObject("quota")
                ?: root?.takeIf { it.has("usedToday") || it.has("used") }
            val snapshot = quotaJson?.let(::parseQuotaSnapshotJson)

            when {
                response.statusCode in 200..299 && snapshot != null ->
                    QuotaRemoteOutcome.Success(snapshot)

                response.statusCode == 429 ->
                    QuotaRemoteOutcome.QuotaExceeded(
                        snapshot = snapshot,
                        message = root?.optString("error")?.takeIf { it.isNotBlank() }
                            ?: "Daily Free Plan limit reached (20/20). Your conversations stay saved — resets at 00:00 UTC or upgrade in Neon Shop."
                    )

                else -> {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Quota request failed (HTTP ${response.statusCode})."
                    QuotaRemoteOutcome.TransientError(err)
                }
            }
        }.getOrElse { ex ->
            QuotaRemoteOutcome.TransientError(ex.localizedMessage ?: "Unable to reach quota service.")
        }
    }
}

internal fun parseQuotaSnapshotJson(obj: JSONObject): RemoteQuotaSnapshot? = runCatching {
    val rawTier = obj.optString("tier", "FREE").trim().uppercase(Locale.US)
    val tier = NeonMembershipTier.entries.firstOrNull { it.name == rawTier } ?: NeonMembershipTier.FREE
    val limit = if (obj.isNull("dailyLimit")) null else obj.optInt("dailyLimit", 20).coerceAtLeast(1)
    val usedKey = if (obj.has("usedToday")) "usedToday" else "used"
    val remainingKey = if (obj.has("remainingToday")) "remainingToday" else "remaining"
    val used = obj.optInt(usedKey, 0).coerceAtLeast(0)
    val remaining = if (!obj.has(remainingKey) || obj.isNull(remainingKey)) {
        if (limit == null) null else (limit - used).coerceAtLeast(0)
    } else {
        obj.optInt(remainingKey, ((limit ?: 20) - used).coerceAtLeast(0)).coerceAtLeast(0)
    }
    val dayKey = obj.optString("dayKeyUtc", "").trim()
    val resetIso = obj.optString("resetAtIso", "").trim()
    RemoteQuotaSnapshot(
        tier = tier,
        dailyLimit = limit,
        usedToday = used,
        remainingToday = remaining,
        dayKeyUtc = dayKey,
        resetAtIso = resetIso
    )
}.getOrNull()

/**
 * Concurrency-safe unified Free Plan quota coordinator (20 daily requests across all AI modules).
 *
 * Design guarantees:
 * - **1 accepted user task = 1 request** across Chat, Agent multi-step chains (via shared [requestId]),
 *   5-AI Research Council, Coding/Prompt Lab, Neon Shop Concierge, Football Coach, and Muse AI.
 * - **Daily UTC reset** at `00:00:00Z` without touching conversation history, memory, or planner tasks.
 * - **Concurrency & tamper protection** via [Mutex] + idempotent `requestId` deduplication + server
 *   authority sync whenever an HTTPS backend is connected.
 * - **Refund on platform failure** via [releaseRequest], capped to at most one refund per `requestId`.
 * - **Paid tiers (`PRO` / `ULTRA`)** remain unlimited and unaffected.
 */
class NeonQuotaDelegate(
    private var store: NeonPreferencesBacking? = null,
    private val backendClient: QuotaBackendClient? = null,
    private val clockMsProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val mutex = Mutex()

    private var accountId: String = "neon_${UUID.randomUUID().toString().replace("-", "")}"
    private var currentTier: NeonMembershipTier = NeonMembershipTier.FREE
    private var dayKeyUtc: String = NeonQuotaState.utcDayKeyFor(clockMsProvider())
    private var usedToday: Int = 0
    private val consumedRequestIds: LinkedHashSet<String> = linkedSetOf()
    private var enforcedByServer: Boolean = false

    private val _quotaState = MutableStateFlow(buildState(clockMsProvider()))
    val quotaState: StateFlow<NeonQuotaState> = _quotaState.asStateFlow()

    init {
        store?.let(::hydrateFromStore)
    }

    fun attachStore(preferencesStore: NeonPreferencesBacking): Boolean {
        if (store != null) return false
        store = preferencesStore
        hydrateFromStore(preferencesStore)
        return true
    }

    private fun hydrateFromStore(preferencesStore: NeonPreferencesBacking) {
        accountId = preferencesStore.loadOrCreateQuotaAccountId()
        currentTier = preferencesStore.loadMembershipTier()
        val nowMs = clockMsProvider()
        val todayKey = NeonQuotaState.utcDayKeyFor(nowMs)
        val storedDay = preferencesStore.loadQuotaDayKeyUtc()
        if (storedDay == todayKey) {
            dayKeyUtc = todayKey
            val limit = currentTier.freeRequestLimit
            val loadedUsed = preferencesStore.loadQuotaUsedToday().coerceAtLeast(0)
            usedToday = if (limit != null) loadedUsed.coerceAtMost(limit) else 0
            consumedRequestIds.clear()
            consumedRequestIds.addAll(preferencesStore.loadQuotaConsumedIds().filter { it.isNotBlank() })
        } else {
            dayKeyUtc = todayKey
            usedToday = 0
            consumedRequestIds.clear()
            preferencesStore.saveQuotaSnapshot(todayKey, 0, emptyList())
        }
        publishState(nowMs)
    }

    fun currentAccountId(): String = accountId

    fun isFreeLimitReached(): Boolean {
        val nowMs = clockMsProvider()
        val todayKey = NeonQuotaState.utcDayKeyFor(nowMs)
        if (dayKeyUtc != todayKey) return false
        val limit = currentTier.freeRequestLimit ?: return false
        return usedToday >= limit
    }

    suspend fun syncFromServer(): NeonQuotaState {
        val nowMs = clockMsProvider()
        mutex.withLock {
            rolloverIfUtcDayChanged(nowMs)
        }
        val client = backendClient
        if (client == null || !client.isConfigured) {
            return mutex.withLock {
                enforcedByServer = false
                publishState(clockMsProvider())
            }
        }
        return when (val outcome = client.fetchStatus(accountId)) {
            is QuotaRemoteOutcome.Success -> mutex.withLock {
                reconcileWithServerSnapshot(outcome.snapshot, clockMsProvider())
                enforcedByServer = true
                publishState(clockMsProvider())
            }
            else -> mutex.withLock {
                enforcedByServer = false
                publishState(clockMsProvider())
            }
        }
    }

    /**
     * Updates the cached membership tier strictly from a server-verified entitlement result.
     * Unverified local calls cannot self-elevate to PRO or ULTRA.
     */
    suspend fun unlockMembershipTier(
        tier: NeonMembershipTier,
        verifiedByServer: Boolean = false
    ): NeonQuotaState = mutex.withLock {
        if (!verifiedByServer && tier != NeonMembershipTier.FREE) {
            return@withLock publishState(clockMsProvider())
        }
        applyVerifiedTierLocked(tier)
    }

    fun unlockMembershipTierImmediate(
        tier: NeonMembershipTier,
        verifiedByServer: Boolean = false
    ): NeonQuotaState {
        if (!verifiedByServer && tier != NeonMembershipTier.FREE) {
            return publishState(clockMsProvider())
        }
        return applyVerifiedTierLocked(tier)
    }

    private fun applyVerifiedTierLocked(tier: NeonMembershipTier): NeonQuotaState {
        val nowMs = clockMsProvider()
        rolloverIfUtcDayChanged(nowMs)
        currentTier = tier
        store?.saveMembershipTier(tier)
        return publishState(nowMs)
    }

    suspend fun authorizeRequest(
        module: String,
        requestId: String = "${module}_${UUID.randomUUID().toString().take(12)}"
    ): QuotaAuthorizationResult {
        val cleanRequestId = requestId.trim().ifEmpty { "${module}_${UUID.randomUUID().toString().take(12)}" }
        val cleanModule = module.trim().ifEmpty { "chat" }

        // Phase 1: Atomic local guard under Mutex (serializes rapid/concurrent taps & ensures idempotency)
        val localPrecheck: QuotaAuthorizationResult? = mutex.withLock {
            val nowMs = clockMsProvider()
            rolloverIfUtcDayChanged(nowMs)

            if (currentTier != NeonMembershipTier.FREE) {
                return@withLock QuotaAuthorizationResult(
                    allowed = true,
                    requestId = cleanRequestId,
                    charged = false,
                    state = publishState(nowMs)
                )
            }

            if (consumedRequestIds.contains(cleanRequestId)) {
                return@withLock QuotaAuthorizationResult(
                    allowed = true,
                    requestId = cleanRequestId,
                    charged = false,
                    state = publishState(nowMs)
                )
            }

            val limit = currentTier.freeRequestLimit ?: NeonQuotaState.DEFAULT_FREE_DAILY_LIMIT
            if (usedToday >= limit) {
                val exhaustedState = publishState(nowMs)
                return@withLock QuotaAuthorizationResult(
                    allowed = false,
                    requestId = cleanRequestId,
                    charged = false,
                    errorMessage = buildLimitReachedMessage(limit, exhaustedState),
                    state = exhaustedState
                )
            }

            // Optimistically reserve locally so parallel requests cannot race past 20/20
            usedToday += 1
            consumedRequestIds.add(cleanRequestId)
            persistLocked()
            publishState(nowMs)
            null
        }

        if (localPrecheck != null) {
            return localPrecheck
        }

        // Phase 2: Reconcile with HTTPS backend when configured (prevents client-side tampering)
        val client = backendClient
        if (client == null || !client.isConfigured) {
            return mutex.withLock {
                enforcedByServer = false
                QuotaAuthorizationResult(
                    allowed = true,
                    requestId = cleanRequestId,
                    charged = true,
                    state = publishState(clockMsProvider())
                )
            }
        }

        return when (val remote = client.consume(accountId, cleanModule, cleanRequestId)) {
            is QuotaRemoteOutcome.Success -> mutex.withLock {
                reconcileWithServerSnapshot(remote.snapshot, clockMsProvider(), markConsumedId = cleanRequestId)
                enforcedByServer = true
                QuotaAuthorizationResult(
                    allowed = true,
                    requestId = cleanRequestId,
                    charged = remote.snapshot.tier == NeonMembershipTier.FREE,
                    state = publishState(clockMsProvider())
                )
            }

            is QuotaRemoteOutcome.QuotaExceeded -> mutex.withLock {
                consumedRequestIds.remove(cleanRequestId)
                remote.snapshot?.let { reconcileWithServerSnapshot(it, clockMsProvider()) }
                    ?: run {
                        usedToday = currentTier.freeRequestLimit ?: NeonQuotaState.DEFAULT_FREE_DAILY_LIMIT
                        persistLocked()
                    }
                enforcedByServer = true
                val state = publishState(clockMsProvider())
                QuotaAuthorizationResult(
                    allowed = false,
                    requestId = cleanRequestId,
                    charged = false,
                    errorMessage = remote.message,
                    state = state
                )
            }

            is QuotaRemoteOutcome.NotConfigured -> mutex.withLock {
                enforcedByServer = false
                QuotaAuthorizationResult(
                    allowed = true,
                    requestId = cleanRequestId,
                    charged = true,
                    state = publishState(clockMsProvider())
                )
            }

            is QuotaRemoteOutcome.TransientError -> mutex.withLock {
                // Fail closed when a server backend is configured but unreachable/erroring
                // so offline mode or network manipulation cannot bypass quota enforcement.
                if (consumedRequestIds.remove(cleanRequestId) && usedToday > 0) {
                    usedToday -= 1
                    persistLocked()
                }
                enforcedByServer = true
                val state = publishState(clockMsProvider())
                QuotaAuthorizationResult(
                    allowed = false,
                    requestId = cleanRequestId,
                    charged = false,
                    errorMessage = "Unable to verify quota with the server right now. Please reconnect and try again. (${remote.message})",
                    state = state
                )
            }
        }
    }

    suspend fun releaseRequest(requestId: String, shouldRelease: Boolean = true): NeonQuotaState {
        if (!shouldRelease) return _quotaState.value
        val cleanId = requestId.trim()
        if (cleanId.isEmpty()) return _quotaState.value

        val client = backendClient
        if (client != null && client.isConfigured) {
            val remote = client.release(accountId, cleanId)
            return mutex.withLock {
                val nowMs = clockMsProvider()
                rolloverIfUtcDayChanged(nowMs)
                if (remote is QuotaRemoteOutcome.Success) {
                    consumedRequestIds.remove(cleanId)
                    reconcileWithServerSnapshot(remote.snapshot, nowMs)
                    enforcedByServer = true
                }
                publishState(nowMs)
            }
        }

        return mutex.withLock {
            val nowMs = clockMsProvider()
            rolloverIfUtcDayChanged(nowMs)
            val removed = consumedRequestIds.remove(cleanId)
            if (removed && usedToday > 0) {
                usedToday -= 1
                persistLocked()
            }
            publishState(nowMs)
        }
    }

    fun recordCompletedExternalTaskImmediate(
        requestId: String,
        tierAtLaunch: NeonMembershipTier = NeonMembershipTier.FREE
    ): NeonQuotaState {
        val cleanId = requestId.trim()
        if (cleanId.isEmpty() || tierAtLaunch != NeonMembershipTier.FREE || currentTier != NeonMembershipTier.FREE) {
            return _quotaState.value
        }
        val nowMs = clockMsProvider()
        rolloverIfUtcDayChanged(nowMs)
        if (!consumedRequestIds.contains(cleanId)) {
            val limit = currentTier.freeRequestLimit ?: NeonQuotaState.DEFAULT_FREE_DAILY_LIMIT
            consumedRequestIds.add(cleanId)
            if (usedToday < limit) {
                usedToday += 1
            }
            persistLocked()
        }
        return publishState(nowMs)
    }

    /**
     * Test/preview helper when running unit tests without a backing store.
     */
    internal fun setLocalUsageForTest(used: Int, tier: NeonMembershipTier = currentTier) {
        val nowMs = clockMsProvider()
        rolloverIfUtcDayChanged(nowMs)
        currentTier = tier
        val limit = tier.freeRequestLimit
        usedToday = if (limit != null) used.coerceIn(0, limit) else 0
        consumedRequestIds.clear()
        repeat(usedToday) { idx -> consumedRequestIds.add("seed_$idx") }
        persistLocked()
        publishState(nowMs)
    }

    private fun rolloverIfUtcDayChanged(nowMs: Long) {
        val today = NeonQuotaState.utcDayKeyFor(nowMs)
        if (dayKeyUtc != today) {
            dayKeyUtc = today
            usedToday = 0
            consumedRequestIds.clear()
            persistLocked()
        }
    }

    suspend fun applyServerSnapshot(
        snapshot: RemoteQuotaSnapshot,
        markConsumedId: String? = null
    ): NeonQuotaState = mutex.withLock {
        val nowMs = clockMsProvider()
        reconcileWithServerSnapshot(snapshot, nowMs, markConsumedId = markConsumedId)
        enforcedByServer = true
        publishState(nowMs)
    }

    private fun reconcileWithServerSnapshot(
        snapshot: RemoteQuotaSnapshot,
        nowMs: Long,
        markConsumedId: String? = null
    ) {
        val today = snapshot.dayKeyUtc.ifBlank { NeonQuotaState.utcDayKeyFor(nowMs) }
        // Always follow server-authoritative tier, including downgrades on expiry or cancellation.
        if (snapshot.tier != currentTier) {
            currentTier = snapshot.tier
            store?.saveMembershipTier(currentTier)
        }
        if (dayKeyUtc != today) {
            dayKeyUtc = today
            consumedRequestIds.clear()
        }
        if (markConsumedId != null && currentTier == NeonMembershipTier.FREE) {
            consumedRequestIds.add(markConsumedId)
        }
        val limit = currentTier.freeRequestLimit
        usedToday = if (limit == null) 0 else snapshot.usedToday.coerceIn(0, limit)
        persistLocked()
    }

    private fun persistLocked() {
        store?.saveQuotaSnapshot(
            dayKeyUtc = dayKeyUtc,
            usedToday = usedToday,
            consumedIds = consumedRequestIds.toList()
        )
    }

    private fun publishState(nowMs: Long): NeonQuotaState {
        val next = buildState(nowMs)
        _quotaState.value = next
        return next
    }

    private fun buildState(nowMs: Long): NeonQuotaState {
        val effectiveLimit = currentTier.freeRequestLimit
        val safeUsed = if (effectiveLimit == null) 0 else usedToday.coerceIn(0, effectiveLimit)
        val remaining = effectiveLimit?.let { (it - safeUsed).coerceAtLeast(0) }
        return NeonQuotaState(
            tier = currentTier,
            dailyLimit = effectiveLimit,
            usedToday = safeUsed,
            remainingToday = remaining,
            dayKeyUtc = dayKeyUtc,
            resetAtIso = NeonQuotaState.nextUtcResetIsoFor(nowMs),
            enforcedByServer = enforcedByServer,
            accountId = accountId
        )
    }

    companion object {
        fun buildLimitReachedMessage(limit: Int, state: NeonQuotaState): String =
            "Daily Free Plan limit reached ($limit/$limit requests used). Your conversations and history stay saved — automatic reset at 00:00 UTC (${state.dayKeyUtc} cycle ends at ${state.resetAtIso}) or unlock unlimited access in Neon Shop."
    }
}
