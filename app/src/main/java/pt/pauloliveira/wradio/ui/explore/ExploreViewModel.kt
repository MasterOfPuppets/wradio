package pt.pauloliveira.wradio.ui.explore

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pt.pauloliveira.wradio.data.logo.StationLogoLoader
import pt.pauloliveira.wradio.data.remote.source.SearchResult
import pt.pauloliveira.wradio.data.remote.source.UnifiedSearchDataSource
import pt.pauloliveira.wradio.domain.model.Source
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationRepository
import pt.pauloliveira.wradio.domain.repository.SourceConfigRepository
import pt.pauloliveira.wradio.service.connection.WRadioPlayerClient
import pt.pauloliveira.wradio.ui.common.WhileUiSubscribed
import javax.inject.Inject

private const val TAG = "ExploreViewModel"
private const val SOURCE_LABEL_LENGTH = 2

@HiltViewModel
class ExploreViewModel @Inject constructor(
    private val repository: StationRepository,
    private val playerClient: WRadioPlayerClient,
    private val sourceConfigRepository: SourceConfigRepository,
    private val unifiedSearchDataSource: UnifiedSearchDataSource,
    private val logoLoader: StationLogoLoader
) : ViewModel() {

    init {
        viewModelScope.launch {
            sourceConfigRepository.refreshFromRemote()
        }
    }

    // The logo download delays the insert, so the same station could be imported again meanwhile.
    private val importsInProgress = mutableSetOf<String>()

    private val _remoteResults = MutableStateFlow<List<SearchResult>>(emptyList())
    private val _searchState = MutableStateFlow<ExploreUiState>(ExploreUiState.Idle)
    val uiState: StateFlow<ExploreUiState> = combine(
        _searchState,
        _remoteResults,
        repository.getAllStations()
    ) { searchState, remoteList, localList ->

        if (searchState is ExploreUiState.Loading || searchState is ExploreUiState.Error) {
            return@combine searchState
        }

        if (remoteList.isEmpty()) {
            searchState
        } else {
            val wrappers = remoteList.map { result ->
                val remote = result.station
                val status = statusOf(remote, localList)

                val sourceLabel = sourceIdToLabel(result.sourceId)
                ExploreStationWrapper(remote, status, sourceLabel)
            }

            // Only show source labels if results come from multiple providers
            val distinctLabels = wrappers.map { it.sourceLabel }.distinct()
            val finalWrappers = if (distinctLabels.size <= 1) {
                wrappers.map { it.copy(sourceLabel = "") }
            } else {
                wrappers
            }

            ExploreUiState.Success(finalWrappers)
        }
    }.stateIn(
        scope = viewModelScope,
        started = WhileUiSubscribed,
        initialValue = ExploreUiState.Idle
    )

    // Matched by UUID only: a station the user renamed or re-pointed is still the same saved station.
    private fun statusOf(remote: Station, localStations: List<Station>): StationStatus =
        if (localStations.any { it.uuid == remote.uuid }) StationStatus.Saved else StationStatus.NotSaved

    fun search(query: String) {
        if (query.isBlank()) return

        viewModelScope.launch {
            _searchState.value = ExploreUiState.Loading

            try {
                val results = unifiedSearchDataSource.search(query)

                if (results.isEmpty()) {
                    _searchState.value = ExploreUiState.Error.NoResults(query)
                    _remoteResults.value = emptyList()
                } else {
                    _remoteResults.value = results
                    _searchState.value = ExploreUiState.Idle
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Search failed", e)
                _searchState.value = ExploreUiState.Error.Network
                _remoteResults.value = emptyList()
            }
        }
    }

    fun previewStation(station: Station) {
        viewModelScope.launch {
            playerClient.play(station, preview = true)
        }
    }

    fun importStation(station: Station) {
        if (!importsInProgress.add(station.uuid)) return
        viewModelScope.launch {
            try {
                importIfNotSaved(station)
            } finally {
                importsInProgress.remove(station.uuid)
            }
        }
    }

    private suspend fun importIfNotSaved(station: Station) {
        if (repository.getStation(station.uuid) != null) return
        playerClient.stopAndClear()
        repository.importStation(withDownloadedLogo(station))
    }

    private suspend fun withDownloadedLogo(station: Station): Station {
        if (station.logoBlob != null || station.faviconUrl.isNullOrBlank()) return station
        val blob = logoLoader.fromUrl(station.faviconUrl, preserveAspect = isFromWebPage(station))
        return station.copy(logoBlob = blob)
    }

    /** Explore results flagged as manual come from the web page scraper, whose logos are often wide banners. */
    private fun isFromWebPage(station: Station): Boolean = station.isManuallyAdded

    private fun sourceIdToLabel(sourceId: String): String {
        return when {
            sourceId == UnifiedSearchDataSource.WEB_PAGE_SOURCE_ID -> "WEB"
            sourceId.startsWith(Source.PARSER_RADIO_BROWSER) -> "RB"
            sourceId.startsWith(Source.PARSER_SHOUTCAST) -> "SC"
            sourceId.startsWith("icecast") -> "IC"
            else -> sourceId.take(SOURCE_LABEL_LENGTH).uppercase()
        }
    }
}