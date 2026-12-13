package pt.pauloliveira.wradio.data.remote.scraper

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import pt.pauloliveira.wradio.domain.model.ScraperConfig
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.ScraperConfigRepository
import pt.pauloliveira.wradio.domain.repository.StationPageScraper
import javax.inject.Inject

/**
 * Breadth-first crawl from a radio's page: every referenced URL is a candidate, candidates are probed
 * in rank order within a fixed budget, and only the server response decides what is a stream.
 */
class StationPageScraperImpl @Inject constructor(
    private val configRepository: ScraperConfigRepository,
    private val probe: ResourceProbe,
    private val harvester: UrlHarvester,
    private val ranker: CandidateRanker,
    private val metadataExtractor: PageMetadataExtractor,
    private val stationMapper: ScrapedStationMapper
) : StationPageScraper {

    override suspend fun scrape(startUrls: List<String>): List<Station> = withContext(Dispatchers.IO) {
        val crawl = Crawl(configRepository.getConfig())
        withTimeoutOrNull(crawl.config.timeoutSeconds * MILLIS_PER_SECOND) {
            crawl.run(startUrls.mapNotNull { it.toHttpUrlOrNull() })
        }
        crawl.stations()
    }

    private inner class Crawl(val config: ScraperConfig) {
        private val probed = mutableSetOf<String>()
        private val streams = linkedMapOf<String, ProbeResult.Stream>()
        private var metadata = PageMetadata()
        private var homepage: HttpUrl? = null
        private var pagesLeft = config.maxPages

        private val probesLeft: Int
            get() = config.maxProbes - probed.size

        suspend fun run(startUrls: List<HttpUrl>) {
            var frontier = probeStart(startUrls)
            while (frontier.isNotEmpty() && probesLeft > 0) {
                frontier = expand(frontier)
            }
        }

        fun stations(): List<Station> =
            streams.values.map { stationMapper.toStation(it, metadata, homepage) }

        private suspend fun probeStart(startUrls: List<HttpUrl>): List<Candidate> {
            for (url in startUrls) {
                val candidate = Candidate(url, CandidateOrigin.START, depth = 0)
                val result = probeAll(listOf(candidate)).single().second
                if (result !is ProbeResult.Unreachable) return handle(candidate, result)
            }
            return emptyList()
        }

        /** Once a stream is found, only playlist entries are followed; no more pages are explored. */
        private suspend fun expand(frontier: List<Candidate>): List<Candidate> {
            val batch = ranker.rank(frontier, config, probed).take(probesLeft)
            val next = probeAll(batch).flatMap { (candidate, result) -> handle(candidate, result) }
            if (streams.isEmpty()) return next
            return next.filter { it.origin == CandidateOrigin.PLAYLIST_ENTRY }
        }

        private suspend fun probeAll(batch: List<Candidate>): List<Pair<Candidate, ProbeResult>> {
            batch.forEach { probed += it.url.toString() }
            val permits = Semaphore(config.probeConcurrency)
            return coroutineScope {
                batch.map { candidate ->
                    async { permits.withPermit { candidate to probe.probe(candidate.url, config) } }
                }.awaitAll()
            }
        }

        private fun handle(candidate: Candidate, result: ProbeResult): List<Candidate> = when (result) {
            is ProbeResult.Stream -> {
                streams.putIfAbsent(result.url.toString(), result)
                emptyList()
            }
            is ProbeResult.Text -> harvester.fromText(result.body, result.url, CandidateOrigin.PLAYLIST_ENTRY, candidate.depth)
            is ProbeResult.Page -> handlePage(candidate, result)
            ProbeResult.Unsupported, ProbeResult.Unreachable -> emptyList()
        }

        private fun handlePage(candidate: Candidate, page: ProbeResult.Page): List<Candidate> {
            if (!canExplorePage(candidate)) return emptyList()
            pagesLeft--
            val document = Jsoup.parse(page.body.inputStream(), page.charset, page.url.toString())
            if (homepage == null) {
                homepage = page.url
                metadata = metadataExtractor.extract(document)
            }
            return harvester.fromDocument(document, candidate.depth + 1)
        }

        private fun canExplorePage(candidate: Candidate): Boolean =
            candidate.depth < config.maxDepth && pagesLeft > 0
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1000L
    }
}
