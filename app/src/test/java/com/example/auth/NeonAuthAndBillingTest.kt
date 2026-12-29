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
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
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
    fun `subscription billing client enforces auth, valid tiers, idempotency key, and trusted PayPal HTTPS URL`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var returnedUrl = "https://www.sandbox.paypal.com/checkoutnow?token=PP_TEST_123"
        val transport = RecordingTransport { method, url, headers, body ->
            assertEquals("POST", method)
            assertEquals("https://api.example.com/v1/billing/subscription/checkout", url)
            assertEquals("Bearer nt1.user1.sig", headers["Authorization"])
            assertEquals("idem_pro_001", headers["Idempotency-Key"])
            assertTrue(body!!.contains("\"tier\":\"PRO\""))
            FlightHttpResponse(
                201,
                """{"ok":true,"sessionId":"PP_TEST_123","checkoutUrl":"$returnedUrl","expiresAtIso":"2026-12-28T02:00:00Z"}"""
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
            provider = "paypal",
            idempotencyKey = "idem_pro_001"
        )
        assertTrue(unauthRes is SubscriptionCheckoutOutcome.Error)
        assertEquals(401, (unauthRes as SubscriptionCheckoutOutcome.Error).statusCode)
        assertEquals(0, transport.calls.size)

        // Valid authenticated optional PayPal checkout succeeds
        currentToken = "nt1.user1.sig"
        val okRes = client.createCheckoutSession(
            tier = NeonMembershipTier.PRO,
            provider = "paypal",
            idempotencyKey = "idem_pro_001"
        )
        assertTrue(okRes is SubscriptionCheckoutOutcome.Success)
        val session = (okRes as SubscriptionCheckoutOutcome.Success).session
        assertEquals("PP_TEST_123", session.sessionId)
        assertEquals("https://www.sandbox.paypal.com/checkoutnow?token=PP_TEST_123", session.checkoutUrl)
        assertEquals(NeonMembershipTier.PRO, session.tier)

        // Untrusted / insecure checkout URL rejected
        returnedUrl = "https://evil.example.com/steal-card"
        val evilRes = client.createCheckoutSession(
            tier = NeonMembershipTier.PRO,
            provider = "paypal",
            idempotencyKey = "idem_pro_001"
        )
        assertTrue(evilRes is SubscriptionCheckoutOutcome.Error)
    }

    @Test
    fun `subscription billing client defaults to first-party google_play`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var capturedBody = ""
        val transport = RecordingTransport { _, url, _, body ->
            assertEquals("https://api.example.com/v1/billing/subscription/checkout", url)
            capturedBody = body.orEmpty()
            FlightHttpResponse(
                201,
                """{"ok":true,"provider":"google_play","sessionId":"GP_SUB_001","checkoutUrl":"https://play.google.com/store/account/subscriptions"}"""
            )
        }
        val client = SubscriptionBillingClient(
            baseUrlProvider = { "https://api.example.com" },
            authTokenProvider = { "nt1.user1.sig" },
            transport = transport,
            ioDispatcher = dispatcher
        )
        // Untrusted Play store URL is rejected unless it matches verified checkout allowlist,
        // while client normalizes default provider to first-party google_play
        val outcome = client.createCheckoutSession(tier = NeonMembershipTier.PRO)
        assertTrue(capturedBody.contains("\"provider\":\"google_play\""))
        assertTrue(outcome is SubscriptionCheckoutOutcome.Error)
    }

    @Test
    fun `neon pay client loads wallet, redeems voucher, verifies Google Play top-up, and handles 402 and PRO charge`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val seenIdempotencyKeys = mutableListOf<String>()
        var nextChargeStatus = 402
        val transport = RecordingTransport { method, url, headers, body ->
            assertEquals("Bearer nt1.alice.sig", headers["Authorization"])
            when {
                method == "GET" && url == "https://api.example.com/v1/wallet" -> {
                    FlightHttpResponse(
                        200,
                        """
                        {
                          "ok": true,
                          "accountKey": "fb_uid_alice",
                          "balanceCents": 500,
                          "currency": "USD",
                          "planPricesCents": { "PRO": 1999, "ULTRA": 4999 },
                          "creditPacks": { "neon_credits_10": 1000, "neon_credits_25": 2500 },
                          "transactions": [
                            {
                              "txId": "nptx_seed_1",
                              "type": "CREDIT",
                              "amountCents": 500,
                              "balanceAfterCents": 500,
                              "description": "Welcome credit",
                              "receipt": "NP1.nptx_seed_1.sigseed",
                              "createdAtIso": "2026-12-28T00:00:00Z"
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                }
                method == "POST" && url == "https://api.example.com/v1/wallet/redeem" -> {
                    assertTrue(body!!.contains("NEON-GIFT-2000"))
                    FlightHttpResponse(
                        200,
                        """
                        {
                          "ok": true,
                          "amountCents": 2000,
                          "balanceCents": 2500,
                          "currency": "USD",
                          "transaction": {
                            "txId": "nptx_vouch_1",
                            "type": "CREDIT",
                            "amountCents": 2000,
                            "balanceAfterCents": 2500,
                            "description": "Neon Pay Voucher",
                            "receipt": "NP1.nptx_vouch_1.sigvouch",
                            "createdAtIso": "2026-12-28T00:05:00Z"
                          }
                        }
                        """.trimIndent()
                    )
                }
                method == "POST" && url == "https://api.example.com/v1/wallet/topup/google-play" -> {
                    assertTrue(body!!.contains("neon_credits_10"))
                    FlightHttpResponse(
                        200,
                        """
                        {
                          "ok": true,
                          "provider": "google_play",
                          "productId": "neon_credits_10",
                          "amountCents": 1000,
                          "balanceCents": 3500,
                          "currency": "USD",
                          "transaction": {
                            "txId": "nptx_gp_1",
                            "type": "CREDIT",
                            "amountCents": 1000,
                            "balanceAfterCents": 3500,
                            "description": "Google Play Top-Up (neon_credits_10)",
                            "receipt": "NP1.nptx_gp_1.siggp",
                            "createdAtIso": "2026-12-28T00:06:00Z"
                          }
                        }
                        """.trimIndent()
                    )
                }
                method == "POST" && url == "https://api.example.com/v1/wallet/charge" -> {
                    seenIdempotencyKeys.add(headers["Idempotency-Key"].orEmpty())
                    if (nextChargeStatus == 402) {
                        FlightHttpResponse(
                            402,
                            """{"ok":false,"code":"INSUFFICIENT_FUNDS","balanceCents":500,"requiredCents":1999,"error":"Insufficient Neon Pay balance."}"""
                        )
                    } else if (body!!.contains("\"kind\":\"subscription\"")) {
                        FlightHttpResponse(
                            200,
                            """
                            {
                              "ok": true,
                              "provider": "neon_pay",
                              "replayed": false,
                              "balanceCents": 1501,
                              "currency": "USD",
                              "receipt": "NP1.nptx_sub_1.sigsub",
                              "tier": "PRO",
                              "transaction": {
                                "txId": "nptx_sub_1",
                                "type": "DEBIT",
                                "amountCents": 1999,
                                "balanceAfterCents": 1501,
                                "description": "Neon AI PRO Plan (30 days)",
                                "receipt": "NP1.nptx_sub_1.sigsub",
                                "createdAtIso": "2026-12-28T00:10:00Z"
                              }
                            }
                            """.trimIndent()
                        )
                    } else {
                        FlightHttpResponse(
                            200,
                            """
                            {
                              "ok": true,
                              "provider": "neon_pay",
                              "replayed": false,
                              "balanceCents": 1001,
                              "currency": "USD",
                              "receipt": "NP1.nptx_ord_1.sigord",
                              "transaction": {
                                "txId": "nptx_ord_1",
                                "type": "DEBIT",
                                "amountCents": 500,
                                "balanceAfterCents": 1001,
                                "description": "Neon Prompt Pack",
                                "receipt": "NP1.nptx_ord_1.sigord",
                                "createdAtIso": "2026-12-28T00:12:00Z"
                              }
                            }
                            """.trimIndent()
                        )
                    }
                }
                else -> FlightHttpResponse(404, """{"error":"not found"}""")
            }
        }

        val neonPayClient = com.example.commerce.NeonPayClient(
            baseUrlProvider = { "https://api.example.com" },
            authTokenProvider = { "nt1.alice.sig" },
            transport = transport,
            ioDispatcher = dispatcher
        )

        // 1. Wallet snapshot
        val walletRes = neonPayClient.getWallet()
        assertTrue(walletRes is com.example.commerce.NeonPayWalletOutcome.Success)
        val snap = (walletRes as com.example.commerce.NeonPayWalletOutcome.Success).snapshot
        assertEquals(500, snap.balanceCents)
        assertEquals(1999, snap.planPricesCents[NeonMembershipTier.PRO])
        assertEquals(1, snap.transactions.size)

        // 2. Insufficient funds returns InsufficientFunds state
        val shortRes = neonPayClient.chargeSubscription(NeonMembershipTier.PRO, idempotencyKey = "np_key_1")
        assertTrue(shortRes is com.example.commerce.NeonPayChargeOutcome.InsufficientFunds)
        assertEquals(500, (shortRes as com.example.commerce.NeonPayChargeOutcome.InsufficientFunds).balanceCents)
        assertEquals(1999, shortRes.requiredCents)

        // 3. Redeem voucher + Google Play credit pack top-up
        val redeemRes = neonPayClient.redeemVoucher("NEON-GIFT-2000")
        assertTrue(redeemRes is com.example.commerce.NeonPayRedeemOutcome.Success)
        assertEquals(2500, (redeemRes as com.example.commerce.NeonPayRedeemOutcome.Success).balanceCents)

        val topUpRes = neonPayClient.verifyGooglePlayTopUp(
            purchaseToken = "gp_topup_token_987654321",
            productId = "neon_credits_10",
            packageName = "com.aistudio.neonai.xkqrmz"
        )
        assertTrue(topUpRes is com.example.commerce.NeonPayRedeemOutcome.Success)
        assertEquals(3500, (topUpRes as com.example.commerce.NeonPayRedeemOutcome.Success).balanceCents)

        // 4. Paid PRO subscription + store order deduct balance & return signed NP1 receipts
        nextChargeStatus = 200
        val proRes = neonPayClient.chargeSubscription(NeonMembershipTier.PRO, idempotencyKey = "np_key_sub_1")
        assertTrue(proRes is com.example.commerce.NeonPayChargeOutcome.Success)
        val proSuccess = proRes as com.example.commerce.NeonPayChargeOutcome.Success
        assertEquals(NeonMembershipTier.PRO, proSuccess.grantedTier)
        assertEquals(1501, proSuccess.balanceCents)
        assertTrue(proSuccess.receipt.startsWith("NP1."))

        val orderRes = neonPayClient.chargeOrder(
            amountCents = 500,
            description = "Neon Prompt Pack",
            idempotencyKey = "np_key_ord_1"
        )
        assertTrue(orderRes is com.example.commerce.NeonPayChargeOutcome.Success)
        assertNull((orderRes as com.example.commerce.NeonPayChargeOutcome.Success).grantedTier)
        assertEquals(1001, orderRes.balanceCents)
        assertEquals(listOf("np_key_1", "np_key_sub_1", "np_key_ord_1"), seenIdempotencyKeys)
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

    @Test
    fun `neon pay client submits zero-credential top-up requests, parses funding requests, and handles p2p transfers`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var nextTransferStatus = 200
        val seenKeys = mutableListOf<String>()
        val transport = RecordingTransport { method, url, headers, body ->
            assertEquals("Bearer nt1.alice.sig", headers["Authorization"])
            when {
                method == "GET" && url == "https://api.example.com/v1/wallet" -> FlightHttpResponse(
                    200,
                    """
                    {
                      "ok": true,
                      "accountKey": "acct_0123456789abcdef01234567",
                      "balanceCents": 2500,
                      "currency": "USD",
                      "fundingRequests": [
                        {
                          "requestId": "npreq_abc123",
                          "accountKey": "acct_0123456789abcdef01234567",
                          "amountCents": 2500,
                          "referenceCode": "NPR-A1B2C3",
                          "note": "In-app Neon Pay top-up",
                          "status": "APPROVED",
                          "createdAtIso": "2026-12-28T00:00:00Z",
                          "resolvedAtIso": "2026-12-28T00:01:00Z"
                        }
                      ],
                      "transactions": []
                    }
                    """.trimIndent()
                )
                method == "POST" && url == "https://api.example.com/v1/wallet/requests" -> {
                    assertTrue(body!!.contains("\"amountCents\":1000"))
                    FlightHttpResponse(
                        201,
                        """
                        {
                          "ok": true,
                          "request": {
                            "requestId": "npreq_def456",
                            "accountKey": "acct_0123456789abcdef01234567",
                            "amountCents": 1000,
                            "referenceCode": "NPR-D4E5F6",
                            "note": "Weekend credits",
                            "status": "PENDING",
                            "createdAtIso": "2026-12-28T00:05:00Z",
                            "resolvedAtIso": ""
                          }
                        }
                        """.trimIndent()
                    )
                }
                method == "POST" && url == "https://api.example.com/v1/wallet/transfer" -> {
                    seenKeys.add(headers["Idempotency-Key"].orEmpty())
                    if (nextTransferStatus == 402) {
                        FlightHttpResponse(
                            402,
                            """{"ok":false,"code":"INSUFFICIENT_FUNDS","balanceCents":500,"requiredCents":5000,"error":"Insufficient Neon Pay balance for this transfer."}"""
                        )
                    } else {
                        FlightHttpResponse(
                            200,
                            """
                            {
                              "ok": true,
                              "provider": "neon_pay",
                              "replayed": false,
                              "balanceCents": 1500,
                              "currency": "USD",
                              "recipientAccountKey": "acct_fedcba9876543210fedcba98",
                              "transaction": {
                                "txId": "nptx_xfer_1",
                                "type": "DEBIT",
                                "amountCents": 1000,
                                "balanceAfterCents": 1500,
                                "description": "Sent to Bob",
                                "receipt": "NP1.nptx_xfer_1.sigxfer",
                                "createdAtIso": "2026-12-28T00:06:00Z"
                              }
                            }
                            """.trimIndent()
                        )
                    }
                }
                else -> FlightHttpResponse(404, """{"error":"not found"}""")
            }
        }
        val client = com.example.commerce.NeonPayClient(
            baseUrlProvider = { "https://api.example.com" },
            authTokenProvider = { "nt1.alice.sig" },
            transport = transport,
            ioDispatcher = dispatcher
        )

        val walletRes = client.getWallet()
        assertTrue(walletRes is com.example.commerce.NeonPayWalletOutcome.Success)
        val snap = (walletRes as com.example.commerce.NeonPayWalletOutcome.Success).snapshot
        assertEquals("acct_0123456789abcdef01234567", snap.accountKey)
        assertEquals(1, snap.fundingRequests.size)
        assertEquals("NPR-A1B2C3", snap.fundingRequests.first().referenceCode)
        assertEquals("APPROVED", snap.fundingRequests.first().status)

        val reqRes = client.requestTopUp(amountCents = 1000, note = "Weekend credits")
        assertTrue(reqRes is com.example.commerce.NeonPayRequestTopUpOutcome.Success)
        val req = (reqRes as com.example.commerce.NeonPayRequestTopUpOutcome.Success).request
        assertEquals("NPR-D4E5F6", req.referenceCode)
        assertEquals("PENDING", req.status)

        val xferOk = client.transferCredits(
            recipientAccountId = "acct_fedcba9876543210fedcba98",
            amountCents = 1000,
            note = "Thanks",
            idempotencyKey = "xfer_key_1"
        )
        assertTrue(xferOk is com.example.commerce.NeonPayTransferOutcome.Success)
        val xferSuccess = xferOk as com.example.commerce.NeonPayTransferOutcome.Success
        assertEquals(1500, xferSuccess.balanceCents)
        assertEquals("acct_fedcba9876543210fedcba98", xferSuccess.recipientAccountKey)
        assertTrue(xferSuccess.transaction.receipt.startsWith("NP1."))

        nextTransferStatus = 402
        val xferShort = client.transferCredits(
            recipientAccountId = "acct_fedcba9876543210fedcba98",
            amountCents = 5000,
            idempotencyKey = "xfer_key_2"
        )
        assertTrue(xferShort is com.example.commerce.NeonPayTransferOutcome.InsufficientFunds)
        assertEquals(500, (xferShort as com.example.commerce.NeonPayTransferOutcome.InsufficientFunds).balanceCents)
        assertEquals(listOf("xfer_key_1", "xfer_key_2"), seenKeys)
    }
}
