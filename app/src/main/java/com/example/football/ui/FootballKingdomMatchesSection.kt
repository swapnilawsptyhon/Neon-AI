package com.example.football.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.SportsSoccer
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.football.FootballDataClient
import com.example.football.FootballMatchItem
import com.example.football.FootballMatchesUiState
import com.example.football.LeagueStandingRow

enum class FootballFeedMode(val label: String, val wireStatus: String) {
    FIXTURES("Fixtures", "SCHEDULED"),
    RESULTS("Results", "FINISHED"),
    STANDINGS("Table", "")
}

@Composable
fun KingdomMatchesSection(
    selectedCompetition: String,
    feedMode: FootballFeedMode,
    uiState: FootballMatchesUiState,
    onSelectCompetition: (String) -> Unit,
    onSelectFeedMode: (FootballFeedMode) -> Unit,
    onRefresh: () -> Unit,
    onOpenBackendSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SportsSoccer,
                        contentDescription = null,
                        tint = KingdomColors.PitchMint,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "LIVE FOOTBALL DATA",
                            style = MaterialTheme.typography.titleSmall,
                            color = KingdomColors.GoldBright,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Real fixtures, scores & league tables via football-data.org",
                            style = MaterialTheme.typography.labelSmall,
                            color = KingdomColors.TextSecondary
                        )
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("kingdom_matches_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh football data",
                        tint = KingdomColors.RoyalGold
                    )
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(FootballDataClient.DEFAULT_COMPETITIONS, key = { it.code }) { comp ->
                    val selected = selectedCompetition == comp.code
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (selected) KingdomColors.RoyalGold.copy(alpha = 0.22f) else KingdomColors.SurfaceElevated,
                        border = BorderStroke(1.dp, if (selected) KingdomColors.RoyalGold else KingdomColors.Outline),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { onSelectCompetition(comp.code) }
                            .testTag("kingdom_league_${comp.code.lowercase()}")
                    ) {
                        Text(
                            text = comp.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) KingdomColors.GoldBright else KingdomColors.TextSecondary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FootballFeedMode.entries.forEach { mode ->
                    val selected = feedMode == mode
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) KingdomColors.PitchMint.copy(alpha = 0.18f) else KingdomColors.SurfaceElevated,
                        border = BorderStroke(1.dp, if (selected) KingdomColors.PitchMint else KingdomColors.Outline),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clickable { onSelectFeedMode(mode) }
                            .testTag("kingdom_feed_${mode.name.lowercase()}")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 10.dp)
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) KingdomColors.PitchMint else KingdomColors.TextSecondary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        when (uiState) {
            FootballMatchesUiState.Idle, FootballMatchesUiState.Loading -> {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = KingdomColors.SurfaceElevated,
                        border = BorderStroke(1.dp, KingdomColors.Outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = KingdomColors.RoyalGold,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = "Loading live $selectedCompetition ${feedMode.label.lowercase()}…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = KingdomColors.TextSecondary
                            )
                        }
                    }
                }
            }

            is FootballMatchesUiState.NotConfigured -> {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = KingdomColors.SurfaceElevated,
                        border = BorderStroke(1.dp, KingdomColors.RoyalGold.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudOff,
                                    contentDescription = null,
                                    tint = KingdomColors.RoyalGold
                                )
                                Text(
                                    text = "Live Data Not Connected",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = KingdomColors.GoldBright,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = uiState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = KingdomColors.TextSecondary
                            )
                            Button(
                                onClick = onOpenBackendSettings,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = KingdomColors.RoyalGold,
                                    contentColor = KingdomColors.Obsidian
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("kingdom_matches_connect_backend_button")
                            ) {
                                Text("Connect Backend", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            is FootballMatchesUiState.Error -> {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = KingdomColors.SurfaceElevated,
                        border = BorderStroke(1.dp, KingdomColors.AlertCoral.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = uiState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = KingdomColors.AlertCoral
                            )
                            OutlinedButton(
                                onClick = onRefresh,
                                border = BorderStroke(1.dp, KingdomColors.RoyalGold),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text("Retry", color = KingdomColors.GoldBright)
                            }
                        }
                    }
                }
            }

            is FootballMatchesUiState.LoadedMatches -> {
                val payload = uiState.payload
                if (payload.matches.isEmpty()) {
                    item {
                        Text(
                            text = "No ${feedMode.label.lowercase()} returned for ${payload.competition.name} right now.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = KingdomColors.TextSecondary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    items(payload.matches, key = { "${it.matchId}_${it.utcDate}" }) { match ->
                        MatchRowCard(match = match)
                    }
                }
                item {
                    AttributionFooter(
                        source = payload.source,
                        cached = payload.cached
                    )
                }
            }

            is FootballMatchesUiState.LoadedStandings -> {
                val payload = uiState.payload
                if (payload.table.isEmpty()) {
                    item {
                        Text(
                            text = "No standings table available for ${payload.competition.name}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = KingdomColors.TextSecondary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    item {
                        StandingsHeaderRow()
                    }
                    items(payload.table, key = { "${it.position}_${it.teamId}_${it.teamName}" }) { row ->
                        StandingRowCard(row = row)
                    }
                }
                item {
                    AttributionFooter(
                        source = payload.source,
                        cached = payload.cached
                    )
                }
            }
        }
    }
}

@Composable
private fun MatchRowCard(match: FootballMatchItem) {
    val isLive = match.status == "IN_PLAY" || match.status == "PAUSED" || match.status == "LIVE"
    val isFinished = match.status == "FINISHED"
    val accent = when {
        isLive -> KingdomColors.PitchMint
        isFinished -> KingdomColors.RoyalGold
        else -> KingdomColors.ElectricPurple
    }
    val dateLabel = match.utcDate.take(16).replace("T", " ").ifBlank { "TBD" }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = KingdomColors.SurfaceElevated,
        border = BorderStroke(1.dp, if (isLive) KingdomColors.PitchMint else KingdomColors.Outline),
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
                    text = buildString {
                        match.matchday?.let { append("MD $it • ") }
                        append(dateLabel)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = KingdomColors.TextSecondary
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = accent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = if (isLive) "LIVE" else match.status.replace('_', ' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = match.homeTeam,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                val scoreLabel = if (match.homeScore != null && match.awayScore != null) {
                    "${match.homeScore}  –  ${match.awayScore}"
                } else {
                    "vs"
                }
                Text(
                    text = scoreLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isLive || isFinished) KingdomColors.GoldBright else KingdomColors.TextSecondary,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                Text(
                    text = match.awayTeam,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun StandingsHeaderRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("#", style = MaterialTheme.typography.labelSmall, color = KingdomColors.TextSecondary, modifier = Modifier.width(26.dp))
        Text("Club", style = MaterialTheme.typography.labelSmall, color = KingdomColors.TextSecondary, modifier = Modifier.weight(1f))
        Text("P", style = MaterialTheme.typography.labelSmall, color = KingdomColors.TextSecondary, modifier = Modifier.width(26.dp), textAlign = TextAlign.End)
        Text("GD", style = MaterialTheme.typography.labelSmall, color = KingdomColors.TextSecondary, modifier = Modifier.width(34.dp), textAlign = TextAlign.End)
        Text("PTS", style = MaterialTheme.typography.labelSmall, color = KingdomColors.GoldBright, fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp), textAlign = TextAlign.End)
    }
}

@Composable
private fun StandingRowCard(row: LeagueStandingRow) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = KingdomColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (row.position <= 4) KingdomColors.PitchMint.copy(alpha = 0.45f) else KingdomColors.Outline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = row.position.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (row.position <= 4) KingdomColors.PitchMint else KingdomColors.TextSecondary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(26.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.shortName,
                    style = MaterialTheme.typography.bodySmall,
                    color = KingdomColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${row.won}W ${row.draw}D ${row.lost}L",
                    style = MaterialTheme.typography.labelSmall,
                    color = KingdomColors.TextSecondary
                )
            }
            Text(
                text = row.played.toString(),
                style = MaterialTheme.typography.bodySmall,
                color = KingdomColors.TextSecondary,
                modifier = Modifier.width(26.dp),
                textAlign = TextAlign.End
            )
            val gdText = if (row.goalDifference > 0) "+${row.goalDifference}" else row.goalDifference.toString()
            Text(
                text = gdText,
                style = MaterialTheme.typography.bodySmall,
                color = KingdomColors.TextSecondary,
                modifier = Modifier.width(34.dp),
                textAlign = TextAlign.End
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = row.points.toString(),
                style = MaterialTheme.typography.titleSmall,
                color = KingdomColors.GoldBright,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.width(32.dp),
                textAlign = TextAlign.End
            )
        }
    }
}

@Composable
private fun AttributionFooter(source: String, cached: Boolean) {
    Text(
        text = "Source: $source${if (cached) " • cached" else " • live"} (proxied securely by your Neon backend)",
        style = MaterialTheme.typography.labelSmall,
        color = KingdomColors.TextSecondary,
        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
    )
}
