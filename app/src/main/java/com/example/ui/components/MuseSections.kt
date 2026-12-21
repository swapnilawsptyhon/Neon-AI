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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.ExternalAiHandoff
import com.example.model.MuseApprovalItem
import com.example.model.MuseApprovalKind
import com.example.model.MuseApprovalStatus
import com.example.model.MuseGoal
import com.example.model.MuseMemoryItem
import com.example.model.MuseRiskLevel
import com.example.model.MuseSpace
import com.example.model.MuseStoryboard
import com.example.muse.MuseConnectors
import com.example.travel.AirlineDirectory
import com.example.ui.screens.LocalOpenInAppWeb
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet

@Composable
private fun museFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = SubtleOutline,
    focusedTextColor = StarlightWhite,
    unfocusedTextColor = StarlightWhite,
    focusedContainerColor = CyberSurface,
    unfocusedContainerColor = CyberSurface,
    cursorColor = NeonCyan
)

@Composable
fun MuseGoalsSection(
    goals: List<MuseGoal>,
    isBusy: Boolean,
    onPlanGoal: (String) -> Unit,
    onToggleStep: (String, String) -> Unit,
    onDeleteGoal: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by rememberSaveable { mutableStateOf("") }
    val presets = listOf(
        "Plan a 5-day Tokyo trip",
        "Launch a weekend side project",
        "Build a 4-week fitness routine"
    )

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "PROACTIVE GOAL PLANNER",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonCyan
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("Describe a goal for Muse to plan…", color = MistSlate) },
                        colors = museFieldColors(),
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("muse_goal_input")
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(presets) { preset ->
                            FilterChip(
                                selected = false,
                                onClick = { draft = preset },
                                label = { Text(preset, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = CyberSurface,
                                    labelColor = StarlightWhite
                                )
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val toPlan = draft
                            draft = ""
                            onPlanGoal(toPlan)
                        },
                        enabled = !isBusy && draft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonCyan,
                            contentColor = ObsidianVoid
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("muse_plan_goal_button")
                    ) {
                        Text("Create Action Plan & Approvals", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (goals.isEmpty()) {
            item {
                MuseEmptyCard(
                    title = "No active goals yet",
                    body = "Enter any goal above. Muse builds ordered steps tailored to your active Memory and flags sensitive actions for your approval."
                )
            }
        } else {
            items(goals, key = { it.id }) { goal ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, SubtleOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${goal.category.uppercase()} • ${goal.timeframe}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonMagenta
                                )
                                Text(
                                    text = goal.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = StarlightWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            IconButton(
                                onClick = { onDeleteGoal(goal.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete goal",
                                    tint = MistSlate
                                )
                            }
                        }

                        if (goal.summary.isNotBlank()) {
                            Text(
                                text = goal.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                        }

                        LinearProgressIndicator(
                            progress = { goal.progress },
                            color = NeonMint,
                            trackColor = CyberSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                        Text(
                            text = "${goal.completedCount}/${goal.steps.size} steps done • ${goal.modelUsed}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonMint
                        )

                        goal.steps.forEach { step ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleStep(goal.id, step.id) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (step.isDone) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = if (step.isDone) "Completed" else "Mark complete",
                                    tint = if (step.isDone) NeonMint else NeonCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = step.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (step.isDone) MistSlate else StarlightWhite,
                                        textDecoration = if (step.isDone) TextDecoration.LineThrough else TextDecoration.None
                                    )
                                    if (step.detail.isNotBlank()) {
                                        Text(
                                            text = step.detail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MistSlate
                                        )
                                    }
                                }
                            }
                        }

                        if (goal.proactiveTip.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Ultraviolet.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, Ultraviolet.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Proactive check-in: ${goal.proactiveTip}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StarlightWhite,
                                    modifier = Modifier.padding(10.dp)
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
fun MuseApprovalsSection(
    approvals: List<MuseApprovalItem>,
    onUpdateStatus: (String, MuseApprovalStatus) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = NeonAmber.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Shield, contentDescription = null, tint = NeonAmber)
                    Text(
                        text = "Sensitive actions (emails, calendar invites, bookings) never run automatically. Approve each item to launch its native app safely.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StarlightWhite
                    )
                }
            }
        }

        if (approvals.isEmpty()) {
            item {
                MuseEmptyCard(
                    title = "No pending approvals",
                    body = "When you plan a goal in the Goals tab, Muse queues email drafts, calendar events, and travel actions right here for your sign-off."
                )
            }
        } else {
            items(approvals, key = { it.id }) { item ->
                val badgeColor = when (item.status) {
                    MuseApprovalStatus.PENDING -> NeonAmber
                    MuseApprovalStatus.APPROVED -> NeonMint
                    MuseApprovalStatus.DECLINED -> NeonCoral
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${item.kind.label.uppercase()} • ${item.status.label.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor
                            )
                            Text(
                                text = item.createdAt,
                                style = MaterialTheme.typography.labelSmall,
                                color = MistSlate
                            )
                        }
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = StarlightWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (item.detail.isNotBlank()) {
                            Text(
                                text = item.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                        }
                        if (item.status == MuseApprovalStatus.PENDING) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        onUpdateStatus(item.id, MuseApprovalStatus.APPROVED)
                                        when (item.kind) {
                                            MuseApprovalKind.EMAIL -> MuseConnectors.openEmailDraft(
                                                context = context,
                                                subject = item.actionPayload.ifBlank { item.title },
                                                body = item.detail
                                            )
                                            MuseApprovalKind.CALENDAR -> MuseConnectors.openCalendarEvent(
                                                context = context,
                                                title = item.actionPayload.ifBlank { item.title },
                                                description = item.detail
                                            )
                                            MuseApprovalKind.TRAVEL -> AirlineDirectory.openHttpsUrl(
                                                context = context,
                                                url = AirlineDirectory.buildGoogleFlightsUrl(
                                                    originCode = "SFO",
                                                    destCode = "HND",
                                                    departureDate = "2026-12-24",
                                                    cabinClass = "Economy"
                                                )
                                            )
                                            else -> ExternalAiHandoff.copyPromptWithToast(
                                                context = context,
                                                label = item.title,
                                                text = "${item.title}\n\n${item.detail}"
                                            )
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = NeonMint,
                                        contentColor = ObsidianVoid
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Text("Approve & Launch", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { onUpdateStatus(item.id, MuseApprovalStatus.DECLINED) },
                                    border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.6f)),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text("Decline", color = NeonCoral)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MuseSpacesSection(
    spaces: List<MuseSpace>,
    isBusy: Boolean,
    onGenerateSpace: (String) -> Unit,
    onToggleItem: (String, String) -> Unit,
    onAdjustCounter: (String, String, Int) -> Unit,
    onAddItem: (String, String) -> Unit,
    onDeleteSpace: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var prompt by rememberSaveable { mutableStateOf("") }
    val presets = listOf("Daily hydration tracker", "Carry-on packing list", "Weekly workout log")

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, Ultraviolet.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("CUSTOM MINI-TRACKER SPACES", style = MaterialTheme.typography.labelMedium, color = Ultraviolet)
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text("Describe a mini-app tracker or checklist…", color = MistSlate) },
                        colors = museFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("muse_space_input")
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(presets) { preset ->
                            FilterChip(
                                selected = false,
                                onClick = { prompt = preset },
                                label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val toBuild = prompt
                            prompt = ""
                            onGenerateSpace(toBuild)
                        },
                        enabled = !isBusy && prompt.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Ultraviolet, contentColor = StarlightWhite),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("muse_build_space_button")
                    ) {
                        Text("Build Space with AI", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (spaces.isEmpty()) {
            item {
                MuseEmptyCard(
                    title = "No custom Spaces yet",
                    body = "Spin up interactive habit counters, calorie trackers, packing lists, or project boards saved on your device."
                )
            }
        } else {
            items(spaces, key = { it.id }) { space ->
                var newItemLabel by rememberSaveable(space.id) { mutableStateOf("") }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, SubtleOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(space.title, style = MaterialTheme.typography.titleMedium, color = StarlightWhite)
                                if (space.subtitle.isNotBlank()) {
                                    Text(space.subtitle, style = MaterialTheme.typography.bodySmall, color = MistSlate)
                                }
                            }
                            IconButton(
                                onClick = { onDeleteSpace(space.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete space", tint = MistSlate)
                            }
                        }

                        space.items.forEach { item ->
                            if (space.isCounterMode) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.label, style = MaterialTheme.typography.bodyMedium, color = StarlightWhite)
                                        Text(
                                            text = "${item.count} / ${item.target} ${space.unit}".trim(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NeonCyan
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { onAdjustCounter(space.id, item.id, -1) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(Icons.Outlined.Remove, contentDescription = "Decrease", tint = MistSlate)
                                        }
                                        IconButton(
                                            onClick = { onAdjustCounter(space.id, item.id, 1) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(Icons.Outlined.Add, contentDescription = "Increase", tint = NeonMint)
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggleItem(space.id, item.id) },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = item.isDone,
                                        onCheckedChange = { onToggleItem(space.id, item.id) },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = NeonMint,
                                            uncheckedColor = MistSlate,
                                            checkmarkColor = ObsidianVoid
                                        )
                                    )
                                    Text(
                                        text = item.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (item.isDone) MistSlate else StarlightWhite,
                                        textDecoration = if (item.isDone) TextDecoration.LineThrough else TextDecoration.None
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = newItemLabel,
                                onValueChange = { newItemLabel = it },
                                placeholder = { Text("Add item…", color = MistSlate) },
                                singleLine = true,
                                colors = museFieldColors(),
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    onAddItem(space.id, newItemLabel)
                                    newItemLabel = ""
                                },
                                enabled = newItemLabel.isNotBlank(),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = "Add item", tint = NeonCyan)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MuseMemorySection(
    memories: List<MuseMemoryItem>,
    onAddMemory: (String, String) -> Unit,
    onToggleMemory: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("Preference") }
    val categories = listOf("Preference", "Travel", "Work", "Health", "Style")

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("ACTIVE MEMORY & PREFERENCES", style = MaterialTheme.typography.labelMedium, color = NeonMagenta)
                    Text(
                        text = "Enabled memories are automatically injected into every Muse Goal, Space, and Storyboard.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("e.g. Prefer direct flights from SFO…", color = MistSlate) },
                        colors = museFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("muse_memory_input")
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(categories) { cat ->
                            FilterChip(
                                selected = cat == category,
                                onClick = { category = cat },
                                label = { Text(cat, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Button(
                        onClick = {
                            onAddMemory(draft, category)
                            draft = ""
                        },
                        enabled = draft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = NeonMagenta, contentColor = ObsidianVoid),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("muse_add_memory_button")
                    ) {
                        Text("Save to Memory", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (memories.isEmpty()) {
            item {
                MuseEmptyCard(
                    title = "Memory is empty",
                    body = "Save your preferences, dietary notes, travel hubs, or writing style so Muse personalizes every plan automatically."
                )
            }
        } else {
            items(memories, key = { it.id }) { mem ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, if (mem.isActive) NeonMagenta.copy(alpha = 0.5f) else SubtleOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Psychology,
                            contentDescription = null,
                            tint = if (mem.isActive) NeonMagenta else MistSlate
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mem.category.uppercase(), style = MaterialTheme.typography.labelSmall, color = NeonCyan)
                            Text(mem.text, style = MaterialTheme.typography.bodyMedium, color = StarlightWhite)
                        }
                        Switch(
                            checked = mem.isActive,
                            onCheckedChange = { onToggleMemory(mem.id) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ObsidianVoid,
                                checkedTrackColor = NeonMint
                            )
                        )
                        IconButton(
                            onClick = { onDeleteMemory(mem.id) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete memory", tint = MistSlate)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MuseCreateSection(
    storyboards: List<MuseStoryboard>,
    isBusy: Boolean,
    onGenerateStoryboard: (String) -> Unit,
    onDeleteStoryboard: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val openInAppWeb = LocalOpenInAppWeb.current
    var draft by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "CREATIVE STORYBOARD STUDIO (30S PLANNER)",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonMint
                    )
                    Text(
                        text = "Generates real multi-scene visual prompts, camera motion, and synced audio cues via keyless Gemini. Tap any scene to copy & launch muse.ai or Meta AI.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("Describe a 30-second video or image campaign…", color = MistSlate) },
                        colors = museFieldColors(),
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("muse_storyboard_input")
                    )
                    Button(
                        onClick = {
                            val toCreate = draft
                            draft = ""
                            onGenerateStoryboard(toCreate)
                        },
                        enabled = !isBusy && draft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = NeonMint, contentColor = ObsidianVoid),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("muse_generate_storyboard_button")
                    ) {
                        Icon(Icons.Outlined.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Generate 30s Storyboard", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (storyboards.isEmpty()) {
            item {
                MuseEmptyCard(
                    title = "No storyboards yet",
                    body = "Plan cohesive multi-scene reels, launch teasers, or image prompts inspired by Muse Video & Image workflows."
                )
            }
        } else {
            items(storyboards, key = { it.id }) { sb ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, SubtleOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${sb.style.uppercase()} • ${sb.totalDurationSec}s • ${sb.modelUsed}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonMint
                                )
                                Text(sb.title, style = MaterialTheme.typography.titleMedium, color = StarlightWhite)
                            }
                            IconButton(
                                onClick = { onDeleteStoryboard(sb.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete storyboard", tint = MistSlate)
                            }
                        }
                        if (sb.summary.isNotBlank()) {
                            Text(sb.summary, style = MaterialTheme.typography.bodySmall, color = MistSlate)
                        }
                        sb.scenes.forEach { sc ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = CyberSurface,
                                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.3f)),
                                modifier = Modifier.fillMaxWidth()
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
                                            text = "Scene ${sc.sceneNumber} • ${sc.durationSec}s • ${sc.cameraMotion}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NeonCyan
                                        )
                                        IconButton(
                                            onClick = {
                                                ExternalAiHandoff.copyPromptWithToast(
                                                    context = context,
                                                    label = "Scene ${sc.sceneNumber} Prompt",
                                                    text = "${sc.visualPrompt}\nCamera: ${sc.cameraMotion}\nAudio: ${sc.audioCue}"
                                                )
                                            },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy scene prompt", tint = NeonCyan, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Text(sc.visualPrompt, style = MaterialTheme.typography.bodySmall, color = StarlightWhite)
                                    Text("Audio: ${sc.audioCue}", style = MaterialTheme.typography.labelSmall, color = MistSlate)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val script = sb.scenes.joinToString("\n") {
                                        "Scene ${it.sceneNumber} (${it.durationSec}s): ${it.visualPrompt} [Audio: ${it.audioCue}]"
                                    }
                                    ExternalAiHandoff.openMuseAiInApp(context, script, openInAppWeb)
                                },
                                border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.6f)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Open muse.ai", color = NeonMagenta, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    val script = sb.scenes.joinToString("\n") {
                                        "Scene ${it.sceneNumber} (${it.durationSec}s): ${it.visualPrompt}"
                                    }
                                    ExternalAiHandoff.openMetaAiInApp(context, script, openInAppWeb)
                                },
                                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Open Meta AI", color = NeonCyan, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MuseConnectSection(
    onRecordAudit: (String, String, MuseRiskLevel, String) -> Unit = { _, _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val openInAppWeb = LocalOpenInAppWeb.current
    var searchQuery by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(
                text = "ECOSYSTEM & NATIVE CONNECTORS",
                style = MaterialTheme.typography.labelMedium,
                color = NeonCyan
            )
            Text(
                text = "All connectors use free Chrome Custom Tabs or permission-free Android intents—zero paid APIs or extra permissions. Launches are logged in Sentinel.",
                style = MaterialTheme.typography.bodySmall,
                color = MistSlate
            )
        }
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "QUICK BROWSER RESEARCH",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search web in dark Custom Tab…", color = MistSlate) },
                        singleLine = true,
                        colors = museFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("muse_connect_search_input")
                    )
                    Button(
                        onClick = {
                            val q = searchQuery.trim()
                            if (q.isNotEmpty()) {
                                MuseConnectors.openWebSearch(context, q)
                                onRecordAudit("Web Research Launched", q, MuseRiskLevel.LOW, "Allowed")
                                searchQuery = ""
                            }
                        },
                        enabled = searchQuery.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonCyan,
                            contentColor = ObsidianVoid
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp).size(18.dp)
                        )
                        Text("Open Browser Research", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        ExternalAiHandoff.openMuseAiInApp(context, webViewFallback = openInAppWeb)
                        onRecordAudit("Connector Opened", "muse.ai (Chrome Tab)", MuseRiskLevel.LOW, "Allowed")
                    }
                    .testTag("muse_connect_chrome_tab")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MuseAiLogoBadge(size = 36.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("muse.ai (Chrome Tab)", style = MaterialTheme.typography.titleSmall, color = StarlightWhite)
                        Text("Open muse.ai in a viewable dark Chromium tab with URL bar", style = MaterialTheme.typography.bodySmall, color = MistSlate)
                    }
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open muse.ai in Chrome Tab", tint = NeonMagenta, modifier = Modifier.size(18.dp))
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        ExternalAiHandoff.openMuseAiInWebView(context, webViewLauncher = openInAppWeb)
                        onRecordAudit("Connector Opened", "muse.ai (In-App View)", MuseRiskLevel.LOW, "Allowed")
                    }
                    .testTag("muse_connect_webview")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MuseAiLogoBadge(size = 32.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("muse.ai (View Inside App)", style = MaterialTheme.typography.titleSmall, color = StarlightWhite)
                        Text("Open muse.ai directly inside Neon AI's embedded viewer", style = MaterialTheme.typography.bodySmall, color = MistSlate)
                    }
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "View muse.ai inside app", tint = NeonCyan, modifier = Modifier.size(18.dp))
                }
            }
        }
        item {
            ConnectorRowCard(
                title = "Meta AI (Free Web)",
                subtitle = "Launch meta.ai in a dark Chrome Custom Tab",
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                accent = NeonCyan,
                onClick = {
                    ExternalAiHandoff.openMetaAiInApp(context, webViewFallback = openInAppWeb)
                    onRecordAudit("Connector Opened", "meta.ai", MuseRiskLevel.LOW, "Allowed")
                }
            )
        }
        item {
            ConnectorRowCard(
                title = "GPT-6.3 Astra / ChatGPT",
                subtitle = "Open chatgpt.com free web check inside Neon AI",
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                accent = NeonMint,
                onClick = {
                    ExternalAiHandoff.openChatGptInApp(context, webViewFallback = openInAppWeb)
                    onRecordAudit("Connector Opened", "chatgpt.com", MuseRiskLevel.LOW, "Allowed")
                }
            )
        }
        item {
            ConnectorRowCard(
                title = "WhatsApp Handoff",
                subtitle = "Send a Muse note or update directly into WhatsApp",
                icon = Icons.Outlined.Chat,
                accent = NeonMint,
                onClick = {
                    MuseConnectors.openWhatsAppShare(context, "Check-in from Neon AI Muse Agent Hub.")
                    onRecordAudit("Connector Opened", "WhatsApp Handoff", MuseRiskLevel.MEDIUM, "Allowed")
                }
            )
        }
        item {
            ConnectorRowCard(
                title = "Email Draft Composer",
                subtitle = "Open your default mail app with a Muse draft",
                icon = Icons.Outlined.Email,
                accent = NeonAmber,
                onClick = {
                    MuseConnectors.openEmailDraft(
                        context = context,
                        subject = "Draft from Neon Muse Agent",
                        body = "Generated with Neon AI Muse Agent Hub."
                    )
                    onRecordAudit("Connector Opened", "Email Draft Composer", MuseRiskLevel.MEDIUM, "Allowed")
                }
            )
        }
        item {
            ConnectorRowCard(
                title = "Calendar Event Creator",
                subtitle = "Schedule a Muse milestone without extra permissions",
                icon = Icons.Outlined.CalendarMonth,
                accent = Ultraviolet,
                onClick = {
                    MuseConnectors.openCalendarEvent(
                        context = context,
                        title = "Muse Goal Check-In",
                        description = "Review active goals & pending approvals in Neon AI."
                    )
                    onRecordAudit("Connector Opened", "Calendar Event Creator", MuseRiskLevel.LOW, "Allowed")
                }
            )
        }
        item {
            ConnectorRowCard(
                title = "Google Flights Search",
                subtitle = "Compare real flights & airlines for travel goals",
                icon = Icons.Outlined.FlightTakeoff,
                accent = NeonCyan,
                onClick = {
                    AirlineDirectory.openHttpsUrl(
                        context = context,
                        url = AirlineDirectory.buildGoogleFlightsUrl(
                            originCode = "SFO",
                            destCode = "HND",
                            departureDate = "2026-12-24",
                            cabinClass = "Economy"
                        )
                    )
                    onRecordAudit("Connector Opened", "Google Flights Search", MuseRiskLevel.MEDIUM, "Allowed")
                }
            )
        }
    }
}

@Composable
private fun ConnectorRowCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = StarlightWhite)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MistSlate)
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = "Open",
                tint = MistSlate,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun MuseEmptyCard(title: String, body: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberSurface.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, SubtleOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = StarlightWhite)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MistSlate)
        }
    }
}
