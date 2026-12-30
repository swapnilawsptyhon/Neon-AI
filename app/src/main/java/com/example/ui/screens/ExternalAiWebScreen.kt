package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.ai.ExternalAiHandoff
import com.example.ai.ExternalAiPlatform
import com.example.ui.components.CLAUDE_LOGO_URL
import com.example.ui.components.GEMINI_LOGO_URL
import com.example.ui.components.GPT_ASTRA_LOGO_URL
import com.example.ui.components.META_AI_LOGO_THUMB_URL
import com.example.ui.components.ModelLogoAvatar
import com.example.ui.components.MuseAiLogoBadge
import com.example.ui.components.platformAccent
import com.example.ui.components.PlatformCouncilBadge
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite

data class ExternalAiWebTarget(
    val title: String,
    val url: String,
    val copiedPrompt: String = "",
    val isMetaAi: Boolean = true,
    val platform: ExternalAiPlatform? = null
)

val LocalOpenInAppWeb = compositionLocalOf<((ExternalAiWebTarget) -> Unit)?> { null }

internal val ALLOWED_WEB_HOST_SUFFIXES = listOf(
    "muse.ai",
    "grok.com",
    "x.ai",
    "x.com",
    "twitter.com",
    "claude.ai",
    "anthropic.com",
    "meta.ai",
    "meta.com",
    "facebook.com",
    "fbcdn.net",
    "instagram.com",
    "chatgpt.com",
    "openai.com",
    "oaistatic.com",
    "oaiusercontent.com",
    "gemini.google.com",
    "google.com",
    "gstatic.com",
    "apple.com"
)

internal fun isAllowedInAppUrl(uri: Uri): Boolean {
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    return ALLOWED_WEB_HOST_SUFFIXES.any { suffix ->
        host == suffix || host.endsWith(".$suffix")
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ExternalAiWebScreen(
    target: ExternalAiWebTarget,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var currentUrl by remember(target.url) { mutableStateOf(target.url) }
    var isLoading by remember { mutableStateOf(true) }
    var loadErrorMessage by remember(target.url) { mutableStateOf<String?>(null) }

    val accent = target.platform?.let { platformAccent(it) }
        ?: if (target.isMetaAi) NeonCyan else NeonMint
    val logoUrl = when (target.platform) {
        ExternalAiPlatform.META_AI -> META_AI_LOGO_THUMB_URL
        ExternalAiPlatform.CHATGPT -> GPT_ASTRA_LOGO_URL
        ExternalAiPlatform.GEMINI -> GEMINI_LOGO_URL
        ExternalAiPlatform.CLAUDE -> CLAUDE_LOGO_URL
        else -> if (target.isMetaAi) META_AI_LOGO_THUMB_URL else GPT_ASTRA_LOGO_URL
    }
    val displayHost = remember(currentUrl, target.platform) {
        Uri.parse(currentUrl).host?.removePrefix("www.")
            ?: target.platform?.displayHost
            ?: if (target.isMetaAi) "meta.ai" else "chatgpt.com"
    }

    val handleBack: () -> Unit = {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    BackHandler(onBack = handleBack)

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("external_ai_web_screen")
    ) {
        // Top header bar
        Surface(
            color = CyberSurface,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = handleBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("web_screen_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.web_screen_back),
                        tint = accent
                    )
                }

                if (target.title.contains("muse", ignoreCase = true)) {
                    MuseAiLogoBadge(size = 28.dp)
                } else if (target.platform != null) {
                    PlatformCouncilBadge(platform = target.platform, size = 28.dp)
                } else {
                    ModelLogoAvatar(
                        logoUrl = logoUrl,
                        contentDescription = target.title,
                        accent = accent,
                        width = if (target.isMetaAi) 28.dp else 34.dp,
                        height = 24.dp,
                        shape = RoundedCornerShape(6.dp),
                        contentScale = if (target.isMetaAi) ContentScale.Fit else ContentScale.Crop,
                        lightBackdrop = target.isMetaAi,
                        innerPadding = if (target.isMetaAi) 2.dp else 0.dp
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                ) {
                    Text(
                        text = target.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = StarlightWhite,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (target.platform != null) {
                            "$displayHost • ${target.platform.developer}"
                        } else {
                            "$displayHost • Official web"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = { webViewRef?.reload() },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("web_screen_reload_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.web_screen_reload),
                        tint = StarlightWhite
                    )
                }

                IconButton(
                    onClick = { ExternalAiHandoff.openExternalUrl(context, currentUrl) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("web_screen_open_browser_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = stringResource(R.string.web_screen_open_browser),
                        tint = MistSlate
                    )
                }
            }
        }

        if (isLoading && progress in 0..99) {
            LinearProgressIndicator(
                progress = { (progress / 100f).coerceIn(0.05f, 1f) },
                color = accent,
                trackColor = CyberSurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
            )
        }

        // Optional quick re-copy prompt pill
        if (target.copiedPrompt.isNotBlank()) {
            Surface(
                color = accent.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        ExternalAiHandoff.copyPromptWithToast(
                            context = context,
                            label = "${target.title} Prompt",
                            text = target.copiedPrompt
                        )
                    }
                    .testTag("web_screen_recopy_prompt")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.copy_response),
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.web_screen_copied_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = StarlightWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Embedded WebView
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(ObsidianVoid.toArgb())
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.setSupportMultipleWindows(false)
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW

                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                isLoading = newProgress < 100
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                isLoading = true
                                loadErrorMessage = null
                                if (!url.isNullOrBlank()) currentUrl = url
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isLoading = false
                                if (!url.isNullOrBlank()) currentUrl = url
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    isLoading = false
                                    loadErrorMessage = error?.description?.toString()
                                        ?.takeIf { it.isNotBlank() }
                                        ?: "Unable to load $displayHost right now."
                                }
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?
                            ): Boolean {
                                isLoading = false
                                loadErrorMessage = "Web view reset. Tap Retry or open in your browser."
                                if (view != null && webViewRef === view) {
                                    webViewRef = null
                                }
                                return true
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val uri = request?.url ?: return true
                                return if (isAllowedInAppUrl(uri)) {
                                    false
                                } else {
                                    if (uri.scheme.equals("https", ignoreCase = true)) {
                                        ExternalAiHandoff.openExternalUrl(ctx, uri.toString())
                                    }
                                    true
                                }
                            }
                        }

                        webViewRef = this
                        val initialUri = Uri.parse(target.url)
                        if (isAllowedInAppUrl(initialUri)) {
                            loadUrl(target.url)
                        } else {
                            isLoading = false
                            loadErrorMessage = "Blocked untrusted link. Open only verified HTTPS AI platforms."
                        }
                    }
                },
                update = { wv ->
                    if (wv.url.isNullOrBlank() && isAllowedInAppUrl(Uri.parse(target.url))) {
                        wv.loadUrl(target.url)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            loadErrorMessage?.let { errorText ->
                Surface(
                    color = CyberSurfaceElevated.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                        .fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = errorText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = StarlightWhite
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    loadErrorMessage = null
                                    webViewRef?.loadUrl(currentUrl)
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Retry", color = accent)
                            }
                            TextButton(
                                onClick = { ExternalAiHandoff.openExternalUrl(context, currentUrl) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Open in Browser", color = StarlightWhite)
                            }
                        }
                    }
                }
            }
        }
    }
}
