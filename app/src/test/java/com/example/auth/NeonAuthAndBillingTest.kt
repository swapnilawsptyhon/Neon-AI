package com.example.auth

import com.example.commerce.SubscriptionBillingClient
import com.example.commerce.SubscriptionCheckoutOutcome
import com.example.model.NeonMembershipTier
import com.example.net.BackendConnectionManager
import com.example.travel.FlightHttpResponse
import com.example.travel.FlightHttpTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NeonAuthAndBillingTest {

    private class RecordingTransport(
        private val responder: (method: String, url: String, headers: Map<String, String>, body: String?) -> FlightHttpResponse
    ) : FlightHttpTransport {
        data class Call(
            val method: String,
            val url: String,
            val headers: Map<String, String>,
            val body: String?
        )

        val calls = mutableListOf<Call>()

        override fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            jsonBody: String?
        ): FlightHttpResponse {
            calls.add(Call(method, url, headers, jsonBody))
            return responder(method, url, headers, jsonBody)
        }
    }

    private class FakeAuthGateway(
        private var user: NeonAuthUser? = null,
        private var idToken: String? = null
    ) : NeonAuthGateway {
        var signOutCount = 0
        override fun currentUser(): NeonAuthUser? = user
        override suspend fun getIdToken(forceRefresh: Boolean): String? = idToken
        override suspend fun signOut() {
            signOutCount += 1
            user = null
            idToken = null
        }
    }

    @Test
    fun `session exchange sends Firebase ID token and rejects insecure base URL`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val transport = RecordingTransport { _, url, headers, _ ->
            assertEquals("https://api.example.com/v1/auth/session", url)
            assertEquals("Bearer fb_id_token_abc", headers["Authorization"])
            FlightHttpResponse(
                200,
                """{"ok":true,"token":"nt1.abc.sig","accountId":"fb_uid_123","expiresInSeconds":3600,"expiresAtIso":"2026-12-28T00:00:00Z"}"""
            )
        }
        val client = BackendSessionExchangeClient(
            baseUrlProvider = { "https://api.example.com" },
            transport = transport,
            ioDispatcher = dispatcher
        )
        val result = client.exchangeFirebaseIdToken("fb_id_token_abc")
        assertTrue(result is SessionExchangeOutcome.Success)
        val session = (result as SessionExchangeOutcome.Success).session
        assertEquals("nt1.abc.sig", session.token)
        assertEquals("fb_uid_123", session.accountId)
        assertEquals(3600L, session.expiresInSeconds)

        val insecureClient = BackendSessionExchangeClient(
            baseUrlProvider = { "http://api.example.com" },
            transport = transport,
            ioDispatcher = dispatcher
        )
        val insecureResult = insecureClient.exchangeFirebaseIdToken("fb_id_token_abc")
        assertTrue(insecureResult is SessionExchangeOutcome.Error)
        assertEquals(1, transport.calls.size)
    }

    @Test
    fun `session exchange handles 401 and 503 cleanly and revoke skips non-nt1 tokens`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var nextStatus = 401
        val transport = RecordingTransport { _, _, _, _ ->
            FlightHttpResponse(nextStatus, """{"error":"Unauthorized token"}""")
        }
        val client = BackendSessionExchangeClient(
            baseUrlProvider = { "https://api.example.com" },
            transport = transport,
            ioDispatcher = dispatcher
        )

        val r401 = client.exchangeFirebaseIdToken("bad_token")
        assertTrue(r401 is SessionExchangeOutcome.Error)
        assertEquals(401, (r401 as SessionExchangeOutcome.Error).statusCode)

        nextStatus = 503
        val r503 = client.exchangeFirebaseIdToken("valid_token")
        assertTrue(r503 is SessionExchangeOutcome.Error)
        assertEquals(503, (r503 as SessionExchangeOutcome.Error).statusCode)

        // Non-nt1 token should not trigger /v1/auth/revoke
        val callsBefore = transport.calls.size
        assertFalse(client.revokeSessionToken("shared_static_token"))
        assertEquals(callsBefore, transport.calls.size)
    }

    @Test
    fun `auth coordinator exchanges token, updates backend manager, syncs quota, and revokes on sign out`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val transport = RecordingTransport { method, url, headers, _ ->
            when {
                method == "POST" && url.endsWith("/v1/auth/session") -> {
                    assertEquals("Bearer real_fb_jwt", headers["Authorization"])
                    FlightHttpResponse(
                        200,
                        """{"ok":true,"token":"nt1.user1.sig","accountId":"fb_uid_alice","expiresInSeconds":3600,"expiresAtIso":"2026-12-28T01:00:00Z"}"""
                    )
                }
                method == "POST" && url.endsWith("/v1/auth/revoke") -> {
                    assertEquals("Bearer nt1.user1.sig", headers["Authorization"])
                    FlightHttpResponse(200, """{"ok":true,"revoked":true}""")
                }
                else -> FlightHttpResponse(404, """{"error":"unexpected"}""")
            }
        }
        val manager = BackendConnectionManager(
            initialBaseUrl = "https://api.example.com",
            transport = transport,
            ioDispatcher = dispatcher
        )
        val exchangeClient = BackendSessionExchangeClient(
            baseUrlProvider = { manager.currentBaseUrl() },
            transport = transport,
            ioDispatcher = dispatcher
        )
        val quotaSyncEvents = mutableListOf<String?>()
        val coordinator = NeonAuthSessionCoordinator(
            backendConnectionManager = manager,
            sessionExchangeClient = exchangeClient,
            onBackendSessionUpdated = { acct -> quotaSyncEvents.add(acct) }
        )
        val gateway = FakeAuthGateway(
            user = NeonAuthUser(uid = "uid_alice", email = "alice@example.com", displayName = "Alice"),
            idToken = "real_fb_jwt"
        )

        val signedIn = coordinator.onAuthenticatedUser(gateway.currentUser()!!, gateway)
        assertTrue(signedIn is NeonAuthState.SignedIn)
        assertTrue((signedIn as NeonAuthState.SignedIn).hasBackendSession)
        assertEquals("nt1.user1.sig", manager.currentAuthToken())
        assertEquals(listOf<String?>("fb_uid_alice"), quotaSyncEvents)

        coordinator.signOut(gateway)
        assertEquals(NeonAuthState.SignedOut, coordinator.authState.value)
        assertNull(manager.currentAuthToken())
        assertEquals(1, gateway.signOutCount)
        assertEquals(listOf("fb_uid_alice", null), quotaSyncEvents)
        assertTrue(transport.calls.any { it.method == "POST" && it.url.endsWith("/v1/auth/revoke") })
    }

    @Test
    fun `auth coordinator works offline without backend and degrades gracefully on token error`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val transport = RecordingTransport { _, _, _, _ ->
            FlightHttpResponse(401, """{"error":"Firebase project mismatch"}""")
        }
        val unconfiguredManager = BackendConnectionManager(
            initialBaseUrl = "",
            transport = transport,
            ioDispatcher = dispatcher
        )
        val coordinatorOffline = NeonAuthSessionCoordinator(
            backendConnectionManager = unconfiguredManager,
            sessionExchangeClient = BackendSessionExchangeClient(
                baseUrlProvider = { unconfiguredManager.currentBaseUrl() },
                transport = transport,
                ioDispatcher = dispatcher
            )
        )
        val alice = NeonAuthUser(uid = "uid_alice", email = "alice@example.com")
        val offlineState = coordinatorOffline.onAuthenticatedUser(alice, FakeAuthGateway(alice, "tok"))
        assertTrue(offlineState is NeonAuthState.SignedIn)
        assertFalse((offlineState as NeonAuthState.SignedIn).hasBackendSession)
        assertEquals(0, transport.calls.size)

        val configuredManager = BackendConnectionManager(
            initialBaseUrl = "https://api.example.com",
            transport = transport,
            ioDispatcher = dispatcher
        )
        val coordinatorErr = NeonAuthSessionCoordinator(
            backendConnectionManager = configuredManager,
            sessionExchangeClient = BackendSessionExchangeClient(
                baseUrlProvider = { configuredManager.currentBaseUrl() },
                transport = transport,
                ioDispatcher = dispatcher
            )
        )
        val errState = coordinatorErr.onAuthenticatedUser(alice, FakeAuthGateway(alice, "bad_tok"))
        assertTrue(errState is NeonAuthState.SignedIn)
        assertFalse((errState as NeonAuthState.SignedIn).hasBackendSession)
        assertNull(configuredManager.currentAuthToken())
    }

    @Test
    fun `subscription billing client enforces auth, valid tiers, idempotency key, and trusted Stripe HTTPS URL`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var returnedUrl = "https://checkout.stripe.com/c/pay/cs_test_123"
        val transport = RecordingTransport { method, url, headers, body ->
            assertEquals("POST", method)
            assertEquals("https://api.example.com/v1/billing/subscription/checkout", url)
            assertEquals("Bearer nt1.user1.sig", headers["Authorization"])
            assertEquals("idem_pro_001", headers["Idempotency-Key"])
            assertTrue(body!!.contains("\"tier\":\"PRO\""))
            FlightHttpResponse(
                201,
                """{"ok":true,"sessionId":"cs_test_123","checkoutUrl":"$returnedUrl","expiresAtIso":"2026-12-28T02:00:00Z"}"""
            )
        }
        var currentToken: String? = null
        val client = SubscriptionBillingClient(
            baseUrlProvider = { "https://api.example.com" },
            authTokenProvider = { currentToken },
            transport = transport,
            ioDispatcher = dispatcher
        )

        // FREE tier blocked
        val freeRes = client.createCheckoutSession(NeonMembershipTier.FREE)
        assertTrue(freeRes is SubscriptionCheckoutOutcome.Error)

        // Missing auth token blocked client-side before network call
        val unauthRes = client.createCheckoutSession(
            tier = NeonMembershipTier.PRO,
            provider = "stripe",
            idempotencyKey = "idem_pro_001"
        )
        assertTrue(unauthRes is SubscriptionCheckoutOutcome.Error)
        assertEquals(401, (unauthRes as SubscriptionCheckoutOutcome.Error).statusCode)
        assertEquals(0, transport.calls.size)

        // Valid authenticated optional Stripe checkout succeeds
        currentToken = "nt1.user1.sig"
        val okRes = client.createCheckoutSession(
            tier = NeonMembershipTier.PRO,
            provider = "stripe",
            idempotencyKey = "idem_pro_001"
        )
        assertTrue(okRes is SubscriptionCheckoutOutcome.Success)
        val session = (okRes as SubscriptionCheckoutOutcome.Success).session
        assertEquals("cs_test_123", session.sessionId)
        assertEquals("https://checkout.stripe.com/c/pay/cs_test_123", session.checkoutUrl)
        assertEquals(NeonMembershipTier.PRO, session.tier)

        // Untrusted / insecure checkout URL rejected
        returnedUrl = "https://evil.example.com/steal-card"
        val evilRes = client.createCheckoutSession(
            tier = NeonMembershipTier.PRO,
            provider = "stripe",
            idempotencyKey = "idem_pro_001"
        )
        assertTrue(evilRes is SubscriptionCheckoutOutcome.Error)
    }

    @Test
    fun `subscription billing client defaults to PayPal sign-in checkout URL`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var capturedBody = ""
        val transport = RecordingTransport { _, url, _, body ->
            assertEquals("https://api.example.com/v1/billing/subscription/checkout", url)
            capturedBody = body.orEmpty()
            FlightHttpResponse(
                201,
                """{"ok":true,"provider":"paypal","sessionId":"I-PPSUB001","checkoutUrl":"https://www.sandbox.paypal.com/webapps/billing/subscriptions?ba_token=I-PPSUB001"}"""
            )
        }
        val client = SubscriptionBillingClient(
            baseUrlProvider = { "https://api.example.com" },
            authTokenProvider = { "nt1.user1.sig" },
            transport = transport,
            ioDispatcher = dispatcher
        )
        val outcome = client.createCheckoutSession(tier = NeonMembershipTier.PRO)
        assertTrue(outcome is SubscriptionCheckoutOutcome.Success)
        val session = (outcome as SubscriptionCheckoutOutcome.Success).session
        assertEquals("paypal", session.provider)
        assertTrue(capturedBody.contains("\"provider\":\"paypal\""))
        assertTrue(session.checkoutUrl.contains("sandbox.paypal.com"))
    }

    @Test
    fun `google play billing verification sends purchase token and parses verified tier`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var capturedUrl = ""
        var capturedBody = ""
        var capturedAuth = ""
        val transport = RecordingTransport { method, url, headers, body ->
            assertEquals("POST", method)
            capturedUrl = url
            capturedAuth = headers["Authorization"].orEmpty()
            capturedBody = body.orEmpty()
            FlightHttpResponse(
                200,
                """{"ok":true,"verified":true,"provider":"google_play","tier":"PRO","subscriptionId":"gp_abc123","subscriptionStatus":"active","currentPeriodEndIso":"2027-01-28T00:00:00Z"}"""
            )
        }
        val client = SubscriptionBillingClient(
            baseUrlProvider = { "https://api.example.com" },
            authTokenProvider = { "nt1.user1.sig" },
            transport = transport,
            ioDispatcher = dispatcher
        )
        val outcome = client.verifyGooglePlayPurchase(
            purchaseToken = "play_purchase_token_123456",
            packageName = "com.aistudio.neonai.xkqrmz"
        )
        assertTrue(outcome is com.example.commerce.GooglePlayVerifyOutcome.Success)
        val verified = outcome as com.example.commerce.GooglePlayVerifyOutcome.Success
        assertEquals("https://api.example.com/v1/billing/google-play/verify", capturedUrl)
        assertEquals("Bearer nt1.user1.sig", capturedAuth)
        assertTrue(capturedBody.contains("play_purchase_token_123456"))
        assertTrue(verified.verified)
        assertEquals(NeonMembershipTier.PRO, verified.tier)
        assertEquals(
            64,
            com.example.commerce.GooglePlayBillingManager.obfuscatedAccountIdFor("fb_alice").length
        )
    }

    @Test
    fun `http quota backend client parses real backend used and remaining contract`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val transport = RecordingTransport { _, _, _, _ ->
            FlightHttpResponse(
                200,
                """{"ok":true,"tier":"FREE","dailyLimit":20,"used":7,"remaining":13,"dayKeyUtc":"2026-12-27","resetAtIso":"2026-12-28T00:00:00Z"}"""
            )
        }
        val quotaClient = com.example.quota.HttpQuotaBackendClient(
            baseUrlProvider = { "https://api.example.com" },
            authTokenProvider = { "nt1.user1.sig" },
            transport = transport,
            ioDispatcher = dispatcher
        )
        val outcome = quotaClient.fetchStatus("fb_uid_alice")
        assertTrue(outcome is com.example.quota.QuotaRemoteOutcome.Success)
        val snap = (outcome as com.example.quota.QuotaRemoteOutcome.Success).snapshot
        assertEquals(NeonMembershipTier.FREE, snap.tier)
        assertEquals(20, snap.dailyLimit)
        assertEquals(7, snap.usedToday)
        assertEquals(13, snap.remainingToday)
    }
}
