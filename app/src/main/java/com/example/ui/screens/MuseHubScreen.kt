package com.example.ui.screens

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.ai.ExternalAiHandoff
import com.example.model.MuseActionState
import com.example.model.MuseApprovalStatus
import com.example.model.MuseSection
import com.example.model.MuseSubscriptionStatus
import com.example.model.SavedCard
import com.example.model.StudioTab
import com.example.quota.NeonQuotaState
import com.example.ui.MuseViewModel
import com.example.ui.components.MuseAiLogoBadge
import com.example.ui.components.MuseApprovalsSection
import com.example.ui.components.MuseConnectSection
import com.example.ui.components.MuseCreateSection
import com.example.ui.components.MuseEmailsSection
import com.example.ui.components.MuseFlightsSection
import com.example.ui.components.MuseGoalsSection
import com.example.ui.components.MuseHomeSection
import com.example.ui.components.MuseIdeasSection
import com.example.ui.components.MuseLibrarySection
import com.example.ui.components.MuseMemorySection
import com.example.ui.components.MuseRoutinesSection
import com.example.ui.components.MuseSentinelSection
import com.example.ui.components.MuseSpacesSection
import com.example.ui.components.MuseSubscriptionsSection
import com.example.ui.components.MuseThreadsSection
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import java.util.Locale

val LocalOpenMuseHub = compositionLocalOf<(() -> Unit)?> { null }

@Composable
fun MuseHubScreen(
    onClose: () -> Unit,
    onOpenTab: (StudioTab) -> Unit = {},
    savedCards: List<SavedCard> = emptyList(),
    selectedCardId: String? = null,
    onSelectCard: (String) -> Unit = {},
    onAddCard: (String, String, String, String) -> Boolean = { _, _, _, _ -> false },
    modifier: Modifier = Modifier,
    museViewModel: MuseViewModel = viewModel(),
    quotaState: NeonQuotaState? = null,
    onAuthorizeMuseRequest: (suspend (requestId: String) -> String?)? = null,
    onReleaseMuseRequest: (suspend (requestId: String) -> Unit)? = null
) {
    val context = LocalContext.current
    val openInAppWeb = LocalOpenInAppWeb.current

    val selectedSection by museViewModel.selectedSection.collectAsStateWithLifecycle()
    val goals by museViewModel.goals.collectAsStateWithLifecycle()
    val approvals by museViewModel.approvals.collectAsStateWithLifecycle()
    val memories by museViewModel.memories.collectAsStateWithLifecycle()
    val spaces by museViewModel.spaces.collectAsStateWithLifecycle()
    val storyboards by museViewModel.storyboards.collectAsStateWithLifecycle()
    val ideas by museViewModel.ideas.collectAsStateWithLifecycle()
    val threads by museViewModel.threads.collectAsStateWithLifecycle()
    val activeThreadId by museViewModel.activeThreadId.collectAsStateWithLifecycle()
    val heartbeats by museViewModel.heartbeats.collectAsStateWithLifecycle()
    val sentinelPolicy by museViewModel.sentinelPolicy.collectAsStateWithLifecycle()
    val auditLog by museViewModel.auditLog.collectAsStateWithLifecycle()
    val triagedEmails by museViewModel.triagedEmails.collectAsStateWithLifecycle()
    val subscriptions by museViewModel.subscriptions.collectAsStateWithLifecycle()
    val latestSubAudit by museViewModel.latestSubAudit.collectAsStateWithLifecycle()
    val actionState by museViewModel.actionState.collectAsStateWithLifecycle()

    val pendingCount = approvals.count { it.status == MuseApprovalStatus.PENDING }
    val isBusy = actionState is MuseActionState.Running

    // Zero-extra-permission Voice Mode (Speech-to-Text intent + local TextToSpeech)
    var speechCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var isSpeaking by remember { mutableStateOf(false) }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }

    DisposableEffect(context) {
        val instance = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsEngine?.language = Locale.getDefault()
            }
        }
        ttsEngine = instance
        onDispose {
            instance.stop()
            instance.shutdown()
            ttsEngine = null
            isSpeaking = false
        }
    }

    val speakOut: (String) -> Unit = remember(ttsEngine) {
        { text ->
            val engine = ttsEngine
            if (engine != null && text.isNotBlank()) {
                engine.speak(text.take(800), TextToSpeech.QUEUE_FLUSH, null, "muse_tts")
                isSpeaking = true
            }
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                speechCallback?.invoke(spoken)
            }
        }
        speechCallback = null
    }

    val startVoiceCapture: ((String) -> Unit) -> Unit = { onResult ->
        speechCallback = onResult
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Muse Agent…")
        }
        try {
            speechLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            speechCallback = null
            Toast.makeText(context, "Voice dictation is unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(context, onAuthorizeMuseRequest, onReleaseMuseRequest) {
        museViewModel.attachContext(context)
        if (onAuthorizeMuseRequest != null && onReleaseMuseRequest != null) {
            museViewModel.attachQuotaHooks(onAuthorizeMuseRequest, onReleaseMuseRequest)
        }
        museViewModel.refreshFromStore()
    }

    val returnToHomeOrClose = {
        if (selectedSection != MuseSection.HOME) {
            museViewModel.selectSection(MuseSection.HOME)
        } else {
            onClose()
        }
    }

    BackHandler(onBack = returnToHomeOrClose)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("muse_hub_screen")
    ) {
        // Header bar
        Surface(
            color = CyberSurface,
            border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = returnToHomeOrClose,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("muse_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = if (selectedSection != MuseSection.HOME) {
                            "Back to Muse Home"
                        } else {
                            "Back to Neon AI"
                        },
                        tint = NeonCyan
                    )
                }

                MuseAiLogoBadge(size = 32.dp)

                Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        text = "Muse Agent Hub",
                        style = MaterialTheme.typography.titleMedium,
                        color = StarlightWhite,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Ideas • Side Chats • Sentinel • Voice",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonMagenta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (quotaState != null && quotaState.tier.freeRequestLimit != null && quotaState.dailyLimit != null) {
                    val left = (quotaState.remainingToday ?: 0).coerceAtLeast(0)
                    val accent = if (left == 0) NeonCoral else NeonAmber
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = accent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                        modifier = Modifier.testTag("muse_quota_pill")
                    ) {
                        Text(
                            text = "$left/${quotaState.dailyLimit}",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                if (isSpeaking) {
                    IconButton(
                        onClick = {
                            ttsEngine?.stop()
                            isSpeaking = false
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("muse_stop_speech_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.StopCircle,
                            contentDescription = "Stop reading aloud",
                            tint = NeonMint
                        )
                    }
                } else {
                    IconButton(
                        onClick = {
                            startVoiceCapture { spoken ->
                                museViewModel.dispatchSmartCommand(
                                    spoken,
                                    onOpenCardsWallet = {
                                        onClose()
                                        onOpenTab(StudioTab.CARDS)
                                    }
                                )
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("muse_voice_goal_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Mic,
                            contentDescription = "Speak a command for Muse",
                            tint = NeonMagenta
                        )
                    }
                }

                TextButton(
                    onClick = {
                        ExternalAiHandoff.openMuseAiInApp(
                            context = context,
                            webViewFallback = openInAppWeb
                        )
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("muse_open_web_button")
                ) {
                    Text("muse.ai", color = NeonCyan, style = MaterialTheme.typography.labelMedium)
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Open muse.ai",
                        tint = NeonCyan,
                        modifier = Modifier.padding(start = 3.dp).size(14.dp)
                    )
                }
            }
        }

        // Section selector bar
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(MuseSection.entries) { section ->
                val isSelected = section == selectedSection
                val label = if (section == MuseSection.APPROVALS && pendingCount > 0) {
                    "${section.label} ($pendingCount)"
                } else {
                    section.label
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { museViewModel.selectSection(section) },
                    label = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = CyberSurface,
                        labelColor = MistSlate,
                        selectedContainerColor = if (section == MuseSection.APPROVALS && pendingCount > 0) {
                            NeonAmber.copy(alpha = 0.2f)
                        } else {
                            NeonMagenta.copy(alpha = 0.2f)
                        },
                        selectedLabelColor = if (section == MuseSection.APPROVALS && pendingCount > 0) {
                            NeonAmber
                        } else {
                            NeonMagenta
                        }
                    ),
                    modifier = Modifier.testTag("muse_section_${section.name.lowercase()}")
                )
            }
        }

        // Live progress / error banner
        when (val state = actionState) {
            is MuseActionState.Running -> {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    LinearProgressIndicator(
                        color = NeonCyan,
                        trackColor = CyberSurface,
                        modifier = Modifier.fillMaxWidth().height(3.dp)
                    )
                    Text(
                        text = state.statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            is MuseActionState.Error -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeonCoral.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = StarlightWhite,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = museViewModel::clearError) {
                            Text("Dismiss", color = NeonCoral)
                        }
                    }
                }
            }

            MuseActionState.Idle -> Unit
        }

        // Active section body
        when (selectedSection) {
            MuseSection.HOME -> MuseHomeSection(
                goals = goals,
                approvals = approvals,
                subscriptions = subscriptions,
                memoriesCount = memories.count { it.isActive },
                sentinelActive = sentinelPolicy.maskSensitiveData || sentinelPolicy.requireApprovalForSensitive,
                isBusy = isBusy,
                onSelectSection = museViewModel::selectSection,
                onDispatchCommand = { command ->
                    museViewModel.dispatchSmartCommand(
                        command,
                        onOpenCardsWallet = {
                            onClose()
                            onOpenTab(StudioTab.CARDS)
                        }
                    )
                },
                onUpdateApprovalStatus = museViewModel::updateApprovalStatus,
                onVoiceInput = startVoiceCapture,
                onOpenCardsWallet = {
                    onClose()
                    onOpenTab(StudioTab.CARDS)
                },
                onRecordAudit = museViewModel::recordAudit,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.GOALS -> MuseGoalsSection(
                goals = goals,
                isBusy = isBusy,
                onPlanGoal = museViewModel::planGoal,
                onToggleStep = museViewModel::toggleGoalStep,
                onDeleteGoal = museViewModel::deleteGoal,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.EMAILS -> MuseEmailsSection(
                emails = triagedEmails,
                isBusy = isBusy,
                onTriageEmail = museViewModel::triageEmail,
                onQueueReply = museViewModel::queueEmailReplyApproval,
                onAddDetectedSubscription = museViewModel::addSubscriptionFromEmail,
                onDeleteEmail = museViewModel::deleteTriagedEmail,
                onRecordAudit = museViewModel::recordAudit,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.SUBS -> MuseSubscriptionsSection(
                subscriptions = subscriptions,
                latestAudit = latestSubAudit,
                isBusy = isBusy,
                onAddSubscription = { name, amount, cycle, cat ->
                    museViewModel.addSubscription(name, amount, cycle, cat)
                },
                onRunAudit = museViewModel::runSubscriptionAudit,
                onQueueCancel = museViewModel::queueSubscriptionCancelApproval,
                onMarkCancelled = { id ->
                    museViewModel.updateSubscriptionStatus(id, MuseSubscriptionStatus.CANCELLED)
                },
                onDeleteSubscription = museViewModel::deleteSubscription,
                onOpenCardsWallet = {
                    onClose()
                    onOpenTab(StudioTab.CARDS)
                },
                onRecordAudit = museViewModel::recordAudit,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.FLIGHTS -> MuseFlightsSection(
                savedCards = savedCards,
                selectedCardId = selectedCardId,
                onSelectCard = onSelectCard,
                onAddCard = onAddCard,
                onOpenCardsWallet = {
                    onClose()
                    onOpenTab(StudioTab.CARDS)
                },
                onQueueFlightApproval = museViewModel::queueFlightApproval,
                onOpenShopFlights = {
                    onClose()
                    onOpenTab(StudioTab.SHOP)
                },
                onRecordAudit = museViewModel::recordAudit,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.IDEAS -> MuseIdeasSection(
                ideas = ideas,
                goalsCount = goals.size,
                memoriesCount = memories.count { it.isActive },
                isBusy = isBusy,
                onRefreshIdeas = museViewModel::refreshIdeas,
                onLaunchIdea = museViewModel::launchIdeaAsGoal,
                onDismissIdea = museViewModel::dismissIdea,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.APPROVALS -> MuseApprovalsSection(
                approvals = approvals,
                onUpdateStatus = museViewModel::updateApprovalStatus,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.THREADS -> MuseThreadsSection(
                threads = threads,
                activeThreadId = activeThreadId,
                goals = goals,
                isBusy = isBusy,
                onCreateThread = museViewModel::createThread,
                onSelectThread = museViewModel::selectThread,
                onSendMessage = museViewModel::sendThreadMessage,
                onDeleteThread = museViewModel::deleteThread,
                onVoiceInput = startVoiceCapture,
                onSpeakText = speakOut,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.SPACES -> MuseSpacesSection(
                spaces = spaces,
                isBusy = isBusy,
                onGenerateSpace = museViewModel::generateSpace,
                onToggleItem = museViewModel::toggleSpaceItem,
                onAdjustCounter = museViewModel::adjustSpaceCounter,
                onAddItem = museViewModel::addSpaceItem,
                onDeleteSpace = museViewModel::deleteSpace,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.ROUTINES -> MuseRoutinesSection(
                heartbeats = heartbeats,
                isBusy = isBusy,
                onAddHeartbeat = museViewModel::addHeartbeat,
                onToggleHeartbeat = museViewModel::toggleHeartbeat,
                onRunNow = museViewModel::runHeartbeatNow,
                onDeleteHeartbeat = museViewModel::deleteHeartbeat,
                onSpeakText = speakOut,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.MEMORY -> MuseMemorySection(
                memories = memories,
                onAddMemory = museViewModel::addMemory,
                onToggleMemory = museViewModel::toggleMemory,
                onDeleteMemory = museViewModel::deleteMemory,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.CREATE -> MuseCreateSection(
                storyboards = storyboards,
                isBusy = isBusy,
                onGenerateStoryboard = museViewModel::generateStoryboard,
                onDeleteStoryboard = museViewModel::deleteStoryboard,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.LIBRARY -> MuseLibrarySection(
                goals = goals,
                spaces = spaces,
                storyboards = storyboards,
                threads = threads,
                onRecordAudit = museViewModel::recordAudit,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.SENTINEL -> MuseSentinelSection(
                policy = sentinelPolicy,
                auditLog = auditLog,
                onUpdatePolicy = museViewModel::updateSentinelPolicy,
                onClearAuditLog = museViewModel::clearAuditLog,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )

            MuseSection.CONNECT -> MuseConnectSection(
                onRecordAudit = museViewModel::recordAudit,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
    }
}
