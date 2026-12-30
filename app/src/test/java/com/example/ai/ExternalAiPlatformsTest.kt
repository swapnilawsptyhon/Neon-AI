package com.example.ai

import android.net.Uri
import com.example.ui.components.CLAUDE_LOGO_URL
import com.example.ui.components.modelLogoUrlFor
import com.example.ui.screens.isAllowedInAppUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExternalAiPlatformsTest {

    @Test
    fun `directory contains exact 5 requested platforms with official https urls`() {
        val all = ExternalAiPlatform.allPlatforms
        assertEquals(5, all.size)

        assertEquals("https://grok.com/", ExternalAiPlatform.GROK.officialUrl)
        assertEquals("xAI", ExternalAiPlatform.GROK.developer)
        assertEquals("https://claude.ai/", ExternalAiPlatform.CLAUDE.officialUrl)
        assertEquals("Anthropic", ExternalAiPlatform.CLAUDE.developer)
        assertEquals("https://chatgpt.com/", ExternalAiPlatform.CHATGPT.officialUrl)
        assertEquals("OpenAI", ExternalAiPlatform.CHATGPT.developer)
        assertEquals("https://www.meta.ai/", ExternalAiPlatform.META_AI.officialUrl)
        assertEquals("Meta", ExternalAiPlatform.META_AI.developer)
        assertEquals("https://gemini.google.com/", ExternalAiPlatform.GEMINI.officialUrl)
        assertEquals("Google", ExternalAiPlatform.GEMINI.developer)

        all.forEach { platform ->
            assertTrue(platform.officialUrl.startsWith("https://"))
            assertTrue(platform.primaryStrengths.isNotBlank())
        }
    }

    @Test
    fun `router suggests matching platform for each strength area`() {
        assertEquals(
            ExternalAiPlatform.GROK,
            ExternalAiRouter.suggestBestPlatform("Check the latest breaking trending news on X today")
        )
        assertEquals(
            ExternalAiPlatform.CLAUDE,
            ExternalAiRouter.suggestBestPlatform("Refactor this Kotlin code architecture and analyze the PDF contract")
        )
        assertEquals(
            ExternalAiPlatform.CHATGPT,
            ExternalAiRouter.suggestBestPlatform("Write a creative story draft and brainstorm blog captions")
        )
        assertEquals(
            ExternalAiPlatform.META_AI,
            ExternalAiRouter.suggestBestPlatform("Suggest an Instagram video reel idea with multimodal visuals")
        )
        assertEquals(
            ExternalAiPlatform.GEMINI,
            ExternalAiRouter.suggestBestPlatform("Create a Deep Research report with sources in Google Docs and Sheets")
        )

        val ordered = ExternalAiRouter.orderedForHelp("Refactor Kotlin code bug")
        assertEquals(5, ordered.size)
        assertEquals(ExternalAiPlatform.CLAUDE, ordered.first())
    }

    @Test
    fun `buildPlatformPrompt tailors prefix and caps oversized input`() {
        assertEquals("", ExternalAiRouter.buildPlatformPrompt(ExternalAiPlatform.GROK, "   "))
        val grokPrompt = ExternalAiRouter.buildPlatformPrompt(ExternalAiPlatform.GROK, "Today's launch news")
        assertTrue(grokPrompt.contains("real-time X", ignoreCase = true))
        assertTrue(grokPrompt.endsWith("Today's launch news"))

        val huge = "a".repeat(5000)
        val built = ExternalAiRouter.buildPlatformPrompt(ExternalAiPlatform.CLAUDE, huge)
        assertTrue(built.length < 2600)
    }

    @Test
    fun `in-app web allowlist permits all 5 official https hosts and rejects unsafe urls`() {
        assertTrue(isAllowedInAppUrl(Uri.parse("https://grok.com/")))
        assertTrue(isAllowedInAppUrl(Uri.parse("https://claude.ai/")))
        assertTrue(isAllowedInAppUrl(Uri.parse("https://chatgpt.com/")))
        assertTrue(isAllowedInAppUrl(Uri.parse("https://www.meta.ai/")))
        assertTrue(isAllowedInAppUrl(Uri.parse("https://gemini.google.com/")))

        assertFalse(isAllowedInAppUrl(Uri.parse("http://grok.com/")))
        assertFalse(isAllowedInAppUrl(Uri.parse("http://claude.ai/")))
        assertFalse(isAllowedInAppUrl(Uri.parse("https://evil.example.com/")))
        assertFalse(isAllowedInAppUrl(Uri.parse("javascript:alert(1)")))
    }

    @Test
    fun `claude logo uses exact requested wikimedia url`() {
        val expected =
            "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/b0/Claude_AI_symbol.svg/960px-Claude_AI_symbol.svg.png?utm_source=commons.wikimedia.org&utm_campaign=index&utm_content=thumbnail"
        assertEquals(expected, CLAUDE_LOGO_URL)
        assertEquals(expected, modelLogoUrlFor("claude-sonnet-4-20250514"))
        assertEquals(expected, modelLogoUrlFor("Claude"))
    }
}
