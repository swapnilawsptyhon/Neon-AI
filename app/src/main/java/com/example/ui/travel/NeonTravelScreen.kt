package com.example.ui.travel

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.travel.FlightSearchRequest
import com.example.travel.HostedCheckoutSession
import com.example.travel.HotelSearchRequest
import com.example.travel.HotelSearchUiState
import com.example.travel.LiveFlightCheckoutUiState
import com.example.travel.LiveFlightOffer
import com.example.travel.LiveFlightSearchUiState
import com.example.travel.TravelerDetails
import com.example.ui.theme.LocalNeonPalette
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonMint
import com.example.ui.theme.ObsidianVoid

enum class NeonTravelSection(val label: String) {
    FLIGHTS("Flights"),
    HOTELS("Hotels")
}

@Composable
fun NeonTravelScreen(
    isBackendConfigured: Boolean,
    flightSearchState: LiveFlightSearchUiState,
    selectedFlightOffer: LiveFlightOffer?,
    flightCheckoutState: LiveFlightCheckoutUiState,
    hotelSearchState: HotelSearchUiState,
    onSearchFlights: (FlightSearchRequest) -> Unit,
    onSelectFlightOffer: (LiveFlightOffer?) -> Unit,
    onStartFlightCheckout: (LiveFlightOffer, TravelerDetails, (HostedCheckoutSession) -> Unit) -> Unit,
    onVerifyFlightOrder: () -> Unit,
    onDismissFlightCheckoutState: () -> Unit,
    onSearchHotels: (HotelSearchRequest) -> Unit,
    onOpenBackendSettings: () -> Unit,
    onFeedback: (String) -> Unit,
    onClose: () -> Unit,
    initialSection: NeonTravelSection = NeonTravelSection.FLIGHTS,
    modifier: Modifier = Modifier
) {
    val palette = LocalNeonPalette.current
    var activeSection by rememberSaveable(initialSection) { mutableStateOf(initialSection) }

    BackHandler(onBack = onClose)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("travel_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.web_screen_back),
                            tint = palette.textPrimary
                        )
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.travel_hub_title),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = palette.textPrimary
                        )
                        Text(
                            text = stringResource(R.string.travel_hub_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = (if (isBackendConfigured) NeonMint else NeonAmber).copy(alpha = 0.14f),
                        border = BorderStroke(
                            1.dp,
                            (if (isBackendConfigured) NeonMint else NeonAmber).copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onOpenBackendSettings)
                            .testTag("travel_backend_status_pill")
                    ) {
                        Text(
                            text = if (isBackendConfigured) "LIVE API" else "DIRECT",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (isBackendConfigured) NeonMint else NeonAmber,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    IconButton(
                        onClick = onOpenBackendSettings,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("travel_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.travel_configure_providers),
                            tint = palette.accentBlue
                        )
                    }
                }
            }

            // Hero Artwork Header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(112.dp)
                    .clip(RoundedCornerShape(20.dp))
            ) {
                val bannerRes = if (activeSection == NeonTravelSection.FLIGHTS) {
                    R.drawable.img_travel_hero_banner_1798837425563
                } else {
                    R.drawable.img_travel_hotels_banner_1798837426980
                }
                Image(
                    painter = painterResource(id = bannerRes),
                    contentDescription = if (activeSection == NeonTravelSection.FLIGHTS) {
                        stringResource(R.string.cd_travel_flights_banner)
                    } else {
                        stringResource(R.string.cd_travel_hotels_banner)
                    },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    ObsidianVoid.copy(alpha = 0.88f),
                                    ObsidianVoid.copy(alpha = 0.42f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (activeSection == NeonTravelSection.FLIGHTS) {
                            stringResource(R.string.travel_flights_hero_title)
                        } else {
                            stringResource(R.string.travel_hotels_hero_title)
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                    Text(
                        text = if (activeSection == NeonTravelSection.FLIGHTS) {
                            stringResource(R.string.travel_flights_hero_desc)
                        } else {
                            stringResource(R.string.travel_hotels_hero_desc)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.86f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Segmented Switcher: Flights | Hotels
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, palette.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    NeonTravelSection.entries.forEach { section ->
                        val active = activeSection == section
                        val accent = if (section == NeonTravelSection.FLIGHTS) NeonCyan else NeonMint
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) accent.copy(alpha = 0.18f) else Color.Transparent,
                            border = if (active) BorderStroke(1.dp, accent.copy(alpha = 0.7f)) else null,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clickable { activeSection = section }
                                .testTag("travel_tab_${section.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (section == NeonTravelSection.FLIGHTS) {
                                        Icons.Outlined.FlightTakeoff
                                    } else {
                                        Icons.Outlined.Hotel
                                    },
                                    contentDescription = null,
                                    tint = if (active) accent else palette.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = section.label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (active) accent else palette.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            AnimatedContent(
                targetState = activeSection,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "travel_section_switch",
                modifier = Modifier.weight(1f)
            ) { section ->
                when (section) {
                    NeonTravelSection.FLIGHTS -> TravelFlightsTab(
                        isBackendConfigured = isBackendConfigured,
                        searchState = flightSearchState,
                        selectedOffer = selectedFlightOffer,
                        checkoutState = flightCheckoutState,
                        onSearchOffers = onSearchFlights,
                        onSelectOffer = onSelectFlightOffer,
                        onStartCheckout = onStartFlightCheckout,
                        onVerifyOrder = onVerifyFlightOrder,
                        onDismissCheckoutState = onDismissFlightCheckoutState,
                        onOpenBackendSettings = onOpenBackendSettings,
                        onFeedback = onFeedback
                    )
                    NeonTravelSection.HOTELS -> TravelHotelsTab(
                        isBackendConfigured = isBackendConfigured,
                        searchState = hotelSearchState,
                        onSearchHotels = onSearchHotels,
                        onOpenBackendSettings = onOpenBackendSettings,
                        onFeedback = onFeedback
                    )
                }
            }
        }
    }
}
