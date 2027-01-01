package com.example.ui.travel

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.ai.ExternalAiHandoff
import com.example.travel.AirportDirectory
import com.example.travel.FlightBookingValidator
import com.example.travel.HotelDirectory
import com.example.travel.HotelFilterEngine
import com.example.travel.HotelFilterState
import com.example.travel.HotelOffer
import com.example.travel.HotelSearchRequest
import com.example.travel.HotelSearchUiState
import com.example.travel.HotelSearchValidator
import com.example.travel.HotelSortOption
import com.example.ui.components.FlightDatePickerField
import com.example.ui.components.formatCurrencyAmount
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCoral
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TravelHotelsTab(
    isBackendConfigured: Boolean,
    searchState: HotelSearchUiState,
    onSearchHotels: (HotelSearchRequest) -> Unit,
    onOpenBackendSettings: () -> Unit,
    onFeedback: (String) -> Unit
) {
    val palette = LocalNeonPalette.current
    val context = LocalContext.current

    var destination by rememberSaveable { mutableStateOf("") }
    var checkIn by rememberSaveable { mutableStateOf(FlightBookingValidator.defaultDepartureDate(7)) }
    var checkOut by rememberSaveable { mutableStateOf(FlightBookingValidator.defaultDepartureDate(10)) }
    var guests by rememberSaveable { mutableIntStateOf(2) }
    var rooms by rememberSaveable { mutableIntStateOf(1) }
    var localError by remember { mutableStateOf<String?>(null) }

    var sortOption by rememberSaveable { mutableStateOf(HotelSortOption.LOWEST_PRICE) }
    var filterState by remember { mutableStateOf(HotelFilterState()) }
    var showFilterSheet by remember { mutableStateOf(false) }

    val nights = remember(checkIn, checkOut) { HotelSearchValidator.calculateNights(checkIn, checkOut) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "hotels_search_panel") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.42f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = destination,
                        onValueChange = {
                            destination = it.take(80)
                            localError = null
                        },
                        label = { Text("Destination city or IATA code") },
                        placeholder = { Text("e.g. Tokyo or TYO") },
                        leadingIcon = { Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("travel_hotel_destination_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FlightDatePickerField(
                            value = checkIn,
                            label = "Check-in",
                            onDateSelected = {
                                checkIn = it
                                if (checkOut <= it) {
                                    checkOut = FlightBookingValidator.defaultDepartureDate(1, it)
                                }
                                localError = null
                            },
                            fieldTestTag = "travel_hotel_checkin_date",
                            modifier = Modifier.weight(1f)
                        )
                        FlightDatePickerField(
                            value = checkOut,
                            label = "Check-out",
                            onDateSelected = {
                                checkOut = it
                                localError = null
                            },
                            minDateIso = FlightBookingValidator.defaultDepartureDate(1, checkIn),
                            fieldTestTag = "travel_hotel_checkout_date",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CompactStepper("Guests", guests, 1..9, Modifier.weight(1f)) { guests = it }
                        CompactStepper("Rooms", rooms, 1..6, Modifier.weight(1f)) { rooms = it }
                    }

                    if (nights > 0) {
                        Text(
                            text = "$nights night${if (nights == 1) "" else "s"} • $guests guest${if (guests == 1) "" else "s"} • $rooms room${if (rooms == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonMint
                        )
                    }

                    localError?.let { err ->
                        Text(text = err, style = MaterialTheme.typography.bodySmall, color = NeonCoral)
                    }

                    Button(
                        onClick = {
                            val req = HotelSearchRequest(
                                destination = destination,
                                checkIn = checkIn,
                                checkOut = checkOut,
                                guests = guests,
                                rooms = rooms,
                                cityCode = AirportDirectory.resolveCityCode(destination)
                            )
                            val err = HotelSearchValidator.validate(req)
                            if (err != null) {
                                localError = err
                            } else {
                                localError = null
                                if (isBackendConfigured) {
                                    onSearchHotels(req)
                                } else {
                                    val url = HotelDirectory.buildGoogleHotelsUrl(destination, checkIn, checkOut, guests, rooms)
                                    if (!ExternalAiHandoff.launchCustomTabOrBrowser(context, url)) {
                                        localError = "No browser available to open Google Hotels."
                                    }
                                }
                            }
                        },
                        enabled = searchState !is HotelSearchUiState.Searching,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isBackendConfigured) NeonMint else NeonCyan,
                            contentColor = ObsidianVoid
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("travel_search_hotels_button")
                    ) {
                        if (searchState is HotelSearchUiState.Searching) {
                            CircularProgressIndicator(color = ObsidianVoid, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Searching Stays…", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(
                                imageVector = if (isBackendConfigured) Icons.Outlined.Search else Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isBackendConfigured) "Search Live Hotels" else "Search on Google Hotels",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            val url = HotelDirectory.buildGoogleHotelsUrl(destination.ifBlank { "New York" }, checkIn, checkOut, guests, rooms)
                            if (!ExternalAiHandoff.launchCustomTabOrBrowser(context, url)) {
                                onFeedback("No browser available to open Google Hotels.")
                            }
                        },
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("travel_open_google_hotels_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Compare on Google Hotels")
                    }
                }
            }
        }

        when (searchState) {
            HotelSearchUiState.Idle, HotelSearchUiState.Searching -> Unit
            is HotelSearchUiState.NotConfigured -> item(key = "hotels_not_configured") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Hotel Provider Setup Required", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = NeonAmber)
                        Text(searchState.message, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                        OutlinedButton(onClick = onOpenBackendSettings, border = BorderStroke(1.dp, NeonAmber.copy(alpha = 0.6f))) {
                            Text("Open Backend Settings", color = NeonAmber)
                        }
                    }
                }
            }
            is HotelSearchUiState.Empty -> item {
                Text(searchState.message, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
            }
            is HotelSearchUiState.Error -> item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeonCoral.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, NeonCoral.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(searchState.message, style = MaterialTheme.typography.bodySmall, color = NeonCoral, modifier = Modifier.padding(12.dp))
                }
            }
            is HotelSearchUiState.OffersLoaded -> {
                val filtered = HotelFilterEngine.apply(searchState.offers, filterState, sortOption)
                item(key = "hotels_filter_sort_bar") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${filtered.size} OF ${searchState.offers.size} STAYS • ${searchState.provider.uppercase(Locale.US)}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = NeonMint
                            )
                            OutlinedButton(
                                onClick = { showFilterSheet = true },
                                border = BorderStroke(1.dp, if (filterState.activeCount > 0) NeonMint else palette.outline),
                                modifier = Modifier.minimumInteractiveComponentSize().testTag("travel_hotel_filters_button")
                            ) {
                                Icon(Icons.Outlined.FilterList, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (filterState.activeCount > 0) "Filters (${filterState.activeCount})" else "Filters")
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(HotelSortOption.entries, key = { it.name }) { opt ->
                                val active = opt == sortOption
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (active) NeonMint.copy(alpha = 0.16f) else palette.surfaceElevated,
                                    border = BorderStroke(1.dp, if (active) NeonMint else palette.outline),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable { sortOption = opt }
                                        .testTag("travel_hotel_sort_${opt.name.lowercase()}")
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

                if (filtered.isEmpty()) {
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("No hotels match your active filters.", color = palette.textSecondary)
                            TextButton(onClick = { filterState = HotelFilterState() }) {
                                Text("Clear filters", color = NeonMint)
                            }
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { hotel ->
                        TravelHotelResultCard(
                            hotel = hotel,
                            onOpenBooking = {
                                val target = hotel.bookingUrl
                                    ?: HotelDirectory.buildGoogleHotelsUrl(hotel.name, checkIn, checkOut, guests, rooms)
                                if (!ExternalAiHandoff.launchCustomTabOrBrowser(context, target)) {
                                    onFeedback("Unable to open hotel details.")
                                }
                            }
                        )
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    if (showFilterSheet) {
        ModalBottomSheet(onDismissRequest = { showFilterSheet = false }) {
            HotelFilterSheetContent(
                filter = filterState,
                onChange = { filterState = it },
                onClear = { filterState = HotelFilterState() },
                onApply = { showFilterSheet = false }
            )
        }
    }
}

@Composable
private fun CompactStepper(
    label: String,
    value: Int,
    range: IntRange,
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit
) {
    val palette = LocalNeonPalette.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.outline),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = palette.textSecondary, modifier = Modifier.padding(start = 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { if (value > range.first) onChange(value - 1) },
                    enabled = value > range.first,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.Remove, contentDescription = "Decrease $label", modifier = Modifier.size(16.dp))
                }
                Text(value.toString(), style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily), color = palette.textPrimary)
                IconButton(
                    onClick = { if (value < range.last) onChange(value + 1) },
                    enabled = value < range.last,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "Increase $label", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun TravelHotelResultCard(
    hotel: HotelOffer,
    onOpenBooking: () -> Unit
) {
    val palette = LocalNeonPalette.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(1.dp, palette.outline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("travel_hotel_card_${hotel.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!hotel.imageUrl.isNullOrBlank()) {
                AsyncImage(
                    model = hotel.imageUrl,
                    contentDescription = hotel.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(12.dp))
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Hotel, contentDescription = null, tint = NeonMint, modifier = Modifier.size(16.dp))
                        Text(
                            text = hotel.name,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = palette.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    hotel.location?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        hotel.rating?.let { rating ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Icon(Icons.Outlined.Star, contentDescription = null, tint = NeonAmber, modifier = Modifier.size(14.dp))
                                Text(String.format(Locale.US, "%.1f", rating), style = MaterialTheme.typography.labelSmall, color = NeonAmber)
                            }
                        }
                        hotel.distanceKm?.let { km ->
                            Text("${String.format(Locale.US, "%.1f", km)} km", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    val nightly = hotel.pricePerNightCents
                    val currency = hotel.currency ?: "USD"
                    Text(
                        text = if (nightly != null) formatCurrencyAmount(nightly, currency) else "Check rate",
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily, fontWeight = FontWeight.Bold),
                        color = NeonMint
                    )
                    if (nightly != null) {
                        Text("per night", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                    }
                    hotel.totalPriceCents?.let { total ->
                        Text("${formatCurrencyAmount(total, currency)} total", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                    }
                }
            }

            hotel.roomInfo?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            hotel.cancellationInfo?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = NeonCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (hotel.amenities.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(hotel.amenities.take(5), key = { it }) { amenity ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = palette.surface,
                            border = BorderStroke(0.75.dp, palette.outline)
                        ) {
                            Text(amenity, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(
                    onClick = onOpenBooking,
                    border = BorderStroke(1.dp, NeonMint.copy(alpha = 0.65f)),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(if (hotel.bookingUrl != null) "Book Stay" else "View Stay", color = NeonMint)
                }
            }
        }
    }
}

@Composable
private fun HotelFilterSheetContent(
    filter: HotelFilterState,
    onChange: (HotelFilterState) -> Unit,
    onClear: () -> Unit,
    onApply: () -> Unit
) {
    val palette = LocalNeonPalette.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Hotel Filters", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            TextButton(onClick = onClear) { Text("Clear all") }
        }
        Text("Max Price / Night (USD)", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf<Int?>(null, 150, 250, 400, 600), key = { it ?: -1 }) { cap ->
                val active = filter.maxPricePerNightDollars == cap
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (active) NeonMint.copy(alpha = 0.16f) else palette.surfaceElevated,
                    border = BorderStroke(1.dp, if (active) NeonMint else palette.outline),
                    modifier = Modifier.minimumInteractiveComponentSize().clickable { onChange(filter.copy(maxPricePerNightDollars = cap)) }
                ) {
                    Text(cap?.let { "$$it" } ?: "Any", style = MaterialTheme.typography.labelMedium, color = if (active) NeonMint else palette.textSecondary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }
        Text("Minimum Rating", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf<Double?>(null, 3.0, 4.0, 4.5), key = { it?.toString() ?: "any" }) { min ->
                val active = filter.minRating == min
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (active) NeonAmber.copy(alpha = 0.16f) else palette.surfaceElevated,
                    border = BorderStroke(1.dp, if (active) NeonAmber else palette.outline),
                    modifier = Modifier.minimumInteractiveComponentSize().clickable { onChange(filter.copy(minRating = min)) }
                ) {
                    Text(min?.let { "${it}+ stars" } ?: "Any", style = MaterialTheme.typography.labelMedium, color = if (active) NeonAmber else palette.textSecondary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }
        Text("Amenities", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(HotelDirectory.commonAmenities, key = { it }) { item ->
                val active = item in filter.requiredAmenities
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (active) NeonCyan.copy(alpha = 0.16f) else palette.surfaceElevated,
                    border = BorderStroke(1.dp, if (active) NeonCyan else palette.outline),
                    modifier = Modifier.minimumInteractiveComponentSize().clickable {
                        val next = if (active) filter.requiredAmenities - item else filter.requiredAmenities + item
                        onChange(filter.copy(requiredAmenities = next))
                    }
                ) {
                    Text(item, style = MaterialTheme.typography.labelMedium, color = if (active) NeonCyan else palette.textSecondary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }
        Button(
            onClick = onApply,
            colors = ButtonDefaults.buttonColors(containerColor = NeonMint, contentColor = ObsidianVoid),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) {
            Text("Show Hotels", fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
