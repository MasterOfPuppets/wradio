package pt.pauloliveira.wradio.data.remote.source

import android.util.Log
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import pt.pauloliveira.wradio.data.remote.RadioBrowserServerDiscovery
import pt.pauloliveira.wradio.data.remote.dto.RadioBrowserInfoDto
import pt.pauloliveira.wradio.data.remote.scraper.WebAddress
import pt.pauloliveira.wradio.data.remote.scraper.WebAddressParser
import pt.pauloliveira.wradio.domain.model.Source
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.SourceConfigRepository
import pt.pauloliveira.wradio.domain.repository.StationPageScraper
import java.io.IOException
import javax.inject.Inject

/**
 * A station result with its source identifier.
 */
data class SearchResult(
    val station: Station,
    val sourceId: String
)

/**
 * Searches all enabled sources in parallel and returns unified results.
 * Each parser failure is isolated — other sources still return results.
 */
class UnifiedSearchDataSource @Inject constructor(
    private val sourceConfigRepository: SourceConfigRepository,
    private val okHttpClient: OkHttpClient,
    private val moshi: Moshi,
    private val webAddressParser: WebAddressParser,
    private val stationPageScraper: StationPageScraper,
    private val serverDiscovery: RadioBrowserServerDiscovery
) {

    companion object {
        const val WEB_PAGE_SOURCE_ID = "web-page"
        private const val TAG = "UnifiedSearch"
        private const val DEFAULT_RESULT_LIMIT = 50
        private const val MAX_TAGS = 5
    }

    /**
     * A query that is a web address also scrapes that page for streams, and the directories are
     * searched by the address' domain name instead of the raw text.
     *
     * @throws IOException when nothing was found because no directory could be reached.
     */
    suspend fun search(query: String, limit: Int = DEFAULT_RESULT_LIMIT): List<SearchResult> {
        val address = webAddressParser.parse(query) ?: return searchDirectories(query, limit)
        return coroutineScope {
            val directorySearch = async { isolateFailure { searchDirectories(address.searchTerm, limit) } }
            val pageResults = scrapePage(address)
            val directoryResults = directoryResultsOrThrow(directorySearch.await(), pageResults)
            (directoryResults + pageResults).distinctBy { it.station.streamUrl }
        }
    }

    // Unreachable directories only matter when the page itself had nothing to offer.
    private fun directoryResultsOrThrow(
        directorySearch: Result<List<SearchResult>>,
        pageResults: List<SearchResult>
    ): List<SearchResult> =
        if (pageResults.isEmpty()) directorySearch.getOrThrow() else directorySearch.getOrDefault(emptyList())

    private suspend fun scrapePage(address: WebAddress): List<SearchResult> =
        stationPageScraper.scrape(address.startUrls).map { SearchResult(it, WEB_PAGE_SOURCE_ID) }

    private suspend fun searchDirectories(query: String, limit: Int): List<SearchResult> =
        withContext(Dispatchers.IO) {
            val config = sourceConfigRepository.getConfig()
            val enabledSources = serverDiscovery.withDiscoveredServers(config.sources)
                .filter { it.enabled }

            // Separate primary and fallback sources by parser type
            val primarySources = enabledSources.filter { !it.fallbackOnly }
            val fallbackSources = enabledSources.filter { it.fallbackOnly }

            val primaryOutcomes = searchSources(primarySources, query, limit)
            val outcomes = if (resultsOf(primaryOutcomes).isEmpty()) {
                primaryOutcomes + searchSources(fallbackSources, query, limit)
            } else {
                primaryOutcomes
            }
            requireAnyReachable(outcomes)

            // Deduplicate by streamUrl only
            resultsOf(outcomes).distinctBy { it.station.streamUrl }
        }

    private fun resultsOf(outcomes: List<Result<List<SearchResult>>>): List<SearchResult> =
        outcomes.flatMap { it.getOrDefault(emptyList()) }

    private fun requireAnyReachable(outcomes: List<Result<List<SearchResult>>>) {
        val firstFailure = outcomes.firstNotNullOfOrNull { it.exceptionOrNull() } ?: return
        if (outcomes.all { it.isFailure }) throw IOException("No radio directory could be reached", firstFailure)
    }

    private suspend fun searchSources(
        sources: List<Source>,
        query: String,
        limit: Int
    ): List<Result<List<SearchResult>>> = coroutineScope {
        sources.map { source -> async { isolateFailure { searchSource(source, query, limit) } } }.awaitAll()
    }

    private fun searchSource(source: Source, query: String, limit: Int): List<SearchResult> =
        when (source.parser) {
            Source.PARSER_RADIO_BROWSER -> searchRadioBrowser(source, query, limit)
            Source.PARSER_SHOUTCAST -> searchShoutcast(source, query, limit)
            else -> emptyList()
        }

    private suspend fun <T> isolateFailure(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Search source failed", e)
        Result.failure(e)
    }

    private fun searchRadioBrowser(source: Source, query: String, limit: Int): List<SearchResult> {
        val nameResults = fetchRadioBrowser(source.baseUrl, "name", query, limit)
        val tagResults = fetchRadioBrowser(source.baseUrl, "tag", query, limit)
        return (nameResults + tagResults)
            .distinctBy { it.uuid }
            .map { SearchResult(it, source.id) }
    }

    private fun fetchRadioBrowser(
        baseUrl: String,
        searchType: String,
        query: String,
        limit: Int
    ): List<Station> {
        val url = "${baseUrl}json/stations/search?" +
                "${searchType}=${java.net.URLEncoder.encode(query, "UTF-8")}" +
                "&limit=$limit&order=clickcount&reverse=true&hidebroken=true"

        val request = Request.Builder().url(url).build()
        val body = okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} from $baseUrl")
            response.body?.string() ?: return emptyList()
        }
        val type = com.squareup.moshi.Types.newParameterizedType(
            List::class.java, RadioBrowserInfoDto::class.java
        )
        val adapter = moshi.adapter<List<RadioBrowserInfoDto>>(type)
        val dtos = adapter.fromJson(body) ?: return emptyList()

        return dtos.map { it.toDomain() }.filter { isImportable(it) }
    }

    private fun isImportable(station: Station): Boolean =
        station.name.isNotBlank() && station.streamUrl.isNotBlank()

    private fun searchShoutcast(source: Source, query: String, limit: Int): List<SearchResult> {
        // Shoutcast is disabled until API key is obtained
        // When enabled, implement search against directory.shoutcast.com
        return emptyList()
    }

    private fun RadioBrowserInfoDto.toDomain(): Station {
        return Station(
            uuid = this.uuid,
            name = this.name.trim().take(Station.MAX_NAME_LENGTH),
            streamUrl = this.url,
            logoBlob = null,
            faviconUrl = this.favicon,
            countryCode = this.countryCode,
            tags = this.tags?.split(",")?.map { it.trim() }?.take(MAX_TAGS) ?: emptyList(),
            lastPlayed = null,
            totalPlayTime = 0,
            isManuallyAdded = false,
            homepage = this.homepage,
            codec = this.codec,
            bitrate = this.bitrate,
            clickCount = this.clickCount,
            votes = this.votes,
            isHls = this.hls == 1
        )
    }
}

