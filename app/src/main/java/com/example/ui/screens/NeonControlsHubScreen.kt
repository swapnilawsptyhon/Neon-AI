package com.example.ui.screens

import android.app.NotificationManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.model.CustomPersona
import com.example.model.NeonMemoryItem
import com.example.model.PlannerTask
import com.example.net.BackendStatusUiState
import com.example.travel.FlightBookingValidator
import com.example.ui.components.BackendSettingsSection
import com.example.ui.components.FlightDatePickerField
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonMint
import com.example.work.NeonNotificationHelper

enum class ControlsSection(val label: String) {
    PLANNER("Planner"),
    MEMORY("Memory"),
    PERSONAS("Personas"),
    BACKEND("Backend"),
    PRIVACY("Safety")
}

@Composable
fun NeonControlsHubScreen(
    isDarkTheme: Boolean,
    autoSpeakEnabled: Boolean,
    memoryEnabled: Boolean,
    requireActionConfirmation: Boolean,
    memories: List<NeonMemoryItem>,
    customPersonas: List<CustomPersona>,
    activeCustomPersonaId: String?,
    plannerTasks: List<PlannerTask>,
    onClose: () -> Unit,
    onToggleDarkTheme: (Boolean) -> Unit,
    onToggleAutoSpeak: (Boolean) -> Unit,
    onToggleMemory: (Boolean) -> Unit,
    onToggleActionConfirmation: (Boolean) -> Unit,
    onAddMemory: (String) -> String?,
    onToggleMemoryItem: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onAddCustomPersona: (String, String) -> Unit,
    onSelectCustomPersona: (String?) -> Unit,
    onDeleteCustomPersona: (String) -> Unit,
    onAddPlannerTask: (String, String, String, String, Boolean) -> Unit,
    onTogglePlannerTask: (String) -> Unit,
    onDeletePlannerTask: (String) -> Unit,
    onClearAllLocalData: () -> Unit,
    onFeedback: (String) -> Unit,
    initialSection: ControlsSection = ControlsSection.PLANNER,
    backendBaseUrl: String? = null,
    backendStatusState: BackendStatusUiState = BackendStatusUiState.NotConfigured,
    hasBackendSessionToken: Boolean = false,
    onConnectBackend: (String, String?) -> String? = { _, _ -> null },
    onDisconnectBackend: () -> Unit = {},
    onRefreshBackendStatus: () -> Unit = {},
    onUpdateMemory: (String, String) -> String? = { _, _ -> null },
    authState: com.example.auth.NeonAuthState = com.example.auth.NeonAuthState.SignedOut,
    onGoogleSignInStarted: () -> Unit = {},
    onGoogleSignInSuccess: (com.example.auth.NeonAuthUser) -> Unit = {},
    onGoogleSignInCancelled: () -> Unit = {},
    onGoogleSignInError: (String) -> Unit = {},
    onRefreshAuthSession: () -> Unit = {},
    onSignOut: () -> Unit = {},
    selectedAiProvider: String? = null,
    onSelectAiProvider: (String?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current
    val context = LocalContext.current
    var section by rememberSaveable(initialSection) { mutableStateOf(initialSection) }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }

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
                .widthIn(max = 840.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("controls_hub_close_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = palette.textPrimary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Controls & Daily Planner",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Theme, voice, memory, personas, reminders & privacy",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                }
                IconButton(
                    onClick = { onToggleDarkTheme(!isDarkTheme) },
                    modifier = Modifier.testTag("controls_theme_toggle")
                ) {
                    Icon(
                        imageVector = if (isDarkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                        contentDescription = if (isDarkTheme) "Switch to light mode" else "Switch to dark mode",
                        tint = palette.accentBlue
                    )
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(ControlsSection.entries, key = { it.name }) { item ->
                    val selected = section == item
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (selected) palette.accentBlue.copy(alpha = 0.16f) else palette.surfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (selected) palette.accentBlue else palette.outline
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { section = item }
                            .testTag("controls_tab_${item.name.lowercase()}")
                    ) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) palette.accentBlue else palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            when (section) {
                ControlsSection.PLANNER -> PlannerSectionContent(
                    tasks = plannerTasks,
                    onAddTask = { title, dateIso, timeLabel, cat, remind ->
                        onAddPlannerTask(title, dateIso, timeLabel, cat, remind)
                        if (remind) {
                            postReminderNotification(context, title, "$dateIso • $timeLabel")
                        }
                        onFeedback("Added task to daily planner")
                    },
                    onToggleTask = onTogglePlannerTask,
                    onDeleteTask = onDeletePlannerTask,
                    onNotifyNow = { task ->
                        postReminderNotification(context, task.title, "${task.dateIso} • ${task.timeLabel}")
                        onFeedback("Reminder sent for ${task.title}")
                    },
                    modifier = Modifier.weight(1f)
                )

                ControlsSection.MEMORY -> MemorySectionContent(
                    memoryEnabled = memoryEnabled,
                    memories = memories,
                    onToggleMemory = onToggleMemory,
                    onAddMemory = onAddMemory,
                    onUpdateMemory = onUpdateMemory,
                    onToggleItem = onToggleMemoryItem,
                    onDeleteItem = onDeleteMemory,
                    modifier = Modifier.weight(1f)
                )

                ControlsSection.PERSONAS -> CustomPersonasSectionContent(
                    personas = customPersonas,
                    activeId = activeCustomPersonaId,
                    onAddPersona = onAddCustomPersona,
                    onSelectPersona = onSelectCustomPersona,
                    onDeletePersona = onDeleteCustomPersona,
                    modifier = Modifier.weight(1f)
                )

                ControlsSection.BACKEND -> BackendSettingsSection(
                    currentBaseUrl = backendBaseUrl,
                    statusState = backendStatusState,
                    hasSessionToken = hasBackendSessionToken,
                    onConnectBackend = onConnectBackend,
                    onDisconnectBackend = onDisconnectBackend,
                    onRefreshStatus = onRefreshBackendStatus,
                    onFeedback = onFeedback,
                    authState = authState,
                    onGoogleSignInStarted = onGoogleSignInStarted,
                    onGoogleSignInSuccess = onGoogleSignInSuccess,
                    onGoogleSignInCancelled = onGoogleSignInCancelled,
                    onGoogleSignInError = onGoogleSignInError,
                    onRefreshAuthSession = onRefreshAuthSession,
                    onSignOut = onSignOut,
                    selectedAiProvider = selectedAiProvider,
                    onSelectAiProvider = onSelectAiProvider,
                    modifier = Modifier.weight(1f)
                )

                ControlsSection.PRIVACY -> PrivacyAndSafetySectionContent(
                    isDarkTheme = isDarkTheme,
                    autoSpeakEnabled = autoSpeakEnabled,
                    requireActionConfirmation = requireActionConfirmation,
                    onToggleDarkTheme = onToggleDarkTheme,
                    onToggleAutoSpeak = onToggleAutoSpeak,
                    onToggleActionConfirmation = onToggleActionConfirmation,
                    onRequestClearAll = { showClearDialog = true },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear Local Data?") },
            text = {
                Text("This removes your saved memories, custom personalities, and planner tasks stored on this device.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        onClearAllLocalData()
                        onFeedback("Cleared local memories, personas & planner tasks")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonCoral)
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PlannerSectionContent(
    tasks: List<PlannerTask>,
    onAddTask: (String, String, String, String, Boolean) -> Unit,
    onToggleTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onNotifyNow: (PlannerTask) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current
    var title by rememberSaveable { mutableStateOf("") }
    var dateIso by rememberSaveable { mutableStateOf(FlightBookingValidator.todayIsoDate()) }
    var timeLabel by rememberSaveable { mutableStateOf("09:00") }
    var reminderOn by rememberSaveable { mutableStateOf(true) }
    var category by rememberSaveable { mutableStateOf("Study") }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CalendarMonth,
                            contentDescription = null,
                            tint = palette.accentBlue
                        )
                        Text(
                            text = "Add Daily Task or Reminder",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Task title") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("planner_title_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlightDatePickerField(
                            value = dateIso,
                            label = "Date",
                            onDateSelected = { dateIso = it },
                            minDateIso = FlightBookingValidator.todayIsoDate(),
                            maxDateIso = FlightBookingValidator.defaultDepartureDate(365),
                            fieldTestTag = "planner_date_input",
                            modifier = Modifier.weight(1.2f)
                        )
                        OutlinedTextField(
                            value = timeLabel,
                            onValueChange = { timeLabel = it.take(8) },
                            label = { Text("Time") },
                            singleLine = true,
                            modifier = Modifier.weight(0.8f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Study", "Soccer", "Travel", "Daily").forEach { cat ->
                            val selected = category == cat
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (selected) palette.accentPurple.copy(alpha = 0.18f) else palette.surfaceHigh,
                                border = BorderStroke(1.dp, if (selected) palette.accentPurple else palette.outline),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { category = cat }
                            ) {
                                Text(
                                    text = cat,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) palette.accentPurple else palette.textSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Send reminder notification",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary
                        )
                        Switch(checked = reminderOn, onCheckedChange = { reminderOn = it })
                    }
                    Button(
                        onClick = {
                            if (title.isNotBlank()) {
                                onAddTask(title.trim(), dateIso, timeLabel.ifBlank { "09:00" }, category, reminderOn)
                                title = ""
                            }
                        },
                        enabled = title.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("planner_add_button")
                    ) {
                        Text("Add to Planner", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (tasks.isEmpty()) {
            item {
                Text(
                    text = "No tasks scheduled yet. Add a study block, soccer drill, or travel check-in above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(8.dp)
                )
            }
        } else {
            items(tasks, key = { it.id }) { task ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (task.completed) NeonMint.copy(alpha = 0.55f) else palette.outline
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(onClick = { onToggleTask(task.id) }) {
                            Icon(
                                imageVector = if (task.completed) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = if (task.completed) "Mark incomplete" else "Mark complete",
                                tint = if (task.completed) NeonMint else palette.accentBlue
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${task.category} • ${task.dateIso} • ${task.timeLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        }
                        IconButton(onClick = { onNotifyNow(task) }) {
                            Icon(
                                imageVector = Icons.Outlined.NotificationsActive,
                                contentDescription = "Send reminder now",
                                tint = palette.accentPurple
                            )
                        }
                        IconButton(onClick = { onDeleteTask(task.id) }) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Delete task",
                                tint = NeonCoral
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemorySectionContent(
    memoryEnabled: Boolean,
    memories: List<NeonMemoryItem>,
    onToggleMemory: (Boolean) -> Unit,
    onAddMemory: (String) -> String?,
    onUpdateMemory: (String, String) -> String?,
    onToggleItem: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current
    var draft by remember { mutableStateOf("") }
    var memoryError by remember { mutableStateOf<String?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var editError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, palette.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Psychology,
                            contentDescription = null,
                            tint = palette.accentPurple
                        )
                        Column {
                            Text(
                                text = "Use Saved Memory",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Manage what Neon saves on this device. Relevant enabled preferences may be sent to the AI provider with your request.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                    }
                    Switch(checked = memoryEnabled, onCheckedChange = onToggleMemory)
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it; memoryError = null },
                    label = { Text("Add preference (e.g., I love concise answers)") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("memory_input")
                )
                Button(
                    onClick = {
                        if (draft.isNotBlank()) {
                            val error = onAddMemory(draft.trim())
                            memoryError = error
                            if (error == null) draft = ""
                        }
                    },
                    enabled = draft.isNotBlank(),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("memory_add_button")
                ) {
                    Text("Save")
                }
            }
        }
        memoryError?.let { error ->
            item { Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        if (memories.isEmpty()) {
            item {
                Text(
                    text = "No saved memories yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(8.dp)
                )
            }
        } else {
            items(memories, key = { it.id }) { item ->
                val isEditing = editingId == item.id
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, if (isEditing) palette.accentBlue else palette.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isEditing) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = editDraft,
                                onValueChange = { editDraft = it; editError = null },
                                label = { Text("Edit preference") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("memory_edit_input")
                            )
                            editError?.let { err ->
                                Text(
                                    text = err,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        editingId = null
                                        editDraft = ""
                                        editError = null
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("memory_edit_cancel_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Cancel")
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        val err = onUpdateMemory(item.id, editDraft.trim())
                                        editError = err
                                        if (err == null) {
                                            editingId = null
                                            editDraft = ""
                                        }
                                    },
                                    enabled = editDraft.isNotBlank(),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("memory_edit_save_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Save")
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Switch(checked = item.enabled, onCheckedChange = { onToggleItem(item.id) })
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    editingId = item.id
                                    editDraft = item.text
                                    editError = null
                                },
                                modifier = Modifier.testTag("memory_edit_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit memory",
                                    tint = palette.accentBlue
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (editingId == item.id) {
                                        editingId = null
                                        editDraft = ""
                                        editError = null
                                    }
                                    onDeleteItem(item.id)
                                },
                                modifier = Modifier.testTag("memory_delete_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete memory",
                                    tint = NeonCoral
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
private fun CustomPersonasSectionContent(
    personas: List<CustomPersona>,
    activeId: String?,
    onAddPersona: (String, String) -> Unit,
    onSelectPersona: (String?) -> Unit,
    onDeletePersona: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current
    var name by rememberSaveable { mutableStateOf("") }
    var instruction by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = palette.accentBlue
                        )
                        Text(
                            text = "Create Custom AI Personality",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Personality name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = instruction,
                        onValueChange = { instruction = it },
                        label = { Text("Behavior & tone instructions") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            if (name.isNotBlank() && instruction.isNotBlank()) {
                                onAddPersona(name.trim(), instruction.trim())
                                name = ""
                                instruction = ""
                            }
                        },
                        enabled = name.isNotBlank() && instruction.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("Create Personality", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (activeId != null) {
            item {
                OutlinedButton(
                    onClick = { onSelectPersona(null) },
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Switch back to built-in persona")
                }
            }
        }
        items(personas, key = { it.id }) { persona ->
            val selected = persona.id == activeId
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, if (selected) palette.accentBlue else palette.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectPersona(if (selected) null else persona.id) }
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (selected) "${persona.name} (Active)" else persona.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) palette.accentBlue else palette.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = persona.instruction,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                    IconButton(onClick = { onDeletePersona(persona.id) }) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete custom personality",
                            tint = NeonCoral
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacyAndSafetySectionContent(
    isDarkTheme: Boolean,
    autoSpeakEnabled: Boolean,
    requireActionConfirmation: Boolean,
    onToggleDarkTheme: (Boolean) -> Unit,
    onToggleAutoSpeak: (Boolean) -> Unit,
    onToggleActionConfirmation: (Boolean) -> Unit,
    onRequestClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ToggleControlCard(
                icon = if (isDarkTheme) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                title = "Dark Mode",
                subtitle = "Toggle between neon dark obsidian and clean light mode.",
                checked = isDarkTheme,
                onCheckedChange = onToggleDarkTheme
            )
        }
        item {
            ToggleControlCard(
                icon = Icons.Outlined.RecordVoiceOver,
                title = "Auto-Speak AI Replies",
                subtitle = "Read completed Neon AI answers aloud automatically using device TTS.",
                checked = autoSpeakEnabled,
                onCheckedChange = onToggleAutoSpeak
            )
        }
        item {
            ToggleControlCard(
                icon = Icons.Outlined.Shield,
                title = "Ask Permission Before Actions",
                subtitle = "Require confirmation before opening payment checkout or launching external handoffs.",
                checked = requireActionConfirmation,
                onCheckedChange = onToggleActionConfirmation
            )
        }
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = NeonMint
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Keyless Security & Privacy Status",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "• Zero AI API keys stored in the Android app (Firebase AI Logic + App Check).\n• Flight payment secrets live strictly on your HTTPS backend server.\n• Raw payment card numbers and CVCs are never stored by Neon AI.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        }
        item {
            OutlinedButton(
                onClick = onRequestClearAll,
                border = BorderStroke(1.dp, NeonCoral),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("privacy_clear_local_data")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = null,
                    tint = NeonCoral
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Clear Local Memories, Personas & Planner", color = NeonCoral)
            }
        }
    }
}

@Composable
private fun ToggleControlCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalNeonPalette.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(1.dp, palette.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = palette.accentBlue
                )
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

private fun postReminderNotification(context: Context, title: String, subtitle: String) {
    runCatching {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NeonNotificationHelper.ensureChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val notification = NotificationCompat.Builder(context, NeonNotificationHelper.CHANNEL_RESULTS_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Neon Reminder: $title")
            .setContentText(subtitle)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        manager.notify(title.hashCode(), notification)
    }
}
