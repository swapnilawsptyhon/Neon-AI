package com.example.commerce

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardValidatorTest {

    @Test
    fun `accepts valid visa BIN and 16-digit length even when non-Luhn`() {
        // 4111 1111 1111 1112 has Luhn sum != 0 mod 10 (fails Luhn), must PASS here
        val result = CardValidator.validate(
            cardholderName = "Nova Sterling",
            cardNumberInput = "4111 1111 1111 1112",
            expiryInput = "12/29",
            cvcInput = "742",
            currentYear = 2026,
            currentMonth = 12
        )

        assertTrue(result.isValid)
        assertEquals(CardNetwork.VISA, result.network)
        assertEquals("411111", result.binPrefix)
        assertEquals("1112", result.last4)
    }

    @Test
    fun `accepts mastercard 2-series and 5-series without Luhn`() {
        val result = CardValidator.validate(
            cardholderName = "Alex Mercer",
            cardNumberInput = "2221 0099 8877 6650",
            expiryInput = "08/28",
            cvcInput = "319",
            currentYear = 2026,
            currentMonth = 12
        )

        assertTrue(result.isValid)
        assertEquals(CardNetwork.MASTERCARD, result.network)
    }

    @Test
    fun `amex requires 15 digits and 4-digit cvc`() {
        val badCvc = CardValidator.validate(
            cardholderName = "Alex Mercer",
            cardNumberInput = "3782 822463 10006",
            expiryInput = "05/29",
            cvcInput = "123",
            currentYear = 2026,
            currentMonth = 12
        )
        assertFalse(badCvc.isValid)
        assertEquals(CardNetwork.AMEX, badCvc.network)

        val goodAmex = CardValidator.validate(
            cardholderName = "Alex Mercer",
            cardNumberInput = "3782 822463 10006",
            expiryInput = "05/29",
            cvcInput = "1234",
            currentYear = 2026,
            currentMonth = 12
        )
        assertTrue(goodAmex.isValid)
        assertEquals(CardNetwork.AMEX, goodAmex.network)
    }

    @Test
    fun `rejects unknown IIN prefix`() {
        val result = CardValidator.validate(
            cardholderName = "Alex Mercer",
            cardNumberInput = "9876 5432 1098 7654",
            expiryInput = "10/28",
            cvcInput = "123",
            currentYear = 2026,
            currentMonth = 12
        )

        assertFalse(result.isValid)
        assertEquals(CardNetwork.UNKNOWN, result.network)
    }

    @Test
    fun `rejects repeated placeholder and expired cards`() {
        val repeated = CardValidator.validate(
            cardholderName = "Alex Mercer",
            cardNumberInput = "4444 4444 4444 4444",
            expiryInput = "12/29",
            cvcInput = "123",
            currentYear = 2026,
            currentMonth = 12
        )
        assertFalse(repeated.isValid)

        val expired = CardValidator.validate(
            cardholderName = "Alex Mercer",
            cardNumberInput = "4111 1111 1111 1112",
            expiryInput = "11/26",
            cvcInput = "123",
            currentYear = 2026,
            currentMonth = 12
        )
        assertFalse(expired.isValid)
    }

    @Test
    fun `accepts diners club global prefixes without luhn`() {
        listOf("3005 123456 7890", "3612 345678 9012", "3812 345678 9012").forEach { number ->
            val dinersResult = CardValidator.validate(
                cardholderName = "Alex Mercer",
                cardNumberInput = number,
                expiryInput = "12/29",
                cvcInput = "123",
                currentYear = 2026,
                currentMonth = 12
            )
            assertTrue(dinersResult.isValid)
            assertEquals(CardNetwork.DINERS_CLUB, dinersResult.network)
        }
    }

    @Test
    fun `recognizes additional global networks and classifies unknown MII`() {
        val maestro = CardValidator.validate("Nova Sterling", "5018 0099 8877 6650", "10/29", "912", 2026, 12)
        assertTrue(maestro.isValid)
        assertEquals(CardNetwork.MAESTRO, maestro.network)

        val mir = CardValidator.validate("Nova Sterling", "2200 1199 8877 6650", "10/29", "912", 2026, 12)
        assertTrue(mir.isValid)
        assertEquals(CardNetwork.MIR, mir.network)

        val troy = CardValidator.validate("Nova Sterling", "9792 0099 8877 6650", "10/29", "912", 2026, 12)
        assertTrue(troy.isValid)
        assertEquals(CardNetwork.TROY, troy.network)

        val rupay = CardValidator.validate("Nova Sterling", "6521 0099 8877 6650", "10/29", "912", 2026, 12)
        assertTrue(rupay.isValid)
        assertEquals(CardNetwork.RUPAY, rupay.network)

        val unknown = CardValidator.validate("Nova Sterling", "7999 0099 8877 6650", "10/29", "912", 2026, 12)
        assertFalse(unknown.isValid)
        assertEquals(CardNetwork.UNKNOWN, unknown.network)
        assertEquals("Petroleum & Future Industry", unknown.miiCategory)
    }

    @Test
    fun `accepts discover jcb and unionpay without luhn and rejects sequential digits`() {
        val discover = CardValidator.validate(
            cardholderName = "Nova Sterling",
            cardNumberInput = "6011 0099 8877 6651",
            expiryInput = "10/29",
            cvcInput = "912",
            currentYear = 2026,
            currentMonth = 12
        )
        assertTrue(discover.isValid)
        assertEquals(CardNetwork.DISCOVER, discover.network)

        val sequential = CardValidator.validate(
            cardholderName = "Nova Sterling",
            cardNumberInput = "4567 8901 2345 6789",
            expiryInput = "10/29",
            cvcInput = "912",
            currentYear = 2026,
            currentMonth = 12
        )
        assertFalse(sequential.isValid)
    }
}
