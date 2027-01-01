package com.example.travel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns hotel search state and lifecycle cleanly inside NeonViewModel without adding bloat.
 */
class HotelBookingDelegate(
    private val scope: CoroutineScope,
    private val isBackendConfigured: () -> Boolean,
    private val searchHotelsCall: suspend (HotelSearchRequest) -> LiveFlightResult<HotelSearchResponseData>
) {
    private val _searchState = MutableStateFlow<HotelSearchUiState>(HotelSearchUiState.Idle)
    val searchState: StateFlow<HotelSearchUiState> = _searchState.asStateFlow()

    private var searchJob: Job? = null

    fun searchHotels(request: HotelSearchRequest) {
        if (!isBackendConfigured()) {
            _searchState.value = HotelSearchUiState.NotConfigured(HotelBookingClient.NOT_CONFIGURED_MESSAGE)
            return
        }
        val validationError = HotelSearchValidator.validate(request)
        if (validationError != null) {
            _searchState.value = HotelSearchUiState.Error(validationError)
            return
        }
        searchJob?.cancel()
        _searchState.value = HotelSearchUiState.Searching
        searchJob = scope.launch {
            val result = searchHotelsCall(request)
            ensureActive()
            _searchState.value = when (result) {
                is LiveFlightResult.Success -> {
                    if (result.data.offers.isEmpty()) {
                        HotelSearchUiState.Empty("No live hotel stays matched those dates and destination.")
                    } else {
                        HotelSearchUiState.OffersLoaded(
                            offers = result.data.offers,
                            provider = result.data.provider,
                            nights = result.data.nights,
                            cached = result.data.cached
                        )
                    }
                }
                is LiveFlightResult.NotConfigured -> HotelSearchUiState.NotConfigured(result.message)
                is LiveFlightResult.Failure -> HotelSearchUiState.Error(result.message)
            }
        }
    }

    fun clear() {
        searchJob?.cancel()
        _searchState.value = HotelSearchUiState.Idle
    }
}
