package com.example.football.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.football.CoachChatMessage
import com.example.football.CoachUiState
import com.example.football.FootballKingdomEngine
import com.example.football.FootballKingdomUiState
import com.example.football.QuizDifficulty
import com.example.football.ProgressionPath

@Composable
fun KingdomQuizSection(
    state: FootballKingdomUiState.Ready,
    onSelectOption: (Int) -> Unit,
    onNext: () -> Unit,
    onStartNewQuiz: (QuizDifficulty) -> Unit,
    modifier: Modifier = Modifier
) {
    val session = state.quizSession
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (session.currentIndex == 0 && session.selectedOptionIndex == null || session.isFinished) {
            item {
                Text("Quiz difficulty", color = KingdomColors.TextPrimary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    QuizDifficulty.entries.forEach { difficulty ->
                        FilterChip(
                            selected = session.difficulty == difficulty,
                            onClick = { onStartNewQuiz(difficulty) },
                            label = { Text(difficulty.label) }
                        )
                    }
                }
            }
        }
        if (session.questions.isEmpty()) {
            item {
                KingdomEmptyState(
                    title = "Quiz not ready",
                    subtitle = "Tap below to generate a 5-question football IQ round."
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { onStartNewQuiz(session.difficulty) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KingdomColors.RoyalGold,
                        contentColor = KingdomColors.Obsidian
                    ),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Start Quiz", fontWeight = FontWeight.Bold)
                }
            }
        } else if (session.isFinished) {
            val total = session.questions.size.coerceAtLeast(1)
            val pct = (session.correctCount * 100) / total
            item {
                KingdomGlowCard(
                    accent = KingdomColors.RoyalGold,
                    secondaryAccent = KingdomColors.PitchMint
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Quiz Complete!",
                            style = MaterialTheme.typography.headlineSmall,
                            color = KingdomColors.GoldBright,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "${session.correctCount} / $total correct ($pct%)",
                            style = MaterialTheme.typography.titleLarge,
                            color = KingdomColors.TextPrimary
                        )
                        Text(
                            text = "+${session.earnedXp} XP added to Football Genius",
                            style = MaterialTheme.typography.labelLarge,
                            color = KingdomColors.PitchMint
                        )
                        Button(
                            onClick = { onStartNewQuiz(session.difficulty) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = KingdomColors.RoyalGold,
                                contentColor = KingdomColors.Obsidian
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("kingdom_quiz_retry")
                        ) {
                            Text("Play Another Round", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
            val question = session.questions[session.currentIndex]
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "QUESTION ${session.currentIndex + 1} OF ${session.questions.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = KingdomColors.GoldBright
                    )
                    Text(
                        text = question.category.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = KingdomColors.ElectricPurple
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (session.currentIndex + 1).toFloat() / session.questions.size.toFloat() },
                    color = KingdomColors.ElectricPurple,
                    trackColor = KingdomColors.SurfaceHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                )
            }
            item {
                KingdomGlowCard(
                    accent = KingdomColors.ElectricPurple,
                    secondaryAccent = KingdomColors.RoyalGold
                ) {
                    Text(
                        text = question.prompt,
                        style = MaterialTheme.typography.titleMedium,
                        color = KingdomColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
            items(question.options.indices.toList(), key = { "${question.id}_$it" }) { idx ->
                val selected = session.selectedOptionIndex
                val isCorrect = idx == question.correctIndex
                val isChosen = idx == selected
                val borderColor = when {
                    selected == null -> KingdomColors.Outline
                    isCorrect -> KingdomColors.PitchMint
                    isChosen -> KingdomColors.AlertCoral
                    else -> KingdomColors.Outline.copy(alpha = 0.4f)
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = when {
                        selected != null && isCorrect -> KingdomColors.PitchMint.copy(alpha = 0.14f)
                        selected != null && isChosen -> KingdomColors.AlertCoral.copy(alpha = 0.14f)
                        else -> KingdomColors.SurfaceElevated
                    },
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = selected == null) { onSelectOption(idx) }
                        .testTag("quiz_option_$idx")
                ) {
                    Text(
                        text = question.options[idx],
                        style = MaterialTheme.typography.bodyMedium,
                        color = KingdomColors.TextPrimary,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
            if (session.selectedOptionIndex != null) {
                item {
                    val wasRight = session.selectedOptionIndex == question.correctIndex
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = KingdomColors.Surface,
                        border = BorderStroke(
                            1.dp,
                            if (wasRight) KingdomColors.PitchMint else KingdomColors.RoyalGold
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (wasRight) "Correct!" else "Good learning moment",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (wasRight) KingdomColors.PitchMint else KingdomColors.GoldBright
                            )
                            Text(
                                text = question.explanation,
                                style = MaterialTheme.typography.bodySmall,
                                color = KingdomColors.TextSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = onNext,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = KingdomColors.RoyalGold,
                            contentColor = KingdomColors.Obsidian
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("quiz_next_button")
                    ) {
                        Text(
                            text = if (session.currentIndex == session.questions.lastIndex) {
                                "Finish & Claim XP"
                            } else {
                                "Next Question"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun KingdomCoachSection(
    messages: List<CoachChatMessage>,
    coachState: CoachUiState,
    onAskCoach: (String) -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
    initialDraft: String? = null,
    onClearHistory: () -> Unit = {}
) {
    var draft by rememberSaveable(initialDraft) { mutableStateOf(initialDraft.orEmpty()) }
    val quickPrompts = listOf(
        "15-min first-touch plan",
        "How to beat a fast defender 1v1",
        "Weak-foot drills for wingers",
        "Explain offside simply"
    )

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            color = KingdomColors.Surface,
            border = BorderStroke(1.dp, KingdomColors.ElectricPurple.copy(alpha = 0.45f)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "AI Football Coach (multi-turn memory) • Text only, no video clip analysis.",
                    style = MaterialTheme.typography.labelSmall,
                    color = KingdomColors.TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onClearHistory,
                    enabled = messages.size > 1 && coachState !is CoachUiState.Thinking,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("kingdom_coach_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Reset coach conversation",
                        tint = if (messages.size > 1 && coachState !is CoachUiState.Thinking) {
                            KingdomColors.GoldBright
                        } else {
                            KingdomColors.TextSecondary.copy(alpha = 0.4f)
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(quickPrompts) { prompt ->
                OutlinedButton(
                    onClick = { onAskCoach(prompt) },
                    enabled = coachState !is CoachUiState.Thinking,
                    border = BorderStroke(1.dp, KingdomColors.RoyalGold.copy(alpha = 0.55f)),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text(prompt, color = KingdomColors.GoldBright, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (msg.isUser) {
                            KingdomColors.GoldContainer
                        } else {
                            KingdomColors.SurfaceElevated
                        },
                        border = BorderStroke(
                            1.dp,
                            if (msg.isUser) KingdomColors.RoyalGold.copy(alpha = 0.6f)
                            else KingdomColors.ElectricPurple.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth(if (msg.isUser) 0.85f else 0.94f)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (!msg.isUser && msg.engineLabel != null) {
                                Text(
                                    text = "AI Coach • ${msg.engineLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = KingdomColors.ElectricPurple
                                )
                            }
                            Text(
                                text = msg.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = KingdomColors.TextPrimary
                            )
                        }
                    }
                }
            }

            if (coachState is CoachUiState.Thinking) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = KingdomColors.SurfaceElevated,
                        border = BorderStroke(1.dp, KingdomColors.ElectricPurple.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = KingdomColors.RoyalGold,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = coachState.partialText.ifBlank { "Coach is building your session plan…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = KingdomColors.TextPrimary
                            )
                        }
                    }
                }
            }

            if (coachState is CoachUiState.Error) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = KingdomColors.AlertCoral.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, KingdomColors.AlertCoral),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = coachState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = KingdomColors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissError) {
                                Text("OK", color = KingdomColors.GoldBright)
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("Ask your AI Football Coach…") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = KingdomColors.RoyalGold,
                    unfocusedBorderColor = KingdomColors.Outline,
                    focusedTextColor = KingdomColors.TextPrimary,
                    unfocusedTextColor = KingdomColors.TextPrimary
                ),
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("kingdom_coach_input")
            )
            val canSend = draft.isNotBlank() && coachState !is CoachUiState.Thinking
            Button(
                onClick = {
                    if (canSend) {
                        val q = draft
                        draft = ""
                        onAskCoach(q)
                    }
                },
                enabled = canSend,
                colors = ButtonDefaults.buttonColors(
                    containerColor = KingdomColors.RoyalGold,
                    contentColor = KingdomColors.Obsidian
                ),
                modifier = Modifier
                    .height(52.dp)
                    .testTag("kingdom_coach_send")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Ask coach"
                )
            }
        }
    }
}

@Composable
fun KingdomBadgesSection(
    state: FootballKingdomUiState.Ready,
    onEquipTitle: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val unlockedCount = state.badges.count { it.isUnlocked }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "UNLOCKABLE TITLES",
                style = MaterialTheme.typography.labelMedium,
                color = KingdomColors.ElectricPurple
            )
        }
        items(state.titles, key = { it.id }) { title ->
            val equipped = state.progress.equippedTitleId == title.id && title.isUnlocked
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (equipped) KingdomColors.GoldContainer else KingdomColors.SurfaceElevated,
                border = BorderStroke(
                    1.dp,
                    when {
                        equipped -> KingdomColors.RoyalGold
                        title.isUnlocked -> KingdomColors.ElectricPurple.copy(alpha = 0.55f)
                        else -> KingdomColors.Outline
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (title.isUnlocked) KingdomColors.TextPrimary else KingdomColors.TextSecondary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = title.requirementLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = KingdomColors.TextSecondary
                        )
                    }
                    when {
                        equipped -> Text(
                            text = "EQUIPPED",
                            style = MaterialTheme.typography.labelSmall,
                            color = KingdomColors.GoldBright,
                            fontWeight = FontWeight.Bold
                        )
                        title.isUnlocked -> TextButton(
                            onClick = { onEquipTitle(title.id) },
                            modifier = Modifier.testTag("equip_title_${title.id}")
                        ) {
                            Text("Equip", color = KingdomColors.ElectricPurple, fontWeight = FontWeight.Bold)
                        }
                        else -> Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "Locked",
                            tint = KingdomColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "ACHIEVEMENT BADGES ($unlockedCount/${state.badges.size})",
                style = MaterialTheme.typography.labelMedium,
                color = KingdomColors.GoldBright
            )
        }
        items(state.badges, key = { it.id }) { badge ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = KingdomColors.SurfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (badge.isUnlocked) KingdomColors.RoyalGold.copy(alpha = 0.65f) else KingdomColors.Outline
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = if (badge.isUnlocked) Icons.Outlined.Verified else Icons.Outlined.Lock,
                        contentDescription = if (badge.isUnlocked) "Unlocked badge" else "Locked badge",
                        tint = if (badge.isUnlocked) KingdomColors.RoyalGold else KingdomColors.TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = badge.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (badge.isUnlocked) KingdomColors.TextPrimary else KingdomColors.TextSecondary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = badge.requirementLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = KingdomColors.TextSecondary
                        )
                    }
                    if (badge.isUnlocked) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = KingdomColors.PitchMint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun KingdomStatsSection(
    state: FootballKingdomUiState.Ready,
    onRequestReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = state.progress
    val quizAccuracy = if (p.totalQuizAnswered > 0) {
        "${(p.totalQuizCorrect * 100) / p.totalQuizAnswered}%"
    } else {
        "—"
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KingdomStatTile(
                    label = "Total XP",
                    value = "${p.totalXp}",
                    accent = KingdomColors.RoyalGold,
                    modifier = Modifier.weight(1f)
                )
                KingdomStatTile(
                    label = "Quiz Acc.",
                    value = quizAccuracy,
                    accent = KingdomColors.ElectricPurple,
                    modifier = Modifier.weight(1f)
                )
                KingdomStatTile(
                    label = "Best Quiz",
                    value = "${p.bestQuizScorePercent}%",
                    accent = KingdomColors.PitchMint,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        item {
            Text(
                text = "PATH BREAKDOWN",
                style = MaterialTheme.typography.labelMedium,
                color = KingdomColors.GoldBright
            )
        }
        items(ProgressionPath.entries, key = { "stat_${it.id}" }) { path ->
            val xp = p.pathXp[path.id] ?: 0
            val lvl = FootballKingdomEngine.pathLevelForXp(xp)
            val accent = KingdomColors.accentForPath(path)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = path.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = KingdomColors.TextPrimary
                    )
                    Text(
                        text = "LVL $lvl • $xp XP",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                }
                LinearProgressIndicator(
                    progress = { FootballKingdomEngine.pathProgressFraction(xp) },
                    color = accent,
                    trackColor = KingdomColors.SurfaceHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ACTIVITY HISTORY (${p.history.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = KingdomColors.ElectricPurple
                )
                IconButton(
                    onClick = onRequestReset,
                    modifier = Modifier.testTag("kingdom_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Reset progress",
                        tint = KingdomColors.AlertCoral
                    )
                }
            }
        }
        if (p.history.isEmpty()) {
            item {
                KingdomEmptyState(
                    title = "No sessions logged yet",
                    subtitle = "Complete a skill drill, daily challenge, or quiz to start your history."
                )
            }
        } else {
            items(p.history, key = { it.id }) { entry ->
                val accent = KingdomColors.accentForPath(entry.path)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = KingdomColors.SurfaceElevated,
                    border = BorderStroke(1.dp, KingdomColors.Outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = KingdomColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${entry.subtitle} • ${entry.timestampLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = KingdomColors.TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "+${entry.xpDelta} XP",
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EditPlayerProfileDialog(
    initialName: String,
    initialPosition: String,
    initialFoot: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var position by rememberSaveable { mutableStateOf(initialPosition) }
    var foot by rememberSaveable { mutableStateOf(initialFoot) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = KingdomColors.SurfaceElevated,
        title = { Text("Player Profile", color = KingdomColors.GoldBright) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Player Name") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = position,
                    onValueChange = { position = it },
                    label = { Text("Position") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = foot,
                    onValueChange = { foot = it },
                    label = { Text("Preferred Foot (Left/Right/Both)") },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, position, foot) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = KingdomColors.RoyalGold,
                    contentColor = KingdomColors.Obsidian
                )
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = KingdomColors.TextSecondary)
            }
        }
    )
}
