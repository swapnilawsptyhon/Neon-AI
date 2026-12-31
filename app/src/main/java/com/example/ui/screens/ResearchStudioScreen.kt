package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.research.NeonResearchClient
import com.example.research.ResearchMode
import com.example.research.ResearchSource
import com.example.research.ResearchStreamEvent
import com.example.research.ResearchTurn
import com.example.research.ResearchVertical
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

private val RESEARCH_STARTERS = listOf(
    "Compare Kotlin Coroutines vs Java Virtual Threads for backend services",
    "Latest peer-reviewed findings on sleep duration and cognitive recovery",
    "How does Server-Sent Events compare to WebSockets for AI streaming?"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResearchStudioScreen(
    researchClient: NeonResearchClient,
    onClose: () -> Unit,
    onOpenBackendSettings: () -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var queryInput by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf(ResearchMode.LIVE) }
    var selectedVertical by remember { mutableStateOf(ResearchVertical.GENERAL) }
    var consensusEnabled by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    val turns = remember { mutableStateListOf<ResearchTurn>() }

    DisposableEffect(Unit) {
        onDispose { activeJob?.cancel() }
    }

    fun openSafeUrl(url: String) {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        if (uri.scheme != "https" && uri.scheme != "http") return
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    fun launchResearch(promptText: String) {
        val clean = promptText.trim()
        if (clean.isEmpty()) return
        activeJob?.cancel()
        val turnId = "rt_${UUID.randomUUID().toString().take(10)}"
        val historyPairs = turns.flatMap { t ->
            buildList {
                add("user" to t.question)
                if (t.answer.isNotBlank()) add("model" to t.answer.take(1_000))
            }
        }
        val initialTurn = ResearchTurn(
            id = turnId,
            question = clean,
            mode = selectedMode,
            vertical = selectedVertical,
            currentStage = "understanding",
            currentDetail = "Starting research pipeline…",
            isStreaming = true
        )
        turns.add(initialTurn)
        queryInput = ""

        activeJob = scope.launch {
            researchClient.streamResearch(
                question = clean,
                mode = selectedMode,
                vertical = selectedVertical,
                consensus = consensusEnabled,
                history = historyPairs
            ) { event ->
                val idx = turns.indexOfFirst { it.id == turnId }
                if (idx < 0) return@streamResearch
                val cur = turns[idx]
                when (event) {
                    is ResearchStreamEvent.Stage -> {
                        turns[idx] = cur.copy(
                            currentStage = event.event.stage,
                            currentDetail = event.event.detail,
                            stageHistory = cur.stageHistory + event.event
                        )
                    }
                    is ResearchStreamEvent.Sources -> {
                        turns[idx] = cur.copy(
                            sources = event.sources,
                            plannedQueries = event.plannedQueries
                        )
                    }
                    is ResearchStreamEvent.Delta -> {
                        turns[idx] = cur.copy(answer = cur.answer + event.text)
                    }
                    is ResearchStreamEvent.Consensus -> {
                        turns[idx] = cur.copy(consensus = event.consensus)
                    }
                    is ResearchStreamEvent.Completed -> {
                        turns[idx] = cur.copy(
                            answer = event.answer.ifBlank { cur.answer },
                            sources = event.sources.ifEmpty { cur.sources },
                            plannedQueries = event.plannedQueries.ifEmpty { cur.plannedQueries },
                            citations = event.citations,
                            consensus = event.consensus ?: cur.consensus,
                            providerName = event.providerName,
                            model = event.model,
                            latencyMs = event.latencyMs,
                            zeroCostNotice = event.zeroCostNotice,
                            currentStage = "completed",
                            isStreaming = false
                        )
                    }
                    is ResearchStreamEvent.Failed -> {
                        turns[idx] = cur.copy(
                            errorMessage = event.message,
                            isStreaming = false
                        )
                    }
                }
            }
        }
    }

    fun stopActiveGeneration() {
        activeJob?.cancel()
        activeJob = null
        val lastIdx = turns.indexOfLast { it.isStreaming }
        if (lastIdx >= 0) {
            turns[lastIdx] = turns[lastIdx].copy(
                isStreaming = false,
                currentDetail = "Generation stopped by user."
            )
        }
    }

    BackHandler(onBack = onClose)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 880.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("research_close_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = palette.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Neon Research 2.0",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Evidence-grounded live search • \$0 free-tier default",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonMint
                    )
                }
                if (turns.any { it.isStreaming }) {
                    IconButton(
                        onClick = ::stopActiveGeneration,
                        modifier = Modifier.testTag("research_stop_button")
                    ) {
                        Icon(Icons.Outlined.StopCircle, contentDescription = "Stop generation", tint = NeonCoral)
                    }
                }
            }

            // Mode & Consensus Bar
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(ResearchMode.entries, key = { it.apiValue }) { mode ->
                    val active = selectedMode == mode
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (active) NeonCyan.copy(alpha = 0.18f) else palette.surfaceElevated,
                        border = BorderStroke(1.dp, if (active) NeonCyan else palette.outline),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { selectedMode = mode }
                            .testTag("research_mode_${mode.apiValue}")
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) NeonCyan else palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 6.dp)
                    ) {
                        Text("Consensus", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                        Spacer(Modifier.width(4.dp))
                        Switch(
                            checked = consensusEnabled,
                            onCheckedChange = { consensusEnabled = it },
                            modifier = Modifier.testTag("research_consensus_toggle")
                        )
                    }
                }
            }

            // Verticals
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(ResearchVertical.entries, key = { it.apiValue }) { vertical ->
                    val active = selectedVertical == vertical
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) NeonMagenta.copy(alpha = 0.18f) else palette.background,
                        border = BorderStroke(1.dp, if (active) NeonMagenta else palette.outline),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { selectedVertical = vertical }
                            .testTag("research_vertical_${vertical.apiValue}")
                    ) {
                        Text(
                            text = vertical.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) NeonMagenta else palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Main Research Stream Area
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (!researchClient.isReady) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = NeonAmber.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Backend Required for Live Web Research",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = NeonAmber,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Connect your Neon AI HTTPS backend in Controls → Backend to run zero-cost Wikipedia/OpenAlex/arXiv/HN search and real-time SSE synthesis.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textPrimary
                                )
                                OutlinedButton(
                                    onClick = onOpenBackendSettings,
                                    modifier = Modifier.testTag("research_open_backend_button")
                                ) {
                                    Text("Open Backend Settings")
                                }
                            }
                        }
                    }
                }

                if (turns.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(1.dp, palette.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Outlined.TravelExplore, null, tint = NeonCyan)
                                    Text(
                                        text = "4-Stage Evidence-Grounded Research",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    text = "Every query runs Intent Rewriting → Live \$0 Search (Wikipedia, OpenAlex, arXiv, Hacker News, plus optional free Brave/Tavily/Exa/SearXNG) → SSRF-safe Ranking → Real-Time Streamed Synthesis with validated [n] citations.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                                RESEARCH_STARTERS.forEach { starter ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = palette.background,
                                        border = BorderStroke(1.dp, palette.outline),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .clickable { launchResearch(starter) }
                                    ) {
                                        Text(
                                            text = starter,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = NeonCyan,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                items(turns, key = { it.id }) { turn ->
                    ResearchTurnCard(
                        turn = turn,
                        onOpenSource = ::openSafeUrl,
                        onCopy = {
                            clipboard.setText(AnnotatedString(turn.answer))
                            onFeedback("Copied research report")
                        },
                        onShare = {
                            val shareText = buildString {
                                appendLine("Neon Research 2.0 — ${turn.question}")
                                appendLine()
                                appendLine(turn.answer)
                                if (turn.sources.isNotEmpty()) {
                                    appendLine()
                                    appendLine("Sources:")
                                    turn.sources.forEach { s -> appendLine("[${s.id}] ${s.title} — ${s.url}") }
                                }
                            }
                            runCatching {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Share Research Report"))
                            }
                        },
                        onRegenerate = { launchResearch(turn.question) }
                    )
                }
            }

            // Bottom Input Bar
            Surface(
                color = palette.surface,
                border = BorderStroke(1.dp, palette.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = queryInput,
                        onValueChange = { queryInput = it.take(2_000) },
                        placeholder = {
                            Text(if (turns.isEmpty()) "Ask anything to research…" else "Ask a follow-up question…")
                        },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("research_query_input")
                    )
                    Button(
                        onClick = { launchResearch(queryInput) },
                        enabled = queryInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = Color.Black),
                        contentPadding = PaddingValues(12.dp),
                        modifier = Modifier.testTag("research_send_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Start research")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResearchTurnCard(
    turn: ResearchTurn,
    onOpenSource: (String) -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRegenerate: () -> Unit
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = turn.question,
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold
            )

            // Progress bar while active
            if (turn.isStreaming) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan)
            }
            if (turn.currentDetail.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = if (turn.currentStage == "completed") Icons.Outlined.CheckCircle else Icons.Outlined.Public,
                        contentDescription = null,
                        tint = if (turn.currentStage == "completed") NeonMint else NeonCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "${turn.currentStage.uppercase()}: ${turn.currentDetail}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                }
            }

            // Sources Horizontal Row
            if (turn.sources.isNotEmpty()) {
                Text("Sources (${turn.sources.size})", style = MaterialTheme.typography.labelMedium, color = NeonCyan, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(turn.sources, key = { "${turn.id}_s_${it.id}" }) { src ->
                        SourceCard(source = src, onClick = { onOpenSource(src.url) })
                    }
                }
            }

            // Error display
            turn.errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NeonCoral.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.WarningAmber, null, tint = NeonCoral, modifier = Modifier.size(18.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = NeonCoral)
                    }
                }
            }

            // Answer text
            if (turn.answer.isNotBlank()) {
                Text(
                    text = turn.answer,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary
                )
            }

            // Clickable Citation Chips
            if (turn.citations != null && turn.sources.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (turn.citations.allValid) Icons.Outlined.VerifiedUser else Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = if (turn.citations.allValid) NeonMint else NeonAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = turn.citations.unsupportedClaimWarning
                            ?: "Citations verified (${turn.citations.referencedCount}/${turn.citations.totalSources} sources cited)",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (turn.citations.allValid) NeonMint else NeonAmber
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    turn.sources.forEach { src ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = palette.background,
                            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { onOpenSource(src.url) }
                        ) {
                            Text(
                                text = "[${src.id}] ${src.domain}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // Optional Consensus summary
            turn.consensus?.let { cons ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeonMagenta.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.FactCheck, null, tint = NeonMagenta, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (cons.enabled) "Consensus Check (${cons.comparedProvider})" else "Consensus Note",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeonMagenta,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = cons.summary.ifBlank { cons.error ?: cons.note.orEmpty() },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary
                        )
                        if (cons.disclaimer.isNotBlank()) {
                            Text(cons.disclaimer, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                        }
                    }
                }
            }

            // Actions row
            if (!turn.isStreaming && turn.answer.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = listOfNotNull(
                            turn.providerName.takeIf { it.isNotBlank() },
                            if (turn.latencyMs > 0) "${turn.latencyMs}ms" else null,
                            "\$0 default"
                        ).joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                    Row {
                        IconButton(onClick = onCopy, modifier = Modifier.testTag("research_copy_${turn.id}")) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy report", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onShare, modifier = Modifier.testTag("research_share_${turn.id}")) {
                            Icon(Icons.Outlined.Share, contentDescription = "Share report", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onRegenerate, modifier = Modifier.testTag("research_regen_${turn.id}")) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Regenerate", tint = NeonCyan, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceCard(source: ResearchSource, onClick: () -> Unit) {
    val palette = LocalNeonPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.background,
        border = BorderStroke(1.dp, palette.outline),
        modifier = Modifier
            .width(195.dp)
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "[${source.id}] ${source.reliabilityLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (source.reliabilityTier == "high") NeonMint else NeonCyan,
                    fontWeight = FontWeight.Bold
                )
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = palette.textSecondary, modifier = Modifier.size(13.dp))
            }
            Text(
                text = source.title,
                style = MaterialTheme.typography.labelMedium,
                color = palette.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = listOfNotNull(source.domain, source.publishedAt.takeIf { it.isNotBlank() }).joinToString(" • "),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
