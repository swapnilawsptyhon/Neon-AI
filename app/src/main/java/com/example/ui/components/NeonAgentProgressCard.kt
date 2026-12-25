package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.outlined.EditLocationAlt
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import java.util.Locale
import com.example.agent.AgentRun
import com.example.agent.AgentRunStatus
import com.example.agent.AgentStep
import com.example.agent.AgentStepStatus
import com.example.agent.AgentToolType
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.NeonAiTheme
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonMint

@Composable
fun NeonAgentProgressCard(
    run: AgentRun,
    onApproveStep: (String) -> Unit,
    onSkipStep: (String) -> Unit,
    onRetryStep: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onSubmitFlightRoute: (stepId: String, origin: String, dest: String, dateIso: String, returnDate: String, adults: String) -> String? = { _, _, _, _, _, _ -> null }
) {
    val palette = LocalNeonPalette.current
    val animatedProgress by animateFloatAsState(
        targetValue = run.progressFraction,
        animationSpec = tween(420),
        label = "agent_progress"
    )
    val statusColor = when (run.status) {
        AgentRunStatus.COMPLETED -> NeonMint
        AgentRunStatus.NEEDS_INPUT,
        AgentRunStatus.PAUSED_FOR_APPROVAL -> NeonAmber
        AgentRunStatus.PARTIAL_FAILURE -> NeonCoral
        else -> palette.accentBlue
    }
    val statusLabel = when (run.status) {
        AgentRunStatus.IDLE -> "Idle"
        AgentRunStatus.RUNNING -> "Running tools…"
        AgentRunStatus.NEEDS_INPUT -> "Needs missing details"
        AgentRunStatus.PAUSED_FOR_APPROVAL -> "Needs your approval"
        AgentRunStatus.COMPLETED -> "Completed"
        AgentRunStatus.PARTIAL_FAILURE -> "Finished with errors"
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(
            width = 1.25.dp,
            brush = Brush.linearGradient(
                listOf(statusColor.copy(alpha = 0.85f), palette.accentPurple.copy(alpha = 0.7f))
            )
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("agent_progress_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "AGENT TASK • $statusLabel".uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = run.goal,
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("agent_dismiss_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss agent task",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${run.completedStepCount} of ${run.steps.size} steps done",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                    Text(
                        text = "${(run.progressFraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    color = statusColor,
                    trackColor = palette.surfaceHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(50))
                )
            }

            run.steps.forEach { step ->
                AgentStepRow(
                    step = step,
                    onApprove = { onApproveStep(step.id) },
                    onSkip = { onSkipStep(step.id) },
                    onRetry = { onRetryStep(step.id) },
                    onSubmitFlightRoute = { origin, dest, dateIso, returnDate, adults ->
                        onSubmitFlightRoute(step.id, origin, dest, dateIso, returnDate, adults)
                    }
                )
            }
        }
    }
}

@Composable
private fun AgentStepRow(
    step: AgentStep,
    onApprove: () -> Unit,
    onSkip: () -> Unit,
    onRetry: () -> Unit,
    onSubmitFlightRoute: (origin: String, dest: String, dateIso: String, returnDate: String, adults: String) -> String?
) {
    val palette = LocalNeonPalette.current
    val accent = when (step.status) {
        AgentStepStatus.SUCCEEDED -> NeonMint
        AgentStepStatus.NEEDS_INPUT,
        AgentStepStatus.WAITING_APPROVAL -> NeonAmber
        AgentStepStatus.RUNNING -> palette.accentBlue
        AgentStepStatus.FAILED -> NeonCoral
        AgentStepStatus.SKIPPED -> palette.textSecondary
        AgentStepStatus.PENDING -> palette.outline
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = if (step.status == AgentStepStatus.PENDING) 0.5f else 0.75f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent_step_${step.toolType.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AnimatedContent(targetState = step.status, label = "step_icon") { status ->
                    when (status) {
                        AgentStepStatus.RUNNING -> CircularProgressIndicator(
                            color = palette.accentBlue,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        AgentStepStatus.SUCCEEDED -> Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = "Succeeded",
                            tint = NeonMint,
                            modifier = Modifier.size(18.dp)
                        )
                        AgentStepStatus.NEEDS_INPUT -> Icon(
                            imageVector = Icons.Outlined.EditLocationAlt,
                            contentDescription = "Missing input required",
                            tint = NeonAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        AgentStepStatus.WAITING_APPROVAL -> Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "Awaiting approval",
                            tint = NeonAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        AgentStepStatus.FAILED -> Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = "Failed",
                            tint = NeonCoral,
                            modifier = Modifier.size(18.dp)
                        )
                        AgentStepStatus.SKIPPED -> Icon(
                            imageVector = Icons.Outlined.SkipNext,
                            contentDescription = "Skipped",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        AgentStepStatus.PENDING -> Icon(
                            imageVector = Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = "Pending",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = step.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = accent.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = step.toolType.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (step.status == AgentStepStatus.PENDING) palette.textSecondary else accent,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = step.resultSummary ?: step.errorMessage ?: step.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (step.status == AgentStepStatus.FAILED) NeonCoral else palette.textSecondary
                    )
                    if (
                        (step.status == AgentStepStatus.SUCCEEDED && (step.verified || step.recoveredFromRetry || step.durationMs > 0L)) ||
                        (step.status == AgentStepStatus.FAILED && (step.attempts > 0 || step.durationMs > 0L))
                    ) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (step.status == AgentStepStatus.SUCCEEDED && step.verified) {
                                TracePill(
                                    label = "Verified",
                                    tint = NeonMint,
                                    testTag = "agent_step_verified_badge"
                                )
                            }
                            if (step.recoveredFromRetry && step.attempts > 1) {
                                TracePill(
                                    label = "Recovered (${step.attempts}×)",
                                    tint = NeonAmber,
                                    testTag = "agent_step_recovered_badge"
                                )
                            } else if (step.status == AgentStepStatus.FAILED && step.attempts > 1) {
                                TracePill(
                                    label = "${step.attempts} attempts",
                                    tint = NeonCoral,
                                    testTag = "agent_step_attempts_badge"
                                )
                            }
                            if (step.durationMs > 0L) {
                                TracePill(
                                    label = "${step.durationMs} ms",
                                    tint = palette.textSecondary,
                                    testTag = "agent_step_latency_badge"
                                )
                            }
                        }
                    }
                }
            }

            if (step.status == AgentStepStatus.WAITING_APPROVAL) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onSkip,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("agent_skip_step_button")
                    ) {
                        Text("Deny / Skip", color = palette.textSecondary)
                    }
                    Button(
                        onClick = onApprove,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonAmber,
                            contentColor = palette.background
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("agent_approve_step_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.HourglassTop,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Approve", fontWeight = FontWeight.Bold)
                    }
                }
            } else if (step.status == AgentStepStatus.NEEDS_INPUT && step.toolType == AgentToolType.SEARCH_FLIGHTS) {
                var originInput by remember(step.id) { mutableStateOf(step.payload["origin"].orEmpty()) }
                var destInput by remember(step.id) { mutableStateOf(step.payload["dest"].orEmpty()) }
                var dateInput by remember(step.id) { mutableStateOf(step.payload["dateIso"].orEmpty()) }
                var returnDateInput by remember(step.id) { mutableStateOf(step.payload["returnDate"].orEmpty()) }
                var adultsInput by remember(step.id) { mutableStateOf(step.payload["adults"].orEmpty().ifBlank { "1" }) }
                var inputError by remember(step.id) { mutableStateOf<String?>(null) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = originInput,
                        onValueChange = {
                            originInput = it.filter { ch -> ch.isLetter() }.uppercase(Locale.US).take(3)
                            inputError = null
                        },
                        label = { Text("From") },
                        placeholder = { Text("AUS") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("agent_flight_origin_input")
                    )
                    OutlinedTextField(
                        value = destInput,
                        onValueChange = {
                            destInput = it.filter { ch -> ch.isLetter() }.uppercase(Locale.US).take(3)
                            inputError = null
                        },
                        label = { Text("To") },
                        placeholder = { Text("CDG") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("agent_flight_dest_input")
                    )
                }
                OutlinedTextField(
                    value = dateInput,
                    onValueChange = {
                        dateInput = it.filter { ch -> ch.isDigit() || ch == '-' }.take(10)
                        inputError = null
                    },
                    label = { Text("Departure Date (YYYY-MM-DD)") },
                    placeholder = { Text("2027-01-15") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent_flight_date_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = returnDateInput,
                        onValueChange = {
                            returnDateInput = it.filter { ch -> ch.isDigit() || ch == '-' }.take(10)
                            inputError = null
                        },
                        label = { Text("Return (optional)") },
                        placeholder = { Text("YYYY-MM-DD") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1.4f)
                            .testTag("agent_flight_return_date_input")
                    )
                    OutlinedTextField(
                        value = adultsInput,
                        onValueChange = {
                            adultsInput = it.filter { ch -> ch.isDigit() }.take(1)
                            inputError = null
                        },
                        label = { Text("Adults") },
                        placeholder = { Text("1") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(0.6f)
                            .testTag("agent_flight_adults_input")
                    )
                }
                if (step.payload["wantsCheckout"].toBoolean()) {
                    Text(
                        text = "Next: you'll review and explicitly approve before any booking or payment.",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                }
                if (!inputError.isNullOrBlank()) {
                    Text(
                        text = inputError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonCoral
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onSkip,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("agent_skip_route_button")
                    ) {
                        Text("Skip", color = palette.textSecondary)
                    }
                    Button(
                        onClick = {
                            inputError = onSubmitFlightRoute(originInput, destInput, dateInput, returnDateInput, adultsInput)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonAmber,
                            contentColor = palette.background
                        ),
                        modifier = Modifier
                            .weight(1.5f)
                            .height(48.dp)
                            .testTag("agent_submit_route_button")
                    ) {
                        Text("Set Route & Continue", fontWeight = FontWeight.Bold)
                    }
                }
            } else if (step.status == AgentStepStatus.FAILED) {
                OutlinedButton(
                    onClick = onRetry,
                    border = BorderStroke(1.dp, NeonCoral),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("agent_retry_step_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        tint = NeonCoral,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Retry Step", color = NeonCoral, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun TracePill(
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = tint.copy(alpha = 0.14f),
        modifier = Modifier.testTag(testTag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreviewAgentProgressCard() {
    NeonAiTheme(darkTheme = true) {
        NeonAgentProgressCard(
            run = AgentRun(
                id = "run_prev",
                goal = "Plan a flight AUS to CDG and add a reminder",
                status = AgentRunStatus.PAUSED_FOR_APPROVAL,
                steps = listOf(
                    AgentStep("1", "Understand intent & context", "Read 2 memories", AgentToolType.ANALYZE_CONTEXT, false, AgentStepStatus.SUCCEEDED, "Flight search and reminder identified.", durationMs = 12L, attempts = 1, verified = true),
                    AgentStep("2", "Prepare flight search", "AUS → CDG", AgentToolType.SEARCH_FLIGHTS, false, AgentStepStatus.SUCCEEDED, "Opened Flight Comparison.", durationMs = 84L, attempts = 2, verified = true, recoveredFromRetry = true),
                    AgentStep("3", "Authorize payment & checkout", "Wait for user approval", AgentToolType.OPEN_FLIGHT_CHECKOUT, true, AgentStepStatus.WAITING_APPROVAL)
                )
            ),
            onApproveStep = {},
            onSkipStep = {},
            onRetryStep = {},
            onDismiss = {},
            modifier = Modifier.padding(16.dp)
        )
    }
}
