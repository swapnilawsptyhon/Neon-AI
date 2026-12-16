package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.NeonAiEngine
import com.example.ai.decodeScaledBitmap
import com.example.model.ChatMessage
import com.example.model.ChatStreamState
import com.example.model.EngineUsed
import com.example.model.LabUiState
import com.example.model.NeonPersona
import com.example.model.RoutingMode
import com.example.model.StarterPrompt
import com.example.model.StudioTab
import com.example.model.TelemetryEvent
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val TAG = "NeonViewModel"

class NeonViewModel(
    private val engine: NeonAiEngine = NeonAiEngine()
) : ViewModel() {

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

    private val _labPrompt = MutableStateFlow("")
    val labPrompt: StateFlow<String> = _labPrompt.asStateFlow()

    private val _labUiState = MutableStateFlow<LabUiState>(LabUiState.Idle)
    val labUiState: StateFlow<LabUiState> = _labUiState.asStateFlow()

    private val _telemetryEvents = MutableStateFlow<List<TelemetryEvent>>(emptyList())
    val telemetryEvents: StateFlow<List<TelemetryEvent>> = _telemetryEvents.asStateFlow()

    private val _lastFailedPrompt = MutableStateFlow<Pair<String, Bitmap?>?>(null)

    private val modelHistory = mutableListOf<Content>()

    val starterPrompts: List<StarterPrompt> = listOf(
        StarterPrompt(
            title = "Neon Web Architecture",
            subtitle = "Design an ultra-fast edge AI web app",
            prompt = "Architect a futuristic neon AI web app with real-time streaming, edge caching, and resilient model fallback.",
            persona = NeonPersona.ARCHITECT
        ),
        StarterPrompt(
            title = "Kotlin Compose Shader",
            subtitle = "Generate a glowing cyberpunk card modifier",
            prompt = "Write a clean Jetpack Compose Modifier using drawBehind for an animated neon cyan-to-magenta glowing border.",
            persona = NeonPersona.SYNTHESIZER
        ),
        StarterPrompt(
            title = "Launch Taglines",
            subtitle = "Electric hero copy for Neon AI",
            prompt = "Create 5 bold, minimalist hero headlines and micro-copy taglines for a cyberpunk AI studio named Neon AI.",
            persona = NeonPersona.CREATIVE
        ),
        StarterPrompt(
            title = "Explain Failover",
            subtitle = "How Gemini 4 Neon + Hydrogen stay resilient",
            prompt = "Explain how split-timeout failover between Gemini 4 Neon and Gemini 4 Hydrogen backup prevents dropped responses.",
            persona = NeonPersona.EXPLAINER
        )
    )

    fun selectTab(tab: StudioTab) {
        _selectedTab.value = tab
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

    fun clearChat() {
        _messages.value = emptyList()
        modelHistory.clear()
        _chatStreamState.value = ChatStreamState.Idle
        _lastFailedPrompt.value = null
        clearAttachedImage()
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
        if (trimmed.isEmpty() && imageBitmap == null) return

        val effectivePrompt = trimmed.ifEmpty { "Analyze this image and describe key details." }
        _lastFailedPrompt.value = effectivePrompt to imageBitmap

        if (!isRetry) {
            val userMessage = ChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = true,
                text = effectivePrompt,
                imageUri = imageUri,
                imageBitmap = imageBitmap,
                timestampLabel = currentTimestamp()
            )
            _messages.value = _messages.value + userMessage
        }

        clearAttachedImage()

        val activePersona = _selectedPersona.value
        val activeRouting = _routingMode.value
        val initialEngine = if (activeRouting == RoutingMode.TURBO_BACKUP) {
            EngineUsed.GEMINI_4_HYDROGEN
        } else {
            EngineUsed.GEMINI_4_NEON
        }
        _chatStreamState.value = ChatStreamState.Connecting(initialEngine)

        viewModelScope.launch {
            try {
                var latestFailoverReason: String? = null
                val result = engine.streamChatTurn(
                    history = modelHistory.toList(),
                    userText = effectivePrompt,
                    attachedImage = imageBitmap,
                    persona = activePersona,
                    routingMode = activeRouting,
                    onStatusChange = { engineUsed, isFallback, reason ->
                        if (isFallback && reason != null) {
                            latestFailoverReason = reason
                        }
                        _chatStreamState.value = if (_chatStreamState.value is ChatStreamState.Streaming && !isFallback) {
                            _chatStreamState.value
                        } else {
                            ChatStreamState.Connecting(engineUsed)
                        }
                    },
                    onChunkText = { partial, engineUsed, isFallback, _ ->
                        _chatStreamState.value = ChatStreamState.Streaming(
                            partialText = partial,
                            activeEngine = engineUsed,
                            fallbackTriggered = isFallback,
                            fallbackReason = latestFailoverReason
                        )
                    }
                )

                val replyText = result.value
                if (replyText.isBlank()) {
                    _chatStreamState.value = ChatStreamState.Error("Neon AI returned an empty response.")
                    return@launch
                }

                // Append turn to multi-turn history after successful completion
                modelHistory.add(
                    content("user") {
                        if (imageBitmap != null) image(imageBitmap)
                        text(effectivePrompt)
                    }
                )
                modelHistory.add(content("model") { text(replyText) })

                val assistantMessage = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = replyText,
                    engineUsed = result.engineUsed,
                    fallbackTriggered = result.fallbackTriggered,
                    fallbackReason = result.fallbackReason ?: latestFailoverReason,
                    latencyMs = result.latencyMs,
                    timestampLabel = currentTimestamp()
                )
                _messages.value = _messages.value + assistantMessage
                _chatStreamState.value = ChatStreamState.Idle
                _lastFailedPrompt.value = null

                recordTelemetry(
                    feature = "Studio Chat (${activePersona.title})",
                    engineUsed = result.engineUsed,
                    fallbackTriggered = result.fallbackTriggered,
                    detail = result.fallbackReason ?: "Primary response delivered smoothly",
                    latencyMs = result.latencyMs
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

        _labUiState.value = LabUiState.Loading
        val activeRouting = _routingMode.value

        viewModelScope.launch {
            try {
                val result = engine.generateStructuredBlueprint(
                    topic = topic,
                    routingMode = activeRouting
                )
                _labUiState.value = LabUiState.Success(result.value)
                recordTelemetry(
                    feature = "Prompt Lab (JSON Schema)",
                    engineUsed = result.engineUsed,
                    fallbackTriggered = result.fallbackTriggered,
                    detail = result.fallbackReason ?: "Structured JSON blueprint synthesized",
                    latencyMs = result.latencyMs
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

    private fun recordTelemetry(
        feature: String,
        engineUsed: EngineUsed,
        fallbackTriggered: Boolean,
        detail: String,
        latencyMs: Long
    ) {
        val event = TelemetryEvent(
            id = UUID.randomUUID().toString(),
            timestamp = currentTimestamp(),
            feature = feature,
            engineUsed = engineUsed,
            fallbackTriggered = fallbackTriggered,
            detail = detail,
            latencyMs = latencyMs
        )
        _telemetryEvents.value = listOf(event) + _telemetryEvents.value.take(24)
    }

    private fun currentTimestamp(): String = timeFormat.format(Date())
}
