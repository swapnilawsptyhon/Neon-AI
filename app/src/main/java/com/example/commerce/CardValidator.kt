package com.example.commerce

import java.util.Calendar

enum class CardNetwork(
    val displayName: String,
    val validLengths: Set<Int>,
    val cvcLength: Int,
    val maxDigits: Int
) {
    VISA("Visa", setOf(13, 16, 19), 3, 19),
    MASTERCARD("Mastercard", setOf(16), 3, 16),
    AMEX("American Express", setOf(15), 4, 15),
    DISCOVER("Discover", setOf(16, 19), 3, 19),
    DINERS_CLUB("Diners Club", setOf(14, 16, 19), 3, 19),
    JCB("JCB", setOf(16, 17, 18, 19), 3, 19),
    UNIONPAY("UnionPay", setOf(16, 17, 18, 19), 3, 19),
    MAESTRO("Maestro", setOf(12, 13, 14, 15, 16, 17, 18, 19), 3, 19),
    RUPAY("RuPay", setOf(16), 3, 16),
    MIR("Mir", setOf(16, 17, 18, 19), 3, 19),
    ELO("Elo", setOf(16), 3, 16),
    HIPERCARD("Hipercard", setOf(13, 16, 19), 3, 19),
    TROY("Troy", setOf(16), 3, 16),
    VERVE("Verve", setOf(16, 18, 19), 3, 19),
    DANKORT("Dankort", setOf(16), 3, 16),
    UATP("UATP", setOf(15), 3, 15),
    INTERPAYMENT("InterPayment", setOf(16, 17, 18, 19), 3, 19),
    UNKNOWN("Unknown Network", emptySet(), 3, 19)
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
    val miiCategory: String,
    val checks: List<ValidationCheck>,
    val summaryError: String?
)

/**
 * Non-Luhn ISO/IEC 7812 payment card format verifier.
 *
 * Recognizes 17 global card networks via published IIN/BIN prefixes plus the
 * Major Industry Identifier (MII) for any leading digit 0–9. Validates digit
 * length, structural entropy (rejecting repeated or monotonic placeholder digits),
 * expiration date, CVC length, and cardholder name without running a Luhn check.
 *
 * Note: Offline format checks never verify whether an account is issued or funded;
 * live authorization requires a PCI-DSS bank or card-network processor.
 */
object CardValidator {

    val supportedNetworkCount: Int = CardNetwork.entries.count { it != CardNetwork.UNKNOWN }

    fun digitsOnly(input: String): String = input.filter { it.isDigit() }

    fun classifyMii(rawInput: String): String {
        val first = digitsOnly(rawInput).firstOrNull() ?: return "Enter digits to classify"
        return when (first) {
            '0' -> "ISO/TC 68 & Other Industry"
            '1', '2' -> "Airlines & Financial"
            '3' -> "Travel & Entertainment"
            '4', '5' -> "Banking & Financial"
            '6' -> "Merchandising & Banking"
            '7' -> "Petroleum & Future Industry"
            '8' -> "Healthcare & Telecom"
            '9' -> "National Assignment"
            else -> "Unclassified"
        }
    }

    fun detectNetwork(rawInput: String): CardNetwork {
        val digits = digitsOnly(rawInput)
        if (digits.isEmpty()) return CardNetwork.UNKNOWN

        val prefix2 = digits.take(2).toIntOrNull()
        val prefix3 = digits.take(3).toIntOrNull()
        val prefix4 = digits.take(4).toIntOrNull()
        val prefix6 = digits.take(6).toIntOrNull()

        return when {
            // Specific multi-digit BINs evaluated before shorter overlapping prefixes
            prefix6 != null && isEloBin(prefix6) -> CardNetwork.ELO
            digits.startsWith("606282") ||
                digits.startsWith("384100") ||
                digits.startsWith("384140") ||
                digits.startsWith("384160") -> CardNetwork.HIPERCARD
            prefix6 != null && (prefix6 in 506099..506198 || prefix6 in 650002..650027) -> CardNetwork.VERVE
            digits.startsWith("5019") || digits.startsWith("4571") -> CardNetwork.DANKORT
            digits.startsWith("9792") -> CardNetwork.TROY
            prefix4 != null && prefix4 in 2200..2204 -> CardNetwork.MIR
            prefix4 != null && prefix4 in 3528..3589 -> CardNetwork.JCB
            digits.startsWith("34") || digits.startsWith("37") -> CardNetwork.AMEX
            prefix4 == 3095 || (prefix3 != null && prefix3 in 300..305) ||
                prefix2 == 36 || prefix2 == 38 || prefix2 == 39 -> CardNetwork.DINERS_CLUB
            prefix2 in 51..55 || (prefix4 != null && prefix4 in 2221..2720) -> CardNetwork.MASTERCARD
            digits.startsWith("4") -> CardNetwork.VISA
            prefix4 != null && (prefix4 == 6521 || prefix4 == 6522) -> CardNetwork.RUPAY
            digits.startsWith("6011") ||
                digits.startsWith("65") ||
                (prefix3 != null && prefix3 in 644..649) ||
                (prefix6 != null && prefix6 in 622126..622925) -> CardNetwork.DISCOVER
            digits.startsWith("62") || digits.startsWith("81") -> CardNetwork.UNIONPAY
            digits.startsWith("636") -> CardNetwork.INTERPAYMENT
            prefix4 in listOf(5018, 5020, 5038, 6304, 6759, 6761, 6762, 6763) ||
                prefix2 in 56..58 -> CardNetwork.MAESTRO
            digits.startsWith("60") || digits.startsWith("82") || digits.startsWith("508") -> CardNetwork.RUPAY
            digits.startsWith("1") -> CardNetwork.UATP
            else -> CardNetwork.UNKNOWN
        }
    }

    private fun isEloBin(prefix6: Int): Boolean =
        prefix6 in ELO_EXACT_BINS ||
            prefix6 in 506699..506778 ||
            prefix6 in 509000..509999 ||
            prefix6 in 650031..650033 ||
            prefix6 in 650035..650051 ||
            prefix6 in 650405..650439 ||
            prefix6 in 650485..650538 ||
            prefix6 in 650541..650598 ||
            prefix6 in 650700..650718 ||
            prefix6 in 650720..650727 ||
            prefix6 in 650901..650920 ||
            prefix6 in 651652..651679 ||
            prefix6 in 655000..655019 ||
            prefix6 in 655021..655058

    fun formatCardNumber(rawInput: String): String {
        val network = detectNetwork(rawInput)
        val digits = digitsOnly(rawInput).take(network.maxDigits)
        if (digits.isEmpty()) return ""

        return when (network) {
            CardNetwork.AMEX -> buildString {
                digits.forEachIndexed { index, ch ->
                    if (index == 4 || index == 10) append(' ')
                    append(ch)
                }
            }
            CardNetwork.DINERS_CLUB -> if (digits.length <= 14) {
                buildString {
                    digits.forEachIndexed { index, ch ->
                        if (index == 4 || index == 10) append(' ')
                        append(ch)
                    }
                }
            } else {
                digits.chunked(4).joinToString(" ")
            }
            else -> digits.chunked(4).joinToString(" ")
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
        val miiCategory = classifyMii(digits)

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
                label = "ISO/IEC 7812 IIN/BIN Match",
                passed = networkOk,
                detail = when {
                    hasInvalidChars -> "Remove non-numeric characters"
                    network == CardNetwork.UNKNOWN -> "Unknown BIN — Industry: $miiCategory"
                    else -> "${network.displayName} (BIN ${binPrefix.ifEmpty { digits.take(2) }}) • $miiCategory"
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
            miiCategory = miiCategory,
            checks = checks,
            summaryError = summaryError
        )
    }

    private fun hasNonDegeneratePattern(digits: String): Boolean {
        if (digits.length < 12) return false
        val uniqueCount = digits.toSet().size
        if (uniqueCount <= 2) return false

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

    private val ELO_EXACT_BINS = setOf(
        401178, 401179, 431274, 438935, 451416, 457393,
        457631, 457632, 504175, 627780, 636297, 636368
    )
}
