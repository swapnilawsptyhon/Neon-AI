package com.example.ui.components

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.MuseGoal
import com.example.model.MuseHeartbeat
import com.example.model.MuseIdea
import com.example.model.MuseSideThread
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet
import com.example.work.NeonNotificationHelper

@Composable
private fun extrasFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = SubtleOutline,
    focusedTextColor = StarlightWhite,
    unfocusedTextColor = StarlightWhite,
    focusedContainerColor = CyberSurface,
    unfocusedContainerColor = CyberSurface,
    cursorColor = NeonCyan
)

@Composable
fun MuseIdeasSection(
    ideas: List<MuseIdea>,
    goalsCount: Int,
    memoriesCount: Int,
    isBusy: Boolean,
    onRefreshIdeas: () -> Unit,
    onLaunchIdea: (MuseIdea) -> Unit,
    onDismissIdea: (String) -> Unit,
    modifier: Modifier = Modifier
) {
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = NeonMagenta,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "PROACTIVE IDEAS FEED",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonMagenta
                        )
                    }
                    Text(
                        text = "Muse analyzes your $goalsCount active goal(s) and $memoriesCount memory item(s) to surface smart next moves via Firebase AI Logic.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                    Button(
                        onClick = onRefreshIdeas,
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonMagenta,
                            contentColor = ObsidianVoid
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("muse_refresh_ideas_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp).size(18.dp)
                        )
                        Text(
                            text = if (ideas.isEmpty()) "Generate Proactive Ideas" else "Refresh Ideas Feed",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        if (ideas.isEmpty()) {
            item {
                ExtrasEmptyCard(
                    title = "Your proactive feed is ready",
                    body = "Tap Generate Proactive Ideas to get tailored suggestions based on your active goals, Spaces, and saved memories."
                )
            }
        } else {
            items(ideas, key = { it.id }) { idea ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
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
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idea.category.uppercase()} • ${idea.createdAt}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                            IconButton(
                                onClick = { onDismissIdea(idea.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Dismiss idea",
                                    tint = MistSlate
                                )
                            }
                        }
                        Text(
                            text = idea.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = StarlightWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (idea.rationale.isNotBlank()) {
                            Text(
                                text = idea.rationale,
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                        }
                        Button(
                            onClick = { onLaunchIdea(idea) },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeonCyan,
                                contentColor = ObsidianVoid
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text("Turn into Action Plan", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MuseThreadsSection(
    threads: List<MuseSideThread>,
    activeThreadId: String?,
    goals: List<MuseGoal>,
    isBusy: Boolean,
    onCreateThread: (String, String) -> Unit,
    onSelectThread: (String?) -> Unit,
    onSendMessage: (String, String) -> Unit,
    onDeleteThread: (String) -> Unit,
    onVoiceInput: ((String) -> Unit) -> Unit,
    onSpeakText: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var newTitle by rememberSaveable { mutableStateOf("") }
    var linkedGoalTitle by rememberSaveable { mutableStateOf("") }
    var messageDraft by rememberSaveable { mutableStateOf("") }
    val activeThread = threads.firstOrNull { it.id == activeThreadId } ?: threads.firstOrNull()

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, Ultraviolet.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Forum,
                            contentDescription = null,
                            tint = NeonCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "ISOLATED SIDE CHATS",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonCyan
                        )
                    }
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        placeholder = { Text("New side chat topic (e.g. Budget check)", color = MistSlate) },
                        singleLine = true,
                        colors = extrasFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("muse_new_thread_input")
                    )
                    if (goals.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(goals.take(4)) { goal ->
                                val selected = linkedGoalTitle == goal.title
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        linkedGoalTitle = if (selected) "" else goal.title
                                    },
                                    label = {
                                        Text(
                                            text = goal.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = CyberSurface,
                                        labelColor = MistSlate,
                                        selectedContainerColor = Ultraviolet.copy(alpha = 0.28f),
                                        selectedLabelColor = StarlightWhite
                                    )
                                )
                            }
                        }
                    }
                    Button(
                        onClick = {
                            onCreateThread(newTitle, linkedGoalTitle)
                            newTitle = ""
                            linkedGoalTitle = ""
                        },
                        enabled = newTitle.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Ultraviolet,
                            contentColor = StarlightWhite
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("muse_create_thread_button")
                    ) {
                        Text("Start Side Chat", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (threads.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(threads, key = { it.id }) { th ->
                        val isSelected = th.id == activeThread?.id
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectThread(th.id) },
                            label = {
                                Text(
                                    text = th.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CyberSurface,
                                labelColor = MistSlate,
                                selectedContainerColor = NeonCyan.copy(alpha = 0.22f),
                                selectedLabelColor = NeonCyan
                            )
                        )
                    }
                }
            }
        }

        if (activeThread == null) {
            item {
                ExtrasEmptyCard(
                    title = "No side chats yet",
                    body = "Keep focused topics separate from your main Studio chat while Muse remembers your active preferences and linked goal."
                )
            }
        } else {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, SubtleOutline),
                    modifier = Modifier.fillMaxWidth()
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeThread.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StarlightWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (activeThread.contextGoalTitle.isNotBlank()) {
                                    Text(
                                        text = "Linked: ${activeThread.contextGoalTitle}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeonMagenta
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onDeleteThread(activeThread.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete side chat",
                                    tint = MistSlate
                                )
                            }
                        }

                        if (activeThread.messages.isEmpty()) {
                            Text(
                                text = "Ask a focused question below or tap the mic icon to dictate.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MistSlate
                            )
                        } else {
                            activeThread.messages.forEach { msg ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (msg.isUser) {
                                        Ultraviolet.copy(alpha = 0.24f)
                                    } else {
                                        CyberSurface
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (msg.isUser) Ultraviolet.copy(alpha = 0.5f) else NeonCyan.copy(alpha = 0.25f)
                                    ),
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
                                                text = if (msg.isUser) "You • ${msg.timestamp}" else "Muse • ${msg.timestamp}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (msg.isUser) StarlightWhite else NeonCyan
                                            )
                                            if (!msg.isUser) {
                                                IconButton(
                                                    onClick = { onSpeakText(msg.text) },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.AutoMirrored.Outlined.VolumeUp,
                                                        contentDescription = "Read reply aloud",
                                                        tint = NeonMint,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = StarlightWhite
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = messageDraft,
                                onValueChange = { messageDraft = it },
                                placeholder = { Text("Message side chat…", color = MistSlate) },
                                maxLines = 3,
                                colors = extrasFieldColors(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("muse_thread_message_input")
                            )
                            IconButton(
                                onClick = {
                                    onVoiceInput { spoken ->
                                        messageDraft = if (messageDraft.isBlank()) spoken else "$messageDraft $spoken"
                                    }
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("muse_thread_voice_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Mic,
                                    contentDescription = "Dictate message",
                                    tint = NeonMagenta
                                )
                            }
                            IconButton(
                                onClick = {
                                    val toSend = messageDraft
                                    messageDraft = ""
                                    onSendMessage(activeThread.id, toSend)
                                },
                                enabled = !isBusy && messageDraft.isNotBlank(),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("muse_thread_send_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Send message",
                                    tint = NeonCyan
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
fun MuseRoutinesSection(
    heartbeats: List<MuseHeartbeat>,
    isBusy: Boolean,
    onAddHeartbeat: (String, String, Int) -> Unit,
    onToggleHeartbeat: (String) -> Unit,
    onRunNow: (String) -> Unit,
    onDeleteHeartbeat: (String) -> Unit,
    onSpeakText: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var title by rememberSaveable { mutableStateOf("") }
    var prompt by rememberSaveable { mutableStateOf("") }
    var intervalHours by rememberSaveable { mutableIntStateOf(24) }
    var hasNotifPermission by rememberSaveable {
        mutableStateOf(NeonNotificationHelper.canPostNotifications(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
    }

    val intervalOptions = listOf(1, 6, 12, 24, 168)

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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Schedule,
                            contentDescription = null,
                            tint = NeonMint,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "SCHEDULED HEARTBEATS & CHECK-INS",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonMint
                        )
                    }
                    if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        OutlinedButton(
                            onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.NotificationsActive,
                                contentDescription = null,
                                tint = NeonAmber,
                                modifier = Modifier.padding(end = 6.dp).size(18.dp)
                            )
                            Text("Enable Check-In Notifications", color = NeonAmber)
                        }
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        placeholder = { Text("Routine title (e.g. Morning Brief)", color = MistSlate) },
                        singleLine = true,
                        colors = extrasFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("muse_routine_title_input")
                    )
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text("What should Muse review?", color = MistSlate) },
                        maxLines = 2,
                        colors = extrasFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(intervalOptions) { hrs ->
                            val label = when (hrs) {
                                1 -> "1h"
                                168 -> "Weekly"
                                else -> "${hrs}h"
                            }
                            FilterChip(
                                selected = intervalHours == hrs,
                                onClick = { intervalHours = hrs },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = CyberSurface,
                                    labelColor = MistSlate,
                                    selectedContainerColor = NeonMint.copy(alpha = 0.22f),
                                    selectedLabelColor = NeonMint
                                )
                            )
                        }
                    }
                    Button(
                        onClick = {
                            onAddHeartbeat(title, prompt, intervalHours)
                            title = ""
                            prompt = ""
                        },
                        enabled = title.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonMint,
                            contentColor = ObsidianVoid
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("muse_add_routine_button")
                    ) {
                        Text("Schedule Heartbeat", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (heartbeats.isEmpty()) {
            item {
                ExtrasEmptyCard(
                    title = "No recurring heartbeats yet",
                    body = "Schedule daily or weekly reminders using Android WorkManager, and tap Run Check-In Now anytime for a live AI brief."
                )
            }
        } else {
            items(heartbeats, key = { it.id }) { hb ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CyberSurfaceElevated.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, if (hb.isEnabled) NeonMint.copy(alpha = 0.45f) else SubtleOutline),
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
                                    text = hb.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StarlightWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Every ${if (hb.intervalHours == 168) "week" else "${hb.intervalHours}h"}" +
                                        if (hb.lastRunAt.isNotBlank()) " • Last: ${hb.lastRunAt}" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonCyan
                                )
                            }
                            Switch(
                                checked = hb.isEnabled,
                                onCheckedChange = { onToggleHeartbeat(hb.id) },
                                colors = SwitchDefaults.colors(checkedTrackColor = NeonMint)
                            )
                        }
                        Text(
                            text = hb.prompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MistSlate
                        )
                        if (hb.lastBrief.isNotBlank()) {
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
                                            text = "Latest Check-In Brief",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NeonMint
                                        )
                                        IconButton(
                                            onClick = { onSpeakText(hb.lastBrief) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.VolumeUp,
                                                contentDescription = "Read brief aloud",
                                                tint = NeonMint,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = hb.lastBrief,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StarlightWhite
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onRunNow(hb.id) },
                                enabled = !isBusy,
                                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PlayArrow,
                                    contentDescription = null,
                                    tint = NeonCyan,
                                    modifier = Modifier.padding(end = 4.dp).size(18.dp)
                                )
                                Text("Run Check-In Now", color = NeonCyan, maxLines = 1)
                            }
                            IconButton(
                                onClick = { onDeleteHeartbeat(hb.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete routine",
                                    tint = MistSlate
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
internal fun ExtrasEmptyCard(title: String, body: String) {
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
