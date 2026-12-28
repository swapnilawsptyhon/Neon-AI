package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.example.net.BackendConnectionManager
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightHttpTransport
import com.example.travel.HttpsFlightTransport
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val TAG = "NeonAuth"

data class NeonAuthUser(
    val uid: String,
    val email: String? = null,
    val displayName: String? = null
)

sealed interface NeonAuthState {
    data object SignedOut : NeonAuthState
    data object SigningIn : NeonAuthState
    data class SignedIn(
        val user: NeonAuthUser,
        val hasBackendSession: Boolean = false,
        val backendExpiresAtIso: String? = null,
        val backendMessage: String? = null
    ) : NeonAuthState
    data class Error(val message: String) : NeonAuthState
}

data class BackendSessionToken(
    val token: String,
    val accountId: String,
    val expiresInSeconds: Long,
    val expiresAtIso: String
)

sealed interface SessionExchangeOutcome {
    data class Success(val session: BackendSessionToken) : SessionExchangeOutcome
    data class Error(val message: String, val statusCode: Int? = null) : SessionExchangeOutcome
}

/**
 * Exchanges verified Firebase ID tokens for short-lived backend `nt1.*` session tokens
 * and revokes them on sign-out. Tokens stay in process memory only.
 */
class BackendSessionExchangeClient(
    private val baseUrlProvider: () -> String?,
    private val transport: FlightHttpTransport = HttpsFlightTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val activeBaseUrl: String?
        get() = baseUrlProvider()?.let { FlightBookingValidator.normalizeBaseUrl(it) }

    suspend fun exchangeFirebaseIdToken(firebaseIdToken: String): SessionExchangeOutcome {
        val base = activeBaseUrl
            ?: return SessionExchangeOutcome.Error("Connect a valid https:// backend URL first.")
        val cleanIdToken = firebaseIdToken.trim()
        if (cleanIdToken.isEmpty() || cleanIdToken.contains('\n') || cleanIdToken.contains('\r')) {
            return SessionExchangeOutcome.Error("Firebase ID token is missing or invalid.")
        }
        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$base/v1/auth/session",
                    headers = BackendConnectionManager.authHeadersFor(cleanIdToken),
                    jsonBody = "{}"
                )
                val root = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.statusCode !in 200..299 || root == null) {
                    val err = root?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "Session exchange failed (HTTP ${response.statusCode})."
                    return@withContext SessionExchangeOutcome.Error(err, response.statusCode)
                }
                val token = root.optString("token", "").trim()
                val accountId = root.optString("accountId", "").trim()
                val expiresIn = root.optLong("expiresInSeconds", 0L).coerceAtLeast(0L)
                val expiresAtIso = root.optString("expiresAtIso", "").trim()
                if (token.isEmpty() || accountId.isEmpty()) {
                    return@withContext SessionExchangeOutcome.Error(
                        "Backend returned an incomplete session payload.",
                        response.statusCode
                    )
                }
                SessionExchangeOutcome.Success(
                    BackendSessionToken(
                        token = token,
                        accountId = accountId,
                        expiresInSeconds = expiresIn,
                        expiresAtIso = expiresAtIso
                    )
                )
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                SessionExchangeOutcome.Error(ex.localizedMessage ?: "Unable to reach authentication server.")
            }
        }
    }

    suspend fun revokeSessionToken(sessionToken: String): Boolean {
        val base = activeBaseUrl ?: return false
        val cleanToken = sessionToken.trim()
        if (cleanToken.isEmpty() || !cleanToken.startsWith("nt1.")) return false
        return withContext(ioDispatcher) {
            runCatching {
                val response = transport.execute(
                    method = "POST",
                    url = "$base/v1/auth/revoke",
                    headers = BackendConnectionManager.authHeadersFor(cleanToken),
                    jsonBody = "{}"
                )
                response.statusCode in 200..299
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                false
            }
        }
    }
}

interface NeonAuthGateway {
    fun currentUser(): NeonAuthUser?
    suspend fun getIdToken(forceRefresh: Boolean = false): String?
    suspend fun signOut()
}

/**
 * Default Firebase Auth implementation using Google Sign-In via Jetpack Credential Manager.
 * Never calls `signInAnonymously()` or `signInWithEmailAndPassword()`.
 */
class FirebaseNeonAuthGateway(
    private val context: Context? = null
) : NeonAuthGateway {
    override fun currentUser(): NeonAuthUser? = runCatching {
        Firebase.auth.currentUser?.let { u ->
            NeonAuthUser(
                uid = u.uid,
                email = u.email,
                displayName = u.displayName
            )
        }
    }.getOrNull()

    override suspend fun getIdToken(forceRefresh: Boolean): String? {
        val user = runCatching { Firebase.auth.currentUser }.getOrNull() ?: return null
        return try {
            user.getIdToken(forceRefresh).await()?.token
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to retrieve Firebase ID token: ${e.message}")
            null
        }
    }

    override suspend fun signOut() {
        withContext(NonCancellable) {
            try {
                context?.let { ctx ->
                    CredentialManager.create(ctx).clearCredentialState(ClearCredentialStateRequest())
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear credential state: ${e.message}")
            } finally {
                runCatching { Firebase.auth.signOut() }
            }
        }
    }
}

/**
 * Testable coordinator keeping Firebase user identity, in-memory backend `nt1.*` session token,
 * and quota synchronization aligned across sign-in, token refresh, and sign-out.
 */
class NeonAuthSessionCoordinator(
    private val backendConnectionManager: BackendConnectionManager,
    private val sessionExchangeClient: BackendSessionExchangeClient,
    private val onBackendSessionUpdated: suspend (accountId: String?) -> Unit = {}
) {
    private val _authState = MutableStateFlow<NeonAuthState>(NeonAuthState.SignedOut)
    val authState: StateFlow<NeonAuthState> = _authState.asStateFlow()

    @Volatile
    private var activeUser: NeonAuthUser? = null

    fun setSigningIn() {
        _authState.value = NeonAuthState.SigningIn
    }

    fun setSignedOut() {
        activeUser = null
        _authState.value = NeonAuthState.SignedOut
    }

    fun setError(message: String) {
        _authState.value = NeonAuthState.Error(message)
    }

    suspend fun onAuthenticatedUser(
        user: NeonAuthUser,
        gateway: NeonAuthGateway
    ): NeonAuthState {
        activeUser = user
        if (!backendConnectionManager.isConfigured) {
            val state = NeonAuthState.SignedIn(
                user = user,
                hasBackendSession = false,
                backendMessage = "Signed in with Google. Connect your HTTPS backend to sync account quota & subscriptions."
            )
            _authState.value = state
            return state
        }

        val idToken = gateway.getIdToken(forceRefresh = true)
        if (idToken.isNullOrBlank()) {
            val state = NeonAuthState.SignedIn(
                user = user,
                hasBackendSession = false,
                backendMessage = "Signed in, but could not obtain a Firebase ID token for the backend."
            )
            _authState.value = state
            return state
        }

        return when (val exchanged = sessionExchangeClient.exchangeFirebaseIdToken(idToken)) {
            is SessionExchangeOutcome.Success -> {
                backendConnectionManager.setSessionClientToken(exchanged.session.token)
                onBackendSessionUpdated(exchanged.session.accountId)
                val state = NeonAuthState.SignedIn(
                    user = user,
                    hasBackendSession = true,
                    backendExpiresAtIso = exchanged.session.expiresAtIso.ifBlank { null },
                    backendMessage = "Verified backend session active."
                )
                _authState.value = state
                state
            }

            is SessionExchangeOutcome.Error -> {
                val state = NeonAuthState.SignedIn(
                    user = user,
                    hasBackendSession = false,
                    backendMessage = exchanged.message
                )
                _authState.value = state
                state
            }
        }
    }

    suspend fun signOut(gateway: NeonAuthGateway) {
        withContext(NonCancellable) {
            val existingToken = backendConnectionManager.currentAuthToken()
            if (!existingToken.isNullOrBlank() && existingToken.startsWith("nt1.")) {
                sessionExchangeClient.revokeSessionToken(existingToken)
            }
            backendConnectionManager.setSessionClientToken(null)
            gateway.signOut()
            activeUser = null
            _authState.value = NeonAuthState.SignedOut
            onBackendSessionUpdated(null)
        }
    }

    fun currentUser(): NeonAuthUser? = activeUser
}

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Silent startup Google credential check (`GetGoogleIdOption` — one option per request).
 */
suspend fun attemptSilentGoogleSignIn(context: Context): NeonAuthUser? {
    runCatching { Firebase.auth.currentUser }.getOrNull()?.let { u ->
        return NeonAuthUser(uid = u.uid, email = u.email, displayName = u.displayName)
    }
    val activity = context.findActivity() ?: return null
    val clientId = runCatching { context.getString(R.string.default_web_client_id) }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: return null
    val credentialManager = CredentialManager.create(context)
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    return try {
        val credential = credentialManager.getCredential(activity, request).credential
        if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
            val result = Firebase.auth.signInWithCredential(
                GoogleAuthProvider.getCredential(idToken, null)
            ).await()
            result.user?.let { u ->
                NeonAuthUser(uid = u.uid, email = u.email, displayName = u.displayName)
            }
        } else {
            null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

/**
 * Interactive Google Sign-In (`GetSignInWithGoogleOption` — one option per request).
 */
suspend fun performInteractiveGoogleSignIn(context: Context): Result<NeonAuthUser?> {
    val activity = context.findActivity()
        ?: return Result.failure(IllegalStateException("Unable to launch Google Sign-In without an Activity context."))
    val clientId = runCatching { context.getString(R.string.default_web_client_id) }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: return Result.failure(IllegalStateException("Google Sign-In configuration missing: default_web_client_id not found."))
    val credentialManager = CredentialManager.create(context)
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    return try {
        val credential = credentialManager.getCredential(activity, request).credential
        if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
            val authResult = Firebase.auth.signInWithCredential(
                GoogleAuthProvider.getCredential(idToken, null)
            ).await()
            val user = authResult.user
                ?: return Result.failure(IllegalStateException("Google Sign-In returned no Firebase user."))
            Result.success(NeonAuthUser(uid = user.uid, email = user.email, displayName = user.displayName))
        } else {
            Result.failure(IllegalStateException("Unexpected credential type returned by Credential Manager."))
        }
    } catch (e: GetCredentialCancellationException) {
        Log.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
        Result.success(null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Google Sign-In failed", e)
        Result.failure(e)
    }
}
