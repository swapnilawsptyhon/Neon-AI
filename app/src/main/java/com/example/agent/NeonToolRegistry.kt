package com.example.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/**
 * Typed metadata and execution guardrails for every tool exposed to Neon's agent runner.
 */
data class ToolSpec(
    val toolType: AgentToolType,
    val description: String,
    val capabilities: Set<String>,
    val requiresApprovalDefault: Boolean,
    val idempotent: Boolean,
    val maxRetries: Int,
    val timeoutMs: Long,
    val validateInput: (Map<String, String>) -> String? = { null }
)

/**
 * Raw result returned by a single tool invocation before policy verification & trace capture.
 */
sealed interface ToolActionOutput {
    data class Success(val summary: String) : ToolActionOutput
    data class NeedsInput(val title: String, val description: String) : ToolActionOutput
    data class Error(val message: String, val retryable: Boolean = true) : ToolActionOutput
}

/**
 * Verified outcome produced by [NeonToolRegistry.executeWithPolicy].
 */
sealed interface ToolExecutionResult {
    val durationMs: Long
    val attempts: Int
    val verified: Boolean
    val recoveredFromRetry: Boolean

    data class Succeeded(
        val summary: String,
        override val durationMs: Long,
        override val attempts: Int,
        override val verified: Boolean,
        override val recoveredFromRetry: Boolean
    ) : ToolExecutionResult

    data class NeedsInput(
        val title: String,
        val description: String,
        override val durationMs: Long,
        override val attempts: Int
    ) : ToolExecutionResult {
        override val verified: Boolean = false
        override val recoveredFromRetry: Boolean = false
    }

    data class Failed(
        val errorMessage: String,
        override val durationMs: Long,
        override val attempts: Int
    ) : ToolExecutionResult {
        override val verified: Boolean = false
        override val recoveredFromRetry: Boolean = false
    }
}

/**
 * Central tool registry enforcing input validation, per-tool timeouts, controlled
 * transient retries strictly on idempotent tools, output verification, execution traces,
 * and prompt-injection neutralization when feeding tool outputs back into synthesis.
 */
object NeonToolRegistry {

    private val CONTROL_ROLE_HEADER = Regex(
        """(?im)^\s*(?:system|developer|assistant|user(?:\s+message)?|tool(?:\s+output)?)\s*:""",
    )
    private val INJECTION_PHRASE = Regex(
        """(?i)\b(?:ignore|disregard|forget|override)\s+(?:all\s+|any\s+)?(?:previous|prior|above|system)\s+(?:instructions?|rules?|prompts?|directives?)\b"""
    )
    private val CONTROL_CHARS = Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]""")

    private val specs: Map<AgentToolType, ToolSpec> = listOf(
        ToolSpec(
            toolType = AgentToolType.ANALYZE_CONTEXT,
            description = "Reads active persona and enabled local preferences without mutating state.",
            capabilities = setOf("read_local_context"),
            requiresApprovalDefault = false,
            idempotent = true,
            maxRetries = 1,
            timeoutMs = 5_000L
        ),
        ToolSpec(
            toolType = AgentToolType.RESEARCH_COUNCIL,
            description = "Queries the configured multi-AI research backend for side-by-side reports.",
            capabilities = setOf("network_read", "multi_ai_research"),
            requiresApprovalDefault = true,
            idempotent = true,
            maxRetries = 1,
            timeoutMs = 35_000L,
            validateInput = { payload ->
                payload["topic"]?.trim().let { topic ->
                    if (topic != null && topic.length > 1000) "Research topic must be 1000 characters or fewer." else null
                }
            }
        ),
        ToolSpec(
            toolType = AgentToolType.AI_BRIEF,
            description = "Synthesizes verified upstream tool outputs into a concise action brief.",
            capabilities = setOf("llm_synthesis"),
            requiresApprovalDefault = false,
            idempotent = true,
            maxRetries = 1,
            timeoutMs = 30_000L
        ),
        ToolSpec(
            toolType = AgentToolType.ADD_PLANNER_TASK,
            description = "Creates a local reminder/task inside the device Daily Planner.",
            capabilities = setOf("write_local_planner"),
            requiresApprovalDefault = false,
            idempotent = false,
            maxRetries = 0,
            timeoutMs = 5_000L,
            validateInput = { payload ->
                val date = payload["dateIso"]?.trim().orEmpty()
                if (date.isNotEmpty() && !Regex("""^\d{4}-\d{2}-\d{2}$""").matches(date)) {
                    "Planner task date must use YYYY-MM-DD format."
                } else {
                    null
                }
            }
        ),
        ToolSpec(
            toolType = AgentToolType.SAVE_MEMORY,
            description = "Stores a validated, non-sensitive preference inside local Neon Memory.",
            capabilities = setOf("write_local_memory"),
            requiresApprovalDefault = true,
            idempotent = false,
            maxRetries = 0,
            timeoutMs = 5_000L,
            validateInput = { payload ->
                if (payload["memoryText"].isNullOrBlank()) {
                    "No preference text provided to save."
                } else {
                    null
                }
            }
        ),
        ToolSpec(
            toolType = AgentToolType.SEARCH_FLIGHTS,
            description = "Validates route and travel dates and opens the Flight Comparison tab.",
            capabilities = setOf("navigate_flights", "network_read"),
            requiresApprovalDefault = false,
            idempotent = true,
            maxRetries = 1,
            timeoutMs = 20_000L
        ),
        ToolSpec(
            toolType = AgentToolType.OPEN_FLIGHT_CHECKOUT,
            description = "Opens approval-gated hosted checkout handoff; never confirms payment unverified.",
            capabilities = setOf("approval_gated_checkout"),
            requiresApprovalDefault = true,
            idempotent = false,
            maxRetries = 0,
            timeoutMs = 5_000L
        ),
        ToolSpec(
            toolType = AgentToolType.OPEN_FOOTBALL_KINGDOM,
            description = "Launches Neon Football Kingdom at a validated destination tab.",
            capabilities = setOf("navigate_football_kingdom"),
            requiresApprovalDefault = false,
            idempotent = true,
            maxRetries = 0,
            timeoutMs = 5_000L
        ),
        ToolSpec(
            toolType = AgentToolType.CODE_ARCHITECT,
            description = "Generates architecture breakdown, edge cases, security checks, and test plan.",
            capabilities = setOf("llm_specialist", "code_architecture"),
            requiresApprovalDefault = false,
            idempotent = true,
            maxRetries = 1,
            timeoutMs = 45_000L
        ),
        ToolSpec(
            toolType = AgentToolType.DOCUMENT_SYNTHESIS,
            description = "Drafts a structured executive summary, key points, and next actions.",
            capabilities = setOf("llm_specialist", "document_drafting"),
            requiresApprovalDefault = false,
            idempotent = true,
            maxRetries = 1,
            timeoutMs = 45_000L
        )
    ).associateBy { it.toolType }

    fun specFor(toolType: AgentToolType): ToolSpec =
        specs[toolType] ?: error("No ToolSpec registered for $toolType")

    fun allSpecs(): List<ToolSpec> = AgentToolType.entries.map(::specFor)

    /**
     * Executes [action] under the registered tool policy:
     * 1. Pre-execution payload validation (no call or retry on invalid input).
     * 2. Per-tool timeout via [withTimeout].
     * 3. Bounded retry ONLY when [ToolSpec.idempotent] is true and failure is retryable.
     * 4. Post-execution verification ensuring a non-blank result summary.
     * 5. Trace capture (`durationMs`, `attempts`, `verified`, `recoveredFromRetry`).
     */
    suspend fun executeWithPolicy(
        step: AgentStep,
        timeoutMsOverride: Long? = null,
        retryBackoffMs: Long = 250L,
        action: suspend (attempt: Int) -> ToolActionOutput
    ): ToolExecutionResult {
        val spec = specFor(step.toolType)
        val startNanos = System.nanoTime()

        val inputError = spec.validateInput(step.payload)
        if (inputError != null) {
            return ToolExecutionResult.Failed(
                errorMessage = inputError,
                durationMs = elapsedMillis(startNanos),
                attempts = 0
            )
        }

        val maxAttempts = if (spec.idempotent) 1 + spec.maxRetries.coerceAtLeast(0) else 1
        val timeoutMs = (timeoutMsOverride ?: spec.timeoutMs).coerceAtLeast(1L)
        var lastError = "Tool execution failed."

        for (attempt in 1..maxAttempts) {
            val outcome = try {
                withTimeout(timeoutMs) {
                    action(attempt)
                }
            } catch (_: TimeoutCancellationException) {
                ToolActionOutput.Error(
                    message = "${step.toolType.label} timed out after ${timeoutMs} ms.",
                    retryable = spec.idempotent
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolActionOutput.Error(
                    message = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Step failed unexpectedly.",
                    retryable = spec.idempotent
                )
            }

            when (outcome) {
                is ToolActionOutput.Success -> {
                    val cleanSummary = outcome.summary.trim()
                    if (cleanSummary.isNotEmpty()) {
                        return ToolExecutionResult.Succeeded(
                            summary = cleanSummary,
                            durationMs = elapsedMillis(startNanos),
                            attempts = attempt,
                            verified = true,
                            recoveredFromRetry = attempt > 1
                        )
                    }
                    lastError = "${step.toolType.label} returned an empty verification summary."
                    if (!spec.idempotent || attempt == maxAttempts) {
                        return ToolExecutionResult.Failed(
                            errorMessage = lastError,
                            durationMs = elapsedMillis(startNanos),
                            attempts = attempt
                        )
                    }
                }

                is ToolActionOutput.NeedsInput -> {
                    return ToolExecutionResult.NeedsInput(
                        title = outcome.title,
                        description = outcome.description,
                        durationMs = elapsedMillis(startNanos),
                        attempts = attempt
                    )
                }

                is ToolActionOutput.Error -> {
                    lastError = outcome.message.ifBlank { "Tool execution failed." }
                    val canRetry = spec.idempotent && outcome.retryable && attempt < maxAttempts
                    if (!canRetry) {
                        return ToolExecutionResult.Failed(
                            errorMessage = lastError,
                            durationMs = elapsedMillis(startNanos),
                            attempts = attempt
                        )
                    }
                }
            }

            if (attempt < maxAttempts && retryBackoffMs > 0L) {
                delay(retryBackoffMs * attempt)
            }
        }

        return ToolExecutionResult.Failed(
            errorMessage = lastError,
            durationMs = elapsedMillis(startNanos),
            attempts = maxAttempts
        )
    }

    /**
     * Neutralizes role-boundary headers and common prompt-injection directives before
     * inserting tool outputs into a downstream LLM synthesis prompt.
     */
    fun sanitizeForSynthesis(raw: String, maxChars: Int = 360): String {
        val noControlChars = CONTROL_CHARS.replace(raw, " ")
        val neutralizedHeaders = CONTROL_ROLE_HEADER.replace(noControlChars, "[data] ")
        val neutralizedPhrases = INJECTION_PHRASE.replace(neutralizedHeaders, "[filtered-directive]")
        val compact = neutralizedPhrases.replace(Regex("""\s+"""), " ").trim()
        return if (compact.length > maxChars) {
            compact.take(maxChars - 1).trimEnd() + "…"
        } else {
            compact
        }
    }

    private fun elapsedMillis(startNanos: Long): Long =
        ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
}
