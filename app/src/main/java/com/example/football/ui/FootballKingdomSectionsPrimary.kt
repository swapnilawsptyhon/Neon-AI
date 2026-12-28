package com.example.football.ui

import androidx.compose.animation.animateContentSize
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.football.DailyChallenge
import com.example.football.FootballKingdomCatalog
import com.example.football.FootballKingdomEngine
import com.example.football.FootballKingdomUiState
import com.example.football.FootballSkill
import com.example.football.KingdomTab
import com.example.football.ProgressionPath
import com.example.football.SkillTrainingEngine

@Composable
fun KingdomDashboardSection(
    state: FootballKingdomUiState.Ready,
    onNavigateTab: (KingdomTab) -> Unit,
    onOpenPathSkills: (ProgressionPath) -> Unit,
    onEditProfile: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = state.progress
    val summary = state.rankSummary
    val titleLabel = FootballKingdomEngine.equippedTitleLabel(progress)
    val claimedToday = state.dailyChallenges.count {
        FootballKingdomEngine.isChallengeClaimed(progress, it)
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            KingdomGlowCard(
                accent = KingdomColors.RoyalGold,
                secondaryAccent = KingdomColors.ElectricPurple
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        AnimatedXpRing(
                            progress = summary.levelProgressFraction,
                            level = summary.level,
                            rankIcon = summary.currentRank.badgeIcon
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = progress.playerName,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = KingdomColors.TextPrimary,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                IconButton(
                                    onClick = onEditProfile,
                                    modifier = Modifier.testTag("kingdom_edit_profile_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "Edit player profile",
                                        tint = KingdomColors.GoldBright,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = titleLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = KingdomColors.ElectricPurple,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${summary.currentRank.title} • ${progress.preferredPosition} • ${progress.preferredFoot}-foot",
                                style = MaterialTheme.typography.bodySmall,
                                color = KingdomColors.TextSecondary
                            )
                            Text(
                                text = "${progress.totalXp} XP total • ${summary.xpIntoLevel}/${summary.xpPerLevel} to LVL ${summary.level + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = KingdomColors.GoldBright
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val nextLabel = summary.nextRank?.let {
                            "${summary.xpToNextRank} XP to ${it.title}"
                        } ?: "Max Rank Reached"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "RANK LADDER",
                                style = MaterialTheme.typography.labelSmall,
                                color = KingdomColors.GoldBright
                            )
                            Text(
                                text = nextLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = KingdomColors.TextSecondary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { summary.rankProgressFraction },
                            color = KingdomColors.RoyalGold,
                            trackColor = KingdomColors.SurfaceHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(50))
                        )
                        KingdomRankLadder(currentRank = summary.currentRank)
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KingdomStatTile(
                    label = "Streak",
                    value = "${progress.streakDays}d",
                    accent = KingdomColors.GoldBright,
                    modifier = Modifier.weight(1f)
                )
                KingdomStatTile(
                    label = "Sessions",
                    value = "${progress.totalSessionsLogged}",
                    accent = KingdomColors.PitchMint,
                    modifier = Modifier.weight(1f)
                )
                KingdomStatTile(
                    label = "Daily",
                    value = "$claimedToday/${state.dailyChallenges.size}",
                    accent = KingdomColors.ElectricPurple,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { onNavigateTab(KingdomTab.CHALLENGES) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KingdomColors.RoyalGold,
                        contentColor = KingdomColors.Obsidian
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("kingdom_quick_daily")
                ) {
                    Text("Daily Goals", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { onNavigateTab(KingdomTab.COACH) },
                    border = BorderStroke(1.dp, KingdomColors.ElectricPurple),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("kingdom_quick_coach")
                ) {
                    Text("AI Coach", color = KingdomColors.ElectricPurple, fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            Text(
                text = "PROGRESSION PATHS",
                style = MaterialTheme.typography.labelMedium,
                color = KingdomColors.GoldBright
            )
        }

        items(ProgressionPath.entries, key = { it.id }) { path ->
            ProgressionPathCard(
                path = path,
                pathXp = progress.pathXp[path.id] ?: 0,
                onOpenPath = { onOpenPathSkills(path) }
            )
        }
    }
}

@Composable
fun KingdomPathsSection(
    state: FootballKingdomUiState.Ready,
    onOpenPathSkills: (ProgressionPath) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Five Royal Paths",
                    style = MaterialTheme.typography.headlineSmall,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Level up each discipline independently while climbing toward Football King.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KingdomColors.TextSecondary
                )
            }
        }
        items(ProgressionPath.entries, key = { it.id }) { path ->
            ProgressionPathCard(
                path = path,
                pathXp = state.progress.pathXp[path.id] ?: 0,
                onOpenPath = { onOpenPathSkills(path) }
            )
        }
    }
}

@Composable
fun KingdomDailySection(
    state: FootballKingdomUiState.Ready,
    onClaimChallenge: (DailyChallenge) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            KingdomGlowCard(
                accent = KingdomColors.RoyalGold,
                secondaryAccent = KingdomColors.PitchMint
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LocalFireDepartment,
                        contentDescription = null,
                        tint = KingdomColors.RoyalGold,
                        modifier = Modifier.size(28.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Daily Challenges • ${state.todayDateIso}",
                            style = MaterialTheme.typography.titleMedium,
                            color = KingdomColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Current streak: ${state.progress.streakDays} day(s). Complete each drill then claim your XP.",
                            style = MaterialTheme.typography.bodySmall,
                            color = KingdomColors.TextSecondary
                        )
                    }
                }
            }
        }

        if (state.dailyChallenges.isEmpty()) {
            item {
                KingdomEmptyState(
                    title = "No daily challenges loaded",
                    subtitle = "Pull fresh drills by restarting the Football Kingdom screen."
                )
            }
        } else {
            items(state.dailyChallenges, key = { it.id }) { challenge ->
                val claimed = FootballKingdomEngine.isChallengeClaimed(state.progress, challenge)
                val accent = KingdomColors.accentForPath(challenge.path)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = KingdomColors.SurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (claimed) KingdomColors.PitchMint.copy(alpha = 0.6f) else accent.copy(alpha = 0.5f)
                    ),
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
                            Text(
                                text = "${challenge.path.title} • ${challenge.targetLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = accent,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "+${challenge.xpReward} XP",
                                style = MaterialTheme.typography.labelMedium,
                                color = KingdomColors.GoldBright,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = challenge.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = KingdomColors.TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = challenge.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = KingdomColors.TextSecondary
                        )
                        Button(
                            onClick = { onClaimChallenge(challenge) },
                            enabled = !claimed,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (claimed) KingdomColors.SurfaceHigh else KingdomColors.RoyalGold,
                                contentColor = KingdomColors.Obsidian,
                                disabledContainerColor = KingdomColors.PitchMint.copy(alpha = 0.16f),
                                disabledContentColor = KingdomColors.PitchMint
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("claim_daily_${challenge.id}")
                        ) {
                            if (claimed) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Completed Today", fontWeight = FontWeight.Bold)
                            } else {
                                Text("Mark Complete & Claim +${challenge.xpReward} XP", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun KingdomSkillLibrarySection(
    state: FootballKingdomUiState.Ready,
    onFilterChange: (ProgressionPath?) -> Unit,
    onLogSkill: (FootballSkill) -> Unit,
    modifier: Modifier = Modifier,
    onLogSkillWithSummary: ((FootballSkill, String) -> Unit)? = null
) {
    val activeFilter = state.selectedSkillFilter
    var activeTrainingSkill by remember { mutableStateOf<FootballSkill?>(null) }
    val filtered = remember(activeFilter) {
        if (activeFilter == null) {
            FootballKingdomCatalog.skills
        } else {
            FootballKingdomCatalog.skills.filter { it.path == activeFilter }
        }
    }

    activeTrainingSkill?.let { skill ->
        FootballSkillTrainerDialog(
            skill = skill,
            onDismiss = { activeTrainingSkill = null },
            onClaimCompleted = { finishedSkill, summary ->
                activeTrainingSkill = null
                if (onLogSkillWithSummary != null) {
                    onLogSkillWithSummary(finishedSkill, summary)
                } else {
                    onLogSkill(finishedSkill)
                }
            }
        )
    }

    Column(modifier = modifier) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                FilterChip(
                    selected = activeFilter == null,
                    onClick = { onFilterChange(null) },
                    label = { Text("All") },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = KingdomColors.SurfaceElevated,
                        labelColor = KingdomColors.TextSecondary,
                        selectedContainerColor = KingdomColors.RoyalGold.copy(alpha = 0.2f),
                        selectedLabelColor = KingdomColors.GoldBright
                    )
                )
            }
            items(ProgressionPath.entries, key = { it.id }) { path ->
                val accent = KingdomColors.accentForPath(path)
                FilterChip(
                    selected = activeFilter == path,
                    onClick = { onFilterChange(path) },
                    label = { Text(path.shortTitle) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = KingdomColors.SurfaceElevated,
                        labelColor = KingdomColors.TextSecondary,
                        selectedContainerColor = accent.copy(alpha = 0.22f),
                        selectedLabelColor = KingdomColors.TextPrimary
                    )
                )
            }
        }

        if (filtered.isEmpty()) {
            KingdomEmptyState(
                title = "No drills found",
                subtitle = "Choose another progression path filter to view training instructions.",
                modifier = Modifier.padding(16.dp)
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(filtered, key = { it.id }) { skill ->
                    SkillLibraryCard(
                        skill = skill,
                        timesLogged = state.progress.completedSkillCounts[skill.id] ?: 0,
                        onStartTraining = { activeTrainingSkill = skill }
                    )
                }
            }
        }
    }
}

@Composable
private fun SkillLibraryCard(
    skill: FootballSkill,
    timesLogged: Int,
    onStartTraining: () -> Unit
) {
    var expanded by remember(skill.id) { mutableStateOf(false) }
    val accent = KingdomColors.accentForPath(skill.path)
    val defaultPlan = remember(skill.id) { SkillTrainingEngine.defaultConfigFor(skill) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = KingdomColors.SurfaceElevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
    ) {
        Column(
            modifier = Modifier
                .clickable { expanded = !expanded }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${skill.path.title} • ${skill.difficulty.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                    Text(
                        text = skill.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = KingdomColors.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "Collapse instructions" else "Expand instructions",
                    tint = KingdomColors.TextSecondary
                )
            }
            Text(
                text = skill.summary,
                style = MaterialTheme.typography.bodySmall,
                color = KingdomColors.TextSecondary
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Timer,
                        contentDescription = null,
                        tint = KingdomColors.GoldBright,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "${defaultPlan.totalSets}x${defaultPlan.workSeconds}s • ~${skill.durationMinutes} min",
                        style = MaterialTheme.typography.labelSmall,
                        color = KingdomColors.GoldBright
                    )
                }
                Text(
                    text = "+${skill.xpReward} XP",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
                if (timesLogged > 0) {
                    Text(
                        text = "Logged ${timesLogged}x",
                        style = MaterialTheme.typography.labelSmall,
                        color = KingdomColors.PitchMint
                    )
                }
            }
            if (expanded) {
                Spacer(modifier = Modifier.height(2.dp))
                skill.steps.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. $step",
                        style = MaterialTheme.typography.bodySmall,
                        color = KingdomColors.TextPrimary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = KingdomColors.Surface,
                    border = BorderStroke(1.dp, KingdomColors.Outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Coach cue: ${skill.coachingCue}",
                        style = MaterialTheme.typography.bodySmall,
                        color = KingdomColors.GoldBright,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
            Button(
                onClick = onStartTraining,
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = KingdomColors.Obsidian
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("start_training_${skill.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Start Guided Training (+${skill.xpReward} XP)", fontWeight = FontWeight.Bold)
            }
        }
    }
}
