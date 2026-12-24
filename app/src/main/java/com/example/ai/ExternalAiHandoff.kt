package com.example.ai

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.ui.graphics.toArgb
import com.example.ui.screens.ExternalAiWebTarget
import com.example.ui.theme.ObsidianVoid

object ExternalAiHandoff {

    const val MUSE_AI_WEB_URL = "https://muse.ai/"
    const val GROK_WEB_URL = "https://grok.com/"
    const val CLAUDE_WEB_URL = "https://claude.ai/"
    const val META_AI_WEB_URL = "https://www.meta.ai/"
    const val CHATGPT_WEB_URL = "https://chatgpt.com/"
    const val GEMINI_WEB_URL = "https://gemini.google.com/"
    private const val MAX_PREFILL_QUERY_LENGTH = 900

    fun buildMetaResearchPrompt(promptOrAnswer: String): String {
        val trimmed = promptOrAnswer.trim().take(2400)
        return if (trimmed.isEmpty()) {
            ""
        } else {
            "Research this thoroughly and list key verified facts, caveats, and edge cases:\n\n$trimmed"
        }
    }

    fun buildGptAuditPrompt(answerText: String): String {
        val trimmed = answerText.trim().take(2400)
        return if (trimmed.isEmpty()) {
            ""
        } else {
            "Check the following answer for factual errors, bugs, logic flaws, and missing details. Return any fixes clearly:\n\n$trimmed"
        }
    }

    fun prepareMetaAiTarget(context: Context, promptText: String = ""): ExternalAiWebTarget {
        val prepared = buildMetaResearchPrompt(promptText)
        if (prepared.isNotBlank()) {
            copyPromptWithToast(context, label = "Meta AI Research Prompt", text = prepared)
        }
        return ExternalAiWebTarget(
            title = "Meta AI",
            url = META_AI_WEB_URL,
            copiedPrompt = prepared,
            isMetaAi = true
        )
    }

    fun prepareChatGptTarget(context: Context, answerText: String = ""): ExternalAiWebTarget {
        val prepared = buildGptAuditPrompt(answerText)
        if (prepared.isNotBlank()) {
            copyPromptWithToast(context, label = "GPT Error-Check Prompt", text = prepared)
        }
        val targetUrl = if (prepared.length <= MAX_PREFILL_QUERY_LENGTH && prepared.isNotBlank()) {
            "$CHATGPT_WEB_URL?q=${percentEncode(prepared)}"
        } else {
            CHATGPT_WEB_URL
        }
        return ExternalAiWebTarget(
            title = "GPT-6.3 Astra",
            url = targetUrl,
            copiedPrompt = prepared,
            isMetaAi = false
        )
    }

    fun prepareMuseAiTarget(context: Context, promptText: String = ""): ExternalAiWebTarget {
        val prepared = promptText.trim().take(2400)
        if (prepared.isNotBlank()) {
            copyPromptWithToast(context, label = "muse.ai Prompt", text = prepared)
        }
        return ExternalAiWebTarget(
            title = "muse.ai",
            url = MUSE_AI_WEB_URL,
            copiedPrompt = prepared,
            isMetaAi = true
        )
    }

    fun preparePlatformTarget(
        context: Context,
        platform: ExternalAiPlatform,
        promptText: String = ""
    ): ExternalAiWebTarget {
        val prepared = ExternalAiRouter.buildPlatformPrompt(platform, promptText)
        if (prepared.isNotBlank()) {
            copyPromptWithToast(context, label = "${platform.displayName} Helper Prompt", text = prepared)
        }
        val targetUrl = if (
            platform.supportsQueryPrefill &&
            prepared.isNotBlank() &&
            prepared.length <= MAX_PREFILL_QUERY_LENGTH
        ) {
            "${platform.officialUrl}?q=${percentEncode(prepared)}"
        } else {
            platform.officialUrl
        }
        return ExternalAiWebTarget(
            title = platform.displayName,
            url = targetUrl,
            copiedPrompt = prepared,
            isMetaAi = platform == ExternalAiPlatform.META_AI,
            platform = platform
        )
    }

    fun openPlatformInApp(
        context: Context,
        platform: ExternalAiPlatform,
        promptText: String = "",
        webViewFallback: ((ExternalAiWebTarget) -> Unit)? = null
    ) {
        val target = preparePlatformTarget(context, platform, promptText)
        openInCustomTabOrFallback(context, target, webViewFallback)
    }

    fun openMuseAiInApp(
        context: Context,
        promptText: String = "",
        webViewFallback: ((ExternalAiWebTarget) -> Unit)? = null
    ) {
        val target = prepareMuseAiTarget(context, promptText)
        openInCustomTabOrFallback(context, target, webViewFallback)
    }

    fun openMuseAiInWebView(
        context: Context,
        promptText: String = "",
        webViewLauncher: ((ExternalAiWebTarget) -> Unit)?
    ) {
        val target = prepareMuseAiTarget(context, promptText)
        if (webViewLauncher != null) {
            webViewLauncher(target)
        } else {
            openInCustomTabOrFallback(context, target, null)
        }
    }

    fun openMetaAiInApp(
        context: Context,
        promptText: String = "",
        webViewFallback: ((ExternalAiWebTarget) -> Unit)? = null
    ) {
        val target = prepareMetaAiTarget(context, promptText)
        openInCustomTabOrFallback(context, target, webViewFallback)
    }

    fun openChatGptInApp(
        context: Context,
        answerText: String = "",
        webViewFallback: ((ExternalAiWebTarget) -> Unit)? = null
    ) {
        val target = prepareChatGptTarget(context, answerText)
        openInCustomTabOrFallback(context, target, webViewFallback)
    }

    fun openMetaAi(context: Context, promptText: String = ""): Boolean {
        val target = prepareMetaAiTarget(context, promptText)
        return openExternalUrl(context, target.url)
    }

    fun openChatGpt(context: Context, answerText: String = ""): Boolean {
        val target = prepareChatGptTarget(context, answerText)
        return openExternalUrl(context, target.url)
    }

    private fun openInCustomTabOrFallback(
        context: Context,
        target: ExternalAiWebTarget,
        webViewFallback: ((ExternalAiWebTarget) -> Unit)?
    ) {
        val uri = Uri.parse(target.url)
        if (!uri.scheme.equals("https", ignoreCase = true)) return

        val customTabPackage = runCatching {
            CustomTabsClient.getPackageName(context, null)
        }.getOrNull()

        if (!customTabPackage.isNullOrBlank()) {
            val launched = try {
                val colorParams = CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(ObsidianVoid.toArgb())
                    .setSecondaryToolbarColor(ObsidianVoid.toArgb())
                    .setNavigationBarColor(ObsidianVoid.toArgb())
                    .build()
                val customTabsIntent = CustomTabsIntent.Builder()
                    .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
                    .setDefaultColorSchemeParams(colorParams)
                    .setShowTitle(true)
                    .setUrlBarHidingEnabled(false)
                    .setShareState(CustomTabsIntent.SHARE_STATE_ON)
                    .build()
                customTabsIntent.intent.setPackage(customTabPackage)
                if (context !is android.app.Activity) {
                    customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                customTabsIntent.launchUrl(context, uri)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (launched) return
        }

        if (openExternalUrl(context, target.url)) return
        webViewFallback?.invoke(target)
    }

    fun launchTrustedCheckoutUrl(context: Context, url: String): Boolean {
        val safeUrl = com.example.travel.FlightBookingValidator.validateTrustedCheckoutUrl(url)
            ?: return false
        return launchCustomTabOrBrowser(context, safeUrl)
    }

    fun launchCustomTabOrBrowser(context: Context, url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val uri = Uri.parse(url)
        val customTabPackage = runCatching {
            CustomTabsClient.getPackageName(context, null)
        }.getOrNull()
        if (!customTabPackage.isNullOrBlank()) {
            val launched = try {
                val colorParams = CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(ObsidianVoid.toArgb())
                    .setSecondaryToolbarColor(ObsidianVoid.toArgb())
                    .setNavigationBarColor(ObsidianVoid.toArgb())
                    .build()
                val customTabsIntent = CustomTabsIntent.Builder()
                    .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
                    .setDefaultColorSchemeParams(colorParams)
                    .setShowTitle(true)
                    .setUrlBarHidingEnabled(false)
                    .setShareState(CustomTabsIntent.SHARE_STATE_ON)
                    .build()
                customTabsIntent.intent.setPackage(customTabPackage)
                if (context !is android.app.Activity) {
                    customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                customTabsIntent.launchUrl(context, uri)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (launched) return true
        }
        return openExternalUrl(context, url)
    }

    fun copyPromptWithToast(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "Copied prompt — ready to paste", Toast.LENGTH_SHORT).show()
    }

    fun openExternalUrl(context: Context, url: String): Boolean {
        if (!url.startsWith("https://")) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun percentEncode(input: String): String = buildString {
        for (byte in input.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            val isUnreserved = (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (isUnreserved) {
                append(c.toChar())
            } else {
                append('%')
                append(HEX_CHARS[c ushr 4])
                append(HEX_CHARS[c and 0x0F])
            }
        }
    }

    private const val HEX_CHARS = "0123456789ABCDEF"
}
