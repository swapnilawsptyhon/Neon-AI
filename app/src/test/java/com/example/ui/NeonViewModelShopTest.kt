package com.example.ui

import com.example.ai.NeonAiEngine
import com.example.commerce.CardNetwork
import com.example.model.ChatStreamState
import com.example.model.LabUiState
import com.example.model.NeonMembershipTier
import com.example.model.NeonShopCategory
import com.example.model.NeonShopperState
import com.example.model.StudioTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeonViewModelShopTest {

    private fun createViewModel(): NeonViewModel = NeonViewModel(
        engine = NeonAiEngine(logWarn = { _, _ -> })
    )

    @Test
    fun `catalog has zero physical items and includes affordable memberships`() {
        val vm = createViewModel()
        assertTrue(vm.neonShopCatalog.none { it.name.contains("Mat", ignoreCase = true) })
        assertTrue(vm.neonShopCatalog.none { it.name.contains("Keycap", ignoreCase = true) })
        assertTrue(vm.neonShopCatalog.none { it.name.contains("Poster", ignoreCase = true) })

        val pro = vm.neonShopCatalog.first { it.id == "membership_neon_pro" }
        val ultra = vm.neonShopCatalog.first { it.id == "membership_neon_ultra" }
        assertEquals(NeonShopCategory.MEMBERSHIP, pro.category)
        assertEquals(299, pro.priceCents)
        assertEquals(499, ultra.priceCents)
    }

    @Test
    fun `cards wallet starts empty with no examples and unlocks full membership on checkout`() {
        val vm = createViewModel()
        assertTrue(vm.savedCards.value.isEmpty())
        assertEquals(NeonMembershipTier.FREE, vm.membershipTier.value)

        val addResult = vm.validateAndAddCard(
            cardholderName = "Nova Sterling",
            cardNumberInput = "4111 1111 1111 1112",
            expiryInput = "12/29",
            cvcInput = "742"
        )
        assertTrue(addResult.isValid)
        assertEquals(1, vm.savedCards.value.size)

        val proProduct = vm.neonShopCatalog.first { it.id == "membership_neon_pro" }
        vm.addToCart(proProduct)
        val ok = vm.completeCheckoutWithSelectedCard()
        assertTrue(ok)
        assertEquals(NeonMembershipTier.PRO, vm.membershipTier.value)
        assertFalse(vm.isFreeLimitReached())

        // Upgrading to ULTRA works and purchasing PRO again never downgrades ULTRA
        val ultraProduct = vm.neonShopCatalog.first { it.id == "membership_neon_ultra" }
        vm.addToCart(ultraProduct)
        assertTrue(vm.completeCheckoutWithSelectedCard())
        assertEquals(NeonMembershipTier.ULTRA, vm.membershipTier.value)

        vm.addToCart(proProduct)
        assertTrue(vm.completeCheckoutWithSelectedCard())
        assertEquals(NeonMembershipTier.ULTRA, vm.membershipTier.value)
    }

    @Test
    fun `free plan 20 daily quota blocks chat lab shopper and council when exhausted until upgraded`() {
        val vm = createViewModel()
        assertEquals(20, NeonMembershipTier.FREE.freeRequestLimit)
        vm.setQuotaUsageForTest(NeonMembershipTier.FREE.freeRequestLimit!!)

        assertTrue(vm.isFreeLimitReached())
        assertEquals(20, vm.quotaState.value.usedToday)
        assertEquals(0, vm.quotaState.value.remainingToday)

        vm.sendChatMessage("Test message")
        val chatErr = vm.chatStreamState.value as ChatStreamState.Error
        assertFalse(chatErr.canRetry)
        // Blocked message must not pollute existing conversation timeline
        assertTrue(vm.messages.value.isEmpty())

        vm.generateBlueprint("Test topic")
        assertTrue(vm.labUiState.value is LabUiState.Error)

        vm.askNeonShopper("Test query")
        assertTrue(vm.shopperState.value is NeonShopperState.Error)

        vm.askAllAiCouncil("Test topic")
        assertTrue(vm.aiCouncilState.value is com.example.ai.AiCouncilUiState.Error)

        vm.openMembershipStore()
        assertEquals(StudioTab.SHOP, vm.selectedTab.value)
        assertEquals(NeonShopCategory.MEMBERSHIP, vm.selectedShopCategory.value)
    }

    @Test
    fun `custom bill and custom flight checkout generates receipt and demo boarding passes`() {
        val vm = createViewModel()

        vm.addCustomPaymentToCart(
            payee = "Tokyo City Power",
            reference = "ACCT-778",
            amountCents = 9500
        )
        vm.addCustomFlightToCart(
            passengerName = "Nova Sterling",
            originCode = "SFO",
            destCode = "HND",
            departureDate = "2026-12-24",
            cabinClass = "Neon Business",
            fareCents = 89000
        )
        val flightItem = vm.cartItems.value.first { it.product.flightDetails != null }
        vm.updateCartQuantity(flightItem.product.id, 1)

        assertEquals(2, vm.cartItems.value.size)

        val validation = vm.completeNeonCheckout(
            cardholderName = "Nova Sterling",
            cardNumberInput = "4111 1111 1111 1112",
            expiryInput = "12/29",
            cvcInput = "742"
        )

        assertTrue(validation.isValid)
        assertEquals(CardNetwork.VISA, validation.network)
        assertTrue(vm.cartItems.value.isEmpty())

        val receipt = vm.orderReceipts.value.first()
        assertEquals(9500 + 89000 * 2, receipt.totalCents)
        assertEquals("•••• 1112", receipt.maskedLast4)
        assertEquals(2, receipt.flightTickets.size)
        assertEquals("SFO", receipt.flightTickets[0].originCode)
        assertEquals("HND", receipt.flightTickets[0].destCode)
        assertEquals("Nova Sterling", receipt.flightTickets[0].passengerName)
        assertEquals("3A", receipt.flightTickets[0].seat)
        assertEquals("3B", receipt.flightTickets[1].seat)
        assertTrue(receipt.flightTickets[0].ticketNumber.startsWith("NEON-ETKT-"))
        assertEquals(6, receipt.flightTickets[0].pnrCode.length)
    }

    @Test
    fun `unknown bin card fails wallet add and card removal updates selection`() {
        val vm = createViewModel()
        vm.addCustomPaymentToCart("Fiber Internet", "INV-10", 6500)

        val badResult = vm.validateAndAddCard(
            cardholderName = "Alex Mercer",
            cardNumberInput = "9876 5432 1098 7654",
            expiryInput = "12/29",
            cvcInput = "123"
        )

        assertFalse(badResult.isValid)
        assertEquals(CardNetwork.UNKNOWN, badResult.network)
        assertTrue(vm.savedCards.value.isEmpty())
        assertFalse(vm.completeCheckoutWithSelectedCard())

        assertTrue(
            vm.validateAndAddCard("Alex Mercer", "4111 1111 1111 1112", "12/29", "742").isValid
        )
        val addedId = vm.savedCards.value.first().id
        assertEquals(addedId, vm.selectedCardId.value)

        vm.removeSavedCard(addedId)
        assertTrue(vm.savedCards.value.isEmpty())
        assertNull(vm.selectedCardId.value)
    }
}
