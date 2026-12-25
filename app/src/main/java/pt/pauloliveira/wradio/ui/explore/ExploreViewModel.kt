package pt.pauloliveira.wradio.ui.explore

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Build
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.pauloliveira.wradio.data.remote.source.SearchResult
import pt.pauloliveira.wradio.data.remote.source.UnifiedSearchDataSource
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationRepository
import pt.pauloliveira.wradio.domain.repository.SourceConfigRepository
import pt.pauloliveira.wradio.service.connection.WRadioPlayerClient
import java.io.ByteArrayOutputStream
import java.net.URL
import javax.inject.Inject
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import kotlin.math.roundToInt

private const val TAG = "ExploreViewModel"
private const val LOGO_SIZE = 128

@HiltViewModel
class ExploreViewModel @Inject constructor(
    private val repository: StationRepository,
    private val playerClient: WRadioPlayerClient,
    private val sourceConfigRepository: SourceConfigRepository,
    private val unifiedSearchDataSource: UnifiedSearchDataSource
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
        started = SharingStarted.WhileSubscribed(5000),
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
        val blob = downloadAndResizeLogo(station.faviconUrl, preserveAspect = isFromWebPage(station))
        return station.copy(logoBlob = blob)
    }

    /** Explore results flagged as manual come from the web page scraper, whose logos are often wide banners. */
    private fun isFromWebPage(station: Station): Boolean = station.isManuallyAdded

    private suspend fun downloadAndResizeLogo(url: String, preserveAspect: Boolean): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val connection = URL(url).openConnection().apply {
                connectTimeout = 5000
                readTimeout = 5000
            }
            val bytes = connection.getInputStream().use { it.readBytes() }
            val original = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
            val resized = if (preserveAspect) fitToSquare(original) else cropToSquare(original)

            val outputStream = ByteArrayOutputStream()
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
            resized.compress(format, 80, outputStream)
            resized.recycle()

            outputStream.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun cropToSquare(original: Bitmap): Bitmap {
        val cropSize = minOf(original.width, original.height)
        val xOffset = (original.width - cropSize) / 2
        val yOffset = (original.height - cropSize) / 2
        val cropped = Bitmap.createBitmap(original, xOffset, yOffset, cropSize, cropSize)
        val resized = cropped.scale(LOGO_SIZE, LOGO_SIZE)
        if (cropped != original) original.recycle()
        if (resized != cropped) cropped.recycle()
        return resized
    }

    /** Scales the whole image into the square and pads the rest with transparency. */
    private fun fitToSquare(original: Bitmap): Bitmap {
        val scale = LOGO_SIZE.toFloat() / maxOf(original.width, original.height)
        val width = (original.width * scale).roundToInt().coerceAtLeast(1)
        val height = (original.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = original.scale(width, height)
        val square = createBitmap(LOGO_SIZE, LOGO_SIZE)
        Canvas(square).drawBitmap(scaled, (LOGO_SIZE - width) / 2f, (LOGO_SIZE - height) / 2f, null)
        if (scaled != original) scaled.recycle()
        original.recycle()
        return square
    }

    private fun sourceIdToLabel(sourceId: String): String {
        return when {
            sourceId == UnifiedSearchDataSource.WEB_PAGE_SOURCE_ID -> "WEB"
            sourceId.startsWith("radio-browser") -> "RB"
            sourceId.startsWith("shoutcast") -> "SC"
            sourceId.startsWith("icecast") -> "IC"
            else -> sourceId.take(2).uppercase()
        }
    }
}