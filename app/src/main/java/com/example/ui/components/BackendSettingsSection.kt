package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.auth.NeonAuthState
import com.example.auth.NeonAuthUser
import com.example.auth.performInteractiveGoogleSignIn
import com.example.net.BackendStatusSnapshot
import com.example.net.BackendStatusUiState
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMint
import kotlinx.coroutines.launch

@Composable
fun BackendSettingsSection(
    currentBaseUrl: String?,
    statusState: BackendStatusUiState,
    hasSessionToken: Boolean,
    onConnectBackend: (String, String?) -> String?,
    onDisconnectBackend: () -> Unit,
    onRefreshStatus: () -> Unit,
    onFeedback: (String) -> Unit,
    authState: NeonAuthState = NeonAuthState.SignedOut,
    onGoogleSignInStarted: () -> Unit = {},
    onGoogleSignInSuccess: (NeonAuthUser) -> Unit = {},
    onGoogleSignInCancelled: () -> Unit = {},
    onGoogleSignInError: (String) -> Unit = {},
    onRefreshAuthSession: () -> Unit = {},
    onSignOut: () -> Unit = {},
    selectedAiProvider: String? = null,
    onSelectAiProvider: (String?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current
    var urlDraft by rememberSaveable(currentBaseUrl) { mutableStateOf(currentBaseUrl.orEmpty()) }
    var tokenDraft by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            BackendStatusHeroCard(
                statusState = statusState,
                onRefresh = onRefreshStatus
            )
        }

        item {
            GoogleAccountSessionCard(
                authState = authState,
                backendConnected = currentBaseUrl != null,
                onSignInStarted = onGoogleSignInStarted,
                onSignInSuccess = onGoogleSignInSuccess,
                onSignInCancelled = onGoogleSignInCancelled,
                onSignInError = onGoogleSignInError,
                onRefreshSession = onRefreshAuthSession,
                onSignOut = onSignOut,
                onFeedback = onFeedback
            )
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, palette.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Connect HTTPS Backend",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Connect your deployed Neon backend once to verify Google Play Billing subscriptions, enforce your 20/day Free Plan quota, and enable configured server AI providers (up to 6) and optional football-data.org Champions League data.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    OutlinedTextField(
                        value = urlDraft,
                        onValueChange = {
                            urlDraft = it
                            validationError = null
                        },
                        label = { Text("Backend HTTPS URL") },
                        placeholder = { Text("https://api.yourdomain.com") },
                        singleLine = true,
                        isError = validationError != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backend_url_input")
                    )
                    OutlinedTextField(
                        value = tokenDraft,
                        onValueChange = { tokenDraft = it },
                        label = {
                            Text(
                                if (hasSessionToken) "Optional Bearer Token (active in memory)"
                                else "Optional Client Bearer Token"
                            )
                        },
                        placeholder = { Text("Only if BACKEND_CLIENT_TOKEN is set") },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    imageVector = if (showToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showToken) "Hide token" else "Show token",
                                    tint = palette.textSecondary
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backend_token_input")
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = NeonMint,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Only the public HTTPS URL is saved on this device. Optional tokens stay in memory only and clear on app close.",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                    }
                    validationError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeonCoral
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val error = onConnectBackend(urlDraft, tokenDraft.ifBlank { null })
                                validationError = error
                                if (error == null) {
                                    tokenDraft = ""
                                    onFeedback(
                                        if (urlDraft.isBlank()) "Backend disconnected"
                                        else "Checking backend connection…"
                                    )
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("backend_connect_button")
                        ) {
                            Text("Test & Connect", fontWeight = FontWeight.Bold)
                        }
                        if (currentBaseUrl != null) {
                            OutlinedButton(
                                onClick = {
                                    urlDraft = ""
                                    tokenDraft = ""
                                    validationError = null
                                    onDisconnectBackend()
                                    onFeedback("Disconnected from backend")
                                },
                                border = BorderStroke(1.dp, NeonCoral),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("backend_disconnect_button")
                            ) {
                                Text("Disconnect", color = NeonCoral)
                            }
                        }
                    }
                }
            }
        }

        if (statusState is BackendStatusUiState.Connected) {
            item {
                BackendCapabilitiesCard(
                    snapshot = statusState.snapshot,
                    selectedAiProvider = selectedAiProvider,
                    onSelectAiProvider = { providerId ->
                        onSelectAiProvider(providerId)
                        onFeedback(
                            if (providerId == null) "Backend AI routing set to Auto Failover"
                            else "Backend AI preferred provider: $providerId"
                        )
                    }
                )
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, palette.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Backend Quick Setup",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "AI chat, Google Sign-In, and direct Google Flights booking work right now with no server or Oracle Cloud.\n\n" +
                            "For server-verified Google Play Billing subscriptions and 20/day quotas:\n" +
                            "1. Deploy /backend to Render (render.yaml), Fly.io (fly.toml), or Railway (railway.json) with a persistent disk at /app/data.\n" +
                            "2. Set GOOGLE_PLAY_SERVICE_ACCOUNT_JSON, GOOGLE_PLAY_RTDN_SECRET, and your auth keys in your host's environment variables (or https://<your-host>/setup).\n" +
                            "3. Paste your https:// URL above and tap Test & Connect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun BackendStatusHeroCard(
    statusState: BackendStatusUiState,
    onRefresh: () -> Unit
) {
    val palette = LocalNeonPalette.current
    val (label, detail, accent, icon) = when (statusState) {
        BackendStatusUiState.NotConfigured -> Quad(
            "NOT CONNECTED",
            "On-device Gemini AI works keyless right now. Connect your HTTPS backend for live Flights, Football Data, and configured multi-AI routing.",
            NeonAmber,
            Icons.Outlined.CloudOff
        )
        is BackendStatusUiState.Checking -> Quad(
            "CHECKING",
            "Probing ${statusState.baseUrl}/v1/status…",
            palette.accentBlue,
            Icons.Outlined.Refresh
        )
        is BackendStatusUiState.Connected -> Quad(
            "CONNECTED • ${statusState.snapshot.latencyMs} ms",
            "${statusState.snapshot.service} v${statusState.snapshot.version} • vault: ${statusState.snapshot.vaultState}",
            NeonMint,
            Icons.Outlined.CloudDone
        )
        is BackendStatusUiState.Error -> Quad(
            "UNREACHABLE",
            "${statusState.message}${statusState.statusCode?.let { " (HTTP $it)" }.orEmpty()}",
            NeonCoral,
            Icons.Outlined.ErrorOutline
        )
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (statusState is BackendStatusUiState.Checking) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = accent,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
            if (statusState !is BackendStatusUiState.NotConfigured && statusState !is BackendStatusUiState.Checking) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("backend_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Refresh backend status",
                        tint = palette.accentBlue
                    )
                }
            }
        }
    }
}

@Composable
private fun BackendCapabilitiesCard(
    snapshot: BackendStatusSnapshot,
    selectedAiProvider: String? = null,
    onSelectAiProvider: (String?) -> Unit = {}
) {
    val palette = LocalNeonPalette.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(1.dp, palette.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Live Server Capabilities",
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold
            )
            CapabilityRow(
                "Neon Pay (Zero Credentials)",
                snapshot.flights.neonPayConfigured,
                hint = "Built-in vouchers, top-up requests & P2P transfers"
            )
            CapabilityRow("Duffel Flights API", snapshot.flights.duffelConfigured)
            CapabilityRow(
                "Google Play Billing (Optional)",
                snapshot.flights.googlePlayConfigured,
                hint = if (snapshot.flights.googlePlayConfigured) "Ready" else "Optional — Neon Pay works without it"
            )
            CapabilityRow(
                "Third-Party Processors Disabled",
                !snapshot.flights.thirdPartyPaymentsEnabled,
                hint = if (!snapshot.flights.thirdPartyPaymentsEnabled) "First-party billing only" else "Explicitly enabled on server"
            )
            CapabilityRow("Public HTTPS Return URL", snapshot.flights.publicBaseUrlConfigured)
            CapabilityRow(
                "Football Data (${snapshot.football.provider})",
                snapshot.football.configured,
                hint = if (snapshot.football.configured && snapshot.football.competitions.isNotEmpty()) {
                    snapshot.football.competitions.joinToString(", ")
                } else {
                    "Add FOOTBALL_DATA_API_KEY at /setup"
                }
            )
            CapabilityRow(
                "Backend Gemini Intent",
                snapshot.aiIntentConfigured,
                hint = if (snapshot.aiIntentConfigured) snapshot.aiIntentModel else "Optional (app uses keyless Gemini)"
            )
            val router = snapshot.aiRouter
            val hasRouterList = router.providers.isNotEmpty()
            val readyCount = if (hasRouterList) router.configuredCount else snapshot.readiness.aiCouncilReadyCount
            val totalCount = if (hasRouterList) router.totalProviders else 6
            CapabilityRow(
                "6-Provider AI Router & Council",
                readyCount > 0,
                hint = "$readyCount/$totalCount providers configured • ${
                    if (selectedAiProvider.isNullOrBlank()) "Auto Failover" else "Pinned: $selectedAiProvider"
                }"
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = (if (selectedAiProvider == null) NeonCyan else palette.outline)
                    .copy(alpha = if (selectedAiProvider == null) 0.18f else 0.35f),
                border = BorderStroke(1.dp, if (selectedAiProvider == null) NeonCyan else palette.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable { onSelectAiProvider(null) }
                    .testTag("backend_provider_auto")
            ) {
                Text(
                    text = if (selectedAiProvider == null) "✓ Auto Failover (Configured Providers in Priority Order)" else "Use Auto Failover Priority Order",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selectedAiProvider == null) NeonCyan else palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
            val slots = listOf(
                Triple("gemini", "gemini", "Gemini"),
                Triple("openai", "chatgpt", "GPT"),
                Triple("grok", "grok", "Grok"),
                Triple("meta_ai", "meta_ai", "Meta Muse"),
                Triple("groq", "groq", "Groq"),
                Triple("claude", "claude", "Claude")
            )
            slots.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowItems.forEach { (routerId, councilKey, display) ->
                        val info = router.providers.firstOrNull { it.id == routerId }
                        val configured = info?.configured ?: (snapshot.aiCouncil[councilKey] == true)
                        val openCircuit = info?.circuitState == "open"
                        val enabled = info?.enabled ?: true
                        val ok = configured && enabled && !openCircuit
                        val selected = selectedAiProvider == routerId
                        val chipColor = when {
                            selected -> NeonCyan
                            openCircuit -> NeonCoral
                            ok -> NeonMint
                            else -> palette.outline
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = chipColor.copy(alpha = if (ok || selected || openCircuit) 0.16f else 0.35f),
                            border = BorderStroke(
                                1.dp,
                                if (selected || ok || openCircuit) chipColor.copy(alpha = 0.7f) else palette.outline
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clickable(enabled = configured && enabled) {
                                    onSelectAiProvider(if (selected) null else routerId)
                                }
                                .testTag("backend_provider_chip_$routerId")
                        ) {
                            Text(
                                text = when {
                                    openCircuit -> "$display • OFF"
                                    configured && enabled -> if (selected) "✓ $display" else display
                                    else -> "$display • —"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    selected -> NeonCyan
                                    openCircuit -> NeonCoral
                                    ok -> NeonMint
                                    else -> palette.textSecondary
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CapabilityRow(
    label: String,
    ready: Boolean,
    hint: String? = null
) {
    val palette = LocalNeonPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (ready) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (ready) NeonMint else NeonAmber,
            modifier = Modifier.size(16.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textPrimary,
                fontWeight = FontWeight.Medium
            )
            if (!hint.isNullOrBlank()) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary
                )
            }
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = if (ready) "Ready" else "Setup needed",
            style = MaterialTheme.typography.labelSmall,
            color = if (ready) NeonMint else NeonAmber,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun GoogleAccountSessionCard(
    authState: NeonAuthState,
    backendConnected: Boolean,
    onSignInStarted: () -> Unit,
    onSignInSuccess: (NeonAuthUser) -> Unit,
    onSignInCancelled: () -> Unit,
    onSignInError: (String) -> Unit,
    onRefreshSession: () -> Unit,
    onSignOut: () -> Unit,
    onFeedback: (String) -> Unit
) {
    val palette = LocalNeonPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(
            1.dp,
            if (authState is NeonAuthState.SignedIn && authState.hasBackendSession) NeonMint.copy(alpha = 0.55f)
            else palette.outline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("google_account_session_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Google Account & Verified Session",
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold
            )
            when (authState) {
                NeonAuthState.SignedOut -> {
                    Text(
                        text = "Sign in with Google to tie your 20/day Free Plan quota and Google Play Billing subscriptions to your verified identity.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Button(
                        onClick = {
                            onSignInStarted()
                            scope.launch {
                                val res = performInteractiveGoogleSignIn(context)
                                res.onSuccess { user ->
                                    if (user == null) {
                                        onSignInCancelled()
                                    } else {
                                        onSignInSuccess(user)
                                        onFeedback("Signed in as ${user.email ?: user.uid}")
                                    }
                                }.onFailure { err ->
                                    val msg = err.localizedMessage ?: "Google Sign-In failed."
                                    onSignInError(msg)
                                    onFeedback(msg)
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("google_sign_in_button")
                    ) {
                        Text("Sign in with Google", fontWeight = FontWeight.Bold)
                    }
                }

                NeonAuthState.SigningIn -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Text("Signing in with Google…", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    }
                }

                is NeonAuthState.Error -> {
                    Text(
                        text = authState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonCoral
                    )
                    Button(
                        onClick = {
                            onSignInStarted()
                            scope.launch {
                                val res = performInteractiveGoogleSignIn(context)
                                res.onSuccess { user ->
                                    if (user == null) onSignInCancelled()
                                    else onSignInSuccess(user)
                                }.onFailure { err ->
                                    onSignInError(err.localizedMessage ?: "Google Sign-In failed.")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("google_sign_in_retry_button")
                    ) {
                        Text("Retry Google Sign-In", fontWeight = FontWeight.Bold)
                    }
                }

                is NeonAuthState.SignedIn -> {
                    Text(
                        text = authState.user.displayName ?: authState.user.email ?: authState.user.uid,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = authState.backendMessage ?: if (authState.hasBackendSession) "Verified backend session active." else "Connect backend to exchange session token.",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (authState.hasBackendSession) NeonMint else NeonAmber
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (backendConnected) {
                            OutlinedButton(
                                onClick = onRefreshSession,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("refresh_backend_session_button")
                            ) {
                                Text(if (authState.hasBackendSession) "Refresh Session" else "Activate Session")
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                onSignOut()
                                onFeedback("Signed out & revoked backend session")
                            },
                            border = BorderStroke(1.dp, NeonCoral),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("google_sign_out_button")
                        ) {
                            Text("Sign out", color = NeonCoral)
                        }
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
