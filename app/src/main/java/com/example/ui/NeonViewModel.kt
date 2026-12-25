package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.agent.AgentIntentClient
import com.example.agent.AgentRun
import com.example.agent.AgentRunStatus
import com.example.agent.AgentStep
import com.example.agent.AgentStepStatus
import com.example.agent.AgentToolType
import com.example.agent.BackendIntentResult
import com.example.agent.NeonAgentPlanner
import com.example.agent.NeonToolRegistry
import com.example.agent.ToolActionOutput
import com.example.agent.ToolExecutionResult
import com.example.ai.AiCouncilClient
import com.example.ai.AiCouncilUiState
import com.example.ai.AttachedDocument
import com.example.ai.DocumentAttachmentReader
import com.example.ai.DocumentReadResult
import com.example.ai.NeonAiEngine
import com.example.ai.TriModelPipeline
import com.example.ai.decodeScaledBitmap
import com.example.commerce.CardValidationResult
import com.example.commerce.CardValidator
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
import com.example.net.BackendConnectionManager
import com.example.net.BackendStatusUiState
import com.example.preferences.NeonMemoryContext
import com.example.preferences.NeonPreferencesStore
import com.example.travel.AirlineDirectory
import com.example.travel.FlightBookingClient
import com.example.travel.FlightSearchRequest
import com.example.travel.HostedCheckoutSession
import com.example.travel.LiveFlightCheckoutUiState
import com.example.travel.LiveFlightOffer
import com.example.travel.LiveFlightOrderStatus
import com.example.travel.LiveFlightResult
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
    val backendConnectionManager: BackendConnectionManager = BackendConnectionManager()
) : ViewModel() {

    private val flightBookingClient: FlightBookingClient = flightBookingClient ?: FlightBookingClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() }
    )
    private val aiCouncilClient: AiCouncilClient = aiCouncilClient ?: AiCouncilClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() }
    )
    private val agentIntentClient: AgentIntentClient = agentIntentClient ?: AgentIntentClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() }
    )
    val footballDataClient: FootballDataClient = FootballDataClient(
        baseUrlProvider = { backendConnectionManager.currentBaseUrl() },
        authTokenProvider = { backendConnectionManager.currentAuthToken() }
    )

    val backendBaseUrl: StateFlow<String?> = backendConnectionManager.baseUrl
    val backendStatusState: StateFlow<BackendStatusUiState> = backendConnectionManager.statusState
    val hasBackendSessionToken: StateFlow<Boolean> = backendConnectionManager.hasSessionToken

    private var appContext: Context? = null
    private var prefsStore: NeonPreferencesStore? = null
    private var backgroundObserverJob: Job? = null

    private val _isDarkTheme = MutableStateFlow(true)
    val isDarkTheme: StateFlow<Boolean> = _isDarkTheme.asStateFlow()

    private val _autoSpeakEnabled = MutableStateFlow(false)
    val autoSpeakEnabled: StateFlow<Boolean> = _autoSpeakEnabled.asStateFlow()

    private val _memoryEnabled = MutableStateFlow(true)
    val memoryEnabled: StateFlow<Boolean> = _memoryEnabled.asStateFlow()

    private val _requireActionConfirmation = MutableStateFlow(true)
    val requireActionConfirmation: StateFlow<Boolean> = _requireActionConfirmation.asStateFlow()

    private val _memories = MutableStateFlow<List<NeonMemoryItem>>(emptyList())
    val memories: StateFlow<List<NeonMemoryItem>> = _memories.asStateFlow()

    private val _customPersonas = MutableStateFlow<List<CustomPersona>>(emptyList())
    val customPersonas: StateFlow<List<CustomPersona>> = _customPersonas.asStateFlow()

    private val _activeCustomPersonaId = MutableStateFlow<String?>(null)
    val activeCustomPersonaId: StateFlow<String?> = _activeCustomPersonaId.asStateFlow()

    private val _plannerTasks = MutableStateFlow<List<PlannerTask>>(emptyList())
    val plannerTasks: StateFlow<List<PlannerTask>> = _plannerTasks.asStateFlow()

    private val _activeAgentRun = MutableStateFlow<AgentRun?>(null)
    val activeAgentRun: StateFlow<AgentRun?> = _activeAgentRun.asStateFlow()

    private val _openKingdomEvent = MutableStateFlow<KingdomHandoff?>(null)
    val openKingdomEvent: StateFlow<KingdomHandoff?> = _openKingdomEvent.asStateFlow()

    private var agentRunnerJob: Job? = null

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

    private val _membershipTier = MutableStateFlow(NeonMembershipTier.FREE)
    val membershipTier: StateFlow<NeonMembershipTier> = _membershipTier.asStateFlow()

    private val _freePromptsUsed = MutableStateFlow(0)
    val freePromptsUsed: StateFlow<Int> = _freePromptsUsed.asStateFlow()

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

    val isLiveFlightBackendConfigured: Boolean
        get() = flightBookingClient.isConfigured

    private val _liveFlightSearchState = MutableStateFlow<LiveFlightSearchUiState>(LiveFlightSearchUiState.Idle)
    val liveFlightSearchState: StateFlow<LiveFlightSearchUiState> = _liveFlightSearchState.asStateFlow()

    private val _selectedLiveOffer = MutableStateFlow<LiveFlightOffer?>(null)
    val selectedLiveOffer: StateFlow<LiveFlightOffer?> = _selectedLiveOffer.asStateFlow()

    private val _liveFlightCheckoutState = MutableStateFlow<LiveFlightCheckoutUiState>(LiveFlightCheckoutUiState.Idle)
    val liveFlightCheckoutState: StateFlow<LiveFlightCheckoutUiState> = _liveFlightCheckoutState.asStateFlow()

    private val _aiCouncilState = MutableStateFlow<AiCouncilUiState>(AiCouncilUiState.Idle)
    val aiCouncilState: StateFlow<AiCouncilUiState> = _aiCouncilState.asStateFlow()

    private var pendingFlightOrderId: String? = null
    private var pendingCheckoutSession: HostedCheckoutSession? = null
    private var activeCheckoutIdempotencyKey: Pair<String, String>? = null
    private var verifyOrderJob: Job? = null
    private var verifyingOrderId: String? = null
    private val verifiedTerminalOrders = mutableMapOf<String, com.example.travel.LiveFlightOrder>()
    private val savedLiveOrderIds = mutableSetOf<String>()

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
            return
        }
        appContext = app
        if (prefsStore == null) {
            val store = NeonPreferencesStore(app)
            prefsStore = store
            _isDarkTheme.value = store.isDarkTheme()
            _autoSpeakEnabled.value = store.isAutoSpeakEnabled()
            _memoryEnabled.value = store.isMemoryEnabled()
            _requireActionConfirmation.value = store.isActionConfirmationRequired()
            _memories.value = store.loadMemories()
            _customPersonas.value = store.loadCustomPersonas()
            _activeCustomPersonaId.value = store.loadActiveCustomPersonaId()
            _plannerTasks.value = store.loadPlannerTasks()
            store.loadBackendBaseUrl()?.let { savedUrl ->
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

    fun connectBackend(rawUrl: String, sessionToken: String?): String? {
        val error = backendConnectionManager.setBaseUrl(rawUrl)
        if (error != null) return error
        backendConnectionManager.setSessionClientToken(sessionToken)
        prefsStore?.saveBackendBaseUrl(backendConnectionManager.currentBaseUrl())
        if (backendConnectionManager.isConfigured) {
            refreshBackendStatus()
        }
        return null
    }

    fun disconnectBackend() {
        backendConnectionManager.clearConnection()
        prefsStore?.saveBackendBaseUrl(null)
    }

    fun refreshBackendStatus() {
        viewModelScope.launch {
            backendConnectionManager.checkStatus()
        }
    }

    fun setDarkTheme(dark: Boolean) {
        _isDarkTheme.value = dark
        prefsStore?.setDarkTheme(dark)
    }

    fun setAutoSpeakEnabled(enabled: Boolean) {
        _autoSpeakEnabled.value = enabled
        prefsStore?.setAutoSpeakEnabled(enabled)
    }

    fun setMemoryEnabled(enabled: Boolean) {
        _memoryEnabled.value = enabled
        prefsStore?.setMemoryEnabled(enabled)
    }

    fun setActionConfirmationRequired(required: Boolean) {
        _requireActionConfirmation.value = required
        prefsStore?.setActionConfirmationRequired(required)
    }

    fun relevantMemories(query: String): List<String> =
        if (_memoryEnabled.value) NeonMemoryContext.select(query, _memories.value) else emptyList()

    fun addMemory(text: String): String? {
        val clean = text.trim()
        val error = NeonMemoryContext.validationError(clean)
        if (error != null) return error
        if (NeonMemoryContext.isDuplicate(clean, _memories.value)) {
            return "That preference is already saved in Neon Memory."
        }
        val updated = listOf(NeonMemoryItem(id = "mem_${UUID.randomUUID().toString().take(8)}", text = clean)) + _memories.value
        _memories.value = updated.take(25)
        prefsStore?.saveMemories(_memories.value)
        return null
    }

    fun updateMemory(id: String, newText: String): String? {
        val clean = newText.trim()
        val error = NeonMemoryContext.validationError(clean)
        if (error != null) return error
        if (_memories.value.none { it.id == id }) return "Memory item not found."
        if (NeonMemoryContext.isDuplicate(clean, _memories.value, excludeId = id)) {
            return "Another saved preference already matches that text."
        }
        val updated = _memories.value.map { if (it.id == id) it.copy(text = clean) else it }
        _memories.value = updated
        prefsStore?.saveMemories(updated)
        return null
    }

    fun toggleMemoryItem(id: String) {
        val updated = _memories.value.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
        _memories.value = updated
        prefsStore?.saveMemories(updated)
    }

    fun deleteMemory(id: String) {
        val updated = _memories.value.filterNot { it.id == id }
        _memories.value = updated
        prefsStore?.saveMemories(updated)
    }

    fun addCustomPersona(name: String, instruction: String) {
        val cleanName = name.trim()
        val cleanInstr = instruction.trim()
        if (cleanName.isEmpty() || cleanInstr.isEmpty()) return
        val item = CustomPersona(
            id = "cp_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            instruction = cleanInstr
        )
        val updated = listOf(item) + _customPersonas.value
        _customPersonas.value = updated.take(12)
        _activeCustomPersonaId.value = item.id
        prefsStore?.saveCustomPersonas(_customPersonas.value)
        prefsStore?.setActiveCustomPersonaId(item.id)
    }

    fun selectCustomPersona(id: String?) {
        _activeCustomPersonaId.value = id
        prefsStore?.setActiveCustomPersonaId(id)
    }

    fun deleteCustomPersona(id: String) {
        val updated = _customPersonas.value.filterNot { it.id == id }
        _customPersonas.value = updated
        prefsStore?.saveCustomPersonas(updated)
        if (_activeCustomPersonaId.value == id) {
            _activeCustomPersonaId.value = null
            prefsStore?.setActiveCustomPersonaId(null)
        }
    }

    fun addPlannerTask(title: String, dateIso: String, timeLabel: String, category: String, reminderEnabled: Boolean) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        val task = PlannerTask(
            id = "task_${UUID.randomUUID().toString().take(8)}",
            title = clean,
            dateIso = dateIso,
            timeLabel = timeLabel,
            category = category,
            reminderEnabled = reminderEnabled,
            completed = false
        )
        val updated = listOf(task) + _plannerTasks.value
        _plannerTasks.value = updated.take(50)
        prefsStore?.savePlannerTasks(_plannerTasks.value)
    }

    fun togglePlannerTask(id: String) {
        val updated = _plannerTasks.value.map { if (it.id == id) it.copy(completed = !it.completed) else it }
        _plannerTasks.value = updated
        prefsStore?.savePlannerTasks(updated)
    }

    fun deletePlannerTask(id: String) {
        val updated = _plannerTasks.value.filterNot { it.id == id }
        _plannerTasks.value = updated
        prefsStore?.savePlannerTasks(updated)
    }

    fun clearAllLocalPreferencesData() {
        _memories.value = emptyList()
        _customPersonas.value = emptyList()
        _activeCustomPersonaId.value = null
        _plannerTasks.value = emptyList()
        prefsStore?.clearAllLocalData()
        prefsStore?.setDarkTheme(_isDarkTheme.value)
        prefsStore?.setActionConfirmationRequired(_requireActionConfirmation.value)
    }

    private fun composePromptWithContext(basePrompt: String): String {
        val extra = buildList {
            val activeCustom = _customPersonas.value.firstOrNull { it.id == _activeCustomPersonaId.value }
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
                                if (task.membershipTier == NeonMembershipTier.FREE) {
                                    _freePromptsUsed.value = _freePromptsUsed.value + 1
                                }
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
                            }
                        } else {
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
                                if (task.membershipTier == NeonMembershipTier.FREE) {
                                    _freePromptsUsed.value = _freePromptsUsed.value + 1
                                }
                                recordTelemetry(
                                    feature = "Prompt Lab (Background JSON)",
                                    engineUsed = task.activeEngine,
                                    fallbackTriggered = task.fallbackTriggered,
                                    detail = task.pipelineTrace?.auditNote ?: task.fallbackReason ?: "Synthesized via 3-stage pipeline",
                                    latencyMs = task.latencyMs,
                                    pipelineTrace = task.pipelineTrace
                                )
                            }
                        } else {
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
                            if (task.membershipTier == NeonMembershipTier.FREE) {
                                _freePromptsUsed.value = _freePromptsUsed.value + 1
                            }
                            recordTelemetry(
                                feature = "Neon Shop Concierge (Background)",
                                engineUsed = task.activeEngine,
                                fallbackTriggered = task.fallbackTriggered,
                                detail = task.pipelineTrace?.auditNote ?: task.fallbackReason ?: "Curated ${task.recommendedIds.size} Neon Shop item(s)",
                                latencyMs = task.latencyMs,
                                pipelineTrace = task.pipelineTrace
                            )
                        } else {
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

    fun isFreeLimitReached(): Boolean {
        val limit = _membershipTier.value.freeRequestLimit ?: return false
        return _freePromptsUsed.value >= limit
    }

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

        if (!isRetry) {
            val userMessage = ChatMessage(
                id = UUID.randomUUID().toString(),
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

        val activePersona = _selectedPersona.value
        val activeRouting = _routingMode.value
        val activeTier = _membershipTier.value
        if (isFreeLimitReached()) {
            _chatStreamState.value = ChatStreamState.Error(
                message = "Limited non-member quota reached (${activeTier.freeRequestLimit}/${activeTier.freeRequestLimit}). Pay the $2.99 Member Pass in Neon Shop for full Gemini 4 Neon & Hydrogen access.",
                canRetry = false
            )
            return
        }

        val contextualPrompt = composePromptWithContext(effectivePrompt)
        val ctx = appContext
        // PDF binary payloads run directly in foreground streaming (never serialized into WorkManager/SharedPreferences).
        if (ctx != null && _backgroundExecutionEnabled.value && pdfBytes == null) {
            val taskId = NeonAiWorker.newTaskId()
            if (!isRetry) {
                val updatedList = _messages.value.toMutableList()
                if (updatedList.isNotEmpty() && updatedList.last().isUser && updatedList.last().text == baseUserDisplay) {
                    val lastUser = updatedList.removeAt(updatedList.lastIndex)
                    updatedList.add(lastUser.copy(id = "user_$taskId"))
                    _messages.value = updatedList
                }
            }
            val initialEngine = if (activeRouting == RoutingMode.TURBO_BACKUP) {
                EngineUsed.GEMINI_4_HYDROGEN
            } else {
                EngineUsed.GEMINI_4_NEON
            }
            _chatStreamState.value = ChatStreamState.Connecting(initialEngine)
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
            return
        }

        val initialEngine = if (activeRouting == RoutingMode.TURBO_BACKUP) {
            EngineUsed.GEMINI_4_HYDROGEN
        } else {
            EngineUsed.GEMINI_4_NEON
        }
        _chatStreamState.value = ChatStreamState.Connecting(initialEngine, PipelineStage.RESEARCHING)

        viewModelScope.launch {
            try {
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
                    _chatStreamState.value = ChatStreamState.Error("Neon AI returned an empty response.")
                    return@launch
                }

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
                if (activeTier == NeonMembershipTier.FREE) {
                    _freePromptsUsed.value = _freePromptsUsed.value + 1
                }

                recordTelemetry(
                    feature = "Studio Chat (${activePersona.title})",
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    detail = triResult.trace.auditNote,
                    latencyMs = triResult.totalLatencyMs,
                    pipelineTrace = triResult.trace
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat generation timed out after Gemini 4 Hydrogen backup attempt", e)
                _chatStreamState.value = ChatStreamState.Error(
                    "Both Gemini 4 Neon and Gemini 4 Hydrogen timed out. Check connection and retry."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
                "Limited non-member quota reached (${activeTier.freeRequestLimit}/${activeTier.freeRequestLimit}). Unlock full Prompt Lab access in Neon Shop for $2.99."
            )
            return
        }
        _labUiState.value = LabUiState.Loading

        val ctx = appContext
        if (ctx != null && _backgroundExecutionEnabled.value) {
            NeonAiWorker.enqueueTask(
                context = ctx,
                record = BackgroundTaskRecord(
                    id = NeonAiWorker.newTaskId(),
                    type = BackgroundTaskType.BLUEPRINT,
                    prompt = topic,
                    personaId = _selectedPersona.value.id,
                    routingMode = activeRouting,
                    membershipTier = activeTier
                )
            )
            return
        }

        viewModelScope.launch {
            try {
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
                _labUiState.value = LabUiState.Success(
                    triResult.value.copy(latencyMs = triResult.totalLatencyMs)
                )
                if (activeTier == NeonMembershipTier.FREE) {
                    _freePromptsUsed.value = _freePromptsUsed.value + 1
                }
                recordTelemetry(
                    feature = "Prompt Lab (3-Stage JSON)",
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    detail = triResult.trace.auditNote,
                    latencyMs = triResult.totalLatencyMs,
                    pipelineTrace = triResult.trace
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Blueprint generation timed out after fallback attempt", e)
                _labUiState.value = LabUiState.Error(
                    "Blueprint synthesis timed out after fallback. Please try again."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
                "Limited non-member quota reached (${activeTier.freeRequestLimit}/${activeTier.freeRequestLimit}). Unlock full AI access in Membership."
            )
            return
        }
        _shopperState.value = NeonShopperState.Loading

        val ctx = appContext
        if (ctx != null && _backgroundExecutionEnabled.value) {
            NeonAiWorker.enqueueTask(
                context = ctx,
                record = BackgroundTaskRecord(
                    id = NeonAiWorker.newTaskId(),
                    type = BackgroundTaskType.SHOPPER,
                    prompt = query,
                    personaId = _selectedPersona.value.id,
                    routingMode = activeRouting,
                    membershipTier = activeTier
                )
            )
            return
        }

        viewModelScope.launch {
            try {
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
                val (summary, ids) = triResult.value
                _shopperState.value = NeonShopperState.Success(
                    summary = summary,
                    recommendedIds = ids,
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    latencyMs = triResult.totalLatencyMs,
                    pipelineTrace = triResult.trace
                )
                if (activeTier == NeonMembershipTier.FREE) {
                    _freePromptsUsed.value = _freePromptsUsed.value + 1
                }
                recordTelemetry(
                    feature = "Neon Shop Concierge (3-Stage)",
                    engineUsed = triResult.engineUsed,
                    fallbackTriggered = triResult.fallbackTriggered,
                    detail = triResult.trace.auditNote,
                    latencyMs = triResult.totalLatencyMs,
                    pipelineTrace = triResult.trace
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Neon Shopper timed out after fallback attempt", e)
                _shopperState.value = NeonShopperState.Error(
                    "Neon Shopper timed out. Please try again."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
        if (!flightBookingClient.isConfigured) {
            _liveFlightSearchState.value = LiveFlightSearchUiState.Error(FlightBookingClient.NOT_CONFIGURED_MESSAGE)
            return
        }
        val validationError = com.example.travel.FlightBookingValidator.validateSearchRequest(request)
        if (validationError != null) {
            _liveFlightSearchState.value = LiveFlightSearchUiState.Error(validationError)
            return
        }
        verifyOrderJob?.cancel()
        verifyingOrderId = null
        pendingFlightOrderId = null
        pendingCheckoutSession = null
        activeCheckoutIdempotencyKey = null
        _selectedLiveOffer.value = null
        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Idle
        _liveFlightSearchState.value = LiveFlightSearchUiState.Searching
        viewModelScope.launch {
            when (val result = flightBookingClient.searchOffers(request)) {
                is LiveFlightResult.Success -> {
                    _liveFlightSearchState.value = if (result.data.isEmpty()) {
                        LiveFlightSearchUiState.Empty("No live bookable fares matched that route and date.")
                    } else {
                        LiveFlightSearchUiState.OffersLoaded(result.data)
                    }
                }
                is LiveFlightResult.NotConfigured -> {
                    _liveFlightSearchState.value = LiveFlightSearchUiState.Error(result.message)
                }
                is LiveFlightResult.Failure -> {
                    _liveFlightSearchState.value = LiveFlightSearchUiState.Error(result.message)
                }
            }
        }
    }

    fun selectLiveFlightOffer(offer: LiveFlightOffer?) {
        val previous = _selectedLiveOffer.value
        _selectedLiveOffer.value = offer
        if (offer != null && offer.offerId != previous?.offerId) {
            activeCheckoutIdempotencyKey = null
        }
        if (offer != null &&
            _liveFlightCheckoutState.value !is LiveFlightCheckoutUiState.ReadyToVerify &&
            _liveFlightCheckoutState.value !is LiveFlightCheckoutUiState.Pending
        ) {
            _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Idle
        }
    }

    fun startLiveFlightCheckout(
        offer: LiveFlightOffer,
        traveler: TravelerDetails,
        onLaunchCheckoutUrl: (HostedCheckoutSession) -> Unit
    ) {
        if (_liveFlightCheckoutState.value is LiveFlightCheckoutUiState.CreatingSession) {
            return
        }
        if (!offer.checkoutSupported) {
            _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                "This offer does not support hosted in-app checkout. Book directly on the airline site."
            )
            return
        }
        val travelerError = com.example.travel.FlightBookingValidator.validateTraveler(traveler)
        if (travelerError != null) {
            _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(travelerError)
            return
        }
        val attemptFingerprint = "${offer.offerId}|${traveler.email.trim().lowercase(Locale.US)}"
        val idempotencyKey = activeCheckoutIdempotencyKey
            ?.takeIf { it.first == attemptFingerprint }
            ?.second
            ?: UUID.randomUUID().toString().also { generated ->
                activeCheckoutIdempotencyKey = attemptFingerprint to generated
            }

        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.CreatingSession
        viewModelScope.launch {
            when (
                val result = flightBookingClient.createCheckoutSession(
                    offerId = offer.offerId,
                    traveler = traveler,
                    idempotencyKey = idempotencyKey
                )
            ) {
                is LiveFlightResult.Success -> {
                    val session = result.data
                    val trustedUrl = com.example.travel.FlightBookingValidator.validateTrustedCheckoutUrl(
                        session.checkoutUrl
                    )
                    if (trustedUrl == null) {
                        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                            "Blocked untrusted checkout URL. Only verified payment-processor and airline HTTPS domains are allowed."
                        )
                        return@launch
                    }
                    val safeSession = session.copy(checkoutUrl = trustedUrl)
                    pendingFlightOrderId = safeSession.orderId
                    pendingCheckoutSession = safeSession
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.ReadyToVerify(
                        session = safeSession,
                        message = "Complete payment securely in the checkout tab, then return to verify your airline PNR."
                    )
                    onLaunchCheckoutUrl(safeSession)
                }
                is LiveFlightResult.NotConfigured -> {
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(result.message)
                }
                is LiveFlightResult.Failure -> {
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(result.message)
                }
            }
        }
    }

    fun verifyPendingFlightOrder(
        explicitOrderId: String? = null,
        forceRefresh: Boolean = false
    ) {
        val targetOrderId = (explicitOrderId ?: pendingFlightOrderId)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return

        // Idempotency guard 1: if this exact order is already being verified, don't fire a duplicate request.
        if (verifyOrderJob?.isActive == true && verifyingOrderId == targetOrderId) {
            return
        }

        // Idempotency guard 2: if this order already reached a terminal state, return cached result.
        val cachedTerminal = verifiedTerminalOrders[targetOrderId]
        if (cachedTerminal != null && !forceRefresh) {
            applyTerminalOrderState(cachedTerminal)
            return
        }

        verifyOrderJob?.cancel()
        verifyingOrderId = targetOrderId
        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.VerifyingOrder
        verifyOrderJob = viewModelScope.launch {
            try {
                when (val result = flightBookingClient.getOrderStatus(targetOrderId)) {
                    is LiveFlightResult.Success -> {
                        val order = result.data
                        when (order.status) {
                            LiveFlightOrderStatus.TICKETED -> {
                                val expectedSession = pendingCheckoutSession?.takeIf { it.orderId == order.orderId }
                                val integrityError = com.example.travel.FlightBookingValidator.verifyOrderPaymentIntegrity(
                                    order = order,
                                    expectedSession = expectedSession
                                )
                                if (integrityError != null) {
                                    pendingFlightOrderId = order.orderId
                                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                                        message = integrityError,
                                        canRetryVerification = true
                                    )
                                } else {
                                    verifiedTerminalOrders[order.orderId] = order
                                    pendingFlightOrderId = null
                                    pendingCheckoutSession = null
                                    activeCheckoutIdempotencyKey = null
                                    _selectedLiveOffer.value = null
                                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Confirmed(order)
                                    saveVerifiedLiveFlightOrder(order)
                                }
                            }
                            LiveFlightOrderStatus.PENDING_PAYMENT -> {
                                pendingFlightOrderId = order.orderId
                                val preservedUrl = pendingCheckoutSession
                                    ?.takeIf { it.orderId == order.orderId }
                                    ?.checkoutUrl
                                    ?.let { com.example.travel.FlightBookingValidator.validateTrustedCheckoutUrl(it) }
                                    .orEmpty()
                                _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Pending(
                                    order = order,
                                    checkoutUrl = preservedUrl,
                                    message = order.statusMessage.ifBlank {
                                        "Payment is still pending. Complete checkout or check status again in a moment."
                                    }
                                )
                            }
                            LiveFlightOrderStatus.PAID_ISSUING -> {
                                pendingFlightOrderId = order.orderId
                                // Never expose Reopen Checkout after payment has been captured.
                                pendingCheckoutSession = null
                                _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Pending(
                                    order = order,
                                    checkoutUrl = "",
                                    message = order.statusMessage.ifBlank {
                                        "Payment received. Waiting for the airline to finish issuing your e-ticket."
                                    }
                                )
                            }
                            LiveFlightOrderStatus.FAILED,
                            LiveFlightOrderStatus.EXPIRED,
                            LiveFlightOrderStatus.CANCELLED -> {
                                verifiedTerminalOrders[order.orderId] = order
                                pendingFlightOrderId = null
                                pendingCheckoutSession = null
                                activeCheckoutIdempotencyKey = null
                                _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.PaymentFailed(
                                    orderId = order.orderId,
                                    status = order.status,
                                    message = order.statusMessage.ifBlank {
                                        "Order ${order.orderId}: ${order.status.label}. You can safely start a new checkout."
                                    }
                                )
                            }
                        }
                    }
                    is LiveFlightResult.NotConfigured -> {
                        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                            message = result.message,
                            canRetryVerification = false
                        )
                    }
                    is LiveFlightResult.Failure -> {
                        // Preserve pendingFlightOrderId so the user can idempotently retry verification.
                        _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                            message = result.message,
                            canRetryVerification = pendingFlightOrderId != null
                        )
                    }
                }
            } finally {
                if (verifyingOrderId == targetOrderId) {
                    verifyingOrderId = null
                }
            }
        }
    }

    private fun applyTerminalOrderState(order: com.example.travel.LiveFlightOrder) {
        when (order.status) {
            LiveFlightOrderStatus.TICKETED -> {
                val integrityError = com.example.travel.FlightBookingValidator.verifyOrderPaymentIntegrity(order)
                if (integrityError != null) {
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Error(
                        message = integrityError,
                        canRetryVerification = true
                    )
                } else {
                    _selectedLiveOffer.value = null
                    _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Confirmed(order)
                    saveVerifiedLiveFlightOrder(order)
                }
            }
            LiveFlightOrderStatus.FAILED,
            LiveFlightOrderStatus.EXPIRED,
            LiveFlightOrderStatus.CANCELLED -> {
                _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.PaymentFailed(
                    orderId = order.orderId,
                    status = order.status,
                    message = order.statusMessage.ifBlank {
                        "Order ${order.orderId}: ${order.status.label}."
                    }
                )
            }
            else -> Unit
        }
    }

    fun refreshPendingFlightOrderIfNeeded() {
        val orderId = pendingFlightOrderId ?: return
        val current = _liveFlightCheckoutState.value
        if (current is LiveFlightCheckoutUiState.ReadyToVerify ||
            current is LiveFlightCheckoutUiState.Pending
        ) {
            verifyPendingFlightOrder(orderId)
        }
    }

    fun dismissLiveFlightCheckoutState() {
        val current = _liveFlightCheckoutState.value
        if (current !is LiveFlightCheckoutUiState.VerifyingOrder &&
            current !is LiveFlightCheckoutUiState.CreatingSession
        ) {
            if (current is LiveFlightCheckoutUiState.PaymentFailed ||
                current is LiveFlightCheckoutUiState.Confirmed
            ) {
                pendingFlightOrderId = null
                pendingCheckoutSession = null
                activeCheckoutIdempotencyKey = null
            }
            _liveFlightCheckoutState.value = LiveFlightCheckoutUiState.Idle
        }
    }

    private fun saveVerifiedLiveFlightOrder(order: com.example.travel.LiveFlightOrder) {
        val receiptId = "LIVE-${order.pnrCode.ifBlank { order.orderId }}"
        if (!savedLiveOrderIds.add(order.orderId) && _orderReceipts.value.any { it.orderId == receiptId }) {
            return
        }
        if (_orderReceipts.value.any { it.orderId == receiptId }) return
        savedLiveOrderIds.add(order.orderId)
        val carrier = AirlineDirectory.findByCode(order.carrierCode)
        val ticket = DemoFlightTicket(
            ticketNumber = order.eTicketNumber.ifBlank { "${order.carrierCode}-ORD-${order.orderId}" },
            pnrCode = order.pnrCode.ifBlank { order.orderId },
            passengerName = order.passengerName.ifBlank { "Passenger" },
            airlineName = order.carrierName.ifBlank { carrier.name },
            flightNumber = order.flightNumber.ifBlank { "${order.carrierCode} Flight" },
            originCode = order.originCode,
            originCity = order.originCode,
            destCode = order.destCode,
            destCity = order.destCode,
            departureDate = order.departureDate,
            departureTime = order.departureTime.ifBlank { "Scheduled" },
            arrivalTime = order.arrivalTime.ifBlank { "Confirmed" },
            boardingTime = "See Airline",
            terminal = "Check",
            gate = "Airline",
            seat = "Assigned",
            cabinClass = order.cabinClass,
            isBookedConfirmation = true,
            isLiveVerified = true,
            officialCheckInUrl = order.checkInUrl ?: carrier.checkInUrl
        )
        val receipt = NeonOrderReceipt(
            orderId = receiptId,
            itemsSummary = "${ticket.airlineName} ${ticket.flightNumber} (${order.originCode} → ${order.destCode})",
            totalCents = order.amountPaidCents,
            cardNetwork = order.paymentMethodSummary,
            maskedLast4 = "PNR ${ticket.pnrCode}",
            binPrefix = order.carrierCode,
            timestamp = currentTimestamp(),
            flightTickets = listOf(ticket),
            isLiveVerified = true,
            currency = order.currency
        )
        _orderReceipts.value = listOf(receipt) + _orderReceipts.value.take(19)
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

        // Activate highest purchased Neon AI membership tier
        val unlockedTier = currentCart
            .mapNotNull { it.product.membershipTier }
            .maxByOrNull { it.ordinal }
        if (unlockedTier != null && unlockedTier.ordinal > _membershipTier.value.ordinal) {
            _membershipTier.value = unlockedTier
        }

        val receipt = NeonOrderReceipt(
            orderId = "NEON-${UUID.randomUUID().toString().take(6).uppercase()}",
            itemsSummary = itemsSummary,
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
        _aiCouncilState.value = AiCouncilUiState.Researching(clean)
        viewModelScope.launch {
            _aiCouncilState.value = aiCouncilClient.askAllPlatforms(clean)
        }
    }

    fun dismissAiCouncil() {
        _aiCouncilState.value = AiCouncilUiState.Idle
    }

    fun consumeOpenKingdomEvent() {
        _openKingdomEvent.value = null
    }

    fun startAgentTask(rawGoal: String) {
        val clean = rawGoal.trim()
        if (clean.isEmpty()) return
        agentRunnerJob?.cancel()
        val enabledMemories = if (_memoryEnabled.value) {
            _memories.value.filter { it.enabled }.map { it.text }
        } else {
            emptyList()
        }
        val startedAt = currentTimestamp()
        val analyzingRun = NeonAgentPlanner.buildAnalyzingRun(
            goal = clean,
            enabledMemoryCount = enabledMemories.size,
            nowLabel = startedAt
        )
        _activeAgentRun.value = analyzingRun

        agentRunnerJob = viewModelScope.launch {
            val todayIso = com.example.travel.FlightBookingValidator.todayIsoDate()
            var backendFailureNote: String? = null

            if (agentIntentClient.isConfigured) {
                when (
                    val backendResult = agentIntentClient.classifyIntent(
                        goal = clean,
                        enabledMemories = enabledMemories,
                        todayIso = todayIso
                    )
                ) {
                    is BackendIntentResult.Success -> {
                        val routingLabel = backendResult.routing?.status
                            ?.takeIf { it.isNotBlank() && it != "READY" }
                            ?.let { " • $it" }
                            .orEmpty()
                        val plannedRun = NeonAgentPlanner.buildPlanFromIntent(
                            goal = clean,
                            intent = backendResult.plan,
                            enabledMemoryCount = enabledMemories.size,
                            requireActionConfirmation = _requireActionConfirmation.value,
                            defaultDateIso = com.example.travel.FlightBookingValidator.defaultDepartureDate(7),
                            nowLabel = startedAt,
                            existingRunId = analyzingRun.id,
                            intentSourceLabel = "Backend Gemini • ${backendResult.model}$routingLabel",
                            todayIso = todayIso
                        )
                        _activeAgentRun.value = plannedRun
                        runPendingAgentSteps()
                        return@launch
                    }

                    is BackendIntentResult.NotConfigured -> {
                        // Backend does not have GEMINI_API_KEY configured; fall through to keyless Firebase AI Logic.
                    }

                    is BackendIntentResult.Failure -> {
                        backendFailureNote = backendResult.message
                        Log.w(TAG, "Backend intent failed, attempting Firebase AI Logic: ${backendResult.message}")
                    }
                }
            }

            try {
                val intentResult = engine.classifyAgentIntent(
                    goal = clean,
                    enabledMemories = enabledMemories,
                    todayIso = todayIso,
                    routingMode = _routingMode.value
                )
                val sourceLabel = if (backendFailureNote != null) {
                    "Firebase AI Logic • backend unavailable"
                } else {
                    "Firebase AI Logic • ${intentResult.engineUsed.displayName}"
                }
                val plannedRun = NeonAgentPlanner.buildPlanFromIntent(
                    goal = clean,
                    intent = intentResult.value,
                    enabledMemoryCount = enabledMemories.size,
                    requireActionConfirmation = _requireActionConfirmation.value,
                    defaultDateIso = com.example.travel.FlightBookingValidator.defaultDepartureDate(7),
                    nowLabel = startedAt,
                    existingRunId = analyzingRun.id,
                    intentSourceLabel = sourceLabel,
                    todayIso = todayIso
                )
                _activeAgentRun.value = plannedRun
                runPendingAgentSteps()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Agent intent classification failed", e)
                val localError = e.localizedMessage
                    ?: "Unable to understand goal with Neon AI. Check connection and retry."
                val combinedError = if (backendFailureNote != null) {
                    "Backend: $backendFailureNote | On-device: $localError"
                } else {
                    localError
                }
                _activeAgentRun.value = NeonAgentPlanner.buildFailedAnalysisRun(
                    goal = clean,
                    errorMessage = combinedError,
                    enabledMemoryCount = enabledMemories.size,
                    nowLabel = startedAt
                )
            }
        }
    }

    fun submitAgentFlightRoute(
        stepId: String,
        origin: String,
        dest: String,
        dateIso: String,
        returnDate: String = "",
        adults: String = ""
    ): String? {
        val current = _activeAgentRun.value ?: return "No active agent task."
        val dateErr = com.example.travel.FlightBookingValidator.validateDepartureDate(dateIso)
        if (dateErr != null) return dateErr
        val (updated, routeErr) = NeonAgentPlanner.resolveFlightRoute(
            run = current,
            stepId = stepId,
            rawOrigin = origin,
            rawDest = dest,
            rawDateIso = dateIso,
            rawReturnDateIso = returnDate,
            rawAdults = adults
        )
        if (routeErr != null) return routeErr
        _activeAgentRun.value = updated
        advanceAgentRun()
        return null
    }

    fun approveAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        val target = current.steps.firstOrNull { it.id == stepId } ?: return
        if (target.status != AgentStepStatus.WAITING_APPROVAL) return
        _activeAgentRun.value = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(requiresApproval = false, status = AgentStepStatus.PENDING)
        }
        advanceAgentRun()
    }

    fun skipAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        _activeAgentRun.value = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(status = AgentStepStatus.SKIPPED, resultSummary = "Skipped by user.")
        }
        advanceAgentRun()
    }

    fun retryAgentStep(stepId: String) {
        val current = _activeAgentRun.value ?: return
        val target = current.steps.firstOrNull { it.id == stepId } ?: return
        if (target.toolType == AgentToolType.ANALYZE_CONTEXT && current.steps.size == 1) {
            startAgentTask(current.goal)
            return
        }
        _activeAgentRun.value = NeonAgentPlanner.updateStep(current, stepId) {
            it.copy(status = AgentStepStatus.PENDING, errorMessage = null, resultSummary = null)
        }
        advanceAgentRun()
    }

    fun dismissAgentRun() {
        agentRunnerJob?.cancel()
        _activeAgentRun.value = null
    }

    private fun advanceAgentRun() {
        if (agentRunnerJob?.isActive == true) return
        agentRunnerJob = viewModelScope.launch {
            runPendingAgentSteps()
        }
    }

    private suspend fun runPendingAgentSteps() {
        while (true) {
            val run = _activeAgentRun.value ?: break
            val batch = NeonAgentPlanner.parallelBatch(run.steps)
            if (batch.isEmpty()) break
            if (batch.size == 1 && batch.first().requiresApproval) {
                val approvalStep = batch.first()
                _activeAgentRun.update { current ->
                    current?.let {
                        NeonAgentPlanner.updateStep(it, approvalStep.id) { step ->
                            step.copy(status = AgentStepStatus.WAITING_APPROVAL)
                        }
                    }
                }
                break
            }
            val batchIds = batch.map { it.id }.toSet()
            _activeAgentRun.update { current ->
                current?.let { active ->
                    val updated = active.steps.map { step ->
                        if (step.id in batchIds) step.copy(status = AgentStepStatus.RUNNING, errorMessage = null) else step
                    }
                    active.copy(steps = updated, status = NeonAgentPlanner.deriveRunStatus(updated))
                }
            }
            if (batch.size == 1) {
                executeAgentStep(batch.first())
            } else {
                coroutineScope {
                    batch.map { step ->
                        async { executeAgentStep(step) }
                    }.awaitAll()
                }
            }
        }
    }

    private suspend fun executeAgentStep(step: AgentStep) {
        val run = _activeAgentRun.value ?: return
        val executionResult = NeonToolRegistry.executeWithPolicy(step) {
            when (step.toolType) {
                AgentToolType.ANALYZE_CONTEXT -> {
                    val activeMem = if (_memoryEnabled.value) _memories.value.count { it.enabled } else 0
                    ToolActionOutput.Success(
                        "Context ready: ${_selectedPersona.value.title} • $activeMem active memory item(s)."
                    )
                }
                AgentToolType.SAVE_MEMORY -> {
                    val text = step.payload["memoryText"].orEmpty().trim()
                    val saveError = addMemory(text)
                    if (saveError != null) {
                        ToolActionOutput.Error(saveError, retryable = false)
                    } else {
                        ToolActionOutput.Success("Saved locally to Neon Memory: \"$text\"")
                    }
                }
                AgentToolType.ADD_PLANNER_TASK -> {
                    val title = step.payload["title"].orEmpty().ifBlank { run.goal.take(90) }
                    val dateIso = step.payload["dateIso"].orEmpty()
                        .ifBlank { com.example.travel.FlightBookingValidator.todayIsoDate() }
                    val category = step.payload["category"].orEmpty().ifBlank { "Daily" }
                    addPlannerTask(title, dateIso, "09:00", category, reminderEnabled = true)
                    ToolActionOutput.Success("Added \"$title\" to Daily Planner ($category • $dateIso).")
                }
                AgentToolType.SEARCH_FLIGHTS -> {
                    val origin = NeonAgentPlanner.normalizeIata(step.payload["origin"])
                    val dest = NeonAgentPlanner.normalizeIata(step.payload["dest"])
                    val dateIso = step.payload["dateIso"].orEmpty()
                        .ifBlank { com.example.travel.FlightBookingValidator.defaultDepartureDate(7) }
                    val cabin = step.payload["cabin"].orEmpty().ifBlank { "Economy" }
                    if (origin == null || dest == null || origin == dest) {
                        ToolActionOutput.NeedsInput(
                            title = "Airport route required",
                            description = "Enter valid 3-letter origin and destination airports (for example, AUS → CDG) to search flights."
                        )
                    } else {
                        val adults = step.payload["adults"]?.toIntOrNull()?.coerceIn(1, 6) ?: 1
                        val returnDate = (step.payload["returnDateIso"] ?: step.payload["returnDate"])
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() }
                        val req = FlightSearchRequest(
                            originCode = origin,
                            destCode = dest,
                            departureDate = dateIso,
                            cabinClass = cabin,
                            adults = adults,
                            returnDate = returnDate
                        )
                        val validationError = com.example.travel.FlightBookingValidator.validateSearchRequest(req)
                        if (validationError != null) {
                            ToolActionOutput.Error(validationError, retryable = false)
                        } else {
                            _selectedShopCategory.value = NeonShopCategory.FLIGHTS
                            if (isLiveFlightBackendConfigured) {
                                searchLiveFlights(req)
                                ToolActionOutput.Success("Opened Flight Shop & started live fare search for $origin → $dest ($dateIso).")
                            } else {
                                ToolActionOutput.Success("Validated $origin → $dest ($dateIso). Connect your backend in Controls → Backend for live offers, or use official airline checkout inside Neon Shop.")
                            }
                        }
                    }
                }
                AgentToolType.OPEN_FLIGHT_CHECKOUT -> {
                    _selectedShopCategory.value = NeonShopCategory.FLIGHTS
                    _selectedTab.value = StudioTab.SHOP
                    ToolActionOutput.Success("Handoff approved. Opened Flights tab — no payment has been charged or confirmed yet until the provider verifies the transaction.")
                }
                AgentToolType.OPEN_FOOTBALL_KINGDOM -> {
                    val tabName = step.payload["tab"].orEmpty().uppercase(Locale.US)
                    val targetTab = KingdomTab.entries.firstOrNull { it.name == tabName } ?: KingdomTab.HOME
                    val coachDraft = step.payload["coachDraft"]?.takeIf { it.isNotBlank() }
                    _openKingdomEvent.value = KingdomHandoff(tab = targetTab, coachDraft = coachDraft)
                    ToolActionOutput.Success("Opened Neon Football Kingdom (${targetTab.name.lowercase(Locale.US).replaceFirstChar(Char::uppercase)}).")
                }
                AgentToolType.RESEARCH_COUNCIL -> {
                    val topic = step.payload["topic"].orEmpty().ifBlank { run.goal }
                    val councilResult = aiCouncilClient.askAllPlatforms(topic)
                    _aiCouncilState.value = councilResult
                    when (councilResult) {
                        is AiCouncilUiState.Completed ->
                            ToolActionOutput.Success("${councilResult.result.completedCount}/${councilResult.result.totalRequested} AI research sections ready below.")
                        is AiCouncilUiState.NotConfigured ->
                            ToolActionOutput.Success("5-AI backend not configured yet — showing official handoff links.")
                        is AiCouncilUiState.Error ->
                            ToolActionOutput.Error(councilResult.message, retryable = true)
                        else ->
                            ToolActionOutput.Success("Research council updated.")
                    }
                }
                AgentToolType.CODE_ARCHITECT -> {
                    val task = step.payload["task"].orEmpty().ifBlank { run.goal }
                    val codePrompt = composePromptWithContext(
                        "Act as Neon's Senior Code Architect. For this engineering task:\n$task\n\nProvide:\n1. Architecture & modules\n2. Key edge cases & security checks\n3. Minimal unit test plan."
                    )
                    val codeResult = engine.streamChatTurn(
                        history = emptyList(),
                        userText = codePrompt,
                        attachedImage = null,
                        persona = NeonPersona.ARCHITECT,
                        routingMode = _routingMode.value,
                        membershipTier = _membershipTier.value,
                        researchNotes = null,
                        onStatusChange = { _, _, _ -> },
                        onChunkText = { _, _, _, _ -> }
                    )
                    val reply = codeResult.value.trim()
                    if (reply.isNotBlank()) {
                        _messages.value = _messages.value + ChatMessage(
                            id = "agent_code_${UUID.randomUUID().toString().take(8)}",
                            isUser = false,
                            text = reply,
                            engineUsed = codeResult.engineUsed,
                            fallbackTriggered = codeResult.fallbackTriggered,
                            latencyMs = codeResult.latencyMs,
                            timestampLabel = currentTimestamp()
                        )
                        ToolActionOutput.Success("Code architecture & test plan delivered (${codeResult.engineUsed.displayName}).")
                    } else {
                        ToolActionOutput.Error("Code Architect returned empty output.", retryable = true)
                    }
                }
                AgentToolType.DOCUMENT_SYNTHESIS -> {
                    val topic = step.payload["topic"].orEmpty().ifBlank { run.goal }
                    val docPrompt = composePromptWithContext(
                        "Act as Neon's Document Specialist. Produce a crisp, well-structured brief for:\n$topic\n\nInclude: Executive Summary, Key Points, and Next Actions."
                    )
                    val docResult = engine.streamChatTurn(
                        history = emptyList(),
                        userText = docPrompt,
                        attachedImage = null,
                        persona = _selectedPersona.value,
                        routingMode = _routingMode.value,
                        membershipTier = _membershipTier.value,
                        researchNotes = null,
                        onStatusChange = { _, _, _ -> },
                        onChunkText = { _, _, _, _ -> }
                    )
                    val reply = docResult.value.trim()
                    if (reply.isNotBlank()) {
                        _messages.value = _messages.value + ChatMessage(
                            id = "agent_doc_${UUID.randomUUID().toString().take(8)}",
                            isUser = false,
                            text = reply,
                            engineUsed = docResult.engineUsed,
                            fallbackTriggered = docResult.fallbackTriggered,
                            latencyMs = docResult.latencyMs,
                            timestampLabel = currentTimestamp()
                        )
                        ToolActionOutput.Success("Structured document brief delivered (${docResult.engineUsed.displayName}).")
                    } else {
                        ToolActionOutput.Error("Document Specialist returned empty output.", retryable = true)
                    }
                }
                AgentToolType.AI_BRIEF -> {
                    val currentRun = _activeAgentRun.value ?: run
                    val handoffContext = NeonAgentPlanner.buildSynthesisContext(currentRun, step.id)
                    val briefInstruction = if (handoffContext.isNotBlank()) {
                        "Create a concise 3-bullet action brief (no fluff) synthesizing these completed agent outputs:\n$handoffContext\n\nOriginal goal:\n${run.goal}"
                    } else {
                        "Create a concise 3-bullet action brief (no fluff) for this goal:\n${run.goal}"
                    }
                    val contextualPrompt = composePromptWithContext(briefInstruction)
                    val briefResult = engine.streamChatTurn(
                        history = emptyList(),
                        userText = contextualPrompt,
                        attachedImage = null,
                        persona = _selectedPersona.value,
                        routingMode = _routingMode.value,
                        membershipTier = _membershipTier.value,
                        researchNotes = null,
                        onStatusChange = { _, _, _ -> },
                        onChunkText = { _, _, _, _ -> }
                    )
                    val reply = briefResult.value.trim()
                    if (reply.isNotBlank()) {
                        _messages.value = _messages.value + ChatMessage(
                            id = "agent_brief_${UUID.randomUUID().toString().take(8)}",
                            isUser = false,
                            text = reply,
                            engineUsed = briefResult.engineUsed,
                            fallbackTriggered = briefResult.fallbackTriggered,
                            latencyMs = briefResult.latencyMs,
                            timestampLabel = currentTimestamp()
                        )
                        ToolActionOutput.Success("Action brief delivered to chat via ${briefResult.engineUsed.displayName}.")
                    } else {
                        ToolActionOutput.Error("AI brief returned empty output.", retryable = true)
                    }
                }
            }
        }

        when (executionResult) {
            is ToolExecutionResult.Succeeded -> updateAgentStepSuccess(
                stepId = step.id,
                summary = executionResult.summary,
                durationMs = executionResult.durationMs,
                attempts = executionResult.attempts,
                verified = executionResult.verified,
                recoveredFromRetry = executionResult.recoveredFromRetry
            )
            is ToolExecutionResult.NeedsInput -> _activeAgentRun.update { current ->
                current?.let {
                    NeonAgentPlanner.updateStep(it, step.id) { existing ->
                        existing.copy(
                            status = AgentStepStatus.NEEDS_INPUT,
                            title = executionResult.title,
                            description = executionResult.description,
                            errorMessage = null,
                            durationMs = executionResult.durationMs,
                            attempts = executionResult.attempts,
                            verified = false,
                            recoveredFromRetry = false
                        )
                    }
                }
            }
            is ToolExecutionResult.Failed -> updateAgentStepFailure(
                stepId = step.id,
                message = executionResult.errorMessage,
                durationMs = executionResult.durationMs,
                attempts = executionResult.attempts
            )
        }
    }

    private fun updateAgentStepSuccess(
        stepId: String,
        summary: String,
        durationMs: Long = 0L,
        attempts: Int = 1,
        verified: Boolean = true,
        recoveredFromRetry: Boolean = false
    ) {
        _activeAgentRun.update { current ->
            current?.let {
                NeonAgentPlanner.updateStep(it, stepId) { step ->
                    step.copy(
                        status = AgentStepStatus.SUCCEEDED,
                        resultSummary = summary,
                        errorMessage = null,
                        durationMs = durationMs,
                        attempts = attempts,
                        verified = verified,
                        recoveredFromRetry = recoveredFromRetry
                    )
                }
            }
        }
    }

    private fun updateAgentStepFailure(
        stepId: String,
        message: String,
        durationMs: Long = 0L,
        attempts: Int = 1
    ) {
        _activeAgentRun.update { current ->
            current?.let {
                NeonAgentPlanner.updateStep(it, stepId) { step ->
                    step.copy(
                        status = AgentStepStatus.FAILED,
                        errorMessage = message,
                        durationMs = durationMs,
                        attempts = attempts,
                        verified = false,
                        recoveredFromRetry = false
                    )
                }
            }
        }
    }

    private fun currentTimestamp(): String = timeFormat.format(Date())

    companion object {
        private const val MAX_CHAT_HISTORY_ENTRIES = 24
        private const val CONTEXT_BOUNDARY_MARKER = "USER MESSAGE:"
    }
}
