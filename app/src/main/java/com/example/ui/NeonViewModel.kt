package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.ByteArrayOutputStream
import com.example.agent.AgentGeneratedMessage
import com.example.agent.AgentIntentClient
import com.example.agent.AgentRun
import com.example.agent.AgentRunnerCallbacks
import com.example.agent.AgentRunnerDelegate
import com.example.ai.AiCouncilClient
import com.example.ai.AiCouncilUiState
import com.example.ai.AttachedDocument
import com.example.ai.BackendChatAttachment
import com.example.ai.BackendChatHistoryTurn
import com.example.ai.BackendChatResult
import com.example.ai.DocumentAttachmentReader
import com.example.ai.DocumentReadResult
import com.example.ai.NeonAiEngine
import com.example.ai.NeonBackendAiClient
import com.example.ai.TriModelPipeline
import com.example.ai.decodeScaledBitmap
import com.example.auth.BackendSessionExchangeClient
import com.example.auth.FirebaseNeonAuthGateway
import com.example.auth.NeonAuthGateway
import com.example.auth.NeonAuthSessionCoordinator
import com.example.auth.NeonAuthState
import com.example.auth.NeonAuthUser
import com.example.commerce.CardValidationResult
import com.example.commerce.CardValidator
import com.example.commerce.NeonPayChargeOutcome
import com.example.commerce.NeonPayClient
import com.example.commerce.NeonPayRedeemOutcome
import com.example.commerce.NeonPayRequestTopUpOutcome
import com.example.commerce.NeonPayTransferOutcome
import com.example.commerce.NeonPayWalletOutcome
import com.example.commerce.NeonPayWalletUiState
import com.example.commerce.NeonPaymentClient
import com.example.commerce.SubscriptionBillingClient
import com.example.commerce.SubscriptionCheckoutOutcome
import com.example.commerce.SubscriptionCheckoutSession
import com.example.model.CartItem
import com.example.model.ChatMessage
import com.example.model.ChatStreamState
import com.example.model.DemoFlightTicket
import com.example.model.EngineUsed
import com.example.model.FlightDetails
import com.example.model.LabUiState
import com.example.model.NeonMembershipTier
import com.example.model.NeonOrderReceipt
import com.example.model.NeonPersona
import com.example.model.NeonProduct
import com.example.model.NeonShopCategory
import com.example.model.NeonShopperState
import com.example.model.PipelineStage
import com.example.model.PipelineTrace
import com.example.model.RoutingMode
import com.example.model.SavedCard
import com.example.model.CustomPersona
import com.example.model.NeonMemoryItem
import com.example.model.PlannerTask
import com.example.model.StarterPrompt
import com.example.model.StudioTab
import com.example.model.TelemetryEvent
import com.example.football.FootballDataClient
import com.example.football.KingdomTab
import com.example.health.HealthDashboardState
import com.example.health.HealthGoals
import com.example.health.HealthTrackerStore
import com.example.net.BackendConnectionManager
import com.example.net.BackendStatusUiState
import com.example.preferences.LocalPreferencesDelegate
import com.example.preferences.NeonPreferencesStore
import com.example.research.NeonResearchClient
import com.example.quota.HttpQuotaBackendClient
import com.example.quota.NeonQuotaDelegate
import com.example.quota.NeonQuotaState
import com.example.travel.AirlineDirectory
import com.example.travel.FlightBookingCallbacks
import com.example.travel.FlightBookingClient
import com.example.travel.FlightBookingDelegate
import com.example.travel.FlightSearchRequest
import com.example.travel.HostedCheckoutSession
import com.example.travel.HotelBookingClient
import com.example.travel.HotelBookingDelegate
import com.example.travel.HotelSearchRequest
import com.example.travel.HotelSearchUiState
import com.example.travel.LiveFlightCheckoutUiState
import com.example.travel.LiveFlightOffer
import com.example.travel.LiveFlightSearchUiState
import com.example.travel.TravelerDetails
import com.example.work.BackgroundHistoryTurn
import com.example.work.BackgroundTaskRecord
import com.example.work.BackgroundTaskStatus
import com.example.work.BackgroundTaskType
import com.example.work.NeonAiWorker
import com.example.work.NeonBackgroundStore
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val TAG = "NeonViewModel"

data class KingdomHandoff(
    val tab: KingdomTab = KingdomTab.HOME,
    val coachDraft: String? = null
)

class NeonViewModel(
    private val engine: NeonAiEngine = NeonAiEngine(),
    private val pipeline: TriModelPipeline = TriModelPipeline(),
    flightBookingClient: FlightBookingClient? = null,
    aiCouncilClient: AiCouncilClient? = null,
    agentIntentClient: AgentIntentClient? = null,
    val backendConnectionManager: BackendConnectionManager = BackendConnectionManager(),
    quotaDelegate: NeonQuotaDelegate? = null,
    backendAiClient: NeonBackendAiClient? = null
) : ViewModel() {

    val quotaDelegate: NeonQuotaDelegate = quotaDelegate ?: NeonQuotaDelegate(
        backendClient = HttpQuotaBackendClient(
            baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
            authTokenProvider = { backendConnectionManager.currentAuthToken() }
        )
    )
    val quotaState: StateFlow<NeonQuotaState> = this.quotaDelegate.quotaState

    private val flightBookingClient: FlightBookingClient = flightBookingClient ?: FlightBookingClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() },
        accountIdProvider = { this@NeonViewModel.quotaDelegate.currentAccountId() }
    )
    private val hotelBookingClient: HotelBookingClient = HotelBookingClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() },
        accountIdProvider = { this@NeonViewModel.quotaDelegate.currentAccountId() }
    )
    private val aiCouncilClient: AiCouncilClient = aiCouncilClient ?: AiCouncilClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() },
        accountIdProvider = { this@NeonViewModel.quotaDelegate.currentAccountId() }
    )
    private val agentIntentClient: AgentIntentClient = agentIntentClient ?: AgentIntentClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() },
        accountIdProvider = { this@NeonViewModel.quotaDelegate.currentAccountId() }
    )
    private val backendAiClient: NeonBackendAiClient = backendAiClient ?: NeonBackendAiClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() },
        accountIdProvider = { this@NeonViewModel.quotaDelegate.currentAccountId() }
    )
    val footballDataClient: FootballDataClient = FootballDataClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() }
    )
    val researchClient: NeonResearchClient = NeonResearchClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() },
        accountIdProvider = { this@NeonViewModel.quotaDelegate.currentAccountId() }
    )
    private var healthTrackerStore: HealthTrackerStore = HealthTrackerStore()
    private val _healthDashboardState = MutableStateFlow(healthTrackerStore.state.value)
    val healthDashboardState: StateFlow<HealthDashboardState> = _healthDashboardState.asStateFlow()
    private var healthObserverJob: Job? = null
    private val sessionExchangeClient: BackendSessionExchangeClient = BackendSessionExchangeClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() }
    )
    val subscriptionBillingClient: SubscriptionBillingClient = SubscriptionBillingClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() }
    )
    val neonPayClient: NeonPayClient = NeonPayClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() }
    )
    val neonPaymentClient: NeonPaymentClient = NeonPaymentClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() }
    )
    private val _neonPayWalletState = MutableStateFlow<NeonPayWalletUiState>(NeonPayWalletUiState.SignedOut)
    val neonPayWalletState: StateFlow<NeonPayWalletUiState> = _neonPayWalletState.asStateFlow()

    val authSessionCoordinator: NeonAuthSessionCoordinator = NeonAuthSessionCoordinator(
        backendConnectionManager = backendConnectionManager,
        sessionExchangeClient = sessionExchangeClient,
        onBackendSessionUpdated = { acct ->
            val state = this@NeonViewModel.quotaDelegate.syncFromServer()
            syncQuotaMirrors(state)
            if (acct.isNullOrBlank()) {
                _neonPayWalletState.value = NeonPayWalletUiState.SignedOut
            } else {
                refreshNeonPayWallet()
            }
        }
    )

    val authState: StateFlow<NeonAuthState> = authSessionCoordinator.authState
    private val _subscriptionCheckoutBusy = MutableStateFlow(false)
    val subscriptionCheckoutBusy: StateFlow<Boolean> = _subscriptionCheckoutBusy.asStateFlow()

    val backendBaseUrl: StateFlow<String?> = backendConnectionManager.baseUrl
    val backendStatusState: StateFlow<BackendStatusUiState> = backendConnectionManager.statusState
    val hasBackendSessionToken: StateFlow<Boolean> = backendConnectionManager.hasSessionToken
    val selectedAiProvider: StateFlow<String?> = backendConnectionManager.selectedAiProvider
    val selectedAiModel: StateFlow<String?> = backendConnectionManager.selectedAiModel

    fun setSelectedAiProvider(providerId: String?, modelId: String? = null) =
        backendConnectionManager.setSelectedAiProvider(providerId, modelId)

    private var appContext: Context? = null
    private var backgroundObserverJob: Job? = null
    private val preferencesDelegate = LocalPreferencesDelegate()

    val isDarkTheme: StateFlow<Boolean> = preferencesDelegate.isDarkTheme
    val autoSpeakEnabled: StateFlow<Boolean> = preferencesDelegate.autoSpeakEnabled
    val memoryEnabled: StateFlow<Boolean> = preferencesDelegate.memoryEnabled
    val requireActionConfirmation: StateFlow<Boolean> = preferencesDelegate.requireActionConfirmation
    val memories: StateFlow<List<NeonMemoryItem>> = preferencesDelegate.memories
    val customPersonas: StateFlow<List<CustomPersona>> = preferencesDelegate.customPersonas
    val activeCustomPersonaId: StateFlow<String?> = preferencesDelegate.activeCustomPersonaId
    val plannerTasks: StateFlow<List<PlannerTask>> = preferencesDelegate.plannerTasks

    private val _openKingdomEvent = MutableStateFlow<KingdomHandoff?>(null)
    val openKingdomEvent: StateFlow<KingdomHandoff?> = _openKingdomEvent.asStateFlow()

    private val agentRunnerDelegate = AgentRunnerDelegate(
        scope = viewModelScope,
        callbacks = AgentRunnerCallbacks(
            enabledMemoryTexts = preferencesDelegate::enabledMemoryTexts,
            requireActionConfirmation = { preferencesDelegate.requireActionConfirmation.value },
            selectedPersona = { _selectedPersona.value },
            isLiveFlightBackendConfigured = { isLiveFlightBackendConfigured },
            currentTimestamp = ::currentTimestamp,
            classifyBackendIntent = { goal, memories, todayIso ->
                if (this@NeonViewModel.agentIntentClient.isConfigured) {
                    this@NeonViewModel.agentIntentClient.classifyIntent(goal = goal, enabledMemories = memories, todayIso = todayIso)
                } else {
                    null
                }
            },
            classifyLocalIntent = { goal, memories, todayIso ->
                val result = engine.classifyAgentIntent(
                    goal = goal,
                    enabledMemories = memories,
                    todayIso = todayIso,
                    routingMode = _routingMode.value
                )
                result.value to result.engineUsed.displayName
            },
            addMemory = preferencesDelegate::addMemory,
            addPlannerTask = preferencesDelegate::addPlannerTask,
            openFlightsTab = { _selectedShopCategory.value = NeonShopCategory.FLIGHTS },
            startLiveFlightSearch = ::searchLiveFlights,
            openFlightCheckoutTab = {
                _selectedShopCategory.value = NeonShopCategory.FLIGHTS
                _selectedTab.value = StudioTab.SHOP
            },
            openFootballKingdom = { tab, coachDraft ->
                _openKingdomEvent.value = KingdomHandoff(tab = tab, coachDraft = coachDraft)
            },
            runResearchCouncil = { topic ->
                val result = this@NeonViewModel.aiCouncilClient.askAllPlatforms(topic)
                _aiCouncilState.value = result
                result
            },
            runSpecialistPrompt = ::runAgentSpecialistPrompt,
            deliverMessage = { message ->
                _messages.value = _messages.value + ChatMessage(
                    id = "${message.idPrefix}_${UUID.randomUUID().toString().take(8)}",
                    isUser = false,
                    text = message.text,
                    engineUsed = message.engineUsed,
                    fallbackTriggered = message.fallbackTriggered,
                    latencyMs = message.latencyMs,
                    timestampLabel = currentTimestamp()
                )
            },
            logWarning = { msg -> Log.w(TAG, msg) },
            logError = { msg, err -> Log.e(TAG, msg, err) },
            authorizeQuotaRequest = { requestId, module -> authorizeSharedAiRequest(module, requestId) },
            releaseQuotaRequest = ::releaseSharedAiRequest,
            classifyBackendIntentWithRequest = { goal, memories, todayIso, requestId ->
                if (this@NeonViewModel.agentIntentClient.isConfigured) {
                    this@NeonViewModel.agentIntentClient.classifyIntent(
                        goal = goal,
                        enabledMemories = memories,
                        todayIso = todayIso,
                        requestId = requestId
                    )
                } else {
                    null
                }
            },
            runResearchCouncilWithRequest = { topic, requestId ->
                val result = this@NeonViewModel.aiCouncilClient.askAllPlatforms(
                    prompt = topic,
                    requestId = requestId
                )
                if (result is AiCouncilUiState.Error && result.quota != null) {
                    syncQuotaMirrors(this@NeonViewModel.quotaDelegate.applyServerSnapshot(result.quota))
                }
                _aiCouncilState.value = result
                result
            },
            runSpecialistPromptWithRequest = { instruction, personaOverride, requestId ->
                runAgentSpecialistPrompt(
                    instruction = instruction,
                    personaOverride = personaOverride,
                    requestId = requestId
                )
            }
        )
    )
    val activeAgentRun: StateFlow<AgentRun?> = agentRunnerDelegate.activeAgentRun

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _selectedTab = MutableStateFlow(StudioTab.STUDIO)
    val selectedTab: StateFlow<StudioTab> = _selectedTab.asStateFlow()

    private val _selectedPersona = MutableStateFlow(NeonPersona.ARCHITECT)
    val selectedPersona: StateFlow<NeonPersona> = _selectedPersona.asStateFlow()

    private val _routingMode = MutableStateFlow(RoutingMode.AUTO_FAILOVER)
    val routingMode: StateFlow<RoutingMode> = _routingMode.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _chatStreamState = MutableStateFlow<ChatStreamState>(ChatStreamState.Idle)
    val chatStreamState: StateFlow<ChatStreamState> = _chatStreamState.asStateFlow()

    private val _attachedImageUri = MutableStateFlow<Uri?>(null)
    val attachedImageUri: StateFlow<Uri?> = _attachedImageUri.asStateFlow()

    private val _attachedBitmap = MutableStateFlow<Bitmap?>(null)
    val attachedBitmap: StateFlow<Bitmap?> = _attachedBitmap.asStateFlow()

    private val _attachedDocument = MutableStateFlow<AttachedDocument?>(null)
    val attachedDocument: StateFlow<AttachedDocument?> = _attachedDocument.asStateFlow()

    private val _labPrompt = MutableStateFlow("")
    val labPrompt: StateFlow<String> = _labPrompt.asStateFlow()

    private val _labUiState = MutableStateFlow<LabUiState>(LabUiState.Idle)
    val labUiState: StateFlow<LabUiState> = _labUiState.asStateFlow()

    private val _telemetryEvents = MutableStateFlow<List<TelemetryEvent>>(emptyList())
    val telemetryEvents: StateFlow<List<TelemetryEvent>> = _telemetryEvents.asStateFlow()

    private val _membershipTier = MutableStateFlow(this.quotaDelegate.quotaState.value.tier)
    val membershipTier: StateFlow<NeonMembershipTier> = _membershipTier.asStateFlow()

    private val _freePromptsUsed = MutableStateFlow(this.quotaDelegate.quotaState.value.usedToday)
    val freePromptsUsed: StateFlow<Int> = _freePromptsUsed.asStateFlow()

    init {
        viewModelScope.launch {
            this@NeonViewModel.quotaDelegate.quotaState.collect(::syncQuotaMirrors)
        }
    }

    private val _savedCards = MutableStateFlow<List<SavedCard>>(emptyList())
    val savedCards: StateFlow<List<SavedCard>> = _savedCards.asStateFlow()

    private val _selectedCardId = MutableStateFlow<String?>(null)
    val selectedCardId: StateFlow<String?> = _selectedCardId.asStateFlow()

    private val _backgroundExecutionEnabled = MutableStateFlow(true)
    val backgroundExecutionEnabled: StateFlow<Boolean> = _backgroundExecutionEnabled.asStateFlow()

    private val _backgroundTasks = MutableStateFlow<List<BackgroundTaskRecord>>(emptyList())
    val backgroundTasks: StateFlow<List<BackgroundTaskRecord>> = _backgroundTasks.asStateFlow()

    val neonShopCatalog: List<NeonProduct> = listOf(
        NeonProduct(
            id = "membership_neon_pro",
            name = "Neon AI Member Pass",
            subtitle = "Small fee unlocks unlimited Gemini 4 Neon (Thinking MEDIUM) & Hydrogen access",
            category = NeonShopCategory.MEMBERSHIP,
            priceCents = 299,
            badge = "FULL ACCESS",
            membershipTier = NeonMembershipTier.PRO
        ),
        NeonProduct(
            id = "membership_neon_ultra",
            name = "Neon AI Ultra Access",
            subtitle = "Unlocks unlimited Gemini 4 Neon (Thinking HIGH), Hydrogen & 8K blueprints",
            category = NeonShopCategory.MEMBERSHIP,
            priceCents = 499,
            badge = "ULTRA ACCESS",
            membershipTier = NeonMembershipTier.ULTRA
        ),
        NeonProduct(
            id = "neon_shader_pack",
            name = "Gemini 4 Neon Shader Pack",
            subtitle = "Digital Compose shaders, cyan-magenta glow modifiers & UI tokens",
            category = NeonShopCategory.PACKS,
            priceCents = 1900,
            badge = "DIGITAL PACK"
        ),
        NeonProduct(
            id = "neon_prompt_deck",
            name = "Gemini 4 Neon Prompt Deck",
            subtitle = "64 digital frontier architecture & synthesis blueprints tuned for Gemini 4 Neon",
            category = NeonShopCategory.PACKS,
            priceCents = 1400,
            badge = "DIGITAL DECK"
        ),
        NeonProduct(
            id = "neon_audio_vault",
            name = "Neon Synth Focus Stem Vault",
            subtitle = "Digital ambient focus loops & UI micro-sound stems",
            category = NeonShopCategory.PACKS,
            priceCents = 2400,
            badge = "AUDIO PACK"
        ),
        NeonProduct(
            id = "bill_electric_grid",
            name = "Metro Grid Electric Utility Bill",
            subtitle = "Monthly power statement • Acct #MG-4082 (Demo Bill Pay)",
            category = NeonShopCategory.BILLS,
            priceCents = 12850,
            badge = "UTILITY BILL"
        ),
        NeonProduct(
            id = "bill_hyperfiber",
            name = "HyperFiber 10Gbps Internet",
            subtitle = "Symmetrical fiber billing statement • Acct #HF-9910 (Demo)",
            category = NeonShopCategory.BILLS,
            priceCents = 8900,
            badge = "FIBER BILL"
        ),
        NeonProduct(
            id = "flight_sfo_hnd",
            name = "SFO → HND • All Nippon Airways",
            subtitle = "ANA NH 7 • 11h 15m Nonstop • Official booking & pass preview",
            category = NeonShopCategory.FLIGHTS,
            priceCents = 89000,
            badge = "NH • STAR ALLIANCE",
            flightDetails = FlightDetails(
                originCode = "SFO",
                originCity = "San Francisco",
                destCode = "HND",
                destCity = "Tokyo Haneda",
                airlineCode = "NH",
                airlineName = "All Nippon Airways (ANA)",
                flightNumber = "NH 7",
                departureDate = "2026-12-24",
                departureTime = "11:25",
                arrivalTime = "15:40+1",
                cabinClass = "Business",
                terminal = "T3",
                gate = "G18"
            )
        ),
        NeonProduct(
            id = "flight_jfk_lhr",
            name = "JFK → LHR • British Airways",
            subtitle = "British Airways BA 112 • 7h 05m Overnight • Official booking & pass preview",
            category = NeonShopCategory.FLIGHTS,
            priceCents = 54000,
            badge = "BA • ONEWORLD",
            flightDetails = FlightDetails(
                originCode = "JFK",
                originCity = "New York",
                destCode = "LHR",
                destCity = "London",
                airlineCode = "BA",
                airlineName = "British Airways",
                flightNumber = "BA 112",
                departureDate = "2026-12-28",
                departureTime = "20:15",
                arrivalTime = "08:20+1",
                cabinClass = "Premium",
                terminal = "T8",
                gate = "B22"
            )
        )
    )

    private val _selectedShopCategory = MutableStateFlow(NeonShopCategory.ALL)
    val selectedShopCategory: StateFlow<NeonShopCategory> = _selectedShopCategory.asStateFlow()

    private val _cartItems = MutableStateFlow<List<CartItem>>(emptyList())
    val cartItems: StateFlow<List<CartItem>> = _cartItems.asStateFlow()

    private val _isCheckoutOpen = MutableStateFlow(false)
    val isCheckoutOpen: StateFlow<Boolean> = _isCheckoutOpen.asStateFlow()

    private val _orderReceipts = MutableStateFlow<List<NeonOrderReceipt>>(emptyList())
    val orderReceipts: StateFlow<List<NeonOrderReceipt>> = _orderReceipts.asStateFlow()

    private val _shopQuery = MutableStateFlow("")
    val shopQuery: StateFlow<String> = _shopQuery.asStateFlow()

    private val _shopperState = MutableStateFlow<NeonShopperState>(NeonShopperState.Idle)
    val shopperState: StateFlow<NeonShopperState> = _shopperState.asStateFlow()

    private val flightBookingDelegate = FlightBookingDelegate(
        scope = viewModelScope,
        callbacks = FlightBookingCallbacks(
            isBackendConfigured = { this@NeonViewModel.flightBookingClient.isConfigured },
            searchOffers = { request -> this@NeonViewModel.flightBookingClient.searchOffers(request) },
            createCheckoutSession = { offerId, traveler, idempotencyKey ->
                this@NeonViewModel.flightBookingClient.createCheckoutSession(
                    offerId = offerId,
                    traveler = traveler,
                    idempotencyKey = idempotencyKey
                )
            },
            createCheckoutSessionForOffer = { offer, traveler, idempotencyKey ->
                this@NeonViewModel.flightBookingClient.createCheckoutSession(
                    offerId = offer.offerId,
                    traveler = traveler,
                    idempotencyKey = idempotencyKey,
                    reviewedFare = offer
                )
            },
            getOrderStatus = { orderId -> this@NeonViewModel.flightBookingClient.getOrderStatus(orderId) },
            currentTimestamp = ::currentTimestamp,
            hasReceipt = { receiptId -> _orderReceipts.value.any { it.orderId == receiptId } },
            onVerifiedReceipt = { receipt ->
                _orderReceipts.value = listOf(receipt) + _orderReceipts.value.take(19)
            }
        )
    )

    val isLiveFlightBackendConfigured: Boolean
        get() = flightBookingDelegate.isBackendConfigured

    val liveFlightSearchState: StateFlow<LiveFlightSearchUiState> =
        flightBookingDelegate.liveFlightSearchState

    val selectedLiveOffer: StateFlow<LiveFlightOffer?> =
        flightBookingDelegate.selectedLiveOffer

    val liveFlightCheckoutState: StateFlow<LiveFlightCheckoutUiState> =
        flightBookingDelegate.liveFlightCheckoutState

    private val hotelBookingDelegate = HotelBookingDelegate(
        scope = viewModelScope,
        isBackendConfigured = { this@NeonViewModel.hotelBookingClient.isConfigured },
        searchHotelsCall = { request -> this@NeonViewModel.hotelBookingClient.searchHotels(request) }
    )

    val hotelSearchState: StateFlow<HotelSearchUiState> = hotelBookingDelegate.searchState

    private val _aiCouncilState = MutableStateFlow<AiCouncilUiState>(AiCouncilUiState.Idle)
    val aiCouncilState: StateFlow<AiCouncilUiState> = _aiCouncilState.asStateFlow()

    private val _lastFailedPrompt = MutableStateFlow<Pair<String, Bitmap?>?>(null)

    private val modelHistory = mutableListOf<Content>()
    private val chatHistoryTurns = mutableListOf<BackgroundHistoryTurn>()

    val starterPrompts: List<StarterPrompt> = listOf(
        StarterPrompt(
            title = "Study Mode Quiz",
            subtitle = "Flashcards & step-by-step exam prep",
            prompt = "Teach me photosynthesis step-by-step with 3 quick flashcards and a short 3-question quiz.",
            persona = NeonPersona.STUDY
        ),
        StarterPrompt(
            title = "Soccer Mode ⚽",
            subtitle = "Drills, skills, rules & tactics",
            prompt = "Build a 20-minute solo football training plan for first touch, ball mastery, and finishing.",
            persona = NeonPersona.SOCCER
        ),
        StarterPrompt(
            title = "Instant Translator",
            subtitle = "Natural phrasing & pronunciation",
            prompt = "Translate 'Where is the nearest train station?' into Spanish, French, and Japanese with pronunciation.",
            persona = NeonPersona.TRANSLATOR
        ),
        StarterPrompt(
            title = "Neon Web Architecture",
            subtitle = "Design an ultra-fast edge AI web app",
            prompt = "Architect a futuristic neon AI web app with real-time streaming, edge caching, and resilient model fallback.",
            persona = NeonPersona.ARCHITECT
        )
    )

    fun attachApplicationContext(context: Context) {
        val app = context.applicationContext
        if (appContext === app && backgroundObserverJob?.isActive == true) {
            syncBackgroundTasks()
            syncQuotaStatus()
            return
        }
        appContext = app
        val prefsStore = NeonPreferencesStore(app)
        quotaDelegate.attachStore(prefsStore)
        syncQuotaMirrors(quotaDelegate.quotaState.value)
        healthTrackerStore = HealthTrackerStore(app)
        _healthDashboardState.value = healthTrackerStore.state.value
        healthObserverJob?.cancel()
        healthObserverJob = viewModelScope.launch {
            healthTrackerStore.state.collect { _healthDashboardState.value = it }
        }
        if (preferencesDelegate.attachStore(prefsStore)) {
            preferencesDelegate.loadBackendBaseUrl()?.let { savedUrl ->
                backendConnectionManager.setBaseUrl(savedUrl)
            }
            if (backendConnectionManager.isConfigured) {
                refreshBackendStatus()
            }
        }
        NeonAiWorker.catalogProvider = { neonShopCatalog }
        _backgroundExecutionEnabled.value = NeonBackgroundStore.isBackgroundExecutionEnabled(app)

        backgroundObserverJob?.cancel()
        backgroundObserverJob = viewModelScope.launch {
            NeonBackgroundStore.tasksFlow.collect { tasks ->
                applyBackgroundTasks(app, tasks)
            }
        }
        syncBackgroundTasks()
    }

    fun addHealthSteps(delta: Int) = healthTrackerStore.addSteps(delta)
    fun addHealthWaterMl(deltaMl: Int) = healthTrackerStore.addWaterMl(deltaMl)
    fun setHealthSleep(hours: Float, quality: Int) = healthTrackerStore.setSleep(hours, quality)
    fun setHealthMoodAndEnergy(mood: Int, energy: Int) = healthTrackerStore.setMoodAndEnergy(mood, energy)
    fun logHealthWorkout(type: String, durationMinutes: Int, estimatedCalories: Int) =
        healthTrackerStore.logWorkout(type, durationMinutes, estimatedCalories)
    fun removeHealthWorkout(workoutId: String) = healthTrackerStore.removeWorkout(workoutId)
    fun updateHealthNotes(text: String) = healthTrackerStore.updateNotes(text)
    fun updateHealthGoals(goals: HealthGoals) = healthTrackerStore.updateGoals(goals)
    fun resetHealthToday() = healthTrackerStore.resetToday()

    fun connectBackend(rawUrl: String, sessionToken: String?): String? {
        val error = backendConnectionManager.setBaseUrl(rawUrl)
        if (error != null) return error
        backendConnectionManager.setSessionClientToken(sessionToken)
        preferencesDelegate.saveBackendBaseUrl(backendConnectionManager.currentBaseUrl())
        if (backendConnectionManager.isConfigured) {
            refreshBackendStatus()
        }
        return null
    }

    fun disconnectBackend() {
        backendConnectionManager.clearConnection()
        preferencesDelegate.saveBackendBaseUrl(null)
        syncQuotaStatus()
    }

    fun refreshBackendStatus() {
        viewModelScope.launch {
            backendConnectionManager.checkStatus()
            val gateway = FirebaseNeonAuthGateway(appContext)
            gateway.currentUser()?.let { user ->
                authSessionCoordinator.onAuthenticatedUser(user, gateway)
            }
            quotaDelegate.syncFromServer()
        }
    }

    fun onGoogleUserSignedIn(
        user: NeonAuthUser,
        gateway: NeonAuthGateway = FirebaseNeonAuthGateway(appContext),
        onResult: (NeonAuthState) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = authSessionCoordinator.onAuthenticatedUser(user, gateway)
            onResult(result)
        }
    }

    fun setAuthSigningIn() {
        authSessionCoordinator.setSigningIn()
    }

    fun setAuthError(message: String) {
        authSessionCoordinator.setError(message)
    }

    fun setAuthSignedOut() {
        authSessionCoordinator.setSignedOut()
    }

    fun refreshBackendAuthSession(
        gateway: NeonAuthGateway = FirebaseNeonAuthGateway(appContext),
        onResult: (NeonAuthState) -> Unit = {}
    ) {
        val current = gateway.currentUser() ?: authSessionCoordinator.currentUser()
        if (current == null) {
            authSessionCoordinator.setSignedOut()
            onResult(NeonAuthState.SignedOut)
            return
        }
        viewModelScope.launch {
            val result = authSessionCoordinator.onAuthenticatedUser(current, gateway)
            onResult(result)
        }
    }

    fun signOutGoogleAccount(
        gateway: NeonAuthGateway = FirebaseNeonAuthGateway(appContext),
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launch {
            authSessionCoordinator.signOut(gateway)
            onComplete()
        }
    }

    fun startSubscriptionCheckout(
        tier: NeonMembershipTier,
        provider: String = "google_play",
        onReady: (SubscriptionCheckoutSession) -> Unit,
        onError: (String) -> Unit
    ) {
        if (_subscriptionCheckoutBusy.value) return
        viewModelScope.launch {
            _subscriptionCheckoutBusy.value = true
            try {
                when (val outcome = subscriptionBillingClient.createCheckoutSession(tier = tier, provider = provider)) {
                    is SubscriptionCheckoutOutcome.Success -> onReady(outcome.session)
                    is SubscriptionCheckoutOutcome.Error -> onError(outcome.message)
                }
            } finally {
                _subscriptionCheckoutBusy.value = false
            }
        }
    }

    fun verifyGooglePlayPurchase(
        purchaseToken: String,
        packageName: String,
        onComplete: (shouldAcknowledge: Boolean, message: String) -> Unit
    ) {
        viewModelScope.launch {
            _subscriptionCheckoutBusy.value = true
            try {
                when (
                    val outcome = subscriptionBillingClient.verifyGooglePlayPurchase(
                        purchaseToken = purchaseToken,
                        packageName = packageName
                    )
                ) {
                    is com.example.commerce.GooglePlayVerifyOutcome.Success -> {
                        _membershipTier.value = outcome.tier
                        quotaDelegate.syncFromServer()
                        val msg = if (outcome.verified) {
                            "${outcome.tier.name} subscription verified via Google Play."
                        } else {
                            "Subscription status updated: ${outcome.subscriptionStatus.ifBlank { outcome.tier.name }}"
                        }
                        onComplete(outcome.verified, msg)
                    }
                    is com.example.commerce.GooglePlayVerifyOutcome.Error -> {
                        onComplete(false, outcome.message)
                    }
                }
            } finally {
                _subscriptionCheckoutBusy.value = false
            }
        }
    }

    fun refreshNeonPayWallet() {
        val signedIn = authState.value as? NeonAuthState.SignedIn
        if (signedIn == null || !signedIn.hasBackendSession || !neonPayClient.isConfigured) {
            _neonPayWalletState.value = NeonPayWalletUiState.SignedOut
            return
        }
        viewModelScope.launch {
            if (_neonPayWalletState.value !is NeonPayWalletUiState.Ready) {
                _neonPayWalletState.value = NeonPayWalletUiState.Loading
            }
            when (val outcome = neonPayClient.getWallet()) {
                is NeonPayWalletOutcome.Success -> {
                    _neonPayWalletState.value = NeonPayWalletUiState.Ready(outcome.snapshot)
                }
                is NeonPayWalletOutcome.Error -> {
                    _neonPayWalletState.value = NeonPayWalletUiState.Error(outcome.message, outcome.statusCode)
                }
            }
        }
    }

    fun redeemNeonPayVoucher(
        code: String,
        onComplete: (ok: Boolean, message: String) -> Unit
    ) {
        viewModelScope.launch {
            _subscriptionCheckoutBusy.value = true
            try {
                when (val outcome = neonPayClient.redeemVoucher(code)) {
                    is NeonPayRedeemOutcome.Success -> {
                        refreshNeonPayWallet()
                        val amountText = String.format(Locale.US, "$%.2f", outcome.amountCents / 100.0)
                        val balText = String.format(Locale.US, "$%.2f", outcome.balanceCents / 100.0)
                        onComplete(true, "Credited $amountText to Neon Pay (Balance: $balText)")
                    }
                    is NeonPayRedeemOutcome.Error -> {
                        onComplete(false, outcome.message)
                    }
                }
            } finally {
                _subscriptionCheckoutBusy.value = false
            }
        }
    }

    fun verifyGooglePlayCreditPackTopUp(
        purchaseToken: String,
        productId: String,
        packageName: String,
        onComplete: (shouldConsume: Boolean, message: String) -> Unit
    ) {
        viewModelScope.launch {
            _subscriptionCheckoutBusy.value = true
            try {
                when (val outcome = neonPayClient.verifyGooglePlayTopUp(purchaseToken, productId, packageName)) {
                    is NeonPayRedeemOutcome.Success -> {
                        refreshNeonPayWallet()
                        val amountText = String.format(Locale.US, "$%.2f", outcome.amountCents / 100.0)
                        val balText = String.format(Locale.US, "$%.2f", outcome.balanceCents / 100.0)
                        onComplete(true, "Top-up verified: added $amountText to Neon Pay (Balance: $balText)")
                    }
                    is NeonPayRedeemOutcome.Error -> {
                        onComplete(false, outcome.message)
                    }
                }
            } finally {
                _subscriptionCheckoutBusy.value = false
            }
        }
    }

    fun requestNeonPayTopUp(
        amountCents: Int,
        note: String = "",
        onComplete: (ok: Boolean, message: String) -> Unit
    ) {
        if (_subscriptionCheckoutBusy.value) return
        viewModelScope.launch {
            _subscriptionCheckoutBusy.value = true
            try {
                when (val outcome = neonPayClient.requestTopUp(amountCents, note)) {
                    is NeonPayRequestTopUpOutcome.Success -> {
                        refreshNeonPayWallet()
                        val amountText = String.format(Locale.US, "$%.2f", outcome.request.amountCents / 100.0)
                        onComplete(
                            true,
                            "Requested $amountText top-up (${outcome.request.referenceCode}). Approve in backend /setup Console."
                        )
                    }
                    is NeonPayRequestTopUpOutcome.Error -> {
                        onComplete(false, outcome.message)
                    }
                }
            } finally {
                _subscriptionCheckoutBusy.value = false
            }
        }
    }

    fun transferNeonPayCredits(
        recipientAccountId: String,
        amountCents: Int,
        note: String = "",
        onComplete: (ok: Boolean, message: String) -> Unit
    ) {
        if (_subscriptionCheckoutBusy.value) return
        viewModelScope.launch {
            _subscriptionCheckoutBusy.value = true
            try {
                when (val outcome = neonPayClient.transferCredits(recipientAccountId, amountCents, note)) {
                    is NeonPayTransferOutcome.Success -> {
                        refreshNeonPayWallet()
                        val amountText = String.format(Locale.US, "$%.2f", outcome.transaction.amountCents / 100.0)
                        val balText = String.format(Locale.US, "$%.2f", outcome.balanceCents / 100.0)
                        onComplete(
                            true,
                            "Sent $amountText to ${outcome.recipientAccountKey} (Balance: $balText)"
                        )
                    }
                    is NeonPayTransferOutcome.InsufficientFunds -> {
                        refreshNeonPayWallet()
                        onComplete(false, outcome.message)
                    }
                    is NeonPayTransferOutcome.Error -> {
                        onComplete(false, outcome.message)
                    }
                }
            } finally {
                _subscriptionCheckoutBusy.value = false
            }
        }
    }

    fun paySubscriptionWithNeonPay(
        tier: NeonMembershipTier,
        onComplete: (ok: Boolean, message: String) -> Unit
    ) {
        if (_subscriptionCheckoutBusy.value) return
        viewModelScope.launch {
            _subscriptionCheckoutBusy.value = true
            try {
                when (val outcome = neonPayClient.chargeSubscription(tier)) {
                    is NeonPayChargeOutcome.Success -> {
                        val granted = outcome.grantedTier ?: tier
                        _membershipTier.value = granted
                        quotaDelegate.syncFromServer()
                        refreshNeonPayWallet()
                        val receipt = NeonOrderReceipt(
                            orderId = outcome.transaction.txId.uppercase(Locale.US),
                            itemsSummary = "${outcome.transaction.description.ifBlank { "Neon AI ${granted.name} Plan" }} • ${outcome.receipt.take(24)}",
                            totalCents = outcome.transaction.amountCents,
                            cardNetwork = "Neon Pay",
                            maskedLast4 = outcome.transaction.txId.takeLast(6).uppercase(Locale.US),
                            binPrefix = "NP1",
                            timestamp = currentTimestamp(),
                            isLiveVerified = true
                        )
                        _orderReceipts.value = listOf(receipt) + _orderReceipts.value.take(19)
                        val balText = String.format(Locale.US, "$%.2f", outcome.balanceCents / 100.0)
                        onComplete(true, "${granted.name} plan activated with Neon Pay! Balance: $balText")
                    }
                    is NeonPayChargeOutcome.InsufficientFunds -> {
                        refreshNeonPayWallet()
                        onComplete(false, outcome.message)
                    }
                    is NeonPayChargeOutcome.Error -> {
                        onComplete(false, outcome.message)
                    }
                }
            } finally {
                _subscriptionCheckoutBusy.value = false
            }
        }
    }

    fun completeBagCheckoutWithNeonPay(
        onComplete: (ok: Boolean, message: String) -> Unit
    ) {
        val currentCart = _cartItems.value
        if (currentCart.isEmpty() || _subscriptionCheckoutBusy.value) {
            onComplete(false, "Your Neon Bag is empty.")
            return
        }
        val totalCents = currentCart.sumOf { it.product.priceCents * it.quantity }
        val itemsSummary = currentCart.joinToString(", ") { "${it.quantity}x ${it.product.name}" }
        val idempotencyKey = "np_bag_${UUID.randomUUID().toString().take(12)}"
        viewModelScope.launch {
            _subscriptionCheckoutBusy.value = true
            try {
                when (val outcome = neonPayClient.chargeOrder(totalCents, itemsSummary, idempotencyKey)) {
                    is NeonPayChargeOutcome.Success -> {
                        val generatedTickets = buildDemoFlightTickets(currentCart, "Neon Pay Member")
                        val receipt = NeonOrderReceipt(
                            orderId = outcome.transaction.txId.uppercase(Locale.US),
                            itemsSummary = "$itemsSummary • ${outcome.receipt.take(24)}",
                            totalCents = outcome.transaction.amountCents,
                            cardNetwork = "Neon Pay",
                            maskedLast4 = outcome.transaction.txId.takeLast(6).uppercase(Locale.US),
                            binPrefix = "NP1",
                            timestamp = currentTimestamp(),
                            flightTickets = generatedTickets,
                            isLiveVerified = true
                        )
                        _orderReceipts.value = listOf(receipt) + _orderReceipts.value.take(19)
                        _cartItems.value = emptyList()
                        _isCheckoutOpen.value = false
                        refreshNeonPayWallet()
                        val balText = String.format(Locale.US, "$%.2f", outcome.balanceCents / 100.0)
                        onComplete(true, "Paid via Neon Pay! Receipt ${outcome.transaction.txId} (Balance: $balText)")
                    }
                    is NeonPayChargeOutcome.InsufficientFunds -> {
                        refreshNeonPayWallet()
                        onComplete(false, outcome.message)
                    }
                    is NeonPayChargeOutcome.Error -> {
                        onComplete(false, outcome.message)
                    }
                }
            } finally {
                _subscriptionCheckoutBusy.value = false
            }
        }
    }

    fun syncQuotaStatus() {
        viewModelScope.launch {
            quotaDelegate.syncFromServer()
        }
    }

    suspend fun authorizeSharedAiRequest(module: String, requestId: String): String? {
        val auth = quotaDelegate.authorizeRequest(module = module, requestId = requestId)
        syncQuotaMirrors(auth.state)
        return if (auth.allowed) null else auth.errorMessage
            ?: NeonQuotaDelegate.buildLimitReachedMessage(
                auth.state.dailyLimit ?: NeonQuotaState.DEFAULT_FREE_DAILY_LIMIT,
                auth.state
            )
    }

    suspend fun releaseSharedAiRequest(requestId: String) {
        val next = quotaDelegate.releaseRequest(requestId)
        syncQuotaMirrors(next)
    }

    private fun syncQuotaMirrors(state: NeonQuotaState) {
        _membershipTier.value = state.tier
        _freePromptsUsed.value = state.usedToday
    }

    internal fun setQuotaUsageForTest(used: Int, tier: NeonMembershipTier = _membershipTier.value) {
        quotaDelegate.setLocalUsageForTest(used, tier)
        syncQuotaMirrors(quotaDelegate.quotaState.value)
    }

    fun setDarkTheme(dark: Boolean) = preferencesDelegate.setDarkTheme(dark)
    fun setAutoSpeakEnabled(enabled: Boolean) = preferencesDelegate.setAutoSpeakEnabled(enabled)
    fun setMemoryEnabled(enabled: Boolean) = preferencesDelegate.setMemoryEnabled(enabled)
    fun setActionConfirmationRequired(required: Boolean) = preferencesDelegate.setActionConfirmationRequired(required)
    fun relevantMemories(query: String): List<String> = preferencesDelegate.relevantMemories(query)
    fun addMemory(text: String): String? = preferencesDelegate.addMemory(text)
    fun updateMemory(id: String, newText: String): String? = preferencesDelegate.updateMemory(id, newText)
    fun toggleMemoryItem(id: String) = preferencesDelegate.toggleMemoryItem(id)
    fun deleteMemory(id: String) = preferencesDelegate.deleteMemory(id)
    fun addCustomPersona(name: String, instruction: String) = preferencesDelegate.addCustomPersona(name, instruction)
    fun selectCustomPersona(id: String?) = preferencesDelegate.selectCustomPersona(id)
    fun deleteCustomPersona(id: String) = preferencesDelegate.deleteCustomPersona(id)

    fun addPlannerTask(title: String, dateIso: String, timeLabel: String, category: String, reminderEnabled: Boolean) =
        preferencesDelegate.addPlannerTask(title, dateIso, timeLabel, category, reminderEnabled)

    fun togglePlannerTask(id: String) = preferencesDelegate.togglePlannerTask(id)
    fun deletePlannerTask(id: String) = preferencesDelegate.deletePlannerTask(id)
    fun clearAllLocalPreferencesData() = preferencesDelegate.clearAllLocalPreferencesData()

    private fun composePromptWithContext(basePrompt: String): String {
        val extra = buildList {
            val activeCustom = preferencesDelegate.activeCustomPersona()
            if (activeCustom != null) {
                add("Active custom personality '${activeCustom.name}': ${activeCustom.instruction}")
            }
            val relevant = relevantMemories(basePrompt)
            if (relevant.isNotEmpty()) {
                add("User preferences/memory:\n" + relevant.joinToString("\n") { "- $it" })
            }
        }
        return if (extra.isEmpty()) {
            basePrompt
        } else {
            extra.joinToString("\n\n") + "\n\n$CONTEXT_BOUNDARY_MARKER\n$basePrompt"
        }
    }

    private fun stripInjectedContextHeader(prompt: String): String {
        val idx = prompt.indexOf("\n$CONTEXT_BOUNDARY_MARKER\n")
        return if (idx >= 0) prompt.substring(idx + CONTEXT_BOUNDARY_MARKER.length + 2).trim() else prompt
    }

    private fun appendConversationTurn(
        userText: String,
        modelText: String,
        imageBitmap: Bitmap? = null
    ) {
        val cleanUser = stripInjectedContextHeader(userText)
        modelHistory.add(
            content("user") {
                if (imageBitmap != null) image(imageBitmap)
                text(cleanUser)
            }
        )
        modelHistory.add(content("model") { text(modelText) })
        chatHistoryTurns.add(BackgroundHistoryTurn("user", cleanUser))
        chatHistoryTurns.add(BackgroundHistoryTurn("model", modelText))
        while (modelHistory.size > MAX_CHAT_HISTORY_ENTRIES) {
            modelHistory.removeAt(0)
        }
        while (chatHistoryTurns.size > MAX_CHAT_HISTORY_ENTRIES) {
            chatHistoryTurns.removeAt(0)
        }
    }

    internal fun detachBackgroundObserver() {
        backgroundObserverJob?.cancel()
        backgroundObserverJob = null
    }

    fun setBackgroundExecutionEnabled(enabled: Boolean) {
        _backgroundExecutionEnabled.value = enabled
        appContext?.let { NeonBackgroundStore.setBackgroundExecutionEnabled(it, enabled) }
    }

    fun syncBackgroundTasks() {
        val ctx = appContext ?: return
        val tasks = NeonBackgroundStore.loadTasks(ctx)
        applyBackgroundTasks(ctx, tasks)
    }

    fun clearFinishedBackgroundTasks() {
        val ctx = appContext ?: return
        NeonBackgroundStore.clearCompleted(ctx)
        _backgroundTasks.value = NeonBackgroundStore.loadTasks(ctx)
    }

    private fun applyBackgroundTasks(ctx: Context, tasks: List<BackgroundTaskRecord>) {
        _backgroundTasks.value = tasks

        // 1. Apply active in-flight task status for live UI streaming or loading banners
        val activeChat = tasks.firstOrNull {
            it.type == BackgroundTaskType.CHAT &&
                (it.status == BackgroundTaskStatus.QUEUED || it.status == BackgroundTaskStatus.RUNNING)
        }
        if (activeChat != null) {
            if (_messages.value.none { it.id == "user_${activeChat.id}" }) {
                _messages.value = _messages.value + ChatMessage(
                    id = "user_${activeChat.id}",
                    isUser = true,
                    text = activeChat.prompt,
                    timestampLabel = currentTimestamp()
                )
            }
            _chatStreamState.value = if (activeChat.partialText.isNotEmpty() && activeChat.pipelineStage == PipelineStage.PARAPHRASING) {
                ChatStreamState.Streaming(
                    partialText = activeChat.partialText,
                    activeEngine = activeChat.activeEngine,
                    fallbackTriggered = activeChat.fallbackTriggered,
                    fallbackReason = activeChat.fallbackReason,
                    pipelineStage = activeChat.pipelineStage
                )
            } else {
                ChatStreamState.Connecting(
                    targetEngine = activeChat.activeEngine,
                    pipelineStage = activeChat.pipelineStage
                )
            }
        }

        val activeLab = tasks.firstOrNull {
            it.type == BackgroundTaskType.BLUEPRINT &&
                (it.status == BackgroundTaskStatus.QUEUED || it.status == BackgroundTaskStatus.RUNNING)
        }
        if (activeLab != null) {
            if (_labPrompt.value.isBlank()) {
                _labPrompt.value = activeLab.prompt
            }
            _labUiState.value = LabUiState.Loading
        }

        val activeShopper = tasks.firstOrNull {
            it.type == BackgroundTaskType.SHOPPER &&
                (it.status == BackgroundTaskStatus.QUEUED || it.status == BackgroundTaskStatus.RUNNING)
        }
        if (activeShopper != null) {
            if (_shopQuery.value.isBlank()) {
                _shopQuery.value = activeShopper.prompt
            }
            _shopperState.value = NeonShopperState.Loading
        }

        // 2. Apply newly finished tasks (earliest-first so multi-message order stays chronological)
        tasks
            .filter {
                !it.appliedToUi &&
                    (it.status == BackgroundTaskStatus.COMPLETED || it.status == BackgroundTaskStatus.FAILED)
            }
            .sortedBy { it.createdAtMs }
            .forEach { task ->
                when (task.type) {
                    BackgroundTaskType.CHAT -> {
                        val cleanTaskPrompt = stripInjectedContextHeader(task.prompt)
                        if (_messages.value.none { it.id == "user_${task.id}" }) {
                            _messages.value = _messages.value + ChatMessage(
                                id = "user_${task.id}",
                                isUser = true,
                                text = cleanTaskPrompt,
                                timestampLabel = currentTimestamp()
                            )
                        }
                        if (task.status == BackgroundTaskStatus.COMPLETED) {
                            val replyText = task.resultText.orEmpty()
                            if (replyText.isNotBlank() && _messages.value.none { it.id == "assistant_${task.id}" }) {
                                appendConversationTurn(userText = cleanTaskPrompt, modelText = replyText)

                                val assistantMessage = ChatMessage(
                                    id = "assistant_${task.id}",
                                    isUser = false,
                                    text = replyText,
                                    engineUsed = task.activeEngine,
                                    fallbackTriggered = task.fallbackTriggered,
                                    fallbackReason = task.fallbackReason,
                                    latencyMs = task.latencyMs,
                                    timestampLabel = currentTimestamp(),
                                    pipelineTrace = task.pipelineTrace
                                )
                                _messages.value = _messages.value + assistantMessage
                                _chatStreamState.value = ChatStreamState.Idle
                                _lastFailedPrompt.value = null
                                syncQuotaMirrors(
                                    quotaDelegate.recordCompletedExternalTaskImmediate(
                                        requestId = task.id,
                                        tierAtLaunch = task.membershipTier
                                    )
                                )
                                val personaTitle = NeonPersona.entries
                                    .firstOrNull { it.id == task.personaId }?.title ?: "Neon AI"
                                recordTelemetry(
                                    feature = "Studio Chat ($personaTitle • Background)",
                                    engineUsed = task.activeEngine,
                                    fallbackTriggered = task.fallbackTriggered,
                                    detail = task.pipelineTrace?.auditNote ?: task.fallbackReason ?: "Delivered via 3-stage pipeline",
                                    latencyMs = task.latencyMs,
                                    pipelineTrace = task.pipelineTrace
                                )
                            } else if (replyText.isBlank()) {
                                viewModelScope.launch { releaseSharedAiRequest(task.id) }
                            }
                        } else {
                            viewModelScope.launch { releaseSharedAiRequest(task.id) }
                            _chatStreamState.value = ChatStreamState.Error(
                                message = task.errorMessage ?: "Neon AI background task failed."
                            )
                        }
                    }

                    BackgroundTaskType.BLUEPRINT -> {
                        if (task.status == BackgroundTaskStatus.COMPLETED) {
                            val blueprint = task.toStructuredBlueprintOrNull()
                            if (blueprint != null) {
                                if (_labPrompt.value.isBlank()) {
                                    _labPrompt.value = task.prompt
                                }
                                _labUiState.value = LabUiState.Success(blueprint)
                                syncQuotaMirrors(
                                    quotaDelegate.recordCompletedExternalTaskImmediate(
                                        requestId = task.id,
                                        tierAtLaunch = task.membershipTier
                                    )
                                )
                                recordTelemetry(
                                    feature = "Prompt Lab (Background JSON)",
                                    engineUsed = task.activeEngine,
                                    fallbackTriggered = task.fallbackTriggered,
                                    detail = task.pipelineTrace?.auditNote ?: task.fallbackReason ?: "Synthesized via 3-stage pipeline",
                                    latencyMs = task.latencyMs,
                                    pipelineTrace = task.pipelineTrace
                                )
                            } else {
                                viewModelScope.launch { releaseSharedAiRequest(task.id) }
                            }
                        } else {
                            viewModelScope.launch { releaseSharedAiRequest(task.id) }
                            _labUiState.value = LabUiState.Error(
                                task.errorMessage ?: "Background blueprint synthesis failed."
                            )
                        }
                    }

                    BackgroundTaskType.SHOPPER -> {
                        if (task.status == BackgroundTaskStatus.COMPLETED) {
                            if (_shopQuery.value.isBlank()) {
                                _shopQuery.value = task.prompt
                            }
                            _shopperState.value = NeonShopperState.Success(
                                summary = task.resultText ?: "Curated picks from the 3-stage pipeline:",
                                recommendedIds = task.recommendedIds,
                                engineUsed = task.activeEngine,
                                fallbackTriggered = task.fallbackTriggered,
                                latencyMs = task.latencyMs,
                                pipelineTrace = task.pipelineTrace
                            )
                            syncQuotaMirrors(
                                quotaDelegate.recordCompletedExternalTaskImmediate(
                                    requestId = task.id,
                                    tierAtLaunch = task.membershipTier
                                )
                            )
                            recordTelemetry(
                                feature = "Neon Shop Concierge (Background)",
                                engineUsed = task.activeEngine,
                                fallbackTriggered = task.fallbackTriggered,
                                detail = task.pipelineTrace?.auditNote ?: task.fallbackReason ?: "Curated ${task.recommendedIds.size} Neon Shop item(s)",
                                latencyMs = task.latencyMs,
                                pipelineTrace = task.pipelineTrace
                            )
                        } else {
                            viewModelScope.launch { releaseSharedAiRequest(task.id) }
                            _shopperState.value = NeonShopperState.Error(
                                task.errorMessage ?: "Neon Shopper background task failed."
                            )
                        }
                    }
                }
                NeonBackgroundStore.markAppliedToUi(ctx, task.id)
            }
    }

    fun selectTab(tab: StudioTab) {
        _selectedTab.value = tab
    }

    fun openMembershipStore() {
        _isCheckoutOpen.value = false
        _selectedShopCategory.value = NeonShopCategory.MEMBERSHIP
        _selectedTab.value = StudioTab.SHOP
    }

    fun isFreeLimitReached(): Boolean = quotaDelegate.isFreeLimitReached()

    fun selectPersona(persona: NeonPersona) {
        _selectedPersona.value = persona
    }

    fun setRoutingMode(mode: RoutingMode) {
        _routingMode.value = mode
    }

    fun attachImage(context: Context, uri: Uri?) {
        if (uri == null) return
        _attachedImageUri.value = uri
        viewModelScope.launch {
            try {
                _attachedBitmap.value = decodeScaledBitmap(context, uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode attached image", e)
                _attachedImageUri.value = null
                _attachedBitmap.value = null
                _chatStreamState.value = ChatStreamState.Error(
                    message = "Unable to load selected image. Try another photo.",
                    canRetry = false
                )
            }
        }
    }

    fun clearAttachedImage() {
        _attachedImageUri.value = null
        _attachedBitmap.value = null
    }

    fun attachDocument(context: Context, uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            when (val result = DocumentAttachmentReader.readDocument(context, uri)) {
                is DocumentReadResult.Success -> {
                    _attachedDocument.value = result.document
                }
                is DocumentReadResult.Error -> {
                    _attachedDocument.value = null
                    _chatStreamState.value = ChatStreamState.Error(
                        message = result.message,
                        canRetry = false
                    )
                }
            }
        }
    }

    fun clearAttachedDocument() {
        _attachedDocument.value = null
    }

    fun clearChat() {
        _messages.value = emptyList()
        modelHistory.clear()
        chatHistoryTurns.clear()
        _chatStreamState.value = ChatStreamState.Idle
        _lastFailedPrompt.value = null
        clearAttachedImage()
        clearAttachedDocument()
    }

    fun launchStarter(starter: StarterPrompt) {
        _selectedPersona.value = starter.persona
        sendChatMessage(starter.prompt)
    }

    fun retryLastMessage() {
        val last = _lastFailedPrompt.value ?: return
        sendChatMessage(last.first, overrideBitmap = last.second, isRetry = true)
    }

    fun sendChatMessage(
        rawPrompt: String,
        overrideBitmap: Bitmap? = null,
        isRetry: Boolean = false
    ) {
        val trimmed = rawPrompt.trim()
        val imageBitmap = overrideBitmap ?: _attachedBitmap.value
        val imageUri = if (overrideBitmap != null) null else _attachedImageUri.value
        val attachedDoc = if (isRetry) null else _attachedDocument.value
        if (trimmed.isEmpty() && imageBitmap == null && attachedDoc == null) return

        val baseUserDisplay = when {
            trimmed.isNotEmpty() && attachedDoc != null -> "📎 ${attachedDoc.displayName}\n$trimmed"
            trimmed.isNotEmpty() -> trimmed
            attachedDoc != null -> "📎 ${attachedDoc.displayName} — Summarize and highlight key insights."
            else -> "Analyze this image and describe key details."
        }
        val effectivePrompt = when {
            attachedDoc?.isPdf == true -> trimmed.ifEmpty { "Summarize this PDF document and highlight key insights." }
            attachedDoc != null -> DocumentAttachmentReader.formatTextDocumentPrompt(trimmed, attachedDoc)
            else -> trimmed.ifEmpty { "Analyze this image and describe key details." }
        }
        val pdfBytes = attachedDoc?.pdfBytes
        _lastFailedPrompt.value = baseUserDisplay to imageBitmap

        val activePersona = _selectedPersona.value
        val activeRouting = _routingMode.value
        val activeTier = _membershipTier.value
        if (isFreeLimitReached()) {
            _chatStreamState.value = ChatStreamState.Error(
                message = NeonQuotaDelegate.buildLimitReachedMessage(
                    activeTier.freeRequestLimit ?: NeonQuotaState.DEFAULT_FREE_DAILY_LIMIT,
                    quotaDelegate.quotaState.value
                ),
                canRetry = false
            )
            return
        }

        val optimisticMsgId = UUID.randomUUID().toString()
        if (!isRetry) {
            val userMessage = ChatMessage(
                id = optimisticMsgId,
                isUser = true,
                text = baseUserDisplay,
                imageUri = imageUri,
                imageBitmap = imageBitmap,
                timestampLabel = currentTimestamp()
            )
            _messages.value = _messages.value + userMessage
        }

        clearAttachedImage()
        clearAttachedDocument()

        val contextualPrompt = composePromptWithContext(effectivePrompt)
        val ctx = appContext
        val isImageRequest = pdfBytes == null && NeonAiEngine.isImageGenerationPrompt(effectivePrompt)
        val initialEngine = when {
            isImageRequest -> EngineUsed.NANO_BANANA_3
            activeRouting == RoutingMode.TURBO_BACKUP -> EngineUsed.GEMINI_4_HYDROGEN
            else -> EngineUsed.GEMINI_4_NEON
        }

        // PDF binary payloads and image-generation requests run directly in foreground
        // (never serialized into the text-only WorkManager/SharedPreferences queue).
        if (ctx != null && _backgroundExecutionEnabled.value && pdfBytes == null && !isImageRequest) {
            val taskId = NeonAiWorker.newTaskId()
            _chatStreamState.value = ChatStreamState.Connecting(initialEngine)
            viewModelScope.launch {
                val denyMessage = authorizeSharedAiRequest("chat", taskId)
                if (denyMessage != null) {
                    if (!isRetry) {
                        _messages.value = _messages.value.filterNot { it.id == optimisticMsgId }
                    }
                    _chatStreamState.value = ChatStreamState.Error(message = denyMessage, canRetry = false)
                    return@launch
                }
                if (!isRetry) {
                    _messages.value = _messages.value.map {
                        if (it.id == optimisticMsgId) it.copy(id = "user_$taskId") else it
                    }
                }
                NeonAiWorker.enqueueTask(
                    context = ctx,
                    record = BackgroundTaskRecord(
                        id = taskId,
                        type = BackgroundTaskType.CHAT,
                        prompt = contextualPrompt,
                        personaId = activePersona.id,
                        routingMode = activeRouting,
                        membershipTier = activeTier,
                        historyTurns = chatHistoryTurns.toList()
                    ),
                    attachedBitmap = imageBitmap
                )
            }
            return
        }

        _chatStreamState.value = if (isImageRequest) {
            ChatStreamState.Connecting(
                targetEngine = EngineUsed.NANO_BANANA_3,
                pipelineStage = PipelineStage.PARAPHRASING,
                statusMessage = "Generating image with Nano Banana 3 (fast mode • 45s max)…"
            )
        } else {
            ChatStreamState.Connecting(initialEngine, PipelineStage.RESEARCHING)
        }
        val requestId = "${if (isImageRequest) "img" else "chat"}_${UUID.randomUUID().toString().take(12)}"

        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                if (isImageRequest) {
                    val denyMessage = authorizeSharedAiRequest("chat", requestId)
                    if (denyMessage != null) {
                        if (!isRetry) {
                            _messages.value = _messages.value.filterNot { it.id == optimisticMsgId }
                        }
                        _chatStreamState.value = ChatStreamState.Error(message = denyMessage, canRetry = false)
                        return@launch
                    }
                    quotaReserved = true

                    val imgResult = engine.generateImageWithFallback(
                        prompt = effectivePrompt,
                        referenceImage = imageBitmap,
                        onStatusChange = { engineUsed, isFallback, reason ->
                            _chatStreamState.value = ChatStreamState.Connecting(
                                targetEngine = engineUsed,
                                pipelineStage = PipelineStage.PARAPHRASING,
                                statusMessage = if (isFallback) {
                                    "Switching to Nano Banana 2 backup${reason?.let { " ($it)" } ?: ""}…"
                                } else {
                                    "Generating image with Nano Banana 3 (fast mode • 45s max)…"
                                }
                            )
                        }
                    )
                    completed = true
                    val secondsLabel = String.format(Locale.US, "%.1f", imgResult.latencyMs / 1000.0)
                    val caption = if (imgResult.fallbackTriggered) {
                        "Generated with Nano Banana 2 backup in ${secondsLabel}s."
                    } else {
                        "Generated with Nano Banana 3 in ${secondsLabel}s."
                    }
                    appendConversationTurn(
                        userText = effectivePrompt,
                        modelText = caption,
                        imageBitmap = imageBitmap
                    )
                    _messages.value = _messages.value + ChatMessage(
                        id = UUID.randomUUID().toString(),
                        isUser = false,
                        text = caption,
                        imageBitmap = imgResult.value,
                        engineUsed = imgResult.engineUsed,
                        fallbackTriggered = imgResult.fallbackTriggered,
                        fallbackReason = imgResult.fallbackReason,
                        latencyMs = imgResult.latencyMs,
                        timestampLabel = currentTimestamp()
                    )
                    _chatStreamState.value = ChatStreamState.Idle
                    _lastFailedPrompt.value = null
                    recordTelemetry(
                        feature = "Image Generation (${imgResult.engineUsed.displayName})",
                        engineUsed = imgResult.engineUsed,
                        fallbackTriggered = imgResult.fallbackTriggered,
                        detail = if (imgResult.fallbackTriggered && !imgResult.fallbackReason.isNullOrBlank()) {
                            "Backup used: ${imgResult.fallbackReason}"
                        } else {
                            "Fast 1K image (MINIMAL thinking, 45s SLA)"
                        },
                        latencyMs = imgResult.latencyMs
                    )
                    return@launch
                }
                // Route text, image, and PDF chats (<=4 MB) through the authenticated backend proxy
                // when ready so quota reservation, commit, and refund are strictly server-enforced.
                val hasAttachment = imageBitmap != null || pdfBytes != null
                val encodedAttachment = if (backendAiClient.isReady && hasAttachment) {
                    encodeBackendAttachment(imageBitmap, pdfBytes)
                } else {
                    null
                }
                if (backendAiClient.isReady && (!hasAttachment || encodedAttachment != null)) {
                    val startMs = System.currentTimeMillis()
                    _chatStreamState.value = ChatStreamState.Connecting(
                        targetEngine = initialEngine,
                        pipelineStage = PipelineStage.PARAPHRASING
                    )
                    val historyTurns = modelHistory.toList().mapNotNull { content ->
                        val text = content.parts
                            .filterIsInstance<com.google.firebase.ai.type.TextPart>()
                            .joinToString("\n") { it.text }
                            .trim()
                        if (text.isEmpty()) null
                        else BackendChatHistoryTurn(
                            role = if (content.role == "model") "model" else "user",
                            text = text
                        )
                    }
                    when (val proxyResult = backendAiClient.generateReply(
                        prompt = contextualPrompt,
                        systemInstruction = activePersona.systemInstruction,
                        history = historyTurns,
                        module = "chat",
                        requestId = requestId,
                        attachment = encodedAttachment,
                        provider = backendConnectionManager.currentAiProvider(),
                        model = backendConnectionManager.currentAiModel()
                    )) {
                        is BackendChatResult.Success -> {
                            proxyResult.quota?.let { snap ->
                                syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap, requestId))
                            }
                            completed = true
                            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            appendConversationTurn(
                                userText = effectivePrompt,
                                modelText = proxyResult.text,
                                imageBitmap = imageBitmap
                            )
                            val providerTag = "${proxyResult.providerName} • ${proxyResult.model}"
                            _messages.value = _messages.value + ChatMessage(
                                id = UUID.randomUUID().toString(),
                                isUser = false,
                                text = proxyResult.text,
                                engineUsed = initialEngine,
                                fallbackTriggered = proxyResult.fallbackUsed,
                                fallbackReason = proxyResult.fallbackReason,
                                latencyMs = elapsedMs,
                                timestampLabel = currentTimestamp(),
                                pipelineTrace = null,
                                providerLabel = providerTag
                            )
                            recordTelemetry(
                                feature = "Studio Chat (${proxyResult.providerName})",
                                engineUsed = initialEngine,
                                fallbackTriggered = proxyResult.fallbackUsed,
                                detail = buildString {
                                    append("${proxyResult.providerName} (${proxyResult.model})")
                                    if (proxyResult.fallbackUsed && !proxyResult.fallbackReason.isNullOrBlank()) {
                                        append(" • Failover: ${proxyResult.fallbackReason}")
                                    }
                                },
                                latencyMs = elapsedMs
                            )
                            _chatStreamState.value = ChatStreamState.Idle
                            _lastFailedPrompt.value = null
                            return@launch
                        }

                        is BackendChatResult.QuotaExceeded -> {
                            proxyResult.quota?.let { snap ->
                                syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap))
                            }
                            if (!isRetry) {
                                _messages.value = _messages.value.filterNot { it.id == optimisticMsgId }
                            }
                            _chatStreamState.value = ChatStreamState.Error(
                                message = proxyResult.message,
                                canRetry = false
                            )
                            return@launch
                        }

                        is BackendChatResult.AuthRejected -> {
                            if (!isRetry) {
                                _messages.value = _messages.value.filterNot { it.id == optimisticMsgId }
                            }
                            _chatStreamState.value = ChatStreamState.Error(
                                message = proxyResult.message,
                                canRetry = false
                            )
                            return@launch
                        }

                        is BackendChatResult.Failure -> {
                            _chatStreamState.value = ChatStreamState.Error(
                                message = proxyResult.message,
                                canRetry = true
                            )
                            return@launch
                        }

                        is BackendChatResult.NotConfigured -> {
                            // Server has no GEMINI_API_KEY configured; fall back to cooperative flow below.
                        }
                    }
                }

                val denyMessage = authorizeSharedAiRequest("chat", requestId)
                if (denyMessage != null) {
                    if (!isRetry) {
                        _messages.value = _messages.value.filterNot { it.id == optimisticMsgId }
                    }
                    _chatStreamState.value = ChatStreamState.Error(message = denyMessage, canRetry = false)
                    return@launch
                }
                quotaReserved = true

                var latestFailoverReason: String? = null
                val triResult = pipeline.executeFullPipeline(
                    userRequest = contextualPrompt,
                    taskContext = "Studio Chat (${activePersona.title})",
                    hasAttachedImage = imageBitmap != null || pdfBytes != null,
                    expectJson = false,
                    onStageChanged = { stage ->
                        _chatStreamState.value = ChatStreamState.Connecting(
                            targetEngine = initialEngine,
                            pipelineStage = stage
                        )
                    },
                    runGeminiParaphrase = { researchNotes ->
                        engine.streamChatTurn(
                            history = modelHistory.toList(),
                            userText = contextualPrompt,
                            attachedImage = imageBitmap,
                            persona = activePersona,
                            routingMode = activeRouting,
                            membershipTier = activeTier,
                            researchNotes = researchNotes,
                            onStatusChange = { engineUsed, isFallback, reason ->
                                if (isFallback && reason != null) {
                                    latestFailoverReason = reason
                                }
                                _chatStreamState.value = if (_chatStreamState.value is ChatStreamState.Streaming && !isFallback) {
                                    _chatStreamState.value
                                } else {
                                    ChatStreamState.Connecting(engineUsed, PipelineStage.PARAPHRASING)
                                }
                            },
                            onChunkText = { partial, engineUsed, isFallback, _ ->
                                _chatStreamState.value = ChatStreamState.Streaming(
                                    partialText = partial,
                                    activeEngine = engineUsed,
                                    fallbackTriggered = isFallback,
                                    fallbackReason = latestFailoverReason,
                                    pipelineStage = PipelineStage.PARAPHRASING
                                )
                            },
                            attachedPdfBytes = pdfBytes
                        )
                    },
                    decodeFinal = { finalText, _, _ -> finalText }
                )

                val replyText = triResult.value
                if (replyText.isBlank()) {
                    releaseSharedAiRequest(requestId)
                    _chatStreamState.value = ChatStreamState.Error("Neon AI returned an empty response.")
                    return@launch
                }

                completed = true
                // Append clean turn to bounded multi-turn history after successful completion
                appendConversationTurn(
                    userText = effectivePrompt,
                    modelText = replyText,
                    imageBitmap = imageBitmap
                )

                val assistantMessage = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = replyText,
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    fallbackReason = triResult.fallbackReason ?: latestFailoverReason,
                    latencyMs = triResult.totalLatencyMs,
                    timestampLabel = currentTimestamp(),
                    pipelineTrace = triResult.trace
                )
                _messages.value = _messages.value + assistantMessage
                _chatStreamState.value = ChatStreamState.Idle
                _lastFailedPrompt.value = null

                recordTelemetry(
                    feature = "Studio Chat (${activePersona.title})",
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    detail = triResult.trace.auditNote,
                    latencyMs = triResult.totalLatencyMs,
                    pipelineTrace = triResult.trace
                )
            } catch (e: TimeoutCancellationException) {
                if (quotaReserved && !completed) releaseSharedAiRequest(requestId)
                if (isImageRequest) {
                    Log.e(TAG, "Image generation timed out after 45s across Nano Banana 3 and Nano Banana 2", e)
                    _chatStreamState.value = ChatStreamState.Error(
                        "Image generation timed out after 45s on Nano Banana 3 and Nano Banana 2 backup. Try a simpler prompt and retry."
                    )
                } else {
                    Log.e(TAG, "Chat generation timed out after Gemini 4 Hydrogen backup attempt", e)
                    _chatStreamState.value = ChatStreamState.Error(
                        "Both Gemini 4 Neon and Gemini 4 Hydrogen timed out. Check connection and retry."
                    )
                }
            } catch (e: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseSharedAiRequest(requestId) }
                }
                throw e
            } catch (e: Exception) {
                if (quotaReserved && !completed) releaseSharedAiRequest(requestId)
                Log.e(TAG, "Chat generation failed", e)
                _chatStreamState.value = ChatStreamState.Error(
                    e.localizedMessage ?: "Neon AI encountered an unexpected error."
                )
            }
        }
    }

    fun updateLabPrompt(value: String) {
        _labPrompt.value = value
    }

    fun generateBlueprint(customTopic: String? = null) {
        val topic = (customTopic ?: _labPrompt.value).trim()
        if (topic.isEmpty()) return
        if (customTopic != null) {
            _labPrompt.value = customTopic
        }

        val activeRouting = _routingMode.value
        val activeTier = _membershipTier.value
        if (isFreeLimitReached()) {
            _labUiState.value = LabUiState.Error(
                NeonQuotaDelegate.buildLimitReachedMessage(
                    activeTier.freeRequestLimit ?: NeonQuotaState.DEFAULT_FREE_DAILY_LIMIT,
                    quotaDelegate.quotaState.value
                )
            )
            return
        }
        _labUiState.value = LabUiState.Loading

        val ctx = appContext
        if (ctx != null && _backgroundExecutionEnabled.value) {
            val taskId = NeonAiWorker.newTaskId()
            viewModelScope.launch {
                val denyMessage = authorizeSharedAiRequest("coding", taskId)
                if (denyMessage != null) {
                    _labUiState.value = LabUiState.Error(denyMessage)
                    return@launch
                }
                NeonAiWorker.enqueueTask(
                    context = ctx,
                    record = BackgroundTaskRecord(
                        id = taskId,
                        type = BackgroundTaskType.BLUEPRINT,
                        prompt = topic,
                        personaId = _selectedPersona.value.id,
                        routingMode = activeRouting,
                        membershipTier = activeTier
                    )
                )
            }
            return
        }

        val requestId = "lab_${UUID.randomUUID().toString().take(12)}"
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                if (backendAiClient.isReady) {
                    val startMs = System.currentTimeMillis()
                    val blueprintPrompt = """
                        Create an actionable, futuristic Neon Blueprint as a single JSON object with keys:
                        "title" (string), "category" (string), "complexity" ("Rapid" | "Balanced" | "Deep Stack"), "summary" (string), "highlights" (string array, 3-5 items), "actionSteps" (string array, 3-5 items).
                        Request:
                        "$topic"
                    """.trimIndent()
                    when (val proxyResult = backendAiClient.generateReply(
                        prompt = blueprintPrompt,
                        systemInstruction = "You are Neon AI Blueprint Synthesizer. Return strictly valid JSON.",
                        history = emptyList(),
                        module = "coding",
                        requestId = requestId,
                        responseMimeType = "application/json",
                        provider = backendConnectionManager.currentAiProvider(),
                        model = backendConnectionManager.currentAiModel()
                    )) {
                        is BackendChatResult.Success -> {
                            proxyResult.quota?.let { snap ->
                                syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap, requestId))
                            }
                            completed = true
                            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            val blueprint = engine.parseBlueprintJson(
                                rawJson = proxyResult.text,
                                engineUsed = EngineUsed.GEMINI_4_NEON,
                                fallbackTriggered = proxyResult.fallbackUsed,
                                fallbackReason = proxyResult.fallbackReason,
                                latencyMs = elapsedMs
                            )
                            _labUiState.value = LabUiState.Success(blueprint)
                            recordTelemetry(
                                feature = "Prompt Lab (${proxyResult.providerName} JSON)",
                                engineUsed = EngineUsed.GEMINI_4_NEON,
                                fallbackTriggered = proxyResult.fallbackUsed,
                                detail = "Verified via ${proxyResult.providerName} (${proxyResult.model})",
                                latencyMs = elapsedMs
                            )
                            return@launch
                        }

                        is BackendChatResult.QuotaExceeded -> {
                            proxyResult.quota?.let { snap ->
                                syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap))
                            }
                            _labUiState.value = LabUiState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.AuthRejected -> {
                            _labUiState.value = LabUiState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.Failure -> {
                            _labUiState.value = LabUiState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.NotConfigured -> Unit
                    }
                }

                val denyMessage = authorizeSharedAiRequest("coding", requestId)
                if (denyMessage != null) {
                    _labUiState.value = LabUiState.Error(denyMessage)
                    return@launch
                }
                quotaReserved = true
                val triResult = pipeline.executeFullPipeline(
                    userRequest = topic,
                    taskContext = "Structured JSON Blueprint",
                    expectJson = true,
                    runGeminiParaphrase = { researchNotes ->
                        engine.generateBlueprintRawJson(
                            topic = topic,
                            routingMode = activeRouting,
                            membershipTier = activeTier,
                            researchNotes = researchNotes
                        )
                    },
                    decodeFinal = { finalJson, trace, geminiResult ->
                        engine.parseBlueprintJson(
                            rawJson = finalJson,
                            engineUsed = geminiResult.engineUsed,
                            fallbackTriggered = geminiResult.fallbackTriggered,
                            fallbackReason = geminiResult.fallbackReason,
                            latencyMs = geminiResult.latencyMs,
                            pipelineTrace = trace
                        )
                    }
                )
                completed = true
                _labUiState.value = LabUiState.Success(
                    triResult.value.copy(latencyMs = triResult.totalLatencyMs)
                )
                recordTelemetry(
                    feature = "Prompt Lab (3-Stage JSON)",
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    detail = triResult.trace.auditNote,
                    latencyMs = triResult.totalLatencyMs,
                    pipelineTrace = triResult.trace
                )
            } catch (e: TimeoutCancellationException) {
                if (quotaReserved && !completed) releaseSharedAiRequest(requestId)
                Log.e(TAG, "Blueprint generation timed out after fallback attempt", e)
                _labUiState.value = LabUiState.Error(
                    "Blueprint synthesis timed out after fallback. Please try again."
                )
            } catch (e: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseSharedAiRequest(requestId) }
                }
                throw e
            } catch (e: Exception) {
                if (quotaReserved && !completed) releaseSharedAiRequest(requestId)
                Log.e(TAG, "Failed to generate structured blueprint", e)
                _labUiState.value = LabUiState.Error(
                    e.localizedMessage ?: "Failed to generate structured blueprint."
                )
            }
        }
    }

    fun sendBlueprintToChat(topicSummary: String) {
        _selectedTab.value = StudioTab.STUDIO
        sendChatMessage("Expand on this Neon Blueprint with concrete implementation details:\n$topicSummary")
    }

    fun selectShopCategory(category: NeonShopCategory) {
        _selectedShopCategory.value = category
    }

    fun updateShopQuery(value: String) {
        _shopQuery.value = value
    }

    fun addToCart(product: NeonProduct) {
        val current = _cartItems.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.product.id == product.id }
        if (existingIdx >= 0) {
            val item = current[existingIdx]
            current[existingIdx] = item.copy(quantity = (item.quantity + 1).coerceAtMost(20))
        } else {
            current.add(CartItem(product = product, quantity = 1))
        }
        _cartItems.value = current
    }

    fun updateCartQuantity(productId: String, delta: Int) {
        val updated = _cartItems.value.mapNotNull { item ->
            if (item.product.id != productId) {
                item
            } else {
                val nextQty = item.quantity + delta
                if (nextQty <= 0) null else item.copy(quantity = nextQty.coerceAtMost(20))
            }
        }
        _cartItems.value = updated
        if (updated.isEmpty()) {
            _isCheckoutOpen.value = false
        }
    }

    fun setCheckoutOpen(open: Boolean) {
        _isCheckoutOpen.value = open && _cartItems.value.isNotEmpty()
    }

    fun askNeonShopper(customQuery: String? = null) {
        val query = (customQuery ?: _shopQuery.value).trim()
        if (query.isEmpty()) return
        if (customQuery != null) {
            _shopQuery.value = customQuery
        }

        val activeRouting = _routingMode.value
        val activeTier = _membershipTier.value
        if (isFreeLimitReached()) {
            _shopperState.value = NeonShopperState.Error(
                NeonQuotaDelegate.buildLimitReachedMessage(
                    activeTier.freeRequestLimit ?: NeonQuotaState.DEFAULT_FREE_DAILY_LIMIT,
                    quotaDelegate.quotaState.value
                )
            )
            return
        }
        _shopperState.value = NeonShopperState.Loading

        val ctx = appContext
        if (ctx != null && _backgroundExecutionEnabled.value) {
            val taskId = NeonAiWorker.newTaskId()
            viewModelScope.launch {
                val denyMessage = authorizeSharedAiRequest("shopper", taskId)
                if (denyMessage != null) {
                    _shopperState.value = NeonShopperState.Error(denyMessage)
                    return@launch
                }
                NeonAiWorker.enqueueTask(
                    context = ctx,
                    record = BackgroundTaskRecord(
                        id = taskId,
                        type = BackgroundTaskType.SHOPPER,
                        prompt = query,
                        personaId = _selectedPersona.value.id,
                        routingMode = activeRouting,
                        membershipTier = activeTier
                    )
                )
            }
            return
        }

        val requestId = "shop_${UUID.randomUUID().toString().take(12)}"
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                if (backendAiClient.isReady) {
                    val startMs = System.currentTimeMillis()
                    val catalogLines = neonShopCatalog.joinToString("\n") { product ->
                        "- id=${product.id} | name=${product.name} | category=${product.category.label} | price=$${product.priceCents / 100.0} | ${product.subtitle}"
                    }
                    val shopperPrompt = """
                        User request: "$query"
                        Available Neon Shop catalog:
                        $catalogLines
                        Return strictly valid JSON with keys "summary" (string) and "recommendedIds" (array of 1 to 3 exact product IDs from the catalog above).
                    """.trimIndent()
                    when (val proxyResult = backendAiClient.generateReply(
                        prompt = shopperPrompt,
                        systemInstruction = "You are the Gemini 4 Neon Personal Shopper for Neon Shop. Recommend only IDs present in the catalog.",
                        history = emptyList(),
                        module = "shopper",
                        requestId = requestId,
                        responseMimeType = "application/json",
                        provider = backendConnectionManager.currentAiProvider(),
                        model = backendConnectionManager.currentAiModel()
                    )) {
                        is BackendChatResult.Success -> {
                            proxyResult.quota?.let { snap ->
                                syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap, requestId))
                            }
                            completed = true
                            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            val (summary, ids) = engine.parseShopperJson(proxyResult.text, neonShopCatalog)
                            _shopperState.value = NeonShopperState.Success(
                                summary = summary,
                                recommendedIds = ids,
                                engineUsed = EngineUsed.GEMINI_4_NEON,
                                fallbackTriggered = proxyResult.fallbackUsed,
                                latencyMs = elapsedMs
                            )
                            recordTelemetry(
                                feature = "Neon Shop Concierge (${proxyResult.providerName})",
                                engineUsed = EngineUsed.GEMINI_4_NEON,
                                fallbackTriggered = proxyResult.fallbackUsed,
                                detail = "Verified via ${proxyResult.providerName} (${proxyResult.model})",
                                latencyMs = elapsedMs
                            )
                            return@launch
                        }

                        is BackendChatResult.QuotaExceeded -> {
                            proxyResult.quota?.let { snap ->
                                syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap))
                            }
                            _shopperState.value = NeonShopperState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.AuthRejected -> {
                            _shopperState.value = NeonShopperState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.Failure -> {
                            _shopperState.value = NeonShopperState.Error(proxyResult.message)
                            return@launch
                        }

                        is BackendChatResult.NotConfigured -> Unit
                    }
                }

                val denyMessage = authorizeSharedAiRequest("shopper", requestId)
                if (denyMessage != null) {
                    _shopperState.value = NeonShopperState.Error(denyMessage)
                    return@launch
                }
                quotaReserved = true
                val triResult = pipeline.executeFullPipeline(
                    userRequest = query,
                    taskContext = "Neon Shop Recommendation JSON",
                    expectJson = true,
                    runGeminiParaphrase = { researchNotes ->
                        engine.recommendShopRawJson(
                            query = query,
                            catalog = neonShopCatalog,
                            routingMode = activeRouting,
                            researchNotes = researchNotes
                        )
                    },
                    decodeFinal = { finalJson, _, _ ->
                        engine.parseShopperJson(finalJson, neonShopCatalog)
                    }
                )
                completed = true
                val (summary, ids) = triResult.value
                _shopperState.value = NeonShopperState.Success(
                    summary = summary,
                    recommendedIds = ids,
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    latencyMs = triResult.totalLatencyMs,
                    pipelineTrace = triResult.trace
                )
                recordTelemetry(
                    feature = "Neon Shop Concierge (3-Stage)",
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    detail = triResult.trace.auditNote,
                    latencyMs = triResult.totalLatencyMs,
                    pipelineTrace = triResult.trace
                )
            } catch (e: TimeoutCancellationException) {
                if (quotaReserved && !completed) releaseSharedAiRequest(requestId)
                Log.e(TAG, "Neon Shopper timed out after fallback attempt", e)
                _shopperState.value = NeonShopperState.Error(
                    "Neon Shopper timed out. Please try again."
                )
            } catch (e: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseSharedAiRequest(requestId) }
                }
                throw e
            } catch (e: Exception) {
                if (quotaReserved && !completed) releaseSharedAiRequest(requestId)
                Log.e(TAG, "Neon Shopper failed", e)
                _shopperState.value = NeonShopperState.Error(
                    e.localizedMessage ?: "Neon Shopper failed to curate items."
                )
            }
        }
    }

    fun addRecommendedItemsToCart(ids: List<String>) {
        val lookup = neonShopCatalog.associateBy { it.id }
        ids.forEach { id ->
            lookup[id]?.let { addToCart(it) }
        }
    }

    fun addCustomPaymentToCart(payee: String, reference: String, amountCents: Int) {
        val cleanPayee = payee.trim()
        if (cleanPayee.isEmpty() || amountCents <= 0) return
        val subtitle = if (reference.isNotBlank()) {
            "Custom payment • Ref: ${reference.trim()} (Demo)"
        } else {
            "Custom payment / bill item (Demo)"
        }
        val product = NeonProduct(
            id = "custom_pay_${UUID.randomUUID().toString().take(8)}",
            name = cleanPayee,
            subtitle = subtitle,
            category = NeonShopCategory.BILLS,
            priceCents = amountCents,
            badge = "CUSTOM PAY"
        )
        addToCart(product)
    }

    fun addCustomFlightToCart(
        passengerName: String,
        originCode: String,
        destCode: String,
        departureDate: String,
        cabinClass: String,
        fareCents: Int,
        carrierCode: String = "UA"
    ) {
        val from = originCode.trim().uppercase().take(3)
        val to = destCode.trim().uppercase().take(3)
        if (from.length != 3 || to.length != 3 || fareCents <= 0) return
        val carrier = AirlineDirectory.findByCode(carrierCode)
        val flightNum = "${carrier.code} ${(100..899).random()}"
        val details = FlightDetails(
            originCode = from,
            originCity = "$from Terminal",
            destCode = to,
            destCity = "$to Terminal",
            airlineCode = carrier.code,
            airlineName = carrier.name,
            flightNumber = flightNum,
            departureDate = departureDate.trim().ifEmpty { "2026-12-24" },
            departureTime = "10:40",
            arrivalTime = "16:15",
            cabinClass = cabinClass,
            terminal = "T2",
            gate = "G${(10..38).random()}",
            passengerName = passengerName.trim().ifEmpty { "Neon Traveler" }
        )
        val product = NeonProduct(
            id = "custom_flight_${UUID.randomUUID().toString().take(8)}",
            name = "$from → $to • ${carrier.name}",
            subtitle = "${details.departureDate} • ${details.cabinClass} • ${details.passengerName}",
            category = NeonShopCategory.FLIGHTS,
            priceCents = fareCents,
            badge = "${carrier.code} • PASS PREVIEW",
            flightDetails = details
        )
        addToCart(product)
    }

    fun saveBookedAirlineTicket(
        passengerName: String,
        carrierCode: String,
        flightNumber: String,
        originCode: String,
        destCode: String,
        departureDate: String,
        pnrCode: String,
        seat: String,
        cabinClass: String
    ) {
        val from = originCode.trim().uppercase().take(3)
        val to = destCode.trim().uppercase().take(3)
        val cleanPnr = pnrCode.trim().uppercase().filter { it.isLetterOrDigit() }.take(8)
        if (from.length != 3 || to.length != 3 || cleanPnr.length < 4) return

        val carrier = AirlineDirectory.findByCode(carrierCode)
        val cleanFlightNum = flightNumber.trim().uppercase().ifEmpty { "${carrier.code} 101" }
        val cleanDate = departureDate.trim().ifEmpty { "2026-12-24" }
        val cleanPassenger = passengerName.trim().ifEmpty { "Passenger" }
        val cleanSeat = seat.trim().uppercase().ifEmpty { "12A" }

        val ticket = DemoFlightTicket(
            ticketNumber = "${carrier.code}-PNR-$cleanPnr",
            pnrCode = cleanPnr,
            passengerName = cleanPassenger,
            airlineName = carrier.name,
            flightNumber = cleanFlightNum,
            originCode = from,
            originCity = from,
            destCode = to,
            destCity = to,
            departureDate = cleanDate,
            departureTime = "Scheduled",
            arrivalTime = "Confirmed",
            boardingTime = "See Airline",
            terminal = "Intl",
            gate = "Online",
            seat = cleanSeat,
            cabinClass = cabinClass,
            isBookedConfirmation = true,
            officialCheckInUrl = carrier.checkInUrl
        )
        val receipt = NeonOrderReceipt(
            orderId = "AIR-$cleanPnr",
            itemsSummary = "${carrier.name} $cleanFlightNum ($from → $to)",
            totalCents = 0,
            cardNetwork = "Airline Direct",
            maskedLast4 = "PNR $cleanPnr",
            binPrefix = carrier.code,
            timestamp = currentTimestamp(),
            flightTickets = listOf(ticket)
        )
        _orderReceipts.value = listOf(receipt) + _orderReceipts.value.take(19)
    }

    fun searchLiveFlights(request: FlightSearchRequest) {
        flightBookingDelegate.searchLiveFlights(request)
    }

    fun selectLiveFlightOffer(offer: LiveFlightOffer?) {
        flightBookingDelegate.selectLiveFlightOffer(offer)
    }

    fun startLiveFlightCheckout(
        offer: LiveFlightOffer,
        traveler: TravelerDetails,
        onLaunchCheckoutUrl: (HostedCheckoutSession) -> Unit
    ) {
        flightBookingDelegate.startLiveFlightCheckout(
            offer = offer,
            traveler = traveler,
            onLaunchCheckoutUrl = onLaunchCheckoutUrl
        )
    }

    fun verifyPendingFlightOrder(
        explicitOrderId: String? = null,
        forceRefresh: Boolean = false
    ) {
        flightBookingDelegate.verifyPendingFlightOrder(
            explicitOrderId = explicitOrderId,
            forceRefresh = forceRefresh
        )
    }

    fun refreshPendingFlightOrderIfNeeded() {
        flightBookingDelegate.refreshPendingFlightOrderIfNeeded()
    }

    fun dismissLiveFlightCheckoutState() {
        flightBookingDelegate.dismissLiveFlightCheckoutState()
    }

    fun searchHotels(request: HotelSearchRequest) {
        hotelBookingDelegate.searchHotels(request)
    }

    fun validateAndAddCard(
        cardholderName: String,
        cardNumberInput: String,
        expiryInput: String,
        cvcInput: String
    ): CardValidationResult {
        val validation = CardValidator.validate(
            cardholderName = cardholderName,
            cardNumberInput = cardNumberInput,
            expiryInput = expiryInput,
            cvcInput = cvcInput
        )
        if (!validation.isValid) {
            return validation
        }

        val card = SavedCard(
            id = "card_${UUID.randomUUID().toString().take(8)}",
            cardholderName = cardholderName.trim(),
            network = validation.network,
            maskedLast4 = "•••• ${validation.last4}",
            binPrefix = validation.binPrefix,
            expiryLabel = expiryInput.trim(),
            addedAt = currentTimestamp()
        )
        _savedCards.value = listOf(card) + _savedCards.value
        _selectedCardId.value = card.id
        return validation
    }

    fun selectSavedCard(cardId: String) {
        if (_savedCards.value.any { it.id == cardId }) {
            _selectedCardId.value = cardId
        }
    }

    fun removeSavedCard(cardId: String) {
        val remaining = _savedCards.value.filterNot { it.id == cardId }
        _savedCards.value = remaining
        if (_selectedCardId.value == cardId) {
            _selectedCardId.value = remaining.firstOrNull()?.id
        }
    }

    fun completeCheckoutWithSelectedCard(): Boolean {
        val card = _savedCards.value.firstOrNull { it.id == _selectedCardId.value }
            ?: _savedCards.value.firstOrNull()
            ?: return false
        val currentCart = _cartItems.value
        if (currentCart.isEmpty()) return false

        finalizeCheckoutOrder(
            currentCart = currentCart,
            cardholderName = card.cardholderName,
            networkName = card.network.displayName,
            maskedLast4 = card.maskedLast4,
            binPrefix = card.binPrefix
        )
        return true
    }

    fun completeNeonCheckout(
        cardholderName: String,
        cardNumberInput: String,
        expiryInput: String,
        cvcInput: String
    ): CardValidationResult {
        val validation = CardValidator.validate(
            cardholderName = cardholderName,
            cardNumberInput = cardNumberInput,
            expiryInput = expiryInput,
            cvcInput = cvcInput
        )
        if (!validation.isValid || _cartItems.value.isEmpty()) {
            return validation
        }

        finalizeCheckoutOrder(
            currentCart = _cartItems.value,
            cardholderName = cardholderName.trim().ifEmpty { "Neon Traveler" },
            networkName = validation.network.displayName,
            maskedLast4 = "•••• ${validation.last4}",
            binPrefix = validation.binPrefix
        )
        return validation
    }

    private fun finalizeCheckoutOrder(
        currentCart: List<CartItem>,
        cardholderName: String,
        networkName: String,
        maskedLast4: String,
        binPrefix: String
    ) {
        val totalCents = currentCart.sumOf { it.product.priceCents * it.quantity }
        val itemsSummary = currentCart.joinToString(", ") { "${it.quantity}x ${it.product.name}" }
        val generatedTickets = buildDemoFlightTickets(currentCart, cardholderName)

        // Paid membership tiers (PRO / ULTRA) are NEVER granted by offline/demo checkout.
        // Entitlements only change after server-side Neon Pay or Google Play Billing verification
        // and syncing with /v1/quota.
        val receipt = NeonOrderReceipt(
            orderId = "DEMO-${UUID.randomUUID().toString().take(6).uppercase()}",
            itemsSummary = "$itemsSummary (Demo Receipt — No Charge)",
            totalCents = totalCents,
            cardNetwork = networkName,
            maskedLast4 = maskedLast4,
            binPrefix = binPrefix,
            timestamp = currentTimestamp(),
            flightTickets = generatedTickets
        )
        _orderReceipts.value = listOf(receipt) + _orderReceipts.value.take(19)
        _cartItems.value = emptyList()
        _isCheckoutOpen.value = false
    }

    private fun buildDemoFlightTickets(
        cart: List<CartItem>,
        fallbackPassenger: String
    ): List<DemoFlightTicket> {
        val seatLetters = listOf("A", "B", "C", "D", "E", "F")
        return buildList {
            cart.forEach { cartItem ->
                val flight = cartItem.product.flightDetails ?: return@forEach
                val carrier = AirlineDirectory.findByCode(flight.airlineCode)
                val baseRow = if (flight.cabinClass.contains("Business", ignoreCase = true) ||
                    flight.cabinClass.contains("First", ignoreCase = true)
                ) 3 else 14
                val pnr = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
                repeat(cartItem.quantity) { idx ->
                    val seat = "${baseRow + (idx / seatLetters.size)}${seatLetters[idx % seatLetters.size]}"
                    val ticketDigits = (100_000..999_999).random()
                    val boardingHour = flight.departureTime.substringBefore(":").toIntOrNull() ?: 10
                    val boardingTime = String.format(Locale.US, "%02d:55", (boardingHour - 1).coerceAtLeast(0))
                    add(
                        DemoFlightTicket(
                            ticketNumber = "NEON-ETKT-$ticketDigits",
                            pnrCode = pnr,
                            passengerName = if (flight.passengerName == "Neon Traveler") {
                                fallbackPassenger
                            } else {
                                flight.passengerName
                            },
                            airlineName = flight.airlineName,
                            flightNumber = flight.flightNumber,
                            originCode = flight.originCode,
                            originCity = flight.originCity,
                            destCode = flight.destCode,
                            destCity = flight.destCity,
                            departureDate = flight.departureDate,
                            departureTime = flight.departureTime,
                            arrivalTime = flight.arrivalTime,
                            boardingTime = boardingTime,
                            terminal = flight.terminal,
                            gate = flight.gate,
                            seat = seat,
                            cabinClass = flight.cabinClass,
                            isBookedConfirmation = false,
                            officialCheckInUrl = carrier.checkInUrl
                        )
                    )
                }
            }
        }
    }

    private fun recordTelemetry(
        feature: String,
        engineUsed: EngineUsed,
        fallbackTriggered: Boolean,
        detail: String,
        latencyMs: Long,
        pipelineTrace: PipelineTrace? = null
    ) {
        val event = TelemetryEvent(
            id = UUID.randomUUID().toString(),
            timestamp = currentTimestamp(),
            feature = feature,
            engineUsed = engineUsed,
            fallbackTriggered = fallbackTriggered,
            detail = detail,
            latencyMs = latencyMs,
            pipelineTrace = pipelineTrace
        )
        _telemetryEvents.value = listOf(event) + _telemetryEvents.value.take(24)
    }

    fun askAllAiCouncil(rawPrompt: String) {
        val clean = rawPrompt.trim()
        if (clean.isEmpty()) return
        if (isFreeLimitReached()) {
            _aiCouncilState.value = AiCouncilUiState.Error(
                prompt = clean,
                message = NeonQuotaDelegate.buildLimitReachedMessage(
                    _membershipTier.value.freeRequestLimit ?: NeonQuotaState.DEFAULT_FREE_DAILY_LIMIT,
                    quotaDelegate.quotaState.value
                )
            )
            return
        }
        val requestId = "council_${UUID.randomUUID().toString().take(12)}"
        _aiCouncilState.value = AiCouncilUiState.Researching(clean)
        viewModelScope.launch {
            var quotaReserved = false
            var completed = false
            try {
                val denyMessage = authorizeSharedAiRequest("research", requestId)
                if (denyMessage != null) {
                    _aiCouncilState.value = AiCouncilUiState.Error(prompt = clean, message = denyMessage)
                    return@launch
                }
                quotaReserved = true
                val result = aiCouncilClient.askAllPlatforms(clean, requestId = requestId)
                if (result is AiCouncilUiState.Error && result.quota != null) {
                    syncQuotaMirrors(quotaDelegate.applyServerSnapshot(result.quota))
                }
                val deliveredAny = result is AiCouncilUiState.Completed && result.result.completedCount > 0
                if (!deliveredAny) {
                    releaseSharedAiRequest(requestId)
                } else {
                    completed = true
                }
                _aiCouncilState.value = result
            } catch (ce: CancellationException) {
                if (quotaReserved && !completed) {
                    withContext(NonCancellable) { releaseSharedAiRequest(requestId) }
                }
                throw ce
            } catch (ex: Exception) {
                if (quotaReserved && !completed) releaseSharedAiRequest(requestId)
                _aiCouncilState.value = AiCouncilUiState.Error(
                    prompt = clean,
                    message = ex.localizedMessage ?: "Unable to reach AI Council backend."
                )
            }
        }
    }

    fun dismissAiCouncil() {
        _aiCouncilState.value = AiCouncilUiState.Idle
    }

    fun consumeOpenKingdomEvent() {
        _openKingdomEvent.value = null
    }

    fun startAgentTask(rawGoal: String) = agentRunnerDelegate.startAgentTask(rawGoal)

    fun submitAgentFlightRoute(
        stepId: String,
        origin: String,
        dest: String,
        dateIso: String,
        returnDate: String = "",
        adults: String = ""
    ): String? = agentRunnerDelegate.submitAgentFlightRoute(stepId, origin, dest, dateIso, returnDate, adults)

    fun approveAgentStep(stepId: String) = agentRunnerDelegate.approveAgentStep(stepId)
    fun skipAgentStep(stepId: String) = agentRunnerDelegate.skipAgentStep(stepId)
    fun retryAgentStep(stepId: String) = agentRunnerDelegate.retryAgentStep(stepId)
    fun dismissAgentRun() = agentRunnerDelegate.dismissAgentRun()

    private suspend fun runAgentSpecialistPrompt(
        instruction: String,
        personaOverride: NeonPersona?,
        requestId: String? = null
    ): AgentGeneratedMessage {
        val activePersona = personaOverride ?: _selectedPersona.value
        val contextualPrompt = composePromptWithContext(instruction)
        val prefix = if (personaOverride == NeonPersona.ARCHITECT) "agent_code" else "agent_out"
        if (backendAiClient.isReady && !requestId.isNullOrBlank()) {
            val startMs = System.currentTimeMillis()
            when (val proxyResult = backendAiClient.generateReply(
                prompt = contextualPrompt,
                systemInstruction = activePersona.systemInstruction,
                history = emptyList(),
                module = "agent",
                requestId = requestId,
                provider = backendConnectionManager.currentAiProvider(),
                model = backendConnectionManager.currentAiModel()
            )) {
                is BackendChatResult.Success -> {
                    proxyResult.quota?.let { snap ->
                        syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap, requestId))
                    }
                    return AgentGeneratedMessage(
                        idPrefix = prefix,
                        text = proxyResult.text,
                        engineUsed = EngineUsed.GEMINI_4_NEON,
                        fallbackTriggered = proxyResult.fallbackUsed,
                        latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    )
                }

                is BackendChatResult.QuotaExceeded -> {
                    proxyResult.quota?.let { snap ->
                        syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap))
                    }
                    throw IllegalStateException(proxyResult.message)
                }

                is BackendChatResult.AuthRejected, is BackendChatResult.Failure -> {
                    val msg = when (proxyResult) {
                        is BackendChatResult.AuthRejected -> proxyResult.message
                        is BackendChatResult.Failure -> proxyResult.message
                    }
                    throw IllegalStateException(msg)
                }

                is BackendChatResult.NotConfigured -> Unit
            }
        }
        val result = engine.streamChatTurn(
            history = emptyList(),
            userText = contextualPrompt,
            attachedImage = null,
            persona = activePersona,
            routingMode = _routingMode.value,
            membershipTier = _membershipTier.value,
            researchNotes = null,
            onStatusChange = { _, _, _ -> },
            onChunkText = { _, _, _, _ -> }
        )
        return AgentGeneratedMessage(
            idPrefix = prefix,
            text = result.value,
            engineUsed = result.engineUsed,
            fallbackTriggered = result.fallbackTriggered,
            latencyMs = result.latencyMs
        )
    }

    suspend fun proxyCoachChat(
        prompt: String,
        systemInstruction: String,
        history: List<BackendChatHistoryTurn>,
        requestId: String
    ): BackendChatResult {
        if (!backendAiClient.isReady) return BackendChatResult.NotConfigured
        val result = backendAiClient.generateReply(
            prompt = prompt,
            systemInstruction = systemInstruction,
            history = history,
            module = "football_coach",
            requestId = requestId,
            provider = backendConnectionManager.currentAiProvider(),
            model = backendConnectionManager.currentAiModel()
        )
        when (result) {
            is BackendChatResult.Success -> result.quota?.let { snap ->
                syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap, requestId))
            }
            is BackendChatResult.QuotaExceeded -> result.quota?.let { snap ->
                syncQuotaMirrors(quotaDelegate.applyServerSnapshot(snap))
            }
            else -> Unit
        }
        return result
    }

    private fun encodeBackendAttachment(
        imageBitmap: Bitmap?,
        pdfBytes: ByteArray?
    ): BackendChatAttachment? {
        if (pdfBytes != null && pdfBytes.isNotEmpty()) {
            if (pdfBytes.size > MAX_BACKEND_ATTACHMENT_BYTES) return null
            return BackendChatAttachment(
                mimeType = "application/pdf",
                dataBase64 = Base64.encodeToString(pdfBytes, Base64.NO_WRAP)
            )
        }
        if (imageBitmap != null) {
            val stream = ByteArrayOutputStream()
            imageBitmap.compress(Bitmap.CompressFormat.JPEG, 82, stream)
            var bytes = stream.toByteArray()
            if (bytes.size > MAX_BACKEND_ATTACHMENT_BYTES) {
                stream.reset()
                imageBitmap.compress(Bitmap.CompressFormat.JPEG, 60, stream)
                bytes = stream.toByteArray()
            }
            if (bytes.isEmpty() || bytes.size > MAX_BACKEND_ATTACHMENT_BYTES) return null
            return BackendChatAttachment(
                mimeType = "image/jpeg",
                dataBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            )
        }
        return null
    }

    private fun currentTimestamp(): String = timeFormat.format(Date())

    companion object {
        private const val MAX_CHAT_HISTORY_ENTRIES = 24
        private const val MAX_BACKEND_ATTACHMENT_BYTES = 4 * 1024 * 1024
        private const val CONTEXT_BOUNDARY_MARKER = "USER MESSAGE:"
    }
}
