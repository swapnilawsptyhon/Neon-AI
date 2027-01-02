package com.example.ui.components

import android.content.Context
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import coil.decode.SvgDecoder
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import com.example.R
import com.example.ai.ExternalAiHandoff
import com.example.ai.ExternalAiPlatform
import com.example.ai.ExternalAiRouter
import com.example.ai.PRIMARY_MODEL_NAME
import com.example.ai.RESEARCH_PRIMARY_MODEL_ID
import com.example.model.EngineUsed
import com.example.net.BackendAiRouterStatus
import com.example.ui.screens.LocalOpenInAppWeb
import com.example.ui.screens.LocalOpenMuseHub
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

private const val TAG = "StudioModelLogos"

// Primary PNG thumbnail rendered by Wikimedia (avoids androidsvg SVG2 incompatibilities),
// followed by clean raw SVG URL and the exact prompt URL.
const val META_AI_LOGO_THUMB_URL =
    "https://upload.wikimedia.org/wikipedia/commons/thumb/2/2f/Meta_AI_Logo_%282026%29.svg/330px-Meta_AI_Logo_%282026%29.svg.png"
const val META_AI_LOGO_CLEAN_SVG_URL =
    "https://upload.wikimedia.org/wikipedia/commons/2/2f/Meta_AI_Logo_%282026%29.svg"
const val META_AI_LOGO_URL =
    "https://upload.wikimedia.org/wikipedia/commons/2/2f/Meta_AI_Logo_%282026%29.svg?utm_source=commons.wikimedia.org&utm_campaign=index&utm_content=original"
const val GPT_ASTRA_LOGO_URL =
    "https://learn.chatgpt.com/og/docs/whats-new/gpt-63-astra.png"
const val GEMINI_LOGO_URL =
    "https://encrypted-tbn0.gstatic.com/images?q=tbn:ANd9GcTMg-lOp34yfGtW37bLceEQk4_DridquqpLuJ60f_yKcA&s=10"
const val GEMINI_HYDROGEN_LOGO_URL =
    "https://antigravity.google/assets/image/blog/4-Hydrogen---Wide.png"
const val CLAUDE_LOGO_URL =
    "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/b0/Claude_AI_symbol.svg/960px-Claude_AI_symbol.svg.png?utm_source=commons.wikimedia.org&utm_campaign=index&utm_content=thumbnail"
const val MUSE_AI_LOGO_URL =
    "https://encrypted-tbn0.gstatic.com/images?q=tbn:ANd9GcQM35Zse5HzJX-DcNmVxBI343kDAz3ZjXZnr1NSeIOlwD8XtJqmDPtqd6g&s=10"

@Composable
fun MuseAiLogoBadge(
    size: Dp,
    modifier: Modifier = Modifier,
    contentDescription: String = "muse.ai logo"
) {
    val context = LocalContext.current
    val request = remember(context) {
        ImageRequest.Builder(context)
            .data(MUSE_AI_LOGO_URL)
            .setHeader("User-Agent", LOGO_USER_AGENT)
            .size(Size(320, 320))
            .allowHardware(false)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(true)
            .build()
    }
    SubcomposeAsyncImage(
        model = request,
        imageLoader = getStudioLogoImageLoader(context),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(1.dp, NeonMagenta.copy(alpha = 0.55f), CircleShape),
        loading = {
            Image(
                painter = painterResource(id = R.drawable.ic_muse_ai_logo),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        },
        error = {
            Image(
                painter = painterResource(id = R.drawable.ic_muse_ai_logo),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    )
}

private val META_AI_CANDIDATE_URLS = listOf(
    META_AI_LOGO_THUMB_URL,
    META_AI_LOGO_CLEAN_SVG_URL,
    META_AI_LOGO_URL
)

private const val LOGO_USER_AGENT =
    "NeonAIStudio/1.0 (https://github.com/swapnilawsptyhon/Neon-AI; Android)"

@Volatile
private var cachedSvgImageLoader: ImageLoader? = null

fun getStudioLogoImageLoader(context: Context): ImageLoader {
    return cachedSvgImageLoader ?: synchronized(Unit) {
        cachedSvgImageLoader ?: ImageLoader.Builder(context.applicationContext)
            .components {
                add(SvgDecoder.Factory())
            }
            .allowHardware(false)
            .crossfade(true)
            .build()
            .also { cachedSvgImageLoader = it }
    }
}

data class StudioAiModelSpec(
    val id: String,
    val displayName: String,
    val roleLabel: String,
    val logoUrl: String,
    val accent: Color,
    val contentDescriptionRes: Int,
    val isWide: Boolean,
    val lightBackdrop: Boolean
)

val studioAiModels: List<StudioAiModelSpec> = listOf(
    StudioAiModelSpec(
        id = "meta-ai",
        displayName = "Meta AI",
        roleLabel = "Free web ($0)",
        logoUrl = META_AI_LOGO_THUMB_URL,
        accent = NeonCyan,
        contentDescriptionRes = R.string.cd_model_logo_meta,
        isWide = true,
        lightBackdrop = true
    ),
    StudioAiModelSpec(
        id = "gpt-6.3-astra",
        displayName = "GPT-6.3 Astra",
        roleLabel = "Free web ($0)",
        logoUrl = GPT_ASTRA_LOGO_URL,
        accent = NeonMint,
        contentDescriptionRes = R.string.cd_model_logo_gpt,
        isWide = true,
        lightBackdrop = false
    ),
    StudioAiModelSpec(
        id = PRIMARY_MODEL_NAME,
        displayName = "Gemini",
        roleLabel = "Live • Paraphrase",
        logoUrl = GEMINI_LOGO_URL,
        accent = NeonMagenta,
        contentDescriptionRes = R.string.cd_model_logo_gemini,
        isWide = false,
        lightBackdrop = false
    ),
    StudioAiModelSpec(
        id = RESEARCH_PRIMARY_MODEL_ID,
        displayName = "G4 Hydrogen",
        roleLabel = "Live • Research/Audit",
        logoUrl = GEMINI_HYDROGEN_LOGO_URL,
        accent = Ultraviolet,
        contentDescriptionRes = R.string.cd_model_logo_hydrogen,
        isWide = true,
        lightBackdrop = false
    )
)

fun isMetaAiLogoUrl(url: String): Boolean =
    url.contains("Meta_AI_Logo", ignoreCase = true)

fun modelLogoUrlFor(modelId: String): String = when {
    modelId.contains("claude", ignoreCase = true) || modelId.contains("anthropic", ignoreCase = true) -> CLAUDE_LOGO_URL
    modelId.contains("meta", ignoreCase = true) || modelId.contains("muse-spark", ignoreCase = true) ||
        modelId.contains("muse-wonder", ignoreCase = true) || modelId.contains("muse-ember", ignoreCase = true) -> META_AI_LOGO_THUMB_URL
    modelId.contains("gpt", ignoreCase = true) || modelId.contains("openai", ignoreCase = true) ||
        modelId.contains("astra", ignoreCase = true) -> GPT_ASTRA_LOGO_URL
    modelId.contains("hydrogen", ignoreCase = true) -> GEMINI_HYDROGEN_LOGO_URL
    modelId.contains("banana", ignoreCase = true) -> GEMINI_LOGO_URL
    modelId.contains("neon", ignoreCase = true) || modelId.contains("flash", ignoreCase = true) ||
        modelId.contains("gemini", ignoreCase = true) -> GEMINI_LOGO_URL
    else -> GEMINI_HYDROGEN_LOGO_URL
}

fun modelLogoUrlFor(engineUsed: EngineUsed): String = modelLogoUrlFor(engineUsed.modelId)

fun modelAccentFor(modelId: String): Color = when {
    modelId.contains("claude", ignoreCase = true) || modelId.contains("anthropic", ignoreCase = true) -> NeonAmber
    modelId.contains("meta", ignoreCase = true) || modelId.contains("muse-spark", ignoreCase = true) -> NeonCyan
    modelId.contains("gpt", ignoreCase = true) || modelId.contains("openai", ignoreCase = true) ||
        modelId.contains("astra", ignoreCase = true) -> NeonMint
    modelId.contains("grok", ignoreCase = true) || modelId.contains("xai", ignoreCase = true) -> StarlightWhite
    modelId.contains("groq", ignoreCase = true) || modelId.contains("llama", ignoreCase = true) -> NeonCyan
    modelId.contains("banana-3", ignoreCase = true) -> NeonAmber
    modelId.contains("banana", ignoreCase = true) -> NeonMint
    modelId.contains("hydrogen", ignoreCase = true) -> Ultraviolet
    modelId.contains("neon", ignoreCase = true) -> NeonMagenta
    else -> NeonCyan
}

@Composable
private fun rememberLogoRequest(url: String): ImageRequest {
    val context = LocalContext.current
    return remember(url, context) {
        ImageRequest.Builder(context)
            .data(url)
            .size(Size(320, 320))
            .allowHardware(false)
            .addHeader("User-Agent", LOGO_USER_AGENT)
            .addHeader("Accept", "image/png,image/svg+xml,image/*,*/*;q=0.8")
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(true)
            .listener(
                onError = { _, result ->
                    Log.w(TAG, "Logo load failed for $url: ${result.throwable.message}")
                }
            )
            .build()
    }
}

@Composable
fun ModelLogoAvatar(
    logoUrl: String,
    contentDescription: String?,
    accent: Color,
    modifier: Modifier = Modifier,
    width: Dp = 28.dp,
    height: Dp = 28.dp,
    shape: Shape = RoundedCornerShape(8.dp),
    borderWidth: Dp = 1.dp,
    contentScale: ContentScale = ContentScale.Fit,
    lightBackdrop: Boolean = false,
    innerPadding: Dp = 0.dp
) {
    val isMeta = isMetaAiLogoUrl(logoUrl)
    val candidates = remember(logoUrl) {
        if (isMeta) META_AI_CANDIDATE_URLS else listOf(logoUrl)
    }
    var candidateIndex by remember(logoUrl) { mutableIntStateOf(0) }
    val allFailed = candidateIndex >= candidates.size

    val context = LocalContext.current
    val imageLoader = remember(context) { getStudioLogoImageLoader(context) }

    // Keep white backdrop only for a live Wikimedia image; use dark obsidian for vector ring fallback
    val useLightBackdrop = lightBackdrop && !(isMeta && allFailed)
    val backdrop = if (useLightBackdrop) StarlightWhite.copy(alpha = 0.96f) else ObsidianVoid

    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .clip(shape)
            .background(backdrop)
            .border(
                width = borderWidth,
                brush = Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.85f), accent.copy(alpha = 0.35f))
                ),
                shape = shape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (allFailed) {
            if (isMeta) {
                Image(
                    painter = painterResource(id = R.drawable.ic_meta_ai_logo),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = contentDescription,
                    tint = accent,
                    modifier = Modifier.size((height * 0.52f).coerceAtLeast(10.dp))
                )
            }
        } else {
            val activeUrl = candidates[candidateIndex]
            val request = rememberLogoRequest(activeUrl)
            SubcomposeAsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = contentDescription,
                contentScale = contentScale,
                loading = {
                    if (isMeta) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_meta_ai_logo),
                            contentDescription = contentDescription,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.45f))
                        )
                    }
                },
                onError = {
                    if (candidateIndex < candidates.size) {
                        candidateIndex += 1
                    }
                },
                error = {
                    if (isMeta) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_meta_ai_logo),
                            contentDescription = contentDescription,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = contentDescription,
                            tint = accent,
                            modifier = Modifier.size((height * 0.52f).coerceAtLeast(10.dp))
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        }
    }
}

@Composable
fun ModelLogoTrioOverlap(
    modelUrls: List<String> = listOf(
        META_AI_LOGO_THUMB_URL,
        GPT_ASTRA_LOGO_URL,
        GEMINI_LOGO_URL,
        GEMINI_HYDROGEN_LOGO_URL
    ),
    avatarSize: Dp = 22.dp,
    borderWidth: Dp = 1.dp,
    modifier: Modifier = Modifier
) {
    val overlapStep = avatarSize * 0.7f
    val totalWidth = if (modelUrls.isEmpty()) 0.dp else avatarSize + overlapStep * (modelUrls.size - 1)
    Box(
        modifier = modifier
            .width(totalWidth)
            .height(avatarSize)
    ) {
        modelUrls.forEachIndexed { index, url ->
            val isMeta = isMetaAiLogoUrl(url)
            val accent = when {
                isMeta -> NeonCyan
                url == GPT_ASTRA_LOGO_URL -> NeonMint
                url == GEMINI_LOGO_URL -> NeonMagenta
                else -> Ultraviolet
            }
            ModelLogoAvatar(
                logoUrl = url,
                contentDescription = if (isMeta) stringResource(R.string.cd_model_logo_meta) else null,
                accent = accent,
                width = avatarSize,
                height = avatarSize,
                shape = CircleShape,
                borderWidth = borderWidth,
                contentScale = if (isMeta) ContentScale.Fit else ContentScale.Crop,
                lightBackdrop = isMeta,
                innerPadding = if (isMeta) 2.dp else 0.dp,
                modifier = Modifier.offset(x = overlapStep * index)
            )
        }
    }
}

@Composable
fun ModelLogoPairBadge(
    primaryModelId: String,
    fallbackModelId: String?,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val primaryUrl = modelLogoUrlFor(primaryModelId)
    val isPrimaryMeta = isMetaAiLogoUrl(primaryUrl)
    val isPrimaryWide = primaryUrl == GEMINI_HYDROGEN_LOGO_URL || primaryUrl == GPT_ASTRA_LOGO_URL || isPrimaryMeta

    if (fallbackModelId.isNullOrBlank() || fallbackModelId == primaryModelId) {
        ModelLogoAvatar(
            logoUrl = primaryUrl,
            contentDescription = primaryModelId,
            accent = accent,
            width = if (isPrimaryWide) 46.dp else 34.dp,
            height = 28.dp,
            shape = RoundedCornerShape(9.dp),
            contentScale = if (isPrimaryMeta) ContentScale.Fit else if (isPrimaryWide) ContentScale.Crop else ContentScale.Fit,
            lightBackdrop = isPrimaryMeta,
            innerPadding = if (isPrimaryMeta) 2.dp else 0.dp
        )
    } else {
        val fallbackUrl = modelLogoUrlFor(fallbackModelId)
        val isFallbackMeta = isMetaAiLogoUrl(fallbackUrl)
        Box(
            modifier = modifier
                .width(50.dp)
                .height(34.dp)
        ) {
            ModelLogoAvatar(
                logoUrl = primaryUrl,
                contentDescription = primaryModelId,
                accent = modelAccentFor(primaryModelId),
                width = if (isPrimaryWide) 40.dp else 30.dp,
                height = 26.dp,
                shape = RoundedCornerShape(8.dp),
                contentScale = if (isPrimaryMeta) ContentScale.Fit else if (isPrimaryWide) ContentScale.Crop else ContentScale.Fit,
                lightBackdrop = isPrimaryMeta,
                innerPadding = if (isPrimaryMeta) 2.dp else 0.dp,
                modifier = Modifier.align(Alignment.TopStart)
            )
            ModelLogoAvatar(
                logoUrl = fallbackUrl,
                contentDescription = fallbackModelId,
                accent = modelAccentFor(fallbackModelId),
                width = 18.dp,
                height = 18.dp,
                shape = CircleShape,
                borderWidth = 1.dp,
                contentScale = if (isFallbackMeta) ContentScale.Fit else ContentScale.Crop,
                lightBackdrop = isFallbackMeta,
                innerPadding = if (isFallbackMeta) 2.dp else 0.dp,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }
}

fun platformAccent(platform: ExternalAiPlatform): Color = when (platform) {
    ExternalAiPlatform.GROK -> StarlightWhite
    ExternalAiPlatform.CLAUDE -> NeonAmber
    ExternalAiPlatform.CHATGPT -> NeonMint
    ExternalAiPlatform.META_AI -> NeonCyan
    ExternalAiPlatform.GEMINI -> NeonMagenta
}

@Composable
fun PlatformCouncilBadge(
    platform: ExternalAiPlatform,
    size: Dp = 28.dp,
    modifier: Modifier = Modifier
) {
    val accent = platformAccent(platform)
    when (platform) {
        ExternalAiPlatform.META_AI -> ModelLogoAvatar(
            logoUrl = META_AI_LOGO_THUMB_URL,
            contentDescription = stringResource(R.string.cd_model_logo_meta),
            accent = accent,
            width = size,
            height = size,
            shape = CircleShape,
            borderWidth = 1.dp,
            contentScale = ContentScale.Fit,
            lightBackdrop = true,
            innerPadding = 2.dp,
            modifier = modifier
        )
        ExternalAiPlatform.CHATGPT -> ModelLogoAvatar(
            logoUrl = GPT_ASTRA_LOGO_URL,
            contentDescription = stringResource(R.string.cd_model_logo_gpt),
            accent = accent,
            width = size,
            height = size,
            shape = RoundedCornerShape(8.dp),
            borderWidth = 1.dp,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
        ExternalAiPlatform.GEMINI -> ModelLogoAvatar(
            logoUrl = GEMINI_LOGO_URL,
            contentDescription = stringResource(R.string.cd_model_logo_gemini),
            accent = accent,
            width = size,
            height = size,
            shape = CircleShape,
            borderWidth = 1.dp,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
        ExternalAiPlatform.GROK -> Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(ObsidianVoid)
                .border(1.dp, accent.copy(alpha = 0.75f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.TravelExplore,
                contentDescription = stringResource(R.string.cd_model_logo_grok),
                tint = accent,
                modifier = Modifier.size((size * 0.56f).coerceAtLeast(10.dp))
            )
        }
        ExternalAiPlatform.CLAUDE -> ModelLogoAvatar(
            logoUrl = CLAUDE_LOGO_URL,
            contentDescription = stringResource(R.string.cd_model_logo_claude),
            accent = accent,
            width = size,
            height = size,
            shape = RoundedCornerShape(8.dp),
            borderWidth = 1.dp,
            contentScale = ContentScale.Fit,
            lightBackdrop = true,
            innerPadding = 2.dp,
            modifier = modifier
        )
    }
}

@Composable
fun StudioModelLineupCard(
    onModelClick: (() -> Unit)? = null,
    aiRouterStatus: BackendAiRouterStatus? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.9f),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(
                listOf(
                    NeonCyan.copy(alpha = 0.5f),
                    Ultraviolet.copy(alpha = 0.4f),
                    NeonMagenta.copy(alpha = 0.5f)
                )
            )
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("studio_models_lineup_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.studio_models_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonCyan
                )
                val badgeText = if (aiRouterStatus != null) {
                    "${aiRouterStatus.configuredCount}/${aiRouterStatus.totalProviders} LIVE + WEB"
                } else {
                    stringResource(R.string.studio_models_badge)
                }
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if ((aiRouterStatus?.configuredCount ?: 0) > 0) NeonMint else NeonAmber
                )
            }

            val context = LocalContext.current
            val openInAppWeb = LocalOpenInAppWeb.current

            // Official web handoff cards with live status when backend reports configured keys
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                ExternalAiPlatform.allPlatforms.forEach { platform ->
                    val accent = platformAccent(platform)
                    val routerKey = if (platform == ExternalAiPlatform.CHATGPT) "openai" else platform.id
                    val serverProvider = aiRouterStatus?.providers?.firstOrNull { it.id == routerKey }
                    val isLiveReady = serverProvider != null && serverProvider.configured && serverProvider.enabled
                    Surface(
                        shape = RoundedCornerShape(13.dp),
                        color = CyberSurface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable {
                                ExternalAiHandoff.openPlatformInApp(
                                    context = context,
                                    platform = platform,
                                    webViewFallback = openInAppWeb
                                )
                            }
                            .testTag("model_logo_card_${platform.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PlatformCouncilBadge(platform = platform, size = 32.dp)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = platform.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = StarlightWhite,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${platform.developer} • ${platform.displayHost}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accent.copy(alpha = 0.9f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = platform.primaryStrengths,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MistSlate,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = (if (isLiveReady) NeonMint else MistSlate).copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, (if (isLiveReady) NeonMint else MistSlate).copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = if (isLiveReady) "LIVE" else "WEB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isLiveReady) NeonMint else MistSlate,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = "Open ${platform.displayName}",
                                tint = accent.copy(alpha = 0.8f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // In-app engine & server router status link
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CyberSurface.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, SubtleOutline),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(enabled = onModelClick != null) { onModelClick?.invoke() }
                    .testTag("studio_live_pipeline_pill")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        ModelLogoTrioOverlap(
                            modelUrls = listOf(GEMINI_LOGO_URL, GEMINI_HYDROGEN_LOGO_URL),
                            avatarSize = 20.dp
                        )
                        val engineSummary = if (aiRouterStatus != null && aiRouterStatus.configuredCount > 0) {
                            "Server AI: ${aiRouterStatus.configuredCount}/${aiRouterStatus.totalProviders} configured + Gemini local"
                        } else {
                            "In-app engine: Gemini 4 Neon + Hydrogen backup"
                        }
                        Text(
                            text = engineSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonMint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "ENGINE",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                }
            }

            val openMuseHub = LocalOpenMuseHub.current
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CyberSurface.copy(alpha = 0.94f),
                border = BorderStroke(
                    width = 1.dp,
                    brush = Brush.horizontalGradient(
                        listOf(NeonCyan.copy(alpha = 0.65f), NeonMagenta.copy(alpha = 0.65f))
                    )
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable {
                        if (openMuseHub != null) {
                            openMuseHub()
                        } else {
                            ExternalAiHandoff.openMuseAiInApp(context, webViewFallback = openInAppWeb)
                        }
                    }
                    .testTag("open_muse_hub_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MuseAiLogoBadge(size = 34.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "muse.ai • Agent Hub",
                            style = MaterialTheme.typography.titleSmall,
                            color = StarlightWhite,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Ideas • Side Chats • Routines • Library • Sentinel • Voice",
                            style = MaterialTheme.typography.labelSmall,
                            color = MistSlate,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = NeonMagenta.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, NeonMagenta.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = "OPEN",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonMagenta,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.handoff_helper_note),
                style = MaterialTheme.typography.labelSmall,
                color = MistSlate
            )
        }
    }
}

@Composable
fun ExternalAiHandoffRow(
    text: String,
    modifier: Modifier = Modifier,
    labelPrefix: String? = null
) {
    val context = LocalContext.current
    val openInAppWeb = LocalOpenInAppWeb.current
    val ordered = remember(text) { ExternalAiRouter.orderedForHelp(text) }
    val bestPlatform = ordered.firstOrNull()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (!labelPrefix.isNullOrBlank()) {
            Text(
                text = labelPrefix,
                style = MaterialTheme.typography.labelSmall,
                color = MistSlate
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(ordered, key = { it.id }) { platform ->
                val accent = platformAccent(platform)
                val isRecommended = text.isNotBlank() && platform == bestPlatform
                Surface(
                    shape = RoundedCornerShape(50),
                    color = accent.copy(alpha = if (isRecommended) 0.16f else 0.08f),
                    border = BorderStroke(
                        1.dp,
                        accent.copy(alpha = if (isRecommended) 0.78f else 0.38f)
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            ExternalAiHandoff.openPlatformInApp(
                                context = context,
                                platform = platform,
                                promptText = text,
                                webViewFallback = openInAppWeb
                            )
                        }
                        .testTag(platform.testTag)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PlatformCouncilBadge(platform = platform, size = 18.dp)
                        Text(
                            text = if (isRecommended) "★ ${platform.displayName}" else platform.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = if (isRecommended) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
