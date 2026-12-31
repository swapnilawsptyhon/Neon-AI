package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.health.DailyHealthLog
import com.example.health.HealthDashboardState
import com.example.health.HealthGoals
import com.example.health.HealthMood
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import kotlin.math.roundToInt

private val WORKOUT_PRESETS = listOf("Walk", "Run", "Strength", "Cycling", "Yoga", "Football", "HIIT")

@Composable
fun HealthTrackerScreen(
    state: HealthDashboardState,
    onClose: () -> Unit,
    onAddSteps: (Int) -> Unit,
    onAddWaterMl: (Int) -> Unit,
    onSetSleep: (Float, Int) -> Unit,
    onSetMoodAndEnergy: (Int, Int) -> Unit,
    onLogWorkout: (String, Int, Int) -> Unit,
    onRemoveWorkout: (String) -> Unit,
    onUpdateNotes: (String) -> Unit,
    onUpdateGoals: (HealthGoals) -> Unit,
    onResetToday: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current
    val today = state.todayLog
    val sevenDays = remember(state.todayDateIso, state.logsByDate) { state.lastSevenDays() }
    val streak = remember(state.todayDateIso, state.logsByDate) { state.loggingStreakDays() }

    var showWorkoutDialog by remember { mutableStateOf(false) }
    var showGoalsDialog by remember { mutableStateOf(false) }
    var trendMetric by remember { mutableStateOf("steps") }
    var notesDraft by remember(state.todayDateIso, today.notes) { mutableStateOf(today.notes) }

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
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("health_tracker_close_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = palette.textPrimary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Neon Health Tracker",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${state.todayDateIso} • ${if (streak > 0) "$streak-day streak" else "Start your streak"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                }
                IconButton(
                    onClick = { showGoalsDialog = true },
                    modifier = Modifier.testTag("health_goals_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "Edit health goals",
                        tint = NeonCyan
                    )
                }
                IconButton(
                    onClick = onResetToday,
                    modifier = Modifier.testTag("health_reset_today_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Reset today's log",
                        tint = palette.textSecondary
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Privacy badge
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = NeonMint.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = "Private on-device health data",
                                tint = NeonMint,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "100% on-device & private — zero health permissions requested and nothing leaves your phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary
                            )
                        }
                    }
                }

                // 4 Daily Goal Rings
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surfaceElevated,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Today's Rings",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${today.workouts.sumOf { it.estimatedCalories }} kcal est.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonAmber
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                HealthRingGauge(
                                    label = "Steps",
                                    valueText = "${today.steps}",
                                    goalText = "/ ${state.goals.dailySteps}",
                                    progress = today.steps.toFloat() / state.goals.dailySteps.coerceAtLeast(1),
                                    color = NeonCyan
                                )
                                HealthRingGauge(
                                    label = "Water",
                                    valueText = "${today.waterMl} mL",
                                    goalText = "/ ${state.goals.dailyWaterMl}",
                                    progress = today.waterMl.toFloat() / state.goals.dailyWaterMl.coerceAtLeast(1),
                                    color = NeonMint
                                )
                                HealthRingGauge(
                                    label = "Sleep",
                                    valueText = if (today.sleepHours > 0f) "${"%.1f".format(today.sleepHours)}h" else "--",
                                    goalText = "/ ${"%.0f".format(state.goals.dailySleepHours)}h",
                                    progress = today.sleepHours / state.goals.dailySleepHours.coerceAtLeast(1f),
                                    color = NeonMagenta
                                )
                                HealthRingGauge(
                                    label = "Active",
                                    valueText = "${today.activeMinutes}m",
                                    goalText = "/ ${state.goals.dailyActiveMinutes}m",
                                    progress = today.activeMinutes.toFloat() / state.goals.dailyActiveMinutes.coerceAtLeast(1),
                                    color = NeonAmber
                                )
                            }
                        }
                    }
                }

                // Quick Log: Steps & Hydration
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.surfaceElevated,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.DirectionsWalk, null, tint = NeonCyan, modifier = Modifier.size(18.dp))
                                Text("Steps & Hydration", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary, fontWeight = FontWeight.Bold)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QuickLogChip("+500 steps", NeonCyan, "health_add_steps_500", Modifier.weight(1f)) { onAddSteps(500) }
                                QuickLogChip("+1,000 steps", NeonCyan, "health_add_steps_1000", Modifier.weight(1f)) { onAddSteps(1_000) }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QuickLogChip("+250 mL water", NeonMint, "health_add_water_250", Modifier.weight(1f)) { onAddWaterMl(250) }
                                QuickLogChip("+500 mL water", NeonMint, "health_add_water_500", Modifier.weight(1f)) { onAddWaterMl(500) }
                            }
                        }
                    }
                }

                // Sleep tracker card
                item {
                    SleepLogCard(
                        hours = today.sleepHours,
                        quality = today.sleepQuality,
                        onSave = onSetSleep
                    )
                }

                // Mood & Energy check-in
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.surfaceElevated,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Outlined.SentimentSatisfied, null, tint = NeonMagenta, modifier = Modifier.size(18.dp))
                                Text("Mood & Energy Check-in", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary, fontWeight = FontWeight.Bold)
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(HealthMood.entries, key = { it.score }) { mood ->
                                    val selected = today.moodScore == mood.score
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = if (selected) NeonMagenta.copy(alpha = 0.2f) else palette.background,
                                        border = BorderStroke(1.dp, if (selected) NeonMagenta else palette.outline),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clickable { onSetMoodAndEnergy(mood.score, if (today.energyScore > 0) today.energyScore else mood.score) }
                                            .testTag("health_mood_${mood.score}")
                                    ) {
                                        Text(
                                            text = "${mood.score} • ${mood.label}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) NeonMagenta else palette.textSecondary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Workouts log
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.surfaceElevated,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.DirectionsRun, null, tint = NeonAmber, modifier = Modifier.size(18.dp))
                                    Text("Workouts (${today.workouts.size})", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary, fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { showWorkoutDialog = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = NeonAmber, contentColor = Color.Black),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("health_log_workout_button")
                                ) {
                                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Log", fontWeight = FontWeight.Bold)
                                }
                            }
                            if (today.workouts.isEmpty()) {
                                Text(
                                    text = "No workouts logged today yet. Tap Log to record a walk, run, gym, or football session.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            } else {
                                today.workouts.forEach { workout ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = palette.background,
                                        border = BorderStroke(1.dp, palette.outline),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Outlined.LocalFireDepartment, null, tint = NeonCoral, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(workout.type, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    "${workout.durationMinutes} min • ${workout.estimatedCalories} kcal • ${workout.timestampLabel}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textSecondary
                                                )
                                            }
                                            IconButton(
                                                onClick = { onRemoveWorkout(workout.id) },
                                                modifier = Modifier.testTag("health_remove_workout_${workout.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.DeleteOutline,
                                                    contentDescription = "Remove workout",
                                                    tint = palette.textSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 7-Day Trend Bar Chart
                item {
                    SevenDayTrendCard(
                        days = sevenDays,
                        goals = state.goals,
                        selectedMetric = trendMetric,
                        onSelectMetric = { trendMetric = it }
                    )
                }

                // Daily Journal Note
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.surfaceElevated,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Outlined.FavoriteBorder, null, tint = NeonCoral, modifier = Modifier.size(18.dp))
                                Text("Wellness Note", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary, fontWeight = FontWeight.Bold)
                            }
                            OutlinedTextField(
                                value = notesDraft,
                                onValueChange = { notesDraft = it.take(500) },
                                placeholder = { Text("How are you feeling today? Recovery, meals, focus...") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("health_notes_input")
                            )
                            OutlinedButton(
                                onClick = { onUpdateNotes(notesDraft) },
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .testTag("health_save_notes_button")
                            ) {
                                Text("Save Note")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showWorkoutDialog) {
        LogWorkoutDialog(
            onDismiss = { showWorkoutDialog = false },
            onSave = { type, mins, cals ->
                onLogWorkout(type, mins, cals)
                showWorkoutDialog = false
            }
        )
    }

    if (showGoalsDialog) {
        EditHealthGoalsDialog(
            current = state.goals,
            onDismiss = { showGoalsDialog = false },
            onSave = { updated ->
                onUpdateGoals(updated)
                showGoalsDialog = false
            }
        )
    }
}

@Composable
private fun HealthRingGauge(
    label: String,
    valueText: String,
    goalText: String,
    progress: Float,
    color: Color
) {
    val palette = LocalNeonPalette.current
    val clamped = progress.coerceIn(0f, 1f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeWidth = 6.dp.toPx()
                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f)
                drawArc(
                    color = color.copy(alpha = 0.16f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 360f * clamped,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }
            Text(
                text = "${(clamped * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold
            )
        }
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.SemiBold)
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelMedium,
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(text = goalText, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
    }
}

@Composable
private fun QuickLogChip(
    label: String,
    accent: Color,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SleepLogCard(
    hours: Float,
    quality: Int,
    onSave: (Float, Int) -> Unit
) {
    val palette = LocalNeonPalette.current
    var sliderHours by remember(hours) { mutableFloatStateOf(if (hours > 0f) hours else 7.5f) }
    var selectedQuality by remember(quality) { mutableStateOf(if (quality > 0) quality else 4) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(1.dp, palette.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.Bedtime, null, tint = NeonMagenta, modifier = Modifier.size(18.dp))
                    Text("Sleep Log", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "${"%.1f".format(sliderHours)} hrs • Q$selectedQuality/5",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonMagenta,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Slider(
                value = sliderHours,
                onValueChange = { sliderHours = (it * 2f).roundToInt() / 2f },
                valueRange = 0f..12f,
                steps = 23,
                modifier = Modifier.testTag("health_sleep_slider")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (1..5).forEach { q ->
                        val active = q == selectedQuality
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (active) NeonMagenta.copy(alpha = 0.24f) else palette.background,
                            border = BorderStroke(1.dp, if (active) NeonMagenta else palette.outline),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { selectedQuality = q }
                                .testTag("health_sleep_q_$q")
                        ) {
                            Text(
                                text = "$q",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) NeonMagenta else palette.textSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = { onSave(sliderHours, selectedQuality) },
                    modifier = Modifier.testTag("health_save_sleep_button")
                ) {
                    Text("Log Sleep")
                }
            }
        }
    }
}

@Composable
private fun SevenDayTrendCard(
    days: List<DailyHealthLog>,
    goals: HealthGoals,
    selectedMetric: String,
    onSelectMetric: (String) -> Unit
) {
    val palette = LocalNeonPalette.current
    val (barColor, goalVal, values) = remember(days, goals, selectedMetric) {
        when (selectedMetric) {
            "water" -> Triple(NeonMint, goals.dailyWaterMl.toFloat(), days.map { it.waterMl.toFloat() })
            "sleep" -> Triple(NeonMagenta, goals.dailySleepHours, days.map { it.sleepHours })
            else -> Triple(NeonCyan, goals.dailySteps.toFloat(), days.map { it.steps.toFloat() })
        }
    }
    val maxVal = (values.maxOrNull() ?: 0f).coerceAtLeast(goalVal).coerceAtLeast(1f)
    val hasAnyData = values.any { it > 0f }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(1.dp, palette.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("7-Day Trend", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("steps" to "Steps", "water" to "Water", "sleep" to "Sleep").forEach { (key, label) ->
                    val selected = selectedMetric == key
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (selected) barColor.copy(alpha = 0.2f) else palette.background,
                        border = BorderStroke(1.dp, if (selected) barColor else palette.outline),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { onSelectMetric(key) }
                            .testTag("health_trend_$key")
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) barColor else palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            if (!hasAnyData) {
                Text(
                    text = "Log your first $selectedMetric entry today to populate your 7-day trend chart.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                ) {
                    val slotWidth = size.width / values.size.coerceAtLeast(1)
                    val barWidth = slotWidth * 0.54f
                    val chartHeight = size.height - 8.dp.toPx()
                    values.forEachIndexed { idx, v ->
                        val ratio = (v / maxVal).coerceIn(0f, 1f)
                        val barH = (chartHeight * ratio).coerceAtLeast(4.dp.toPx())
                        val x = idx * slotWidth + (slotWidth - barWidth) / 2f
                        val y = chartHeight - barH
                        drawRoundRect(
                            color = barColor.copy(alpha = if (v > 0f) 0.9f else 0.2f),
                            topLeft = Offset(x, y),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    days.forEach { d ->
                        Text(
                            text = d.dateIso.takeLast(2),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LogWorkoutDialog(
    onDismiss: () -> Unit,
    onSave: (String, Int, Int) -> Unit
) {
    var selectedType by remember { mutableStateOf(WORKOUT_PRESETS.first()) }
    var minutesText by remember { mutableStateOf("30") }
    var caloriesText by remember { mutableStateOf("180") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Workout") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(WORKOUT_PRESETS) { preset ->
                        val active = selectedType == preset
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (active) NeonAmber.copy(alpha = 0.2f) else Color.Transparent,
                            border = BorderStroke(1.dp, if (active) NeonAmber else Color.Gray.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { selectedType = preset }
                        ) {
                            Text(preset, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }
                }
                OutlinedTextField(
                    value = minutesText,
                    onValueChange = { minutesText = it.filter(Char::isDigit).take(3) },
                    label = { Text("Duration (minutes)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = caloriesText,
                    onValueChange = { caloriesText = it.filter(Char::isDigit).take(4) },
                    label = { Text("Estimated calories (kcal)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val mins = minutesText.toIntOrNull()?.coerceIn(1, 600) ?: 30
                    val cals = caloriesText.toIntOrNull()?.coerceIn(0, 10_000) ?: 0
                    onSave(selectedType, mins, cals)
                },
                modifier = Modifier.testTag("health_workout_confirm_button")
            ) {
                Text("Save Workout")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun EditHealthGoalsDialog(
    current: HealthGoals,
    onDismiss: () -> Unit,
    onSave: (HealthGoals) -> Unit
) {
    var stepsText by remember { mutableStateOf(current.dailySteps.toString()) }
    var waterText by remember { mutableStateOf(current.dailyWaterMl.toString()) }
    var sleepText by remember { mutableStateOf(current.dailySleepHours.toString()) }
    var activeText by remember { mutableStateOf(current.dailyActiveMinutes.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Daily Health Goals") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = stepsText,
                    onValueChange = { stepsText = it.filter(Char::isDigit).take(6) },
                    label = { Text("Steps goal") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                OutlinedTextField(
                    value = waterText,
                    onValueChange = { waterText = it.filter(Char::isDigit).take(5) },
                    label = { Text("Water goal (mL)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                OutlinedTextField(
                    value = sleepText,
                    onValueChange = { sleepText = it.take(4) },
                    label = { Text("Sleep goal (hours)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = activeText,
                    onValueChange = { activeText = it.filter(Char::isDigit).take(3) },
                    label = { Text("Active minutes goal") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        HealthGoals(
                            dailySteps = stepsText.toIntOrNull() ?: current.dailySteps,
                            dailyWaterMl = waterText.toIntOrNull() ?: current.dailyWaterMl,
                            dailySleepHours = sleepText.toFloatOrNull() ?: current.dailySleepHours,
                            dailyActiveMinutes = activeText.toIntOrNull() ?: current.dailyActiveMinutes
                        )
                    )
                }
            ) {
                Text("Save Goals")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
