package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.ai.AiCouncilUiState
import com.example.ai.AttachedDocument
import com.example.ai.DocumentAttachmentReader
import com.example.model.ChatMessage
import com.example.model.ChatStreamState
import com.example.model.NeonMembershipTier
import com.example.model.NeonPersona
import com.example.model.StarterPrompt
import com.example.agent.AgentRun
import com.example.net.BackendAiRouterStatus
import com.example.quota.NeonQuotaState
import com.example.ui.components.AiCouncilPanel
import com.example.ui.components.ExternalAiHandoffRow
import com.example.ui.components.MetaAiOrb
import com.example.ui.components.NeonAccessQuotaBanner
import com.example.ui.components.NeonAgentProgressCard
import com.example.ui.components.NeonConnectingCard
import com.example.ui.components.NeonErrorBanner
import com.example.ui.components.NeonMessageBubble
import com.example.ui.components.NeonStreamingBubble
import com.example.ui.components.StudioModelLineupCard
import com.example.ui.NeonVoiceController
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberSurfaceHigh
import com.example.ui.theme.MetaBlueBright
import com.example.ui.theme.MetaBlueDeep
import com.example.ui.theme.MetaVioletGlow
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet

@Composable
fun ChatStudioScreen(
    messages: List<ChatMessage>,
    streamState: ChatStreamState,
    selectedPersona: NeonPersona,
    starterPrompts: List<StarterPrompt>,
    attachedImageUri: Uri?,
    attachedBitmap: Bitmap?,
    membershipTier: NeonMembershipTier,
    freePromptsUsed: Int,
    onSelectPersona: (NeonPersona) -> Unit,
    onLaunchStarter: (StarterPrompt) -> Unit,
    onAttachImage: (Uri?) -> Unit,
    onClearImage: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onRetry: () -> Unit,
    onCopied: () -> Unit,
    onUpgradeClick: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundExecutionEnabled: Boolean = true,
    onOpenEngine: () -> Unit = {},
    aiCouncilState: AiCouncilUiState = AiCouncilUiState.Idle,
    onAskAllCouncil: (String) -> Unit = {},
    onDismissAiCouncil: () -> Unit = {},
    speakingMessageId: String? = null,
    onToggleSpeakMessage: (String, String) -> Unit = { _, _ -> },
    onVoiceError: (String) -> Unit = {},
    onOpenFootballKingdom: () -> Unit = {},
    onOpenControlsHub: () -> Unit = {},
    activeAgentRun: AgentRun? = null,
    enabledMemoryCount: Int = 0,
    onStartAgentTask: (String) -> Unit = {},
    onApproveAgentStep: (String) -> Unit = {},
    onSkipAgentStep: (String) -> Unit = {},
    onRetryAgentStep: (String) -> Unit = {},
    onDismissAgentRun: () -> Unit = {},
    onSubmitAgentFlightRoute: (stepId: String, origin: String, dest: String, dateIso: String, returnDate: String, adults: String) -> String? = { _, _, _, _, _, _ -> null },
    attachedDocument: AttachedDocument? = null,
    onAttachDocument: (Uri?) -> Unit = {},
    onClearDocument: () -> Unit = {},
    quotaState: NeonQuotaState? = null,
    backendAiRouterStatus: BackendAiRouterStatus? = null
) {
    val palette = LocalNeonPalette.current
    var draftPrompt by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val context = LocalContext.current

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onAttachImage(uri)
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onAttachDocument(uri)
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                draftPrompt = if (draftPrompt.isBlank()) spoken else "$draftPrompt $spoken"
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching {
                speechLauncher.launch(NeonVoiceController.buildSpeechInputIntent())
            }.onFailure {
                onVoiceError("Voice input is unavailable on this device.")
            }
        } else {
            onVoiceError("Microphone permission is needed for voice input.")
        }
    }

    val isBusy = streamState is ChatStreamState.Connecting || streamState is ChatStreamState.Streaming
    val scope = rememberCoroutineScope()
    val hasStreamCard = streamState !is ChatStreamState.Idle
    val hasCouncilCard = aiCouncilState !is AiCouncilUiState.Idle
    val targetBottomIndex = (messages.size + (if (hasCouncilCard) 1 else 0) + (if (hasStreamCard) 1 else 0)).coerceAtLeast(0)
    val isNearBottom by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            layoutInfo.totalItemsCount == 0 || lastVisible >= layoutInfo.totalItemsCount - 2
        }
    }
    val streamStageKey = when (streamState) {
        is ChatStreamState.Connecting -> "connecting_${streamState.targetEngine.name}_${streamState.pipelineStage.name}_${streamState.statusMessage.orEmpty()}"
        is ChatStreamState.Streaming -> "streaming_${streamState.partialText.length / 120}"
        is ChatStreamState.Error -> "error_${streamState.message}"
        ChatStreamState.Idle -> "idle"
    }
    val councilStageKey = when (aiCouncilState) {
        AiCouncilUiState.Idle -> "idle"
        is AiCouncilUiState.Researching -> "researching_${aiCouncilState.prompt}"
        is AiCouncilUiState.Completed -> "completed_${aiCouncilState.result.completedCount}"
        is AiCouncilUiState.NotConfigured -> "not_configured"
        is AiCouncilUiState.Error -> "error"
    }

    LaunchedEffect(messages.size, streamStageKey) {
        if ((messages.isNotEmpty() || hasStreamCard) && isNearBottom) {
            listState.scrollToItem(targetBottomIndex)
        }
    }

    LaunchedEffect(councilStageKey) {
        if (hasCouncilCard) {
            listState.animateScrollToItem(messages.size.coerceAtLeast(0))
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
        ) {
            // Persona quick bar
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (enabledMemoryCount > 0) {
                    item(key = "memory_active_pill") {
                        FilterChip(
                            selected = true,
                            onClick = onOpenControlsHub,
                            shape = RoundedCornerShape(50),
                            label = {
                                Text(
                                    text = "Memory ($enabledMemoryCount)",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accentPurple.copy(alpha = 0.2f),
                                selectedLabelColor = palette.accentPurple
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = true,
                                borderColor = palette.outline,
                                selectedBorderColor = palette.accentPurple.copy(alpha = 0.65f)
                            ),
                            modifier = Modifier.testTag("memory_status_chip")
                        )
                    }
                }
                items(NeonPersona.entries, key = { it.id }) { persona ->
                    val isSelected = persona == selectedPersona
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectPersona(persona) },
                        shape = RoundedCornerShape(50),
                        label = {
                            Text(
                                text = persona.title,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = palette.surfaceElevated,
                            labelColor = palette.textSecondary,
                            selectedContainerColor = palette.accentBlue.copy(alpha = 0.18f),
                            selectedLabelColor = palette.textPrimary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = palette.outline,
                            selectedBorderColor = palette.accentBlue.copy(alpha = 0.65f)
                        ),
                        modifier = Modifier.testTag("persona_chip_${persona.id}")
                    )
                }
            }

            if (activeAgentRun != null) {
                NeonAgentProgressCard(
                    run = activeAgentRun,
                    onApproveStep = onApproveAgentStep,
                    onSkipStep = onSkipAgentStep,
                    onRetryStep = onRetryAgentStep,
                    onDismiss = onDismissAgentRun,
                    onSubmitFlightRoute = onSubmitAgentFlightRoute,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            if (messages.isEmpty() && streamState is ChatStreamState.Idle && aiCouncilState is AiCouncilUiState.Idle) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        NeonHeroBannerCard()
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color(0xFF1A1522),
                                border = BorderStroke(
                                    1.dp,
                                    Brush.linearGradient(listOf(Color(0xFFF2C14E), Color(0xFF9B5CFF)))
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(onClick = onOpenFootballKingdom)
                                    .testTag("home_football_kingdom_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WorkspacePremium,
                                        contentDescription = null,
                                        tint = Color(0xFFF2C14E),
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = "Football Kingdom",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color(0xFFFFDE7D),
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "XP, drills, quiz & AI coach",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFA8A0BC)
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = palette.surfaceElevated,
                                border = BorderStroke(
                                    1.dp,
                                    Brush.linearGradient(listOf(palette.accentBlue, palette.accentPurple))
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(onClick = onOpenControlsHub)
                                    .testTag("home_controls_planner_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CalendarMonth,
                                        contentDescription = null,
                                        tint = palette.accentBlue,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = "Planner & Privacy",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Reminders, memory & personas",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary
                                    )
                                }
                            }
                        }
                    }
                    if (membershipTier == NeonMembershipTier.FREE) {
                        item {
                            NeonAccessQuotaBanner(
                                membershipTier = membershipTier,
                                freePromptsUsed = freePromptsUsed,
                                onUpgradeClick = onUpgradeClick,
                                quotaState = quotaState
                            )
                        }
                    }
                    item {
                        Text(
                            text = "Try asking",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                        )
                    }
                    itemsIndexed(
                        items = starterPrompts,
                        key = { _, starter -> "starter_${starter.title}" },
                        contentType = { _, _ -> "starter" }
                    ) { index, starter ->
                        StarterPromptCard(
                            starter = starter,
                            onClick = { onLaunchStarter(starter) },
                            modifier = Modifier.testTag("starter_card_$index")
                        )
                    }
                    item {
                        StudioModelLineupCard(
                            onModelClick = onOpenEngine,
                            aiRouterStatus = backendAiRouterStatus
                        )
                    }
                    item { Spacer(modifier = Modifier.height(8.dp)) }
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(
                            items = messages,
                            key = { it.id },
                            contentType = { if (it.isUser) "user_msg" else "assistant_msg" }
                        ) { msg ->
                            NeonMessageBubble(
                                message = msg,
                                onCopied = onCopied,
                                onResearchWithAll = { text -> onAskAllCouncil(text) },
                                isSpeaking = speakingMessageId == msg.id,
                                onToggleSpeak = if (!msg.isUser) {
                                    { onToggleSpeakMessage(msg.id, msg.text) }
                                } else null
                            )
                        }

                        if (aiCouncilState !is AiCouncilUiState.Idle) {
                            item(key = "ai_council_panel_item", contentType = "ai_council") {
                                AiCouncilPanel(
                                    state = aiCouncilState,
                                    onDismiss = onDismissAiCouncil
                                )
                            }
                        }

                        when (streamState) {
                            is ChatStreamState.Connecting -> {
                                item(key = "connecting_card", contentType = "connecting") {
                                    NeonConnectingCard(
                                        targetEngine = streamState.targetEngine,
                                        pipelineStage = streamState.pipelineStage,
                                        statusMessage = streamState.statusMessage
                                    )
                                }
                            }

                            is ChatStreamState.Streaming -> {
                                item(key = "streaming_card", contentType = "streaming") {
                                    NeonStreamingBubble(
                                        partialText = streamState.partialText,
                                        activeEngine = streamState.activeEngine,
                                        fallbackTriggered = streamState.fallbackTriggered,
                                        fallbackReason = streamState.fallbackReason
                                    )
                                }
                            }

                            is ChatStreamState.Error -> {
                                item(key = "error_banner", contentType = "error") {
                                    NeonErrorBanner(
                                        message = streamState.message,
                                        canRetry = streamState.canRetry,
                                        onRetry = onRetry
                                    )
                                }
                            }

                            ChatStreamState.Idle -> Unit
                        }

                        item(key = "bottom_spacer") { Spacer(modifier = Modifier.height(6.dp)) }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isNearBottom && messages.isNotEmpty(),
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = 12.dp)
                    ) {
                        SmallFloatingActionButton(
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem(targetBottomIndex)
                                }
                            },
                            containerColor = CyberSurfaceElevated.copy(alpha = 0.95f),
                            contentColor = NeonCyan,
                            modifier = Modifier.testTag("jump_to_latest_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowDownward,
                                contentDescription = "Jump to latest message"
                            )
                        }
                    }
                }
            }

            val freeLimit = membershipTier.freeRequestLimit
            if (freeLimit != null && freePromptsUsed >= freeLimit && (messages.isNotEmpty() || streamState !is ChatStreamState.Idle)) {
                NeonAccessQuotaBanner(
                    membershipTier = membershipTier,
                    freePromptsUsed = freePromptsUsed,
                    onUpgradeClick = onUpgradeClick,
                    quotaState = quotaState,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            if (isBusy && backgroundExecutionEnabled) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeonCyan.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.background_safe_banner),
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            // Floating Meta AI-style glowing pill composer
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                shape = RoundedCornerShape(30.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(
                    width = if (draftPrompt.isNotBlank()) 1.5.dp else 1.dp,
                    brush = Brush.linearGradient(
                        if (draftPrompt.isNotBlank()) {
                            listOf(palette.accentBlue, palette.accentPurple)
                        } else {
                            listOf(palette.outline, palette.accentPurple.copy(alpha = 0.45f))
                        }
                    )
                )
            ) {
                Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                    AnimatedVisibility(visible = draftPrompt.trim().length >= 4) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = palette.accentPurple.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, palette.accentPurple.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .clickable {
                                            val goal = draftPrompt.trim()
                                            if (goal.isNotEmpty()) {
                                                draftPrompt = ""
                                                onStartAgentTask(goal)
                                            }
                                        }
                                        .testTag("run_agent_task_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.AutoAwesome,
                                            contentDescription = null,
                                            tint = palette.accentPurple,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "Run Agent Task",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.accentPurple,
                                            maxLines = 1
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = palette.accentBlue.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, palette.accentBlue.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .clickable {
                                            val topic = draftPrompt.trim()
                                            if (topic.isNotEmpty()) {
                                                draftPrompt = ""
                                                onAskAllCouncil(topic)
                                            }
                                        }
                                        .testTag("ask_all_5_composer_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.AutoAwesome,
                                            contentDescription = null,
                                            tint = palette.accentBlue,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "AI Council",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.accentBlue,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            ExternalAiHandoffRow(
                                text = draftPrompt,
                                labelPrefix = "Open draft on an official AI site:",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (attachedImageUri != null || attachedBitmap != null) {
                        Box(
                            modifier = Modifier
                                .padding(start = 8.dp, top = 6.dp, bottom = 6.dp)
                                .size(76.dp)
                        ) {
                            if (attachedBitmap != null) {
                                Image(
                                    bitmap = attachedBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.cd_attached_image),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(14.dp))
                                )
                            } else if (attachedImageUri != null) {
                                AsyncImage(
                                    model = attachedImageUri,
                                    contentDescription = stringResource(R.string.cd_attached_image),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(14.dp))
                                )
                            }
                            IconButton(
                                onClick = onClearImage,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .minimumInteractiveComponentSize()
                                    .testTag("remove_image_button")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(ObsidianVoid.copy(alpha = 0.85f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cd_remove_image),
                                        tint = StarlightWhite,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (attachedDocument != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.surfaceHigh,
                            border = BorderStroke(1.dp, palette.accentBlue.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("attached_document_chip")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Description,
                                    contentDescription = null,
                                    tint = palette.accentBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f, fill = false)) {
                                    Text(
                                        text = attachedDocument.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.textPrimary,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "${if (attachedDocument.isPdf) "PDF" else "Text"} • ${attachedDocument.readableSizeLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary
                                    )
                                }
                                IconButton(
                                    onClick = onClearDocument,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("remove_document_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove attached document",
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("attach_image_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddPhotoAlternate,
                                contentDescription = stringResource(R.string.attach_image),
                                tint = if (isBusy) MistSlate.copy(alpha = 0.4f) else NeonCyan
                            )
                        }

                        IconButton(
                            onClick = {
                                documentPickerLauncher.launch(DocumentAttachmentReader.SUPPORTED_PICKER_MIME_TYPES)
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("attach_document_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AttachFile,
                                contentDescription = "Attach PDF or text document",
                                tint = if (isBusy) MistSlate.copy(alpha = 0.4f) else palette.accentBlue
                            )
                        }

                        TextField(
                            value = draftPrompt,
                            onValueChange = { draftPrompt = it },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.prompt_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MistSlate.copy(alpha = 0.7f)
                                )
                            },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedTextColor = palette.textPrimary,
                                unfocusedTextColor = palette.textPrimary,
                                cursorColor = palette.accentBlue
                            ),
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (!isBusy && (draftPrompt.isNotBlank() || attachedBitmap != null || attachedDocument != null)) {
                                        val toSend = draftPrompt
                                        draftPrompt = ""
                                        onSendPrompt(toSend)
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_prompt_input")
                        )

                        IconButton(
                            onClick = {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    runCatching {
                                        speechLauncher.launch(NeonVoiceController.buildSpeechInputIntent())
                                    }.onFailure {
                                        onVoiceError("Voice input is unavailable on this device.")
                                    }
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("voice_input_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Mic,
                                contentDescription = "Speak to Neon AI",
                                tint = if (isBusy) palette.textSecondary.copy(alpha = 0.4f) else palette.accentPurple
                            )
                        }

                        val canSend = !isBusy && (draftPrompt.isNotBlank() || attachedBitmap != null || attachedDocument != null)
                        IconButton(
                            onClick = {
                                if (canSend) {
                                    val toSend = draftPrompt
                                    draftPrompt = ""
                                    onSendPrompt(toSend)
                                }
                            },
                            enabled = canSend,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("send_message_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(
                                        brush = if (canSend) {
                                            Brush.linearGradient(
                                                listOf(MetaBlueDeep, MetaBlueBright, MetaVioletGlow)
                                            )
                                        } else {
                                            Brush.linearGradient(listOf(CyberSurfaceHigh, CyberSurfaceHigh))
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = stringResource(R.string.send_message),
                                    tint = if (canSend) StarlightWhite else MistSlate.copy(alpha = 0.45f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NeonHeroBannerCard() {
    val palette = LocalNeonPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 20.dp, bottom = 10.dp, start = 12.dp, end = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MetaAiOrb(size = 80.dp, showGlow = true)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = stringResource(R.string.hero_headline),
                style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                color = palette.textPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.hero_description),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 320.dp)
            )
        }
    }
}

@Composable
private fun StarterPromptCard(
    starter: StarterPrompt,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = CyberSurfaceElevated,
        border = BorderStroke(0.75.dp, SubtleOutline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(NeonCyan.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = NeonCyan,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = starter.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = StarlightWhite,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = starter.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MistSlate
                )
            }
            Text(
                text = starter.persona.title,
                style = MaterialTheme.typography.labelSmall,
                color = NeonCyan
            )
        }
    }
}
