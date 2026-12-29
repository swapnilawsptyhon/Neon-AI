package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.ai.NeonAiEngine
import com.example.ui.NeonViewModel
import com.example.ui.screens.CardsWalletScreen
import com.example.ui.theme.NeonAiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Neon AI", context.getString(R.string.app_name))
        assertEquals("Neon Shop", context.getString(R.string.tab_shop))
        assertEquals("Cards", context.getString(R.string.tab_cards))
    }

    @Test
    fun `cards wallet starts empty with no examples and validates new card`() {
        val vm = NeonViewModel(engine = NeonAiEngine(logWarn = { _, _ -> }))
        var feedback = ""

        composeTestRule.setContent {
            val savedCards by vm.savedCards.collectAsStateWithLifecycle()
            val selectedCardId by vm.selectedCardId.collectAsStateWithLifecycle()
            NeonAiTheme {
                CardsWalletScreen(
                    savedCards = savedCards,
                    selectedCardId = selectedCardId,
                    onValidateAndAddCard = { name, number, expiry, cvc ->
                        vm.validateAndAddCard(name, number, expiry, cvc).isValid
                    },
                    onSelectCard = vm::selectSavedCard,
                    onRemoveCard = vm::removeSavedCard,
                    onCardAddedFeedback = { feedback = it }
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(0, vm.savedCards.value.size)

        composeTestRule.onNodeWithTag("cards_wallet_list")
            .performScrollToNode(hasTestTag("wallet_cardholder_input"))
        composeTestRule.onNodeWithTag("wallet_cardholder_input").performTextInput("Nova Sterling")
        composeTestRule.onNodeWithTag("wallet_card_number_input").performTextInput("4111111111111112")
        composeTestRule.onNodeWithTag("wallet_expiry_input").performTextInput("1229")
        composeTestRule.onNodeWithTag("wallet_cvc_input").performTextInput("742")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("cards_wallet_list")
            .performScrollToNode(hasTestTag("wallet_add_card_button"))
        composeTestRule.onNodeWithTag("wallet_add_card_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, vm.savedCards.value.size)
        assertTrue(feedback.contains("Visa"))

        composeTestRule.onNodeWithTag("cards_wallet_list")
            .performScrollToNode(hasText("ADDED CARDS (1)"))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("ADDED CARDS (1)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cards_wallet_list")
            .performScrollToNode(hasText("Visa •••• 1112"))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Visa •••• 1112").assertIsDisplayed()
    }
}
