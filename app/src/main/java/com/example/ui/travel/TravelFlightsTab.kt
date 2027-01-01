package com.example.ui.travel

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FlightLand
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.ExternalAiHandoff
import com.example.travel.AirlineDirectory
import com.example.travel.AirportDirectory
import com.example.travel.FlightBookingValidator
import com.example.travel.FlightFilterState
import com.example.travel.FlightSearchRequest
import com.example.travel.FlightStopsFilter
import com.example.travel.FlightTripType
import com.example.travel.HostedCheckoutSession
import com.example.travel.LiveFlightCheckoutUiState
import com.example.travel.LiveFlightOffer
import com.example.travel.LiveFlightSearchUiState
import com.example.travel.PassengerBreakdown
import com.example.travel.TimeOfDayFilter
import com.example.travel.TravelFlightFilterEngine
import com.example.travel.TravelFlightSort
import com.example.travel.TravelerDetails
import com.example.ui.components.FlightDatePickerField
import com.example.ui.components.formatCurrencyAmount
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMagenta
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import java.util.Locale

private val cabinOptions = listOf("Economy", "Premium Economy", "Business", "First")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TravelFlightsTab(
    isBackendConfigured: Boolean,
    searchState: LiveFlightSearchUiState,
    selectedOffer: LiveFlightOffer?,
    checkoutState: LiveFlightCheckoutUiState,
    onSearchOffers: (FlightSearchRequest) -> Unit,
    onSelectOffer: (LiveFlightOffer?) -> Unit,
    onStartCheckout: (LiveFlightOffer, TravelerDetails, (HostedCheckoutSession) -> Unit) -> Unit,
    onVerifyOrder: () -> Unit,
    onDismissCheckoutState: () -> Unit,
    onOpenBackendSettings: () -> Unit,
    onFeedback: (String) -> Unit
) {
    val palette = LocalNeonPalette.current
    val context = LocalContext.current

    var tripType by rememberSaveable { mutableStateOf(FlightTripType.ROUND_TRIP) }
    var originQuery by rememberSaveable { mutableStateOf("") }
    var destQuery by rememberSaveable { mutableStateOf("") }
    var originFocused by remember { mutableStateOf(false) }
    var destFocused by remember { mutableStateOf(false) }
    var departureDate by rememberSaveable { mutableStateOf(FlightBookingValidator.defaultDepartureDate(7)) }
    var returnDate by rememberSaveable { mutableStateOf(FlightBookingValidator.defaultDepartureDate(14)) }
    var cabin by rememberSaveable { mutableStateOf("Economy") }
    var adults by rememberSaveable { mutableStateOf(1) }
    var children by rememberSaveable { mutableStateOf(0) }
    var infants by rememberSaveable { mutableStateOf(0) }
    var showPassengers by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    var sortOption by rememberSaveable { mutableStateOf(TravelFlightSort.BEST) }
    var filterState by remember { mutableStateOf(FlightFilterState()) }
    var showFilterSheet by remember { mutableStateOf(false) }

    val passengers = remember(adults, children, infants) { PassengerBreakdown(adults, children, infants) }
    val originSuggestions = remember(originQuery) { AirportDirectory.suggest(originQuery, 5) }
    val destSuggestions = remember(destQuery) { AirportDirectory.suggest(destQuery, 5) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Search Panel Card
        item(key = "flights_search_panel") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Trip type chips
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlightTripType.entries.forEach { type ->
                            val active = tripType == type
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (active) NeonCyan.copy(alpha = 0.16f) else palette.surface,
                                border = BorderStroke(1.dp, if (active) NeonCyan else palette.outline),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable {
                                        tripType = type
                                        localError = null
                                    }
                                    .testTag("travel_trip_type_${type.wireValue}")
                            ) {
                                Text(
                                    text = type.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) NeonCyan else palette.textSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    // Origin / Swap / Destination
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = originQuery,
                            onValueChange = {
                                originQuery = it.take(32)
                                originFocused = true
                                destFocused = false
                                localError = null
                            },
                            label = { Text("From") },
                            placeholder = { Text("SFO") },
                            leadingIcon = { Icon(Icons.Outlined.FlightTakeoff, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                            modifier = Modifier.weight(1f).testTag("travel_origin_input")
                        )
                        IconButton(
                            onClick = {
                                val temp = originQuery
                                originQuery = destQuery
                                destQuery = temp
                                originFocused = false
                                destFocused = false
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("travel_swap_airports_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SwapHoriz,
                                contentDescription = "Swap origin and destination",
                                tint = NeonCyan
                            )
                        }
                        OutlinedTextField(
                            value = destQuery,
                            onValueChange = {
                                destQuery = it.take(32)
                                destFocused = true
                                originFocused = false
                                localError = null
                            },
                            label = { Text("To") },
                            placeholder = { Text("HND") },
                            leadingIcon = { Icon(Icons.Outlined.FlightLand, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                            modifier = Modifier.weight(1f).testTag("travel_dest_input")
                        )
                    }

                    AnimatedVisibility(visible = originFocused && originSuggestions.isNotEmpty()) {
                        AirportSuggestionList(
                            entries = originSuggestions,
                            onSelect = { entry ->
                                originQuery = entry.code
                                originFocused = false
                            }
                        )
                    }
                    AnimatedVisibility(visible = destFocused && destSuggestions.isNotEmpty()) {
                        AirportSuggestionList(
                            entries = destSuggestions,
                            onSelect = { entry ->
                                destQuery = entry.code
                                destFocused = false
                            }
                        )
                    }

                    // Dates
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FlightDatePickerField(
                            value = departureDate,
                            label = "Departure",
                            onDateSelected = {
                                departureDate = it
                                if (returnDate < it) returnDate = it
                                localError = null
                            },
                            fieldTestTag = "travel_departure_date",
                            modifier = Modifier.weight(1f)
                        )
                        if (tripType == FlightTripType.ROUND_TRIP) {
                            FlightDatePickerField(
                                value = returnDate,
                                label = "Return",
                                onDateSelected = {
                                    returnDate = it
                                    localError = null
                                },
                                minDateIso = departureDate,
                                fieldTestTag = "travel_return_date",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Passengers selector row
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clickable { showPassengers = !showPassengers }
                            .testTag("travel_passengers_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Outlined.Person, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "${passengers.summaryLabel} • $cabin",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textPrimary
                                )
                            }
                            Text(
                                text = if (showPassengers) "Done" else "Edit",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeonCyan
                            )
                        }
                    }

                    AnimatedVisibility(visible = showPassengers) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PassengerStepperRow("Adults", "Age 12+", adults, 1..6) { adults = it }
                            PassengerStepperRow("Children", "Age 2–11", children, 0..4) { children = it }
                            PassengerStepperRow("Infants", "Under 2", infants, 0..2) { infants = it }
                            if (children > 0 || infants > 0) {
                                Text(
                                    text = "Note: In-app live fare search sends adults only; use Google Flights handoff for child/infant pricing.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeonAmber
                                )
                            }
                        }
                    }

                    // Cabin class chips
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(cabinOptions, key = { it }) { item ->
                            val active = item == cabin
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (active) NeonMagenta.copy(alpha = 0.16f) else palette.surface,
                                border = BorderStroke(1.dp, if (active) NeonMagenta else palette.outline),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { cabin = item }
                            ) {
                                Text(
                                    text = item,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) NeonMagenta else palette.textSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    localError?.let { err ->
                        Text(text = err, style = MaterialTheme.typography.bodySmall, color = NeonCoral)
                    }

                    val resolvedOrigin = resolveAirportInput(originQuery)
                    val resolvedDest = resolveAirportInput(destQuery)
                    val activeReturn = if (tripType == FlightTripType.ROUND_TRIP) returnDate else null

                    Button(
                        onClick = {
                            val req = FlightSearchRequest(
                                originCode = resolvedOrigin,
                                destCode = resolvedDest,
                                departureDate = departureDate,
                                cabinClass = cabin,
                                adults = adults,
                                returnDate = activeReturn,
                                tripType = tripType.wireValue
                            )
                            val err = FlightBookingValidator.validateSearchRequest(req)
                            if (err != null) {
                                localError = err
                            } else {
                                localError = null
                                originFocused = false
                                destFocused = false
                                if (isBackendConfigured) {
                                    onSearchOffers(req)
                                } else {
                                    val url = AirlineDirectory.buildGoogleFlightsUrl(
                                        originCode = resolvedOrigin,
                                        destCode = resolvedDest,
                                        departureDate = departureDate,
                                        cabinClass = cabin,
                                        returnDate = activeReturn,
                                        adults = adults
                                    )
                                    if (!ExternalAiHandoff.launchCustomTabOrBrowser(context, url)) {
                                        localError = "No browser available to open Google Flights."
                                    }
                                }
                            }
                        },
                        enabled = searchState !is LiveFlightSearchUiState.Searching,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isBackendConfigured) NeonMint else NeonCyan,
                            contentColor = ObsidianVoid
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("travel_search_flights_button")
                    ) {
                        if (searchState is LiveFlightSearchUiState.Searching) {
                            CircularProgressIndicator(color = ObsidianVoid, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Searching Live Fares…", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(
                                imageVector = if (isBackendConfigured) Icons.Outlined.Search else Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isBackendConfigured) "Search Live Flights" else "Search on Google Flights",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (!isBackendConfigured) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surface,
                            border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Live in-app fare inventory requires an HTTPS backend with Duffel credentials.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onOpenBackendSettings) {
                                    Text("Setup", color = NeonAmber)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Results + Filter & Sort Bar
        when (searchState) {
            LiveFlightSearchUiState.Idle, LiveFlightSearchUiState.Searching -> Unit
            is LiveFlightSearchUiState.Empty -> item {
                Text(searchState.message, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
            }
            is LiveFlightSearchUiState.Error -> item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeonCoral.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = searchState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonCoral,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            is LiveFlightSearchUiState.OffersLoaded -> {
                val availableAirlines = searchState.offers.map { it.carrierCode.uppercase(Locale.US) }.distinct().sorted()
                val filteredOffers = TravelFlightFilterEngine.apply(searchState.offers, filterState, sortOption)
                val minPrice = searchState.offers.minOfOrNull { it.totalAmountCents }
                val minDur = searchState.offers.minOfOrNull { FlightBookingValidator.parseDurationMinutes(it.durationLabel) }

                item(key = "flights_filter_sort_bar") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${filteredOffers.size} OF ${searchState.offers.size} FLIGHTS",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = NeonMint
                            )
                            OutlinedButton(
                                onClick = { showFilterSheet = true },
                                border = BorderStroke(1.dp, if (filterState.activeCount > 0) NeonCyan else palette.outline),
                                modifier = Modifier.minimumInteractiveComponentSize().testTag("travel_flight_filters_button")
                            ) {
                                Icon(Icons.Outlined.FilterList, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (filterState.activeCount > 0) "Filters (${filterState.activeCount})" else "Filters"
                                )
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(TravelFlightSort.entries, key = { it.name }) { opt ->
                                val active = opt == sortOption
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (active) NeonMint.copy(alpha = 0.16f) else palette.surfaceElevated,
                                    border = BorderStroke(1.dp, if (active) NeonMint else palette.outline),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable { sortOption = opt }
                                        .testTag("travel_flight_sort_${opt.name.lowercase()}")
                                ) {
                                    Text(
                                        text = opt.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (active) NeonMint else palette.textSecondary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (filteredOffers.isEmpty()) {
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("No flights match your active filters.", color = palette.textSecondary)
                            TextButton(onClick = { filterState = FlightFilterState() }) {
                                Text("Clear filters", color = NeonCyan)
                            }
                        }
                    }
                } else {
                    items(filteredOffers, key = { it.offerId }) { offer ->
                        val isSelected = selectedOffer?.offerId == offer.offerId
                        val tags = buildList {
                            if (minPrice != null && offer.totalAmountCents == minPrice) add("Cheapest")
                            if (minDur != null && minDur < Int.MAX_VALUE &&
                                FlightBookingValidator.parseDurationMinutes(offer.durationLabel) == minDur
                            ) add("Fastest")
                            if (offer.stops == 0) add("Nonstop")
                        }
                        TravelFlightResultCard(
                            offer = offer,
                            isSelected = isSelected,
                            badges = tags,
                            onSelect = { onSelectOffer(if (isSelected) null else offer) },
                            onOpenAirlineSite = {
                                val carrier = AirlineDirectory.findByCode(offer.carrierCode)
                                if (!ExternalAiHandoff.launchTrustedCheckoutUrl(context, carrier.bookingUrl)) {
                                    onFeedback("Unable to open airline booking site.")
                                }
                            }
                        )
                    }
                }
            }
        }

        // Checkout verification status summary if user initiated a booking
        if (checkoutState !is LiveFlightCheckoutUiState.Idle) {
            item(key = "travel_checkout_status") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Lock, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(16.dp))
                            Text(
                                text = when (checkoutState) {
                                    LiveFlightCheckoutUiState.CreatingSession -> "Creating secure checkout session…"
                                    is LiveFlightCheckoutUiState.ReadyToVerify -> checkoutState.message
                                    LiveFlightCheckoutUiState.VerifyingOrder -> "Verifying payment & airline PNR…"
                                    is LiveFlightCheckoutUiState.Pending -> checkoutState.message
                                    is LiveFlightCheckoutUiState.Confirmed -> "Ticket confirmed • PNR ${checkoutState.order.pnrCode}"
                                    is LiveFlightCheckoutUiState.PaymentFailed -> checkoutState.message
                                    is LiveFlightCheckoutUiState.Error -> checkoutState.message
                                    LiveFlightCheckoutUiState.Idle -> ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary
                            )
                        }
                        if (checkoutState is LiveFlightCheckoutUiState.ReadyToVerify || checkoutState is LiveFlightCheckoutUiState.Pending) {
                            TextButton(onClick = onVerifyOrder) { Text("Verify", color = NeonMint) }
                        } else if (checkoutState is LiveFlightCheckoutUiState.Confirmed || checkoutState is LiveFlightCheckoutUiState.PaymentFailed || checkoutState is LiveFlightCheckoutUiState.Error) {
                            TextButton(onClick = onDismissCheckoutState) { Text("Dismiss", color = palette.textSecondary) }
                        }
                    }
                }
            }
        }

        // Direct Official Airline Links
        item(key = "direct_airline_links") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "OFFICIAL AIRLINES",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AirlineDirectory.carriers, key = { it.code }) { carrier ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(1.dp, palette.outline),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable {
                                    if (!ExternalAiHandoff.launchTrustedCheckoutUrl(context, carrier.bookingUrl)) {
                                        onFeedback("Unable to open ${carrier.name}.")
                                    }
                                }
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(carrier.code, style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily), color = NeonCyan)
                                Text(
                                    text = carrier.name.substringBefore(" ("),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    if (showFilterSheet) {
        val availableAirlines = (searchState as? LiveFlightSearchUiState.OffersLoaded)
            ?.offers?.map { it.carrierCode.uppercase(Locale.US) }?.distinct()?.sorted().orEmpty()
        ModalBottomSheet(onDismissRequest = { showFilterSheet = false }) {
            FlightFilterSheetContent(
                filter = filterState,
                availableAirlines = availableAirlines,
                onChange = { filterState = it },
                onClear = { filterState = FlightFilterState() },
                onApply = { showFilterSheet = false }
            )
        }
    }
}

@Composable
private fun AirportSuggestionList(
    entries: List<com.example.travel.AirportEntry>,
    onSelect: (com.example.travel.AirportEntry) -> Unit
) {
    val palette = LocalNeonPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            entries.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable { onSelect(entry) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.city, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                        Text(entry.name, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        text = entry.code,
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily, fontWeight = FontWeight.Bold),
                        color = NeonCyan
                    )
                }
                HorizontalDivider(color = palette.outline.copy(alpha = 0.4f))
            }
        }
    }
}

@Composable
private fun PassengerStepperRow(
    label: String,
    subtitle: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit
) {
    val palette = LocalNeonPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(
                onClick = { if (value > range.first) onChange(value - 1) },
                enabled = value > range.first,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Outlined.Remove, contentDescription = "Remove $label")
            }
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = palette.textPrimary
            )
            IconButton(
                onClick = { if (value < range.last) onChange(value + 1) },
                enabled = value < range.last,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Add $label")
            }
        }
    }
}

@Composable
private fun TravelFlightResultCard(
    offer: LiveFlightOffer,
    isSelected: Boolean,
    badges: List<String>,
    onSelect: () -> Unit,
    onOpenAirlineSite: () -> Unit
) {
    val palette = LocalNeonPalette.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) NeonCyan.copy(alpha = 0.10f) else palette.surfaceElevated,
        border = BorderStroke(1.dp, if (isSelected) NeonCyan else palette.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .testTag("travel_flight_card_${offer.offerId}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${offer.carrierName} • ${offer.flightNumber}",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatCurrencyAmount(offer.totalAmountCents, offer.currency),
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily, fontWeight = FontWeight.Bold),
                    color = NeonMint
                )
            }
            if (badges.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    badges.forEach { badge ->
                        val color = when (badge) {
                            "Cheapest" -> NeonMint
                            "Fastest" -> NeonCyan
                            else -> NeonMagenta
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = color.copy(alpha = 0.14f),
                            border = BorderStroke(0.75.dp, color.copy(alpha = 0.55f))
                        ) {
                            Text(badge, style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                    }
                }
            }
            Text(
                text = "${offer.originCode} ${offer.departureTime.ifBlank { "--:--" }}  →  ${offer.destCode} ${offer.arrivalTime.ifBlank { "--:--" }}",
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                color = palette.textPrimary
            )
            val stopsLabel = if (offer.stops == 0) "Nonstop" else "${offer.stops} stop${if (offer.stops == 1) "" else "s"}"
            Text(
                text = listOfNotNull(offer.durationLabel.takeIf { it.isNotBlank() }, stopsLabel, offer.cabinClass, offer.baggageSummary).joinToString(" • "),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onOpenAirlineSite, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Text("Airline Booking", color = NeonCyan)
                }
            }
        }
    }
}

@Composable
private fun FlightFilterSheetContent(
    filter: FlightFilterState,
    availableAirlines: List<String>,
    onChange: (FlightFilterState) -> Unit,
    onClear: () -> Unit,
    onApply: () -> Unit
) {
    val palette = LocalNeonPalette.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Flight Filters", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            TextButton(onClick = onClear) { Text("Clear all") }
        }
        Text("Stops", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(FlightStopsFilter.entries, key = { it.name }) { s ->
                val active = filter.stops == s
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (active) NeonCyan.copy(alpha = 0.16f) else palette.surfaceElevated,
                    border = BorderStroke(1.dp, if (active) NeonCyan else palette.outline),
                    modifier = Modifier.minimumInteractiveComponentSize().clickable { onChange(filter.copy(stops = s)) }
                ) {
                    Text(s.label, style = MaterialTheme.typography.labelMedium, color = if (active) NeonCyan else palette.textSecondary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }
        Text("Departure Time", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(TimeOfDayFilter.entries, key = { it.name }) { window ->
                val active = filter.departureWindow == window
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (active) NeonCyan.copy(alpha = 0.16f) else palette.surfaceElevated,
                    border = BorderStroke(1.dp, if (active) NeonCyan else palette.outline),
                    modifier = Modifier.minimumInteractiveComponentSize().clickable { onChange(filter.copy(departureWindow = window)) }
                ) {
                    Text(window.label, style = MaterialTheme.typography.labelMedium, color = if (active) NeonCyan else palette.textSecondary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }
        Text("Max Price (USD)", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf<Int?>(null, 300, 600, 1000, 1800), key = { it ?: -1 }) { cap ->
                val active = filter.maxPriceDollars == cap
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (active) NeonMint.copy(alpha = 0.16f) else palette.surfaceElevated,
                    border = BorderStroke(1.dp, if (active) NeonMint else palette.outline),
                    modifier = Modifier.minimumInteractiveComponentSize().clickable { onChange(filter.copy(maxPriceDollars = cap)) }
                ) {
                    Text(cap?.let { "$$it" } ?: "Any", style = MaterialTheme.typography.labelMedium, color = if (active) NeonMint else palette.textSecondary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }
        if (availableAirlines.isNotEmpty()) {
            Text("Airlines", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(availableAirlines, key = { it }) { code ->
                    val active = code in filter.selectedAirlines
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (active) NeonMagenta.copy(alpha = 0.16f) else palette.surfaceElevated,
                        border = BorderStroke(1.dp, if (active) NeonMagenta else palette.outline),
                        modifier = Modifier.minimumInteractiveComponentSize().clickable {
                            val next = if (active) filter.selectedAirlines - code else filter.selectedAirlines + code
                            onChange(filter.copy(selectedAirlines = next))
                        }
                    ) {
                        Text(code, style = MaterialTheme.typography.labelMedium, color = if (active) NeonMagenta else palette.textSecondary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                }
            }
        }
        Button(
            onClick = onApply,
            colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianVoid),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) {
            Text("Show Flights", fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

private fun resolveAirportInput(raw: String): String {
    val clean = raw.trim().uppercase(Locale.US)
    if (clean.length == 3 && clean.all { it in 'A'..'Z' }) return clean
    return AirportDirectory.suggest(raw, 1).firstOrNull()?.code ?: clean.filter { it.isLetter() }.take(3)
}
