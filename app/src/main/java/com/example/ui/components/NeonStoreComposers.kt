package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.AirplanemodeActive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.ai.ExternalAiHandoff
import com.example.travel.AirlineDirectory
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberSurfaceHigh
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline

private val cabinOptions = listOf("Economy", "Premium", "Business")

@Composable
fun NeonPayAnythingComposerCard(
    onAddCustomPayment: (payee: String, reference: String, amountCents: Int) -> Unit
) {
    var payee by remember { mutableStateOf("") }
    var reference by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.92f),
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(listOf(NeonMint.copy(alpha = 0.5f), NeonCyan.copy(alpha = 0.5f)))
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ReceiptLong,
                    contentDescription = null,
                    tint = NeonMint,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "PAY ANYTHING & CUSTOM BILLS (DEMO)",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonMint
                )
            }

            OutlinedTextField(
                value = payee,
                onValueChange = {
                    payee = it
                    errorMessage = null
                },
                label = { Text("Biller, Rent, Utility, or Custom Item") },
                singleLine = true,
                colors = composerFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_bill_payee_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = reference,
                    onValueChange = { reference = it },
                    label = { Text("Acct / Note (optional)") },
                    singleLine = true,
                    colors = composerFieldColors(),
                    modifier = Modifier
                        .weight(1.2f)
                        .testTag("custom_bill_ref_input")
                )

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { raw ->
                        val filtered = raw.filter { it.isDigit() || it == '.' }
                        if (filtered.count { it == '.' } <= 1) {
                            amountText = filtered
                            errorMessage = null
                        }
                    },
                    label = { Text("Amount ($)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = composerFieldColors(),
                    modifier = Modifier
                        .weight(0.9f)
                        .testTag("custom_bill_amount_input")
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeonCoral
                )
            }

            Button(
                onClick = {
                    val trimmedPayee = payee.trim()
                    val parsedDollars = amountText.toDoubleOrNull()
                    val cents = parsedDollars?.let { Math.round(it * 100.0).toInt() } ?: 0
                    when {
                        trimmedPayee.isEmpty() -> errorMessage = "Enter a biller or payee name."
                        cents <= 0 || cents > 5_000_000 -> errorMessage = "Enter an amount between $0.01 and $50,000."
                        else -> {
                            onAddCustomPayment(trimmedPayee, reference.trim(), cents)
                            payee = ""
                            reference = ""
                            amountText = ""
                            errorMessage = null
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonMint,
                    contentColor = ObsidianVoid,
                    disabledContainerColor = CyberSurfaceHigh,
                    disabledContentColor = MistSlate
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("add_custom_bill_button")
            ) {
                Text("Add Payment to Bag")
            }
        }
    }
}

@Composable
fun NeonFlightBuilderCard(
    onAddCustomFlight: (
        passengerName: String,
        originCode: String,
        destCode: String,
        departureDate: String,
        cabinClass: String,
        fareCents: Int,
        carrierCode: String
    ) -> Unit,
    onSaveBookedTicket: (
        passengerName: String,
        carrierCode: String,
        flightNumber: String,
        originCode: String,
        destCode: String,
        departureDate: String,
        pnrCode: String,
        seat: String,
        cabinClass: String
    ) -> Unit
) {
    val context = LocalContext.current
    var selectedCarrier by remember { mutableStateOf(AirlineDirectory.carriers.first()) }
    var passengerName by remember { mutableStateOf("") }
    var originCode by remember { mutableStateOf("SFO") }
    var destCode by remember { mutableStateOf("HND") }
    var departureDate by remember { mutableStateOf(com.example.travel.FlightBookingValidator.defaultDepartureDate(7)) }
    var selectedCabin by remember { mutableStateOf(cabinOptions.first()) }
    var pnrCode by remember { mutableStateOf("") }
    var seatCode by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.92f),
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(listOf(NeonCyan.copy(alpha = 0.55f), NeonMagenta.copy(alpha = 0.55f)))
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AirplanemodeActive,
                        contentDescription = null,
                        tint = NeonCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "AIRLINES • LIVE SEARCH & BOOKING",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonCyan
                    )
                }
                Text(
                    text = selectedCarrier.alliance.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonMint
                )
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(AirlineDirectory.carriers, key = { it.code }) { carrier ->
                    val selected = carrier.code == selectedCarrier.code
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (selected) NeonCyan.copy(alpha = 0.16f) else CyberSurface,
                        border = BorderStroke(1.dp, if (selected) NeonCyan else SubtleOutline),
                        modifier = Modifier
                            .clickable { selectedCarrier = carrier }
                            .testTag("airline_chip_${carrier.code}")
                    ) {
                        Text(
                            text = "${carrier.code} • ${carrier.name.substringBefore(" (")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) NeonCyan else MistSlate,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Text(
                text = "${selectedCarrier.name} • Hubs: ${selectedCarrier.hubs}",
                style = MaterialTheme.typography.bodySmall,
                color = MistSlate
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = originCode,
                    onValueChange = { raw ->
                        originCode = raw.filter { it.isLetter() }.uppercase().take(3)
                        errorMessage = null
                    },
                    label = { Text("From (IATA)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    colors = composerFieldColors(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flight_origin_input")
                )

                OutlinedTextField(
                    value = destCode,
                    onValueChange = { raw ->
                        destCode = raw.filter { it.isLetter() }.uppercase().take(3)
                        errorMessage = null
                    },
                    label = { Text("To (IATA)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    colors = composerFieldColors(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flight_dest_input")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FlightDatePickerField(
                    value = departureDate,
                    label = "Departure Date",
                    onDateSelected = {
                        departureDate = it
                        errorMessage = null
                    },
                    minDateIso = com.example.travel.FlightBookingValidator.todayIsoDate(),
                    maxDateIso = com.example.travel.FlightBookingValidator.defaultDepartureDate(365),
                    colors = composerFieldColors(),
                    fieldTestTag = "flight_date_input",
                    modifier = Modifier.weight(1.2f)
                )

                OutlinedTextField(
                    value = passengerName,
                    onValueChange = {
                        passengerName = it
                        errorMessage = null
                    },
                    label = { Text("Passenger") },
                    singleLine = true,
                    colors = composerFieldColors(),
                    modifier = Modifier
                        .weight(1.2f)
                        .testTag("flight_passenger_input")
                )
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(cabinOptions) { cabin ->
                    val selected = cabin == selectedCabin
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (selected) NeonCyan.copy(alpha = 0.16f) else CyberSurface,
                        border = BorderStroke(1.dp, if (selected) NeonCyan else SubtleOutline),
                        modifier = Modifier.clickable { selectedCabin = cabin }
                    ) {
                        Text(
                            text = cabin,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) NeonCyan else MistSlate,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // Direct real airline booking + Google Flights browser handoff
            Button(
                onClick = {
                    val reqErr = com.example.travel.FlightBookingValidator.validateSearchRequest(
                        com.example.travel.FlightSearchRequest(originCode, destCode, departureDate, selectedCabin, 1)
                    )
                    if (reqErr != null) {
                        errorMessage = reqErr
                        return@Button
                    }
                    errorMessage = null
                    val url = AirlineDirectory.buildGoogleFlightsUrl(
                        originCode = originCode,
                        destCode = destCode,
                        departureDate = departureDate,
                        cabinClass = selectedCabin,
                        carrierCode = selectedCarrier.code
                    )
                    if (!ExternalAiHandoff.launchCustomTabOrBrowser(context, url)) {
                        errorMessage = "No web browser available to open Google Flights."
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonCyan,
                    contentColor = ObsidianVoid
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("search_live_flights_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Find Real Flights & Buy Ticket")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (!ExternalAiHandoff.launchTrustedCheckoutUrl(context, selectedCarrier.bookingUrl)) {
                            errorMessage = "Blocked untrusted URL or no browser available to open ${selectedCarrier.name}."
                        }
                    },
                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.65f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonMint),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_airline_booking_button")
                ) {
                    Text("Open ${selectedCarrier.code}")
                }

                OutlinedButton(
                    onClick = {
                        if (!ExternalAiHandoff.launchCustomTabOrBrowser(context, selectedCarrier.checkInUrl)) {
                            errorMessage = "No browser available to open ${selectedCarrier.name} check-in."
                        }
                    },
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonCyan),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_airline_checkin_button")
                ) {
                    Text("Check-In")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = pnrCode,
                    onValueChange = { raw ->
                        pnrCode = raw.filter { it.isLetterOrDigit() }.uppercase().take(8)
                        errorMessage = null
                    },
                    label = { Text("Booked PNR (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    colors = composerFieldColors(),
                    modifier = Modifier
                        .weight(1.3f)
                        .testTag("flight_pnr_input")
                )

                OutlinedTextField(
                    value = seatCode,
                    onValueChange = { raw ->
                        seatCode = raw.filter { it.isLetterOrDigit() }.uppercase().take(4)
                    },
                    label = { Text("Seat") },
                    singleLine = true,
                    colors = composerFieldColors(),
                    modifier = Modifier
                        .weight(0.8f)
                        .testTag("flight_seat_input")
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeonCoral
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val from = originCode.trim().uppercase()
                        val to = destCode.trim().uppercase()
                        when {
                            from.length != 3 || to.length != 3 ->
                                errorMessage = "Use 3-letter airport codes (e.g. SFO to HND)."
                            from == to ->
                                errorMessage = "Origin and destination codes must differ."
                            pnrCode.length < 4 ->
                                errorMessage = "Enter your airline confirmation PNR (4–8 chars) to save a booked ticket."
                            else -> {
                                onSaveBookedTicket(
                                    passengerName.trim().ifEmpty { "Passenger" },
                                    selectedCarrier.code,
                                    "${selectedCarrier.code} 101",
                                    from,
                                    to,
                                    departureDate.trim().ifEmpty { "2026-12-24" },
                                    pnrCode,
                                    seatCode,
                                    selectedCabin
                                )
                                pnrCode = ""
                                seatCode = ""
                                errorMessage = null
                            }
                        }
                    },
                    border = BorderStroke(1.dp, NeonMint),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonMint),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("save_booked_pnr_button")
                ) {
                    Text("Save PNR Pass")
                }

                OutlinedButton(
                    onClick = {
                        val from = originCode.trim().uppercase()
                        val to = destCode.trim().uppercase()
                        when {
                            from.length != 3 || to.length != 3 ->
                                errorMessage = "Use 3-letter airport codes (e.g. SFO to HND)."
                            from == to ->
                                errorMessage = "Origin and destination codes must differ."
                            else -> {
                                onAddCustomFlight(
                                    passengerName.trim().ifEmpty { "Neon Traveler" },
                                    from,
                                    to,
                                    departureDate.trim().ifEmpty { "2026-12-24" },
                                    selectedCabin,
                                    58000,
                                    selectedCarrier.code
                                )
                                errorMessage = null
                            }
                        }
                    },
                    border = BorderStroke(1.dp, SubtleOutline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MistSlate),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("add_custom_flight_button")
                ) {
                    Text("Demo Bag Pass")
                }
            }
        }
    }
}

@Composable
private fun composerFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = SubtleOutline,
    focusedTextColor = StarlightWhite,
    unfocusedTextColor = StarlightWhite,
    focusedLabelColor = NeonCyan,
    unfocusedLabelColor = MistSlate,
    cursorColor = NeonCyan
)
