package com.example.football.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VoiceOverOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.football.FootballSkill
import com.example.football.SkillTrainingEngine
import com.example.football.SkillTrainingSessionState
import com.example.football.TrainingCueEvent
import com.example.football.TrainingPacePreset
import com.example.football.TrainingPhase
import kotlinx.coroutines.delay
import java.util.Locale

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}

/**
 * Full-screen interactive pitch-side football training coach.
 * Guides the player through countdown -> timed work sets -> live rep tracking ->
 * rest/recovery -> effort reflection, and only unlocks XP claiming once trained.
 */
@Composable
fun FootballSkillTrainerDialog(
    skill: FootballSkill,
    onDismiss: () -> Unit,
    onClaimCompleted: (FootballSkill, String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val accent = KingdomColors.accentForPath(skill.path)
    var session by remember(skill.id) { mutableStateOf(SkillTrainingEngine.initialState(skill)) }

    // Keep screen awake during active training phases so the phone never locks mid-drill.
    val isActivelyTraining = session.phase == TrainingPhase.COUNTDOWN ||
        session.phase == TrainingPhase.WORK ||
        session.phase == TrainingPhase.REST
    DisposableEffect(isActivelyTraining) {
        val window = context.findActivityOrNull()?.window
        if (isActivelyTraining) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Zero-permission Android TextToSpeech voice coach (degrades silently if unavailable).
    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember {
        var instance: TextToSpeech? = null
        runCatching {
            instance = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    runCatching { instance?.language = Locale.US }
                    ttsReady = true
                }
            }
        }
        instance
    }
    val toneGenerator = remember {
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull()
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { tts?.stop(); tts?.shutdown() }
            runCatching { toneGenerator?.release() }
        }
    }

    fun speakCue(text: String) {
        if (ttsReady && session.config.voiceCoachEnabled) {
            runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "neon_coach_${System.nanoTime()}") }
        }
    }

    fun beep(toneType: Int, durationMs: Int) {
        if (session.config.soundEnabled) {
            runCatching { toneGenerator?.startTone(toneType, durationMs) }
        }
    }

    // Real 1-second training ticker while unpaused in active phases.
    LaunchedEffect(session.phase, session.isPaused) {
        if (!session.isPaused &&
            (session.phase == TrainingPhase.COUNTDOWN ||
                session.phase == TrainingPhase.WORK ||
                session.phase == TrainingPhase.REST)
        ) {
            while (true) {
                delay(1_000L)
                session = SkillTrainingEngine.tickOneSecond(session)
            }
        }
    }

    // Fire audio, voice, and haptic cues whenever a phase transition or alert occurs.
    LaunchedEffect(session.lastCueEvent, session.phase, session.currentSet, session.secondsRemaining) {
        when (session.lastCueEvent) {
            TrainingCueEvent.COUNTDOWN_TICK -> {
                beep(ToneGenerator.TONE_PROP_BEEP, 110)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (session.secondsRemaining in 1..3) {
                    speakCue(session.secondsRemaining.toString())
                }
            }
            TrainingCueEvent.START_WORK -> {
                beep(ToneGenerator.TONE_PROP_BEEP2, 240)
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                speakCue("Set ${session.currentSet}, go! ${session.activeStepText}")
            }
            TrainingCueEvent.TEN_SECONDS_LEFT -> {
                beep(ToneGenerator.TONE_PROP_BEEP, 160)
                speakCue("Ten seconds left. Push through!")
            }
            TrainingCueEvent.START_REST -> {
                beep(ToneGenerator.TONE_PROP_ACK, 220)
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                speakCue("Rest. Log your reps and recover.")
            }
            TrainingCueEvent.SESSION_COMPLETE -> {
                beep(ToneGenerator.TONE_PROP_ACK, 350)
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                speakCue("Session complete! Great work.")
            }
            null -> Unit
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(KingdomColors.BackgroundBrush)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${skill.path.title} • ${session.phase.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = skill.name,
                            style = MaterialTheme.typography.titleLarge,
                            color = KingdomColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { session = SkillTrainingEngine.toggleVoiceCoach(session) },
                            modifier = Modifier.testTag("trainer_voice_toggle")
                        ) {
                            Icon(
                                imageVector = if (session.config.voiceCoachEnabled) {
                                    Icons.Outlined.RecordVoiceOver
                                } else {
                                    Icons.Outlined.VoiceOverOff
                                },
                                contentDescription = if (session.config.voiceCoachEnabled) {
                                    "Mute voice coach"
                                } else {
                                    "Enable voice coach"
                                },
                                tint = if (session.config.voiceCoachEnabled) accent else KingdomColors.TextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(
                            onClick = { session = SkillTrainingEngine.toggleSound(session) },
                            modifier = Modifier.testTag("trainer_sound_toggle")
                        ) {
                            Icon(
                                imageVector = if (session.config.soundEnabled) {
                                    Icons.AutoMirrored.Outlined.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Outlined.VolumeOff
                                },
                                contentDescription = if (session.config.soundEnabled) {
                                    "Mute timer beeps"
                                } else {
                                    "Enable timer beeps"
                                },
                                tint = if (session.config.soundEnabled) KingdomColors.GoldBright else KingdomColors.TextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("trainer_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Close training session",
                                tint = KingdomColors.TextPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                // Body switches cleanly between Setup, Active Guided Trainer, and Complete
                AnimatedContent(
                    targetState = session.phase,
                    label = "trainer_phase",
                    modifier = Modifier.weight(1f)
                ) { phase ->
                    when (phase) {
                        TrainingPhase.SETUP -> TrainerSetupView(
                            state = session,
                            accent = accent,
                            onChangeSets = { sets ->
                                session = SkillTrainingEngine.updateConfig(session) {
                                    it.copy(totalSets = sets)
                                }
                            },
                            onChangePreset = { preset ->
                                session = SkillTrainingEngine.updateConfig(session) {
                                    it.copy(workSeconds = preset.workSeconds, restSeconds = preset.restSeconds)
                                }
                            },
                            onStart = {
                                session = SkillTrainingEngine.start(session)
                                speakCue("Get ready for ${skill.name}")
                            }
                        )
                        TrainingPhase.COUNTDOWN,
                        TrainingPhase.WORK,
                        TrainingPhase.REST -> TrainerActiveView(
                            state = session,
                            accent = accent,
                            onTogglePause = { session = SkillTrainingEngine.togglePause(session) },
                            onSkipPhase = { session = SkillTrainingEngine.skipPhase(session) },
                            onAddRest = { session = SkillTrainingEngine.addRestSeconds(session, 10) },
                            onAddReps = { delta ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                session = SkillTrainingEngine.addReps(session, delta)
                            },
                            onFinishEarly = { session = SkillTrainingEngine.finishEarly(session) },
                            onReset = { session = SkillTrainingEngine.reset(session) }
                        )
                        TrainingPhase.COMPLETE -> TrainerCompleteView(
                            state = session,
                            accent = accent,
                            onSelectEffort = { rating ->
                                session = SkillTrainingEngine.setEffortRating(session, rating)
                            },
                            onTrainAgain = { session = SkillTrainingEngine.reset(session) },
                            onClaim = {
                                onClaimCompleted(skill, session.formatSummary())
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrainerSetupView(
    state: SkillTrainingSessionState,
    accent: Color,
    onChangeSets: (Int) -> Unit,
    onChangePreset: (TrainingPacePreset) -> Unit,
    onStart: () -> Unit
) {
    val totalMinutes = ((state.config.totalSets * state.config.workSeconds) +
        ((state.config.totalSets - 1).coerceAtLeast(0) * state.config.restSeconds)) / 60f

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = KingdomColors.SurfaceElevated,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = state.skill.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KingdomColors.TextPrimary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Timer,
                        contentDescription = null,
                        tint = KingdomColors.GoldBright,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "${"%.1f".format(totalMinutes)} min live session • +${state.skill.xpReward} XP when finished",
                        style = MaterialTheme.typography.labelMedium,
                        color = KingdomColors.GoldBright,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Sets selector
        Text(
            text = "Rounds / Sets",
            style = MaterialTheme.typography.labelLarge,
            color = KingdomColors.TextPrimary,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            listOf(2, 3, 4).forEach { sets ->
                val selected = state.config.totalSets == sets
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) accent.copy(alpha = 0.22f) else KingdomColors.SurfaceElevated,
                    border = BorderStroke(1.dp, if (selected) accent else KingdomColors.Outline),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clickable { onChangeSets(sets) }
                        .testTag("trainer_sets_$sets")
                ) {
                    Text(
                        text = "$sets Sets",
                        textAlign = TextAlign.Center,
                        color = if (selected) KingdomColors.TextPrimary else KingdomColors.TextSecondary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
        }

        // Work/rest pace selector
        Text(
            text = "Interval Pace (Work / Rest)",
            style = MaterialTheme.typography.labelLarge,
            color = KingdomColors.TextPrimary,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TrainingPacePreset.entries.forEach { preset ->
                val selected = state.config.workSeconds == preset.workSeconds &&
                    state.config.restSeconds == preset.restSeconds
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) KingdomColors.GoldContainer else KingdomColors.SurfaceElevated,
                    border = BorderStroke(1.dp, if (selected) KingdomColors.RoyalGold else KingdomColors.Outline),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clickable { onChangePreset(preset) }
                        .testTag("trainer_pace_${preset.name.lowercase()}")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp)
                    ) {
                        Text(
                            text = preset.label,
                            color = if (selected) KingdomColors.GoldBright else KingdomColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            text = "${preset.workSeconds}s / ${preset.restSeconds}s",
                            color = KingdomColors.TextSecondary,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }

        // Drill setup checklist
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = KingdomColors.SurfaceElevated,
            border = BorderStroke(1.dp, KingdomColors.Outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Set up before you press Start",
                    style = MaterialTheme.typography.labelLarge,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                state.skill.steps.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. $step",
                        style = MaterialTheme.typography.bodySmall,
                        color = KingdomColors.TextSecondary
                    )
                }
                Text(
                    text = "Coach cue: ${state.skill.coachingCue}",
                    style = MaterialTheme.typography.bodySmall,
                    color = KingdomColors.GoldBright,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Button(
            onClick = onStart,
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = KingdomColors.Obsidian
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("trainer_start_button")
        ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Start Guided Training",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun TrainerActiveView(
    state: SkillTrainingSessionState,
    accent: Color,
    onTogglePause: () -> Unit,
    onSkipPhase: () -> Unit,
    onAddRest: () -> Unit,
    onAddReps: (Int) -> Unit,
    onFinishEarly: () -> Unit,
    onReset: () -> Unit
) {
    val ringColor = when (state.phase) {
        TrainingPhase.COUNTDOWN -> KingdomColors.RoyalGold
        TrainingPhase.WORK -> accent
        TrainingPhase.REST -> KingdomColors.PitchMint
        else -> accent
    }
    val animatedSweep by animateFloatAsState(
        targetValue = state.phaseProgress,
        animationSpec = tween(durationMillis = 450),
        label = "ring_sweep"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Set progress dots
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (setIdx in 1..state.config.totalSets) {
                val done = setIdx <= state.completedSets
                val active = setIdx == state.currentSet && state.phase == TrainingPhase.WORK
                Box(
                    modifier = Modifier
                        .size(if (active) 14.dp else 10.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                done -> KingdomColors.PitchMint
                                active -> accent
                                else -> KingdomColors.SurfaceHigh
                            }
                        )
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Set ${state.currentSet} of ${state.config.totalSets}",
                style = MaterialTheme.typography.labelLarge,
                color = KingdomColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
        }

        // Countdown ring
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(216.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                val strokeWidth = 14.dp.toPx()
                drawArc(
                    color = KingdomColors.SurfaceHigh,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
                drawArc(
                    color = ringColor.copy(alpha = 0.22f),
                    startAngle = -90f,
                    sweepAngle = 360f * animatedSweep,
                    useCenter = false,
                    style = Stroke(width = strokeWidth + 10.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedSweep,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (state.isPaused) "PAUSED" else state.phase.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = ringColor,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = if (state.phase == TrainingPhase.COUNTDOWN) {
                        state.secondsRemaining.toString()
                    } else {
                        SkillTrainingEngine.formatClock(state.secondsRemaining)
                    },
                    fontSize = if (state.phase == TrainingPhase.COUNTDOWN) 64.sp else 48.sp,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${state.totalReps} total reps",
                    style = MaterialTheme.typography.labelSmall,
                    color = KingdomColors.TextSecondary
                )
            }
        }

        // Live coaching instruction card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = KingdomColors.SurfaceElevated,
            border = BorderStroke(1.dp, ringColor.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (state.phase == TrainingPhase.REST) {
                        "UP NEXT (Set ${state.currentSet + 1})"
                    } else {
                        "DO THIS NOW • STEP ${state.activeStepIndex + 1}/${state.skill.steps.size.coerceAtLeast(1)}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = ringColor,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (state.phase == TrainingPhase.REST) {
                        state.nextStepText ?: state.skill.summary
                    } else {
                        state.activeStepText
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Coach cue: ${state.skill.coachingCue}",
                    style = MaterialTheme.typography.bodySmall,
                    color = KingdomColors.GoldBright
                )
            }
        }

        // Live rep counter
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = KingdomColors.SurfaceElevated,
            border = BorderStroke(1.dp, KingdomColors.Outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "This Set Reps: ${state.currentSetReps}",
                    style = MaterialTheme.typography.labelLarge,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { onAddReps(-1) },
                        border = BorderStroke(1.dp, KingdomColors.Outline),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Icon(Icons.Outlined.Remove, contentDescription = "Remove 1 rep", tint = KingdomColors.TextSecondary)
                    }
                    Button(
                        onClick = { onAddReps(1) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ringColor,
                            contentColor = KingdomColors.Obsidian
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("trainer_add_rep_button")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("1 Rep", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onAddReps(5) },
                        border = BorderStroke(1.dp, ringColor.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("trainer_add_5_reps_button")
                    ) {
                        Text("+5", color = ringColor, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Primary controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onTogglePause,
                colors = ButtonDefaults.buttonColors(
                    containerColor = KingdomColors.SurfaceHigh,
                    contentColor = KingdomColors.TextPrimary
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("trainer_pause_resume_button")
            ) {
                Icon(
                    imageVector = if (state.isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (state.isPaused) "Resume" else "Pause", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onSkipPhase,
                border = BorderStroke(1.dp, ringColor.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("trainer_skip_phase_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.SkipNext,
                    contentDescription = null,
                    tint = ringColor,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (state.phase == TrainingPhase.REST) "Next Set" else "End Set",
                    color = ringColor,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.phase == TrainingPhase.REST) {
                TextButton(onClick = onAddRest) {
                    Text("+10s Rest", color = KingdomColors.PitchMint, fontWeight = FontWeight.SemiBold)
                }
            }
            TextButton(onClick = onReset) {
                Icon(Icons.Outlined.Replay, contentDescription = null, tint = KingdomColors.TextSecondary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Restart", color = KingdomColors.TextSecondary)
            }
            if (state.canFinishEarly) {
                TextButton(
                    onClick = onFinishEarly,
                    modifier = Modifier.testTag("trainer_finish_early_button")
                ) {
                    Text("Finish & Claim", color = KingdomColors.GoldBright, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun TrainerCompleteView(
    state: SkillTrainingSessionState,
    accent: Color,
    onSelectEffort: (Int) -> Unit,
    onTrainAgain: () -> Unit,
    onClaim: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(modifier = Modifier.height(6.dp))
        Surface(
            shape = CircleShape,
            color = KingdomColors.GoldContainer,
            border = BorderStroke(2.dp, KingdomColors.RoyalGold),
            modifier = Modifier.size(88.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.EmojiEvents,
                    contentDescription = "Session complete",
                    tint = KingdomColors.GoldBright,
                    modifier = Modifier.size(46.dp)
                )
            }
        }

        Text(
            text = "Training Complete!",
            style = MaterialTheme.typography.headlineSmall,
            color = KingdomColors.TextPrimary,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Real reps logged. Ready to bank your XP.",
            style = MaterialTheme.typography.bodyMedium,
            color = KingdomColors.TextSecondary,
            textAlign = TextAlign.Center
        )

        // Stats row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TrainerStatTile(
                label = "Time",
                value = SkillTrainingEngine.formatClock(state.elapsedWorkSeconds),
                accent = accent,
                modifier = Modifier.weight(1f)
            )
            TrainerStatTile(
                label = "Sets",
                value = "${state.completedSets}/${state.config.totalSets}",
                accent = KingdomColors.PitchMint,
                modifier = Modifier.weight(1f)
            )
            TrainerStatTile(
                label = "Reps",
                value = state.totalReps.toString(),
                accent = KingdomColors.GoldBright,
                modifier = Modifier.weight(1f)
            )
        }

        // Effort / control rating
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = KingdomColors.SurfaceElevated,
            border = BorderStroke(1.dp, KingdomColors.Outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "How sharp did your touches feel?",
                    style = MaterialTheme.typography.labelLarge,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    (1..5).forEach { score ->
                        val active = score == state.effortRating
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) KingdomColors.RoyalGold else KingdomColors.SurfaceHigh,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clickable { onSelectEffort(score) }
                                .testTag("trainer_effort_$score")
                        ) {
                            Text(
                                text = score.toString(),
                                textAlign = TextAlign.Center,
                                color = if (active) KingdomColors.Obsidian else KingdomColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                }
            }
        }

        Button(
            onClick = onClaim,
            colors = ButtonDefaults.buttonColors(
                containerColor = KingdomColors.RoyalGold,
                contentColor = KingdomColors.Obsidian
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("log_skill_${state.skill.id}")
        ) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Claim +${state.skill.xpReward} XP & Save Session",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }

        OutlinedButton(
            onClick = onTrainAgain,
            border = BorderStroke(1.dp, KingdomColors.Outline),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(Icons.Outlined.Replay, contentDescription = null, tint = KingdomColors.TextSecondary, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Train Another Round", color = KingdomColors.TextPrimary)
        }
    }
}

@Composable
private fun TrainerStatTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = KingdomColors.SurfaceElevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = KingdomColors.TextSecondary
            )
        }
    }
}
