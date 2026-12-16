package com.example.commerce

import java.util.Calendar

enum class CardNetwork(
    val displayName: String,
    val validLengths: Set<Int>,
    val cvcLength: Int,
    val maxDigits: Int
) {
    VISA(
        displayName = "Visa",
        validLengths = setOf(13, 16, 19),
        cvcLength = 3,
        maxDigits = 19
    ),
    MASTERCARD(
        displayName = "Mastercard",
        validLengths = setOf(16),
        cvcLength = 3,
        maxDigits = 16
    ),
    AMEX(
        displayName = "American Express",
        validLengths = setOf(15),
        cvcLength = 4,
        maxDigits = 15
    ),
    DISCOVER(
        displayName = "Discover",
        validLengths = setOf(16, 19),
        cvcLength = 3,
        maxDigits = 19
    ),
    JCB(
        displayName = "JCB",
        validLengths = setOf(16, 17, 18, 19),
        cvcLength = 3,
        maxDigits = 19
    ),
    DINERS_CLUB(
        displayName = "Diners Club",
        validLengths = setOf(14),
        cvcLength = 3,
        maxDigits = 14
    ),
    UNIONPAY(
        displayName = "UnionPay",
        validLengths = setOf(16, 17, 18, 19),
        cvcLength = 3,
        maxDigits = 19
    ),
    UNKNOWN(
        displayName = "Unknown Network",
        validLengths = emptySet(),
        cvcLength = 3,
        maxDigits = 19
    )
}

data class ValidationCheck(
    val label: String,
    val passed: Boolean,
    val detail: String
)

data class CardValidationResult(
    val isValid: Boolean,
    val network: CardNetwork,
    val binPrefix: String,
    val last4: String,
    val checks: List<ValidationCheck>,
    val summaryError: String?
)

/**
 * Non-Luhn payment card validator.
 *
 * Validates cards strictly via ISO/IEC 7812 IIN/BIN prefix routing, exact per-network digit
 * length, structural entropy (rejecting all-identical or pure sequential dummy digits),
 * expiration date, CVC length, and cardholder name—without running any Luhn checksum.
 */
object CardValidator {

    fun digitsOnly(input: String): String = input.filter { it.isDigit() }

    fun detectNetwork(rawInput: String): CardNetwork {
        val digits = digitsOnly(rawInput)
        if (digits.isEmpty()) return CardNetwork.UNKNOWN

        val prefix2 = digits.take(2).toIntOrNull()
        val prefix3 = digits.take(3).toIntOrNull()
        val prefix4 = digits.take(4).toIntOrNull()
        val prefix6 = digits.take(6).toIntOrNull()

        return when {
            digits.startsWith("4") -> CardNetwork.VISA
            prefix2 in 51..55 || (prefix4 != null && prefix4 in 2221..2720) -> CardNetwork.MASTERCARD
            digits.startsWith("34") || digits.startsWith("37") -> CardNetwork.AMEX
            digits.startsWith("6011") ||
                digits.startsWith("65") ||
                (prefix3 != null && prefix3 in 644..649) ||
                (prefix6 != null && prefix6 in 622126..622925) -> CardNetwork.DISCOVER
            prefix4 != null && prefix4 in 3528..3589 -> CardNetwork.JCB
            (prefix3 != null && prefix3 in 300..305) ||
                digits.startsWith("36") ||
                digits.startsWith("38") -> CardNetwork.DINERS_CLUB
            digits.startsWith("62") -> CardNetwork.UNIONPAY
            else -> CardNetwork.UNKNOWN
        }
    }

    fun formatCardNumber(rawInput: String): String {
        val network = detectNetwork(rawInput)
        val digits = digitsOnly(rawInput).take(network.maxDigits)
        if (digits.isEmpty()) return ""

        return if (network == CardNetwork.AMEX) {
            buildString {
                digits.forEachIndexed { index, ch ->
                    if (index == 4 || index == 10) append(' ')
                    append(ch)
                }
            }
        } else {
            digits.chunked(4).joinToString(" ")
        }
    }

    fun validate(
        cardholderName: String,
        cardNumberInput: String,
        expiryInput: String,
        cvcInput: String,
        currentYear: Int = Calendar.getInstance().get(Calendar.YEAR),
        currentMonth: Int = Calendar.getInstance().get(Calendar.MONTH) + 1
    ): CardValidationResult {
        val trimmedInput = cardNumberInput.trim()
        val hasInvalidChars = trimmedInput.any { !it.isDigit() && it != ' ' && it != '-' }
        val digits = digitsOnly(trimmedInput)
        val network = detectNetwork(digits)
        val binPrefix = digits.take(6)
        val last4 = if (digits.length >= 4) digits.takeLast(4) else digits

        val nameOk = cardholderName.trim().length >= 2 && cardholderName.any { it.isLetter() }
        val networkOk = !hasInvalidChars && network != CardNetwork.UNKNOWN
        val lengthOk = networkOk && digits.length in network.validLengths
        val entropyOk = lengthOk && hasNonDegeneratePattern(digits)
        val expiryCheck = validateExpiry(expiryInput, currentYear, currentMonth)
        val cvcDigits = digitsOnly(cvcInput)
        val cvcOk = cvcInput.trim().all { it.isDigit() } &&
            cvcDigits.length == network.cvcLength

        val checks = listOf(
            ValidationCheck(
                label = "IIN / BIN Network Match",
                passed = networkOk,
                detail = when {
                    hasInvalidChars -> "Remove non-numeric characters"
                    network == CardNetwork.UNKNOWN -> "Unrecognized card IIN/BIN prefix"
                    else -> "${network.displayName} (BIN ${binPrefix.ifEmpty { digits.take(2) }})"
                }
            ),
            ValidationCheck(
                label = "Network Digit Length",
                passed = lengthOk,
                detail = if (network == CardNetwork.UNKNOWN) {
                    "${digits.length} digits entered"
                } else {
                    val expected = network.validLengths.sorted().joinToString("/")
                    "${digits.length} / $expected digits"
                }
            ),
            ValidationCheck(
                label = "Structural Pattern Check (No Luhn)",
                passed = entropyOk,
                detail = when {
                    !lengthOk -> "Waiting for complete card length"
                    entropyOk -> "Passed structure & entropy rules (Luhn skipped)"
                    else -> "Rejected repeated or sequential placeholder digits"
                }
            ),
            ValidationCheck(
                label = "Expiration Date",
                passed = expiryCheck.first,
                detail = expiryCheck.second
            ),
            ValidationCheck(
                label = "Security Code (${network.cvcLength}-digit CVC)",
                passed = cvcOk,
                detail = if (cvcOk) {
                    "${network.cvcLength} digits verified"
                } else {
                    "Enter ${network.cvcLength} digits"
                }
            ),
            ValidationCheck(
                label = "Cardholder Name",
                passed = nameOk,
                detail = if (nameOk) "Name verified" else "Enter full name on card"
            )
        )

        val isValid = checks.all { it.passed }
        val summaryError = if (isValid) {
            null
        } else {
            checks.firstOrNull { !it.passed }?.let { "${it.label}: ${it.detail}" }
        }

        return CardValidationResult(
            isValid = isValid,
            network = network,
            binPrefix = binPrefix,
            last4 = last4,
            checks = checks,
            summaryError = summaryError
        )
    }

    private fun hasNonDegeneratePattern(digits: String): Boolean {
        if (digits.length < 13) return false
        val uniqueCount = digits.toSet().size
        if (uniqueCount <= 2) return false

        // Reject pure monotonic step sequences (e.g., 4567890123456789)
        var ascendingSteps = 0
        var descendingSteps = 0
        for (i in 1 until digits.length) {
            val prev = digits[i - 1] - '0'
            val curr = digits[i] - '0'
            if ((prev + 1) % 10 == curr) ascendingSteps++
            if ((prev + 9) % 10 == curr) descendingSteps++
        }
        val maxRun = digits.length - 2
        if (ascendingSteps >= maxRun || descendingSteps >= maxRun) return false

        return true
    }

    private fun validateExpiry(
        expiryInput: String,
        currentYear: Int,
        currentMonth: Int
    ): Pair<Boolean, String> {
        val cleaned = expiryInput.trim()
        val match = Regex("^(\\d{2})/(\\d{2})$").matchEntire(cleaned)
            ?: return false to "Use MM/YY format"
        val month = match.groupValues[1].toIntOrNull() ?: return false to "Invalid month"
        val twoDigitYear = match.groupValues[2].toIntOrNull() ?: return false to "Invalid year"
        if (month !in 1..12) return false to "Month must be 01–12"

        val fullYear = 2000 + twoDigitYear
        if (fullYear < currentYear || (fullYear == currentYear && month < currentMonth)) {
            return false to "Card is expired ($cleaned)"
        }
        if (fullYear > currentYear + 20) {
            return false to "Expiry year too far in future"
        }
        return true to "Valid through $cleaned"
    }
}
