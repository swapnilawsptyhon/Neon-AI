package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.firebase.configureAppCheck
import com.example.model.StudioTab
import com.example.football.KingdomTab
import com.example.football.ui.FootballKingdomScreen
import com.example.ui.NeonViewModel
import com.example.ui.NeonVoiceController
import com.example.ui.components.NeonAuroraBackground
import com.example.ui.components.NeonTopHeader
import com.example.ui.screens.CardsWalletScreen
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import com.example.ui.screens.ChatStudioScreen
import com.example.ui.screens.EngineMonitorScreen
import com.example.ui.screens.ExternalAiWebScreen
import com.example.ui.screens.ExternalAiWebTarget
import com.example.ui.screens.LocalOpenInAppWeb
import com.example.ui.screens.LocalOpenMuseHub
import com.example.ui.screens.ControlsSection
import com.example.ui.screens.HealthTrackerScreen
import com.example.ui.screens.MuseHubScreen
import com.example.ui.screens.NeonControlsHubScreen
import com.example.ui.screens.NeonShopScreen
import com.example.ui.screens.PromptLabScreen
import com.example.ui.screens.ResearchStudioScreen
import com.example.ui.travel.NeonTravelScreen
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAiTheme
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.work.NeonNotificationHelper
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var requestedTabState by mutableStateOf<StudioTab?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)
        requestedTabState = extractRequestedTab(intent)

        // STEP 2: Enable edge-to-edge display and launch Neon AI Studio
        enableEdgeToEdge()
        setContent {
            val sharedVm: NeonViewModel = viewModel()
            val isDark by sharedVm.isDarkTheme.collectAsStateWithLifecycle()
            NeonAiTheme(darkTheme = isDark) {
                NeonAiApp(
                    viewModel = sharedVm,
                    requestedTabFromIntent = requestedTabState,
                    onConsumedIntentTab = { requestedTabState = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractRequestedTab(intent)?.let { requestedTabState = it }
    }

    private fun extractRequestedTab(intent: Intent?): StudioTab? {
        val raw = intent?.getStringExtra(NeonNotificationHelper.EXTRA_OPEN_TAB) ?: return null
        return runCatching { StudioTab.valueOf(raw) }.getOrNull()
    }
}

private data class NavDestination(
    val tab: StudioTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val studioDestinations = listOf(
    NavDestination(
        tab = StudioTab.STUDIO,
        labelRes = R.string.tab_chat,
        selectedIcon = Icons.Filled.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome,
        testTag = "nav_tab_studio"
    ),
    NavDestination(
        tab = StudioTab.SHOP,
        labelRes = R.string.tab_shop,
        selectedIcon = Icons.Filled.ShoppingBag,
        unselectedIcon = Icons.Outlined.ShoppingBag,
        testTag = "nav_tab_shop"
    ),
    NavDestination(
        tab = StudioTab.CARDS,
        labelRes = R.string.tab_cards,
        selectedIcon = Icons.Filled.CreditCard,
        unselectedIcon = Icons.Outlined.CreditCard,
        testTag = "nav_tab_cards"
    ),
    NavDestination(
        tab = StudioTab.LAB,
        labelRes = R.string.tab_lab,
        selectedIcon = Icons.Filled.Hub,
        unselectedIcon = Icons.Outlined.Hub,
        testTag = "nav_tab_lab"
    ),
    NavDestination(
        tab = StudioTab.ENGINE,
        labelRes = R.string.tab_engine,
        selectedIcon = Icons.Filled.Memory,
        unselectedIcon = Icons.Outlined.Memory,
        testTag = "nav_tab_engine"
    )
)

@Composable
fun NeonAiApp(
    viewModel: NeonViewModel = viewModel(),
    requestedTabFromIntent: StudioTab? = null,
    onConsumedIntentTab: () -> Unit = {}
) {
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val selectedPersona by viewModel.selectedPersona.collectAsStateWithLifecycle()
    val routingMode by viewModel.routingMode.collectAsStateWithLifecycle()
    val membershipTier by viewModel.membershipTier.collectAsStateWithLifecycle()
    val freePromptsUsed by viewModel.freePromptsUsed.collectAsStateWithLifecycle()
    val quotaState by viewModel.quotaState.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val streamState by viewModel.chatStreamState.collectAsStateWithLifecycle()
    val attachedImageUri by viewModel.attachedImageUri.collectAsStateWithLifecycle()
    val attachedBitmap by viewModel.attachedBitmap.collectAsStateWithLifecycle()
    val attachedDocument by viewModel.attachedDocument.collectAsStateWithLifecycle()
    val labPrompt by viewModel.labPrompt.collectAsStateWithLifecycle()
    val labUiState by viewModel.labUiState.collectAsStateWithLifecycle()
    val telemetryEvents by viewModel.telemetryEvents.collectAsStateWithLifecycle()
    val selectedShopCategory by viewModel.selectedShopCategory.collectAsStateWithLifecycle()
    val cartItems by viewModel.cartItems.collectAsStateWithLifecycle()
    val savedCards by viewModel.savedCards.collectAsStateWithLifecycle()
    val selectedCardId by viewModel.selectedCardId.collectAsStateWithLifecycle()
    val isCheckoutOpen by viewModel.isCheckoutOpen.collectAsStateWithLifecycle()
    val orderReceipts by viewModel.orderReceipts.collectAsStateWithLifecycle()
    val shopQuery by viewModel.shopQuery.collectAsStateWithLifecycle()
    val shopperState by viewModel.shopperState.collectAsStateWithLifecycle()
    val liveFlightSearchState by viewModel.liveFlightSearchState.collectAsStateWithLifecycle()
    val selectedLiveOffer by viewModel.selectedLiveOffer.collectAsStateWithLifecycle()
    val liveFlightCheckoutState by viewModel.liveFlightCheckoutState.collectAsStateWithLifecycle()
    val hotelSearchState by viewModel.hotelSearchState.collectAsStateWithLifecycle()
    val aiCouncilState by viewModel.aiCouncilState.collectAsStateWithLifecycle()
    val backgroundExecutionEnabled by viewModel.backgroundExecutionEnabled.collectAsStateWithLifecycle()
    val backgroundTasks by viewModel.backgroundTasks.collectAsStateWithLifecycle()
    val isDarkTheme by viewModel.isDarkTheme.collectAsStateWithLifecycle()
    val autoSpeakEnabled by viewModel.autoSpeakEnabled.collectAsStateWithLifecycle()
    val memoryEnabled by viewModel.memoryEnabled.collectAsStateWithLifecycle()
    val requireActionConfirmation by viewModel.requireActionConfirmation.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val customPersonas by viewModel.customPersonas.collectAsStateWithLifecycle()
    val activeCustomPersonaId by viewModel.activeCustomPersonaId.collectAsStateWithLifecycle()
    val plannerTasks by viewModel.plannerTasks.collectAsStateWithLifecycle()
    val activeAgentRun by viewModel.activeAgentRun.collectAsStateWithLifecycle()
    val openKingdomEvent by viewModel.openKingdomEvent.collectAsStateWithLifecycle()
    val backendBaseUrl by viewModel.backendBaseUrl.collectAsStateWithLifecycle()
    val backendStatusState by viewModel.backendStatusState.collectAsStateWithLifecycle()
    val hasBackendSessionToken by viewModel.hasBackendSessionToken.collectAsStateWithLifecycle()
    val selectedAiProvider by viewModel.selectedAiProvider.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val subscriptionCheckoutBusy by viewModel.subscriptionCheckoutBusy.collectAsStateWithLifecycle()
    val neonPayWalletState by viewModel.neonPayWalletState.collectAsStateWithLifecycle()
    val healthDashboardState by viewModel.healthDashboardState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedMessage = stringResource(R.string.copied_toast)

    val voiceController = remember(context) { NeonVoiceController(context) }
    val speakingMessageId by voiceController.speakingMessageId.collectAsStateWithLifecycle()
    var lastAutoSpokenId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(voiceController) {
        onDispose { voiceController.release() }
    }

    val playBillingManager = remember(context, backendStatusState) {
        val connectedFlights = (backendStatusState as? com.example.net.BackendStatusUiState.Connected)?.snapshot?.flights
        com.example.commerce.GooglePlayBillingManager(
            context = context,
            proProductIdProvider = { connectedFlights?.googlePlayProductPro ?: com.example.commerce.GooglePlayBillingManager.DEFAULT_PRO_PRODUCT_ID },
            ultraProductIdProvider = { connectedFlights?.googlePlayProductUltra ?: com.example.commerce.GooglePlayBillingManager.DEFAULT_ULTRA_PRODUCT_ID },
            onPurchaseReadyForVerification = { purchase, onFinished ->
                viewModel.verifyGooglePlayPurchase(
                    purchaseToken = purchase.purchaseToken,
                    packageName = context.packageName
                ) { shouldAcknowledge, message ->
                    onFinished(shouldAcknowledge)
                    scope.launch { snackbarHostState.showSnackbar(message) }
                }
            },
            onCreditPackPurchaseReady = { purchase, productId, onFinished ->
                viewModel.verifyGooglePlayCreditPackTopUp(
                    purchaseToken = purchase.purchaseToken,
                    productId = productId,
                    packageName = context.packageName
                ) { shouldConsume, message ->
                    onFinished(shouldConsume)
                    scope.launch { snackbarHostState.showSnackbar(message) }
                }
            },
            onUserMessage = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            }
        )
    }
    val playBillingState by playBillingManager.uiState.collectAsStateWithLifecycle()

    DisposableEffect(playBillingManager) {
        playBillingManager.startConnection()
        onDispose { playBillingManager.endConnection() }
    }

    LaunchedEffect(messages.size, autoSpeakEnabled) {
        if (autoSpeakEnabled) {
            val latest = messages.lastOrNull()
            if (latest != null && !latest.isUser && latest.id != lastAutoSpokenId) {
                lastAutoSpokenId = latest.id
                voiceController.speak(latest.id, latest.text)
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Even if declined, WorkManager still completes tasks and updates UI on return.
    }

    LaunchedEffect(context) {
        viewModel.attachApplicationContext(context)
        NeonNotificationHelper.ensureChannels(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(requestedTabFromIntent) {
        if (requestedTabFromIntent != null) {
            viewModel.selectTab(requestedTabFromIntent)
            viewModel.syncBackgroundTasks()
            onConsumedIntentTab()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.syncBackgroundTasks()
                viewModel.refreshPendingFlightOrderIfNeeded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var activeWebTarget by remember { mutableStateOf<ExternalAiWebTarget?>(null) }
    var isMuseOpen by remember { mutableStateOf(false) }
    var isFootballKingdomOpen by rememberSaveable { mutableStateOf(false) }
    var kingdomInitialTab by rememberSaveable { mutableStateOf<KingdomTab?>(null) }
    var kingdomCoachDraft by remember { mutableStateOf<String?>(null) }
    var isControlsHubOpen by rememberSaveable { mutableStateOf(false) }
    var isHealthTrackerOpen by rememberSaveable { mutableStateOf(false) }
    var isResearchStudioOpen by rememberSaveable { mutableStateOf(false) }
    var isNeonTravelOpen by rememberSaveable { mutableStateOf(false) }
    var controlsInitialSection by rememberSaveable { mutableStateOf(ControlsSection.PLANNER) }
    var pendingCouncilTopic by remember { mutableStateOf<String?>(null) }
    val palette = LocalNeonPalette.current

    LaunchedEffect(openKingdomEvent) {
        openKingdomEvent?.let { handoff ->
            kingdomInitialTab = handoff.tab
            kingdomCoachDraft = handoff.coachDraft
            isFootballKingdomOpen = true
            viewModel.consumeOpenKingdomEvent()
        }
    }

    // Handle system back on secondary tabs when overlays are closed
    BackHandler(
        enabled = !isMuseOpen &&
            !isFootballKingdomOpen &&
            !isControlsHubOpen &&
            !isHealthTrackerOpen &&
            !isResearchStudioOpen &&
            !isNeonTravelOpen &&
            activeWebTarget == null &&
            selectedTab != StudioTab.STUDIO
    ) {
        viewModel.selectTab(StudioTab.STUDIO)
    }

    CompositionLocalProvider(
        LocalOpenInAppWeb provides { activeWebTarget = it },
        LocalOpenMuseHub provides { isMuseOpen = true }
    ) {
    NeonAuroraBackground {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (keyEvent.key == Key.Escape) {
                        when {
                            activeWebTarget != null -> { activeWebTarget = null; true }
                            isMuseOpen -> { isMuseOpen = false; true }
                            isFootballKingdomOpen -> { isFootballKingdomOpen = false; true }
                            isControlsHubOpen -> { isControlsHubOpen = false; true }
                            isHealthTrackerOpen -> { isHealthTrackerOpen = false; true }
                            isResearchStudioOpen -> { isResearchStudioOpen = false; true }
                            isNeonTravelOpen -> { isNeonTravelOpen = false; true }
                            else -> false
                        }
                    } else if (keyEvent.isCtrlPressed || keyEvent.isMetaPressed) {
                        when (keyEvent.key) {
                            Key.One -> { viewModel.selectTab(StudioTab.STUDIO); true }
                            Key.Two -> { viewModel.selectTab(StudioTab.SHOP); true }
                            Key.Three -> { viewModel.selectTab(StudioTab.CARDS); true }
                            Key.Four -> { viewModel.selectTab(StudioTab.LAB); true }
                            Key.Five -> { viewModel.selectTab(StudioTab.ENGINE); true }
                            Key.K -> {
                                controlsInitialSection = ControlsSection.PLANNER
                                isControlsHubOpen = true
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
        ) {
            val useExpandedSidebar = maxWidth >= 840.dp
            val useRail = maxWidth >= 600.dp && !useExpandedSidebar

            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!useRail && !useExpandedSidebar) {
                        NavigationBar(
                            containerColor = palette.surface.copy(alpha = 0.96f),
                            tonalElevation = 0.dp,
                            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                        ) {
                            studioDestinations.forEach { dest ->
                                val selected = selectedTab == dest.tab
                                val label = stringResource(dest.labelRes)
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(dest.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = palette.accentBlue,
                                        selectedTextColor = palette.textPrimary,
                                        indicatorColor = palette.accentBlue.copy(alpha = 0.16f),
                                        unselectedIconColor = palette.textSecondary,
                                        unselectedTextColor = palette.textSecondary
                                    ),
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useExpandedSidebar) {
                        Surface(
                            color = palette.surface.copy(alpha = 0.96f),
                            border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .width(220.dp)
                                .fillMaxHeight()
                                .testTag("expanded_sidebar_nav")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding()
                                    .windowInsetsPadding(WindowInsets.navigationBars)
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 12.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.brand_title),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = palette.textPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                studioDestinations.forEach { dest ->
                                    val selected = selectedTab == dest.tab
                                    val label = stringResource(dest.labelRes)
                                    Surface(
                                        onClick = { viewModel.selectTab(dest.tab) },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (selected) palette.accentBlue.copy(alpha = 0.16f) else Color.Transparent,
                                        border = if (selected) BorderStroke(1.dp, palette.accentBlue.copy(alpha = 0.42f)) else null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .testTag(dest.testTag)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = label,
                                                tint = if (selected) palette.accentBlue else palette.textSecondary
                                            )
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (selected) palette.textPrimary else palette.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else if (useRail) {
                        NavigationRail(
                            containerColor = palette.surface.copy(alpha = 0.96f),
                            contentColor = palette.textPrimary,
                            modifier = Modifier
                                .fillMaxHeight()
                                .statusBarsPadding()
                                .windowInsetsPadding(WindowInsets.navigationBars)
                        ) {
                            studioDestinations.forEach { dest ->
                                val selected = selectedTab == dest.tab
                                val label = stringResource(dest.labelRes)
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(dest.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = palette.accentBlue,
                                        selectedTextColor = palette.textPrimary,
                                        indicatorColor = palette.accentBlue.copy(alpha = 0.16f),
                                        unselectedIconColor = palette.textSecondary,
                                        unselectedTextColor = palette.textSecondary
                                    ),
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .statusBarsPadding()
                    ) {
                        NeonTopHeader(
                            routingMode = routingMode,
                            membershipTier = membershipTier,
                            freePromptsUsed = freePromptsUsed,
                            showNewChatAction = selectedTab == StudioTab.STUDIO && messages.isNotEmpty(),
                            onNewChat = { viewModel.clearChat() },
                            onOpenEngine = { viewModel.selectTab(StudioTab.ENGINE) },
                            onOpenMembership = viewModel::openMembershipStore,
                            isDarkTheme = isDarkTheme,
                            onToggleTheme = { viewModel.setDarkTheme(!isDarkTheme) },
                            onOpenControlsHub = {
                                controlsInitialSection = ControlsSection.PLANNER
                                isControlsHubOpen = true
                            },
                            onOpenFootballKingdom = { isFootballKingdomOpen = true },
                            onOpenResearch = { isResearchStudioOpen = true },
                            onOpenHealthTracker = { isHealthTrackerOpen = true },
                            onOpenTravel = { isNeonTravelOpen = true }
                        )

                        when (selectedTab) {
                            StudioTab.STUDIO -> ChatStudioScreen(
                                messages = messages,
                                streamState = streamState,
                                selectedPersona = selectedPersona,
                                starterPrompts = viewModel.starterPrompts,
                                attachedImageUri = attachedImageUri,
                                attachedBitmap = attachedBitmap,
                                membershipTier = membershipTier,
                                freePromptsUsed = freePromptsUsed,
                                onSelectPersona = viewModel::selectPersona,
                                onLaunchStarter = viewModel::launchStarter,
                                onAttachImage = { uri -> viewModel.attachImage(context, uri) },
                                onClearImage = viewModel::clearAttachedImage,
                                onSendPrompt = { text -> viewModel.sendChatMessage(text) },
                                onRetry = viewModel::retryLastMessage,
                                onCopied = {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(copiedMessage)
                                    }
                                },
                                onUpgradeClick = viewModel::openMembershipStore,
                                backgroundExecutionEnabled = backgroundExecutionEnabled,
                                onOpenEngine = { viewModel.selectTab(StudioTab.ENGINE) },
                                aiCouncilState = aiCouncilState,
                                onAskAllCouncil = { topic ->
                                    if (requireActionConfirmation) {
                                        pendingCouncilTopic = topic
                                    } else {
                                        viewModel.askAllAiCouncil(topic)
                                    }
                                },
                                onDismissAiCouncil = viewModel::dismissAiCouncil,
                                speakingMessageId = speakingMessageId,
                                onToggleSpeakMessage = { id, text -> voiceController.toggleSpeak(id, text) },
                                onVoiceError = { err ->
                                    scope.launch { snackbarHostState.showSnackbar(err) }
                                },
                                onOpenFootballKingdom = { isFootballKingdomOpen = true },
                                onOpenControlsHub = {
                                    controlsInitialSection = ControlsSection.PLANNER
                                    isControlsHubOpen = true
                                },
                                activeAgentRun = activeAgentRun,
                                enabledMemoryCount = if (memoryEnabled) memories.count { it.enabled } else 0,
                                onStartAgentTask = viewModel::startAgentTask,
                                onApproveAgentStep = viewModel::approveAgentStep,
                                onSkipAgentStep = viewModel::skipAgentStep,
                                onRetryAgentStep = viewModel::retryAgentStep,
                                onDismissAgentRun = viewModel::dismissAgentRun,
                                onSubmitAgentFlightRoute = viewModel::submitAgentFlightRoute,
                                attachedDocument = attachedDocument,
                                onAttachDocument = { uri -> viewModel.attachDocument(context, uri) },
                                onClearDocument = viewModel::clearAttachedDocument,
                                quotaState = quotaState,
                                backendAiRouterStatus = (backendStatusState as? com.example.net.BackendStatusUiState.Connected)?.snapshot?.aiRouter,
                                modifier = Modifier.weight(1f)
                            )

                            StudioTab.SHOP -> NeonShopScreen(
                                catalog = viewModel.neonShopCatalog,
                                selectedCategory = selectedShopCategory,
                                membershipTier = membershipTier,
                                cartItems = cartItems,
                                savedCards = savedCards,
                                selectedCardId = selectedCardId,
                                isCheckoutOpen = isCheckoutOpen,
                                orderReceipts = orderReceipts,
                                shopQuery = shopQuery,
                                shopperState = shopperState,
                                onSelectCategory = viewModel::selectShopCategory,
                                onQueryChange = viewModel::updateShopQuery,
                                onAskShopper = viewModel::askNeonShopper,
                                onAddRecommended = { ids ->
                                    viewModel.addRecommendedItemsToCart(ids)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Added Neon Shop picks to bag")
                                    }
                                },
                                onAddToCart = viewModel::addToCart,
                                onAddCustomPayment = { payee, ref, cents ->
                                    viewModel.addCustomPaymentToCart(payee, ref, cents)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Added $payee to Neon Bag")
                                    }
                                },
                                onAddCustomFlight = { passenger, from, to, date, cabin, fare, carrierCode ->
                                    viewModel.addCustomFlightToCart(passenger, from, to, date, cabin, fare, carrierCode)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Added $carrierCode pass preview $from → $to to Neon Bag")
                                    }
                                },
                                onSaveBookedTicket = { passenger, carrierCode, flightNum, from, to, date, pnr, seat, cabin ->
                                    viewModel.saveBookedAirlineTicket(passenger, carrierCode, flightNum, from, to, date, pnr, seat, cabin)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Saved $carrierCode booking pass (PNR $pnr)")
                                    }
                                },
                                onUpdateCartQuantity = viewModel::updateCartQuantity,
                                onSelectSavedCard = viewModel::selectSavedCard,
                                onOpenCardsTab = { viewModel.selectTab(StudioTab.CARDS) },
                                onOpenCheckout = viewModel::setCheckoutOpen,
                                onCompleteCheckout = viewModel::completeCheckoutWithSelectedCard,
                                onPurchaseCompleted = { msg ->
                                    scope.launch {
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                },
                                isLiveFlightBackendConfigured = !backendBaseUrl.isNullOrBlank(),
                                liveFlightSearchState = liveFlightSearchState,
                                selectedLiveOffer = selectedLiveOffer,
                                liveFlightCheckoutState = liveFlightCheckoutState,
                                onSearchLiveFlights = viewModel::searchLiveFlights,
                                onSelectLiveOffer = viewModel::selectLiveFlightOffer,
                                onStartLiveCheckout = viewModel::startLiveFlightCheckout,
                                onVerifyLiveOrder = { viewModel.verifyPendingFlightOrder() },
                                onDismissLiveCheckoutState = viewModel::dismissLiveFlightCheckoutState,
                                onOpenTravelHub = { isNeonTravelOpen = true },
                                hasBackendSession = authState is com.example.auth.NeonAuthState.SignedIn &&
                                    (authState as com.example.auth.NeonAuthState.SignedIn).hasBackendSession,
                                isStartingSubscription = subscriptionCheckoutBusy,
                                neonPayWalletState = neonPayWalletState,
                                onPayWithNeonPaySubscription = { tier ->
                                    viewModel.paySubscriptionWithNeonPay(tier) { _, message ->
                                        scope.launch { snackbarHostState.showSnackbar(message) }
                                    }
                                },
                                onCompleteNeonPayCheckout = {
                                    viewModel.completeBagCheckoutWithNeonPay { _, message ->
                                        scope.launch { snackbarHostState.showSnackbar(message) }
                                    }
                                },
                                playBillingState = playBillingState,
                                onLaunchGooglePlaySubscription = { tier ->
                                    val activity = context as? android.app.Activity
                                    val signedInUid = (authState as? com.example.auth.NeonAuthState.SignedIn)?.user?.uid.orEmpty()
                                    val signedInAccount = if (signedInUid.isNotEmpty()) "fb_$signedInUid".take(128) else ""
                                    if (activity == null || signedInAccount.isEmpty()) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Sign in with Google first to subscribe via Google Play.")
                                        }
                                    } else {
                                        playBillingManager.launchSubscriptionPurchase(
                                            activity = activity,
                                            tier = tier,
                                            accountId = signedInAccount
                                        )
                                    }
                                },
                                onRestoreGooglePlayPurchases = {
                                    playBillingManager.restoreActiveSubscriptions()
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Checking Google Play for purchases...")
                                    }
                                },
                                onOpenAccountSettings = {
                                    controlsInitialSection = ControlsSection.BACKEND
                                    isControlsHubOpen = true
                                },
                                modifier = Modifier.weight(1f)
                            )

                            StudioTab.CARDS -> CardsWalletScreen(
                                savedCards = savedCards,
                                selectedCardId = selectedCardId,
                                onValidateAndAddCard = { name, number, expiry, cvc ->
                                    viewModel.validateAndAddCard(name, number, expiry, cvc).isValid
                                },
                                onSelectCard = viewModel::selectSavedCard,
                                onRemoveCard = viewModel::removeSavedCard,
                                onCardAddedFeedback = { msg ->
                                    scope.launch {
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                },
                                neonPayWalletState = neonPayWalletState,
                                hasBackendSession = authState is com.example.auth.NeonAuthState.SignedIn &&
                                    (authState as com.example.auth.NeonAuthState.SignedIn).hasBackendSession,
                                isBusy = subscriptionCheckoutBusy,
                                playCreditPacks = (playBillingState as? com.example.commerce.PlayBillingUiState.Ready)?.creditPacks.orEmpty(),
                                onRefreshNeonPayWallet = viewModel::refreshNeonPayWallet,
                                onRedeemNeonPayVoucher = { code ->
                                    viewModel.redeemNeonPayVoucher(code) { _, msg ->
                                        scope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                },
                                onRequestNeonPayTopUp = { amountCents, note ->
                                    viewModel.requestNeonPayTopUp(amountCents, note) { _, msg ->
                                        scope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                },
                                onTransferNeonPayCredits = { recipient, amountCents, note ->
                                    viewModel.transferNeonPayCredits(recipient, amountCents, note) { _, msg ->
                                        scope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                },
                                onLaunchGooglePlayCreditPack = { productId ->
                                    val activity = context as? android.app.Activity
                                    val signedInUid = (authState as? com.example.auth.NeonAuthState.SignedIn)?.user?.uid.orEmpty()
                                    val signedInAccount = if (signedInUid.isNotEmpty()) "fb_$signedInUid".take(128) else ""
                                    if (activity == null || signedInAccount.isEmpty()) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Sign in with Google first to top up via Google Play.")
                                        }
                                    } else {
                                        playBillingManager.launchCreditPackPurchase(
                                            activity = activity,
                                            productId = productId,
                                            accountId = signedInAccount
                                        )
                                    }
                                },
                                onOpenAccountSettings = {
                                    controlsInitialSection = ControlsSection.BACKEND
                                    isControlsHubOpen = true
                                },
                                paymentClient = viewModel.neonPaymentClient,
                                modifier = Modifier.weight(1f)
                            )

                            StudioTab.LAB -> PromptLabScreen(
                                prompt = labPrompt,
                                uiState = labUiState,
                                membershipTier = membershipTier,
                                freePromptsUsed = freePromptsUsed,
                                onPromptChange = viewModel::updateLabPrompt,
                                onGenerate = viewModel::generateBlueprint,
                                onSendToChat = viewModel::sendBlueprintToChat,
                                onUpgradeClick = viewModel::openMembershipStore,
                                backgroundExecutionEnabled = backgroundExecutionEnabled,
                                quotaState = quotaState,
                                modifier = Modifier.weight(1f)
                            )

                            StudioTab.ENGINE -> EngineMonitorScreen(
                                routingMode = routingMode,
                                selectedPersona = selectedPersona,
                                membershipTier = membershipTier,
                                freePromptsUsed = freePromptsUsed,
                                telemetryEvents = telemetryEvents,
                                onSelectRoutingMode = viewModel::setRoutingMode,
                                onSelectPersona = viewModel::selectPersona,
                                onUpgradeClick = viewModel::openMembershipStore,
                                backgroundExecutionEnabled = backgroundExecutionEnabled,
                                backgroundTasks = backgroundTasks,
                                onToggleBackgroundExecution = viewModel::setBackgroundExecutionEnabled,
                                onClearFinishedBackgroundTasks = viewModel::clearFinishedBackgroundTasks,
                                quotaState = quotaState,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (isFootballKingdomOpen) {
        FootballKingdomScreen(
            onClose = {
                isFootballKingdomOpen = false
                kingdomInitialTab = null
                kingdomCoachDraft = null
            },
            membershipTier = membershipTier,
            initialTab = kingdomInitialTab,
            coachDraft = kingdomCoachDraft,
            relevantMemories = viewModel::relevantMemories,
            footballDataClient = viewModel.footballDataClient,
            onOpenBackendSettings = {
                isFootballKingdomOpen = false
                controlsInitialSection = ControlsSection.BACKEND
                isControlsHubOpen = true
            },
            quotaState = quotaState,
            onAuthorizeCoachRequest = { requestId ->
                viewModel.authorizeSharedAiRequest("football_coach", requestId)
            },
            onReleaseCoachRequest = viewModel::releaseSharedAiRequest,
            onProxyCoachRequest = viewModel::proxyCoachChat,
            modifier = Modifier.fillMaxSize()
        )
    }

    if (isControlsHubOpen) {
        NeonControlsHubScreen(
            isDarkTheme = isDarkTheme,
            autoSpeakEnabled = autoSpeakEnabled,
            memoryEnabled = memoryEnabled,
            requireActionConfirmation = requireActionConfirmation,
            memories = memories,
            customPersonas = customPersonas,
            activeCustomPersonaId = activeCustomPersonaId,
            plannerTasks = plannerTasks,
            onClose = { isControlsHubOpen = false },
            onToggleDarkTheme = viewModel::setDarkTheme,
            onToggleAutoSpeak = viewModel::setAutoSpeakEnabled,
            onToggleMemory = viewModel::setMemoryEnabled,
            onToggleActionConfirmation = viewModel::setActionConfirmationRequired,
            onAddMemory = viewModel::addMemory,
            onUpdateMemory = viewModel::updateMemory,
            onToggleMemoryItem = viewModel::toggleMemoryItem,
            onDeleteMemory = viewModel::deleteMemory,
            onAddCustomPersona = viewModel::addCustomPersona,
            onSelectCustomPersona = viewModel::selectCustomPersona,
            onDeleteCustomPersona = viewModel::deleteCustomPersona,
            onAddPlannerTask = viewModel::addPlannerTask,
            onTogglePlannerTask = viewModel::togglePlannerTask,
            onDeletePlannerTask = viewModel::deletePlannerTask,
            onClearAllLocalData = viewModel::clearAllLocalPreferencesData,
            onFeedback = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            },
            initialSection = controlsInitialSection,
            backendBaseUrl = backendBaseUrl,
            backendStatusState = backendStatusState,
            hasBackendSessionToken = hasBackendSessionToken,
            onConnectBackend = viewModel::connectBackend,
            onDisconnectBackend = viewModel::disconnectBackend,
            onRefreshBackendStatus = viewModel::refreshBackendStatus,
            authState = authState,
            onGoogleSignInStarted = viewModel::setAuthSigningIn,
            onGoogleSignInSuccess = { user -> viewModel.onGoogleUserSignedIn(user) },
            onGoogleSignInCancelled = viewModel::setAuthSignedOut,
            onGoogleSignInError = viewModel::setAuthError,
            onRefreshAuthSession = { viewModel.refreshBackendAuthSession() },
            onSignOut = { viewModel.signOutGoogleAccount() },
            selectedAiProvider = selectedAiProvider,
            onSelectAiProvider = { id -> viewModel.setSelectedAiProvider(id) },
            modifier = Modifier.fillMaxSize()
        )
    }

    pendingCouncilTopic?.let { topic ->
        AlertDialog(
            onDismissRequest = { pendingCouncilTopic = null },
            title = { Text("Run AI Council Research?") },
            text = { Text("Neon AI will query the AI providers configured on your backend:\n\n\"${topic.take(180)}\"") },
            confirmButton = {
                Button(onClick = {
                    pendingCouncilTopic = null
                    viewModel.askAllAiCouncil(topic)
                }) {
                    Text("Approve & Research")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCouncilTopic = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (isMuseOpen) {
        MuseHubScreen(
            onClose = { isMuseOpen = false },
            onOpenTab = { tab -> viewModel.selectTab(tab) },
            savedCards = savedCards,
            selectedCardId = selectedCardId,
            onSelectCard = viewModel::selectSavedCard,
            onAddCard = { name, number, expiry, cvc ->
                viewModel.validateAndAddCard(name, number, expiry, cvc).isValid
            },
            quotaState = quotaState,
            onAuthorizeMuseRequest = { requestId ->
                viewModel.authorizeSharedAiRequest("muse", requestId)
            },
            onReleaseMuseRequest = viewModel::releaseSharedAiRequest,
            modifier = Modifier.fillMaxSize()
        )
    }

    if (isHealthTrackerOpen) {
        HealthTrackerScreen(
            state = healthDashboardState,
            onClose = { isHealthTrackerOpen = false },
            onAddSteps = viewModel::addHealthSteps,
            onAddWaterMl = viewModel::addHealthWaterMl,
            onSetSleep = viewModel::setHealthSleep,
            onSetMoodAndEnergy = viewModel::setHealthMoodAndEnergy,
            onLogWorkout = viewModel::logHealthWorkout,
            onRemoveWorkout = viewModel::removeHealthWorkout,
            onUpdateNotes = viewModel::updateHealthNotes,
            onUpdateGoals = viewModel::updateHealthGoals,
            onResetToday = viewModel::resetHealthToday,
            modifier = Modifier.fillMaxSize()
        )
    }

    if (isResearchStudioOpen) {
        ResearchStudioScreen(
            researchClient = viewModel.researchClient,
            onClose = { isResearchStudioOpen = false },
            onOpenBackendSettings = {
                isResearchStudioOpen = false
                controlsInitialSection = ControlsSection.BACKEND
                isControlsHubOpen = true
            },
            onFeedback = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            },
            modifier = Modifier.fillMaxSize()
        )
    }

    if (isNeonTravelOpen) {
        NeonTravelScreen(
            isBackendConfigured = !backendBaseUrl.isNullOrBlank(),
            flightSearchState = liveFlightSearchState,
            selectedFlightOffer = selectedLiveOffer,
            flightCheckoutState = liveFlightCheckoutState,
            hotelSearchState = hotelSearchState,
            onSearchFlights = viewModel::searchLiveFlights,
            onSelectFlightOffer = viewModel::selectLiveFlightOffer,
            onStartFlightCheckout = viewModel::startLiveFlightCheckout,
            onVerifyFlightOrder = { viewModel.verifyPendingFlightOrder() },
            onDismissFlightCheckoutState = viewModel::dismissLiveFlightCheckoutState,
            onSearchHotels = viewModel::searchHotels,
            onOpenBackendSettings = {
                isNeonTravelOpen = false
                controlsInitialSection = ControlsSection.BACKEND
                isControlsHubOpen = true
            },
            onFeedback = { msg ->
                scope.launch { snackbarHostState.showSnackbar(msg) }
            },
            onClose = { isNeonTravelOpen = false },
            modifier = Modifier.fillMaxSize()
        )
    }

    activeWebTarget?.let { target ->
        ExternalAiWebScreen(
            target = target,
            onClose = { activeWebTarget = null },
            modifier = Modifier.fillMaxSize()
        )
    }
    }
}
