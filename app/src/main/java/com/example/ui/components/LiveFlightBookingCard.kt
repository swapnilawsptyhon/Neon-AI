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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.ai.ExternalAiHandoff
import com.example.travel.AirlineDirectory
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightSearchRequest
import com.example.travel.HostedCheckoutSession
import com.example.travel.LiveFlightCheckoutUiState
import com.example.travel.LiveFlightOffer
import com.example.travel.LiveFlightOrderStatus
import com.example.travel.LiveFlightSearchUiState
import com.example.travel.TravelerDetails
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberSurfaceHigh
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MistSlate
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.StarlightWhite
import com.example.ui.theme.SubtleOutline
import java.util.Locale

private val liveCabinOptions = listOf("Economy", "Premium Economy", "Business", "First")

@Composable
fun LiveFlightBookingCard(
    isBackendConfigured: Boolean,
    searchState: LiveFlightSearchUiState,
    selectedOffer: LiveFlightOffer?,
    checkoutState: LiveFlightCheckoutUiState,
    onSearchOffers: (FlightSearchRequest) -> Unit,
    onSelectOffer: (LiveFlightOffer?) -> Unit,
    onStartCheckout: (LiveFlightOffer, TravelerDetails, (HostedCheckoutSession) -> Unit) -> Unit,
    onVerifyOrder: () -> Unit,
    onDismissCheckoutState: () -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var origin by rememberSaveable { mutableStateOf("") }
    var dest by rememberSaveable { mutableStateOf("") }
    var departureDate by rememberSaveable { mutableStateOf(FlightBookingValidator.defaultDepartureDate(7)) }
    var returnDate by rememberSaveable { mutableStateOf("") }
    var cabin by rememberSaveable { mutableStateOf("Economy") }
    var adults by rememberSaveable { mutableIntStateOf(1) }
    var selectedCarrierCode by rememberSaveable { mutableStateOf("UA") }
    var localError by remember { mutableStateOf<String?>(null) }

    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var dateOfBirth by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }

    val selectedCarrier = AirlineDirectory.findByCode(selectedCarrierCode)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = CyberSurfaceElevated.copy(alpha = 0.94f),
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(
                listOf(
                    if (isBackendConfigured) NeonMint.copy(alpha = 0.7f) else NeonCyan.copy(alpha = 0.65f),
                    NeonMagenta.copy(alpha = 0.55f)
                )
            )
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FlightTakeoff,
                        contentDescription = null,
                        tint = if (isBackendConfigured) NeonMint else NeonCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "LIVE FLIGHT BOOKING & PAYMENT",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isBackendConfigured) NeonMint else NeonCyan
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = (if (isBackendConfigured) NeonMint else NeonAmber).copy(alpha = 0.14f),
                    border = BorderStroke(
                        1.dp,
                        (if (isBackendConfigured) NeonMint else NeonAmber).copy(alpha = 0.55f)
                    )
                ) {
                    Text(
                        text = if (isBackendConfigured) "LIVE API" else "AIRLINE CHECKOUT",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isBackendConfigured) NeonMint else NeonAmber,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CyberSurface,
                border = BorderStroke(1.dp, if (isBackendConfigured) NeonMint.copy(alpha = 0.4f) else SubtleOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = if (isBackendConfigured) NeonMint else NeonCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (isBackendConfigured) {
                            "Connected to your HTTPS booking server. Real cards, Google Pay, and 3D Secure run inside a secure hosted checkout — Neon AI never stores raw card numbers or CVCs."
                        } else {
                            "Real ticket purchases run directly on official airline checkout (Cards, Google Pay, PayPal, 3DS) in an in-app browser tab. To enable live in-app offers and orders, connect your Duffel + Stripe HTTPS backend in Controls → Backend."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                }
            }

            // Route inputs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = origin,
                    onValueChange = { raw ->
                        origin = raw.filter { it.isLetter() }.uppercase(Locale.US).take(3)
                        localError = null
                    },
                    label = { Text("From (IATA)") },
                    placeholder = { Text("e.g. AUS") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    colors = liveFlightFieldColors(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("live_flight_origin_input")
                )
                OutlinedTextField(
                    value = dest,
                    onValueChange = { raw ->
                        dest = raw.filter { it.isLetter() }.uppercase(Locale.US).take(3)
                        localError = null
                    },
                    label = { Text("To (IATA)") },
                    placeholder = { Text("e.g. CDG") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    colors = liveFlightFieldColors(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("live_flight_dest_input")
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
                        localError = null
                    },
                    minDateIso = FlightBookingValidator.todayIsoDate(),
                    maxDateIso = FlightBookingValidator.defaultDepartureDate(365),
                    isError = localError?.contains("date", ignoreCase = true) == true,
                    colors = liveFlightFieldColors(),
                    fieldTestTag = "live_flight_date_input",
                    modifier = Modifier.weight(1.3f)
                )
                OutlinedTextField(
                    value = adults.toString(),
                    onValueChange = { raw ->
                        val parsed = raw.filter { it.isDigit() }.toIntOrNull()
                        if (parsed != null) adults = parsed.coerceIn(1, 6)
                    },
                    label = { Text("Adults") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = liveFlightFieldColors(),
                    modifier = Modifier
                        .weight(0.8f)
                        .testTag("live_flight_adults_input")
                )
            }

            FlightDatePickerField(
                value = returnDate,
                label = "Return date (optional)",
                onDateSelected = { returnDate = it; localError = null },
                minDateIso = departureDate,
                maxDateIso = FlightBookingValidator.defaultDepartureDate(365),
                isError = localError?.contains("return date", ignoreCase = true) == true,
                colors = liveFlightFieldColors(),
                fieldTestTag = "live_flight_return_date_input",
                modifier = Modifier.fillMaxWidth()
            )
            if (returnDate.isNotBlank()) {
                TextButton(onClick = { returnDate = ""; localError = null }) { Text("Make this one way") }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(liveCabinOptions, key = { it }) { item ->
                    val active = item == cabin
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (active) NeonCyan.copy(alpha = 0.16f) else CyberSurface,
                        border = BorderStroke(1.dp, if (active) NeonCyan else SubtleOutline),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { cabin = item }
                    ) {
                        Text(
                            text = item,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) NeonCyan else MistSlate,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(AirlineDirectory.carriers, key = { it.code }) { carrier ->
                    val active = carrier.code == selectedCarrierCode
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (active) NeonMagenta.copy(alpha = 0.16f) else CyberSurface,
                        border = BorderStroke(1.dp, if (active) NeonMagenta else SubtleOutline),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { selectedCarrierCode = carrier.code }
                    ) {
                        Text(
                            text = "${carrier.code} • ${carrier.name.substringBefore(" (")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) NeonMagenta else MistSlate,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            if (!localError.isNullOrBlank()) {
                Text(
                    text = localError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeonCoral
                )
            }

            if (isBackendConfigured) {
                Button(
                    onClick = {
                        val req = FlightSearchRequest(
                            originCode = origin,
                            destCode = dest,
                            departureDate = departureDate,
                            cabinClass = cabin,
                            adults = adults,
                            preferredCarrierCode = selectedCarrierCode,
                            returnDate = returnDate.takeIf { it.isNotBlank() }
                        )
                        val err = FlightBookingValidator.validateSearchRequest(req)
                        if (err != null) {
                            localError = err
                        } else {
                            localError = null
                            onSearchOffers(req)
                        }
                    },
                    enabled = searchState !is LiveFlightSearchUiState.Searching,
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
                        .testTag("live_flight_search_button")
                ) {
                    if (searchState is LiveFlightSearchUiState.Searching) {
                        CircularProgressIndicator(
                            color = ObsidianVoid,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Searching Live Fares…", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Search Live Fares", fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Button(
                    onClick = {
                        val cleanReturn = returnDate.trim().ifBlank { null }
                        val req = FlightSearchRequest(
                            originCode = origin,
                            destCode = dest,
                            departureDate = departureDate,
                            cabinClass = cabin,
                            adults = adults,
                            preferredCarrierCode = selectedCarrierCode,
                            returnDate = cleanReturn
                        )
                        val err = FlightBookingValidator.validateSearchRequest(req)
                        if (err != null) {
                            localError = err
                        } else {
                            localError = null
                            val url = AirlineDirectory.buildGoogleFlightsUrl(
                                originCode = origin,
                                destCode = dest,
                                departureDate = departureDate,
                                cabinClass = cabin,
                                carrierCode = selectedCarrierCode,
                                returnDate = cleanReturn,
                                adults = adults
                            )
                            if (!ExternalAiHandoff.launchCustomTabOrBrowser(context, url)) {
                                localError = "No browser available to open Google Flights."
                            }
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
                        .testTag("live_google_flights_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Search & Buy Real Ticket (Google Flights)", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = {
                        if (!ExternalAiHandoff.launchTrustedCheckoutUrl(context, selectedCarrier.bookingUrl)) {
                            localError = "Unable to open checkout: untrusted URL or no browser available."
                        }
                    },
                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NeonMint),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("live_airline_direct_checkout_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CreditCard,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pay Directly on ${selectedCarrier.name}")
                }
            }

            // Live search results (when backend is configured)
            when (searchState) {
                LiveFlightSearchUiState.Idle, LiveFlightSearchUiState.Searching -> Unit
                is LiveFlightSearchUiState.Empty -> {
                    Text(
                        text = searchState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MistSlate
                    )
                }
                is LiveFlightSearchUiState.Error -> {
                    Text(
                        text = searchState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonCoral
                    )
                }
                is LiveFlightSearchUiState.OffersLoaded -> {
                    HorizontalDivider(color = SubtleOutline)
                    var sortOption by rememberSaveable { mutableStateOf(com.example.model.FlightSortOption.BEST) }
                    val sortedOffers = remember(searchState.offers, sortOption) {
                        FlightBookingValidator.sortOffers(searchState.offers, sortOption)
                    }
                    val minPrice = remember(searchState.offers) {
                        searchState.offers.minOfOrNull { it.totalAmountCents }
                    }
                    val minDuration = remember(searchState.offers) {
                        searchState.offers.minOfOrNull { FlightBookingValidator.parseDurationMinutes(it.durationLabel) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "COMPARE OFFERS (${sortedOffers.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonMint
                        )
                        Text(
                            text = sortOption.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MistSlate
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(com.example.model.FlightSortOption.entries, key = { it.name }) { option ->
                            val active = option == sortOption
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (active) NeonMint.copy(alpha = 0.16f) else CyberSurface,
                                border = BorderStroke(1.dp, if (active) NeonMint else SubtleOutline),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { sortOption = option }
                                    .testTag("flight_sort_${option.name.lowercase()}")
                            ) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) NeonMint else MistSlate,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                    sortedOffers.forEach { offer ->
                        val isSelected = selectedOffer?.offerId == offer.offerId
                        val badges = buildList {
                            if (minPrice != null && offer.totalAmountCents == minPrice) add("Cheapest")
                            if (minDuration != null && minDuration < Int.MAX_VALUE &&
                                FlightBookingValidator.parseDurationMinutes(offer.durationLabel) == minDuration
                            ) add("Fastest")
                            if (offer.stops == 0) add("Nonstop")
                        }
                        LiveOfferRow(
                            offer = offer,
                            isSelected = isSelected,
                            highlightTags = badges,
                            onClick = {
                                onSelectOffer(if (isSelected) null else offer)
                                localError = null
                            }
                        )
                    }
                }
            }

            // Traveler details & real hosted checkout launcher
            val checkoutInProgress = checkoutState is LiveFlightCheckoutUiState.ReadyToVerify ||
                checkoutState is LiveFlightCheckoutUiState.Pending ||
                checkoutState is LiveFlightCheckoutUiState.VerifyingOrder ||
                (checkoutState is LiveFlightCheckoutUiState.Error && checkoutState.canRetryVerification)
            if (selectedOffer != null && !selectedOffer.checkoutSupported) {
                Text(
                    text = "This fare is for comparison. Check booking availability directly with the airline.",
                    color = MistSlate,
                    style = MaterialTheme.typography.bodySmall
                )
                AirlineDirectory.carriers.firstOrNull { it.code == selectedOffer.carrierCode }?.let { carrier ->
                    TextButton(onClick = {
                        if (!ExternalAiHandoff.launchTrustedCheckoutUrl(context, carrier.bookingUrl)) {
                            localError = "Unable to open the airline site."
                        }
                    }) { Text("Open airline site") }
                }
            }
            if (selectedOffer != null && selectedOffer.checkoutSupported && !checkoutInProgress &&
                checkoutState !is LiveFlightCheckoutUiState.Confirmed
            ) {
                HorizontalDivider(color = SubtleOutline)
                Text(
                    text = "REVIEW ${selectedOffer.carrierCode} ${selectedOffer.flightNumber}",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeonCyan
                )
                Text(
                    text = "${selectedOffer.originCode} → ${selectedOffer.destCode} • ${selectedOffer.departureDate}" +
                        selectedOffer.returnDate.takeIf { it.isNotBlank() }?.let { " • Return $it" }.orEmpty() +
                        " • ${formatCurrencyAmount(selectedOffer.totalAmountCents, selectedOffer.currency)} total",
                    color = StarlightWhite,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Enter the traveler’s details, then review and confirm payment on Stripe.",
                    color = MistSlate,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = firstName,
                        onValueChange = { firstName = it; localError = null },
                        label = { Text("First Name") },
                        singleLine = true,
                        colors = liveFlightFieldColors(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("live_traveler_first_input")
                    )
                    OutlinedTextField(
                        value = lastName,
                        onValueChange = { lastName = it; localError = null },
                        label = { Text("Last Name") },
                        singleLine = true,
                        colors = liveFlightFieldColors(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("live_traveler_last_input")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FlightDatePickerField(
                        value = dateOfBirth,
                        label = "Date of Birth",
                        onDateSelected = {
                            dateOfBirth = it
                            localError = null
                        },
                        minDateIso = "1905-01-01",
                        maxDateIso = FlightBookingValidator.todayIsoDate(),
                        isError = localError?.contains("birth", ignoreCase = true) == true,
                        colors = liveFlightFieldColors(),
                        fieldTestTag = "live_traveler_dob_input",
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it; localError = null },
                        label = { Text("Phone (+1...)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        colors = liveFlightFieldColors(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("live_traveler_phone_input")
                    )
                }
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it; localError = null },
                    label = { Text("Email for E-Ticket Receipt") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    colors = liveFlightFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_traveler_email_input")
                )

                val isCreating = checkoutState is LiveFlightCheckoutUiState.CreatingSession
                Button(
                    onClick = {
                        val traveler = TravelerDetails(
                            firstName = firstName,
                            lastName = lastName,
                            dateOfBirth = dateOfBirth,
                            email = email,
                            phone = phone
                        )
                        val err = FlightBookingValidator.validateTraveler(traveler)
                        if (err != null) {
                            localError = err
                        } else {
                            localError = null
                            onStartCheckout(selectedOffer, traveler) { session ->
                                val opened = ExternalAiHandoff.launchTrustedCheckoutUrl(
                                    context,
                                    session.checkoutUrl
                                )
                                if (!opened) {
                                    localError = "Blocked untrusted checkout URL or no browser available."
                                } else {
                                    onFeedback("Secure payment checkout opened. Return here after paying to verify your PNR.")
                                }
                            }
                        }
                    },
                    enabled = !isCreating,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonMint,
                        contentColor = ObsidianVoid,
                        disabledContainerColor = CyberSurfaceHigh,
                        disabledContentColor = MistSlate
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("live_start_checkout_button")
                ) {
                    if (isCreating) {
                        CircularProgressIndicator(
                            color = ObsidianVoid,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Creating Secure Checkout…", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Continue to secure payment",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Order verification / confirmation status banner
            when (checkoutState) {
                LiveFlightCheckoutUiState.Idle, LiveFlightCheckoutUiState.CreatingSession -> Unit
                is LiveFlightCheckoutUiState.ReadyToVerify -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = NeonAmber.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "ORDER ${checkoutState.session.orderId} • ${checkoutState.session.status.label.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonAmber
                            )
                            Text(
                                text = checkoutState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = StarlightWhite
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (checkoutState.session.checkoutUrl.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            if (!ExternalAiHandoff.launchTrustedCheckoutUrl(
                                                    context,
                                                    checkoutState.session.checkoutUrl
                                                )
                                            ) {
                                                localError = "Blocked untrusted checkout URL or no browser available."
                                            }
                                        },
                                        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("live_reopen_checkout_button")
                                    ) {
                                        Text("Reopen Checkout", color = NeonCyan)
                                    }
                                }
                                Button(
                                    onClick = onVerifyOrder,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = NeonMint,
                                        contentColor = ObsidianVoid
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("live_verify_order_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Verify PNR", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                LiveFlightCheckoutUiState.VerifyingOrder -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = NeonCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Checking payment settlement & airline PNR…",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeonCyan
                        )
                    }
                }
                is LiveFlightCheckoutUiState.Pending -> {
                    val isIssuing = checkoutState.order.status == LiveFlightOrderStatus.PAID_ISSUING
                    val accent = if (isIssuing) NeonCyan else NeonAmber
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = accent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("live_checkout_pending_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "ORDER ${checkoutState.order.orderId} • ${checkoutState.order.status.label.uppercase()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent
                                )
                            }
                            Text(
                                text = checkoutState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = StarlightWhite
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!isIssuing && checkoutState.checkoutUrl.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            if (!ExternalAiHandoff.launchTrustedCheckoutUrl(
                                                    context,
                                                    checkoutState.checkoutUrl
                                                )
                                            ) {
                                                localError = "Blocked untrusted checkout URL or no browser available."
                                            }
                                        },
                                        border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.65f)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("live_reopen_checkout_button")
                                    ) {
                                        Text("Reopen Checkout", color = NeonCyan)
                                    }
                                }
                                Button(
                                    onClick = onVerifyOrder,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = accent,
                                        contentColor = ObsidianVoid
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("live_verify_order_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Check Again", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                is LiveFlightCheckoutUiState.Confirmed -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = NeonMint.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, NeonMint),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("live_checkout_confirmed_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = NeonMint,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "LIVE TICKET CONFIRMED • PNR ${checkoutState.order.pnrCode}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeonMint
                                )
                            }
                            Text(
                                text = "${checkoutState.order.carrierName} ${checkoutState.order.flightNumber} • ${checkoutState.order.originCode} → ${checkoutState.order.destCode} (${checkoutState.order.departureDate}). Added to your receipts below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = StarlightWhite
                            )
                            OutlinedButton(
                                onClick = onDismissCheckoutState,
                                border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.6f)),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Book Another Flight", color = NeonMint)
                            }
                        }
                    }
                }
                is LiveFlightCheckoutUiState.PaymentFailed -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = NeonCoral.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("live_checkout_failed_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "ORDER ${checkoutState.orderId} • ${checkoutState.status.label.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonCoral
                            )
                            Text(
                                text = checkoutState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = StarlightWhite
                            )
                            OutlinedButton(
                                onClick = onDismissCheckoutState,
                                border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("live_retry_new_checkout_button")
                            ) {
                                Text("Start New Checkout", color = NeonCoral)
                            }
                        }
                    }
                }
                is LiveFlightCheckoutUiState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = NeonCoral.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = checkoutState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = NeonCoral
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (checkoutState.canRetryVerification) {
                                    Button(
                                        onClick = onVerifyOrder,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = NeonCyan,
                                            contentColor = ObsidianVoid
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("live_retry_verify_button")
                                    ) {
                                        Text("Retry Verification", fontWeight = FontWeight.Bold)
                                    }
                                }
                                OutlinedButton(
                                    onClick = onDismissCheckoutState,
                                    border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.6f)),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text("Dismiss", color = NeonCoral)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveOfferRow(
    offer: LiveFlightOffer,
    isSelected: Boolean,
    highlightTags: List<String> = emptyList(),
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) NeonCyan.copy(alpha = 0.12f) else CyberSurface,
        border = BorderStroke(1.dp, if (isSelected) NeonCyan else SubtleOutline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("live_offer_${offer.offerId}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "${offer.carrierName} • ${offer.flightNumber}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) NeonCyan else StarlightWhite
                )
                if (highlightTags.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        highlightTags.forEach { tag ->
                            val tagColor = when (tag) {
                                "Cheapest" -> NeonMint
                                "Fastest" -> NeonCyan
                                else -> NeonMagenta
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = tagColor.copy(alpha = 0.14f),
                                border = BorderStroke(0.75.dp, tagColor.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tagColor,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
                Text(
                    text = "${offer.originCode} ${offer.departureTime} → ${offer.destCode} ${offer.arrivalTime}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = StarlightWhite
                )
                Text(
                    text = if (offer.returnDate.isBlank()) "Depart ${offer.departureDate}" else
                        "Depart ${offer.departureDate} • Return ${offer.returnDate} ${offer.returnDepartureTime} → ${offer.returnArrivalTime}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MistSlate
                )
                val stopsLabel = if (offer.stops == 0) "Nonstop" else "${offer.stops} stop${if (offer.stops == 1) "" else "s"}"
                Text(
                    text = "${offer.durationLabel} • $stopsLabel • ${offer.cabinClass} • ${offer.baggageSummary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MistSlate
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatCurrencyAmount(offer.totalAmountCents, offer.currency),
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = NeonMint,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isSelected) "Selected" else if (offer.checkoutSupported) "Select" else "Compare",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) NeonCyan else MistSlate
                )
            }
        }
    }
}

@Composable
private fun liveFlightFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = SubtleOutline,
    focusedTextColor = StarlightWhite,
    unfocusedTextColor = StarlightWhite,
    focusedLabelColor = NeonCyan,
    unfocusedLabelColor = MistSlate,
    cursorColor = NeonCyan
)
