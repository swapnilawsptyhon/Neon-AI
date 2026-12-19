package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.ChatMessage
import com.example.model.ChatStreamState
import com.example.model.NeonMembershipTier
import com.example.model.NeonPersona
import com.example.model.StarterPrompt
import com.example.ui.components.ModelLogoTrioOverlap
import com.example.ui.components.NeonAccessQuotaBanner
import com.example.ui.components.NeonConnectingCard
import com.example.ui.components.NeonErrorBanner
import com.example.ui.components.NeonMessageBubble
import com.example.ui.components.NeonStreamingBubble
import com.example.ui.components.StudioModelLineupCard
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberSurfaceHigh
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import com.example.ui.theme.Ultraviolet

@Composable
fun ChatStudioScreen(
    messages: List<ChatMessage>,
    streamState: ChatStreamState,
    selectedPersona: NeonPersona,
    starterPrompts: List<StarterPrompt>,
    attachedImageUri: Uri?,
    attachedBitmap: Bitmap?,
    membershipTier: NeonMembershipTier,
    freePromptsUsed: Int,
    onSelectPersona: (NeonPersona) -> Unit,
    onLaunchStarter: (StarterPrompt) -> Unit,
    onAttachImage: (Uri?) -> Unit,
    onClearImage: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onRetry: () -> Unit,
    onCopied: () -> Unit,
    onUpgradeClick: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundExecutionEnabled: Boolean = true,
    onOpenEngine: () -> Unit = {}
) {
    var draftPrompt by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val context = LocalContext.current

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onAttachImage(uri)
        }
    }

    val isBusy = streamState is ChatStreamState.Connecting || streamState is ChatStreamState.Streaming

    LaunchedEffect(messages.size, streamState) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
        ) {
            // Persona quick bar
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(NeonPersona.entries) { persona ->
                    val isSelected = persona == selectedPersona
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectPersona(persona) },
                        label = {
                            Text(
                                text = persona.title,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = CyberSurfaceElevated.copy(alpha = 0.8f),
                            labelColor = MistSlate,
                            selectedContainerColor = NeonCyan.copy(alpha = 0.16f),
                            selectedLabelColor = NeonCyan
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = SubtleOutline,
                            selectedBorderColor = NeonCyan.copy(alpha = 0.7f)
                        ),
                        modifier = Modifier.testTag("persona_chip_${persona.id}")
                    )
                }
            }

            if (messages.isEmpty() && streamState is ChatStreamState.Idle) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (membershipTier == NeonMembershipTier.FREE) {
                        item {
                            NeonAccessQuotaBanner(
                                membershipTier = membershipTier,
                                freePromptsUsed = freePromptsUsed,
                                onUpgradeClick = onUpgradeClick
                            )
                        }
                    }
                    item {
                        NeonHeroBannerCard()
                    }
                    item {
                        StudioModelLineupCard(onModelClick = onOpenEngine)
                    }
                    item {
                        Text(
                            text = "INSTANT LAUNCH PROMPTS",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonCyan,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    itemsIndexed(starterPrompts) { index, starter ->
                        StarterPromptCard(
                            starter = starter,
                            onClick = { onLaunchStarter(starter) },
                            modifier = Modifier.testTag("starter_card_$index")
                        )
                    }
                    item { Spacer(modifier = Modifier.height(8.dp)) }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        NeonMessageBubble(
                            message = msg,
                            onCopied = onCopied
                        )
                    }

                    when (streamState) {
                        is ChatStreamState.Connecting -> {
                            item(key = "connecting_card") {
                                NeonConnectingCard(
                                    targetEngine = streamState.targetEngine,
                                    pipelineStage = streamState.pipelineStage
                                )
                            }
                        }

                        is ChatStreamState.Streaming -> {
                            item(key = "streaming_card") {
                                NeonStreamingBubble(
                                    partialText = streamState.partialText,
                                    activeEngine = streamState.activeEngine,
                                    fallbackTriggered = streamState.fallbackTriggered,
                                    fallbackReason = streamState.fallbackReason
                                )
                            }
                        }

                        is ChatStreamState.Error -> {
                            item(key = "error_banner") {
                                NeonErrorBanner(
                                    message = streamState.message,
                                    canRetry = streamState.canRetry,
                                    onRetry = onRetry
                                )
                            }
                        }

                        ChatStreamState.Idle -> Unit
                    }

                    item { Spacer(modifier = Modifier.height(6.dp)) }
                }
            }

            val freeLimit = membershipTier.freeRequestLimit
            if (freeLimit != null && freePromptsUsed >= freeLimit && (messages.isNotEmpty() || streamState !is ChatStreamState.Idle)) {
                NeonAccessQuotaBanner(
                    membershipTier = membershipTier,
                    freePromptsUsed = freePromptsUsed,
                    onUpgradeClick = onUpgradeClick,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            if (isBusy && backgroundExecutionEnabled) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeonCyan.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.background_safe_banner),
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            // Bottom Composer Dock
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                shape = RoundedCornerShape(24.dp),
                color = CyberSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(
                    width = 1.dp,
                    brush = Brush.horizontalGradient(
                        listOf(
                            NeonCyan.copy(alpha = 0.5f),
                            Ultraviolet.copy(alpha = 0.4f),
                            NeonMagenta.copy(alpha = 0.5f)
                        )
                    )
                )
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    if (attachedImageUri != null || attachedBitmap != null) {
                        Box(
                            modifier = Modifier
                                .padding(start = 8.dp, top = 6.dp, bottom = 6.dp)
                                .size(76.dp)
                        ) {
                            if (attachedBitmap != null) {
                                Image(
                                    bitmap = attachedBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.cd_attached_image),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(14.dp))
                                )
                            } else if (attachedImageUri != null) {
                                AsyncImage(
                                    model = attachedImageUri,
                                    contentDescription = stringResource(R.string.cd_attached_image),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(14.dp))
                                )
                            }
                            IconButton(
                                onClick = onClearImage,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(ObsidianVoid.copy(alpha = 0.8f))
                                    .testTag("remove_image_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cd_remove_image),
                                    tint = StarlightWhite,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("attach_image_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddPhotoAlternate,
                                contentDescription = stringResource(R.string.attach_image),
                                tint = if (isBusy) MistSlate.copy(alpha = 0.4f) else NeonCyan
                            )
                        }

                        TextField(
                            value = draftPrompt,
                            onValueChange = { draftPrompt = it },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.prompt_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MistSlate.copy(alpha = 0.7f)
                                )
                            },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedTextColor = StarlightWhite,
                                unfocusedTextColor = StarlightWhite,
                                cursorColor = NeonCyan
                            ),
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (!isBusy && (draftPrompt.isNotBlank() || attachedBitmap != null)) {
                                        val toSend = draftPrompt
                                        draftPrompt = ""
                                        onSendPrompt(toSend)
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_prompt_input")
                        )

                        val canSend = !isBusy && (draftPrompt.isNotBlank() || attachedBitmap != null)
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(
                                    brush = if (canSend) {
                                        Brush.linearGradient(listOf(NeonCyan, NeonMagenta))
                                    } else {
                                        Brush.linearGradient(listOf(CyberSurfaceHigh, CyberSurfaceHigh))
                                    }
                                )
                                .clickable(enabled = canSend) {
                                    val toSend = draftPrompt
                                    draftPrompt = ""
                                    onSendPrompt(toSend)
                                }
                                .testTag("send_message_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.send_message),
                                tint = if (canSend) ObsidianVoid else MistSlate.copy(alpha = 0.4f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NeonHeroBannerCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = CyberSurface,
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    NeonCyan.copy(alpha = 0.65f),
                    Ultraviolet.copy(alpha = 0.5f),
                    NeonMagenta.copy(alpha = 0.65f)
                )
            )
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(196.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_neon_hero_1797298814272),
                contentDescription = stringResource(R.string.cd_hero_banner),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                ObsidianVoid.copy(alpha = 0.35f),
                                ObsidianVoid.copy(alpha = 0.88f)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = ObsidianVoid.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.6f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = NeonCyan,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = stringResource(R.string.hero_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCyan
                            )
                        }
                    }

                    ModelLogoTrioOverlap(avatarSize = 22.dp, borderWidth = 1.dp)
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.hero_headline),
                        style = MaterialTheme.typography.headlineMedium,
                        color = StarlightWhite
                    )
                    Text(
                        text = stringResource(R.string.hero_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MistSlate
                    )
                }
            }
        }
    }
}

@Composable
private fun StarterPromptCard(
    starter: StarterPrompt,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.86f),
        border = BorderStroke(1.dp, SubtleOutline)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                NeonCyan.copy(alpha = 0.18f),
                                NeonMagenta.copy(alpha = 0.18f)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = NeonCyan,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = starter.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = StarlightWhite,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = starter.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MistSlate
                )
            }
            Text(
                text = starter.persona.title,
                style = MaterialTheme.typography.labelSmall,
                color = NeonMagenta
            )
        }
    }
}
