package pt.pauloliveira.wradio.data.remote.scraper

import pt.pauloliveira.wradio.domain.model.ScraperConfig
import javax.inject.Inject

/**
 * Orders candidates so the probe budget is spent on the most stream-like URLs first.
 * Scores rely only on URL structure and where the URL was found, never on visible text.
 */
class CandidateRanker @Inject constructor() {

    fun rank(candidates: List<Candidate>, config: ScraperConfig, alreadyProbed: Set<String>): List<Candidate> =
        candidates
            .filterNot { isExcluded(it, config) || it.url.toString() in alreadyProbed }
            .sortedByDescending { score(it, config) }
            .distinctBy { it.url.toString() }

    fun score(candidate: Candidate, config: ScraperConfig): Int =
        BASE_SCORE +
            originScore(candidate.origin) +
            extensionScore(candidate, config) +
            hostScore(candidate, config) +
            portScore(candidate, config) +
            pathScore(candidate, config)

    private fun isExcluded(candidate: Candidate, config: ScraperConfig): Boolean =
        candidate.url.extension in config.ignoredExtensions ||
            config.ignoredHosts.any { candidate.url.host.isSameOrSubdomainOf(it) }

    private fun originScore(origin: CandidateOrigin): Int = when (origin) {
        CandidateOrigin.START, CandidateOrigin.PLAYLIST_ENTRY -> 90
        CandidateOrigin.MEDIA_ELEMENT -> 80
        CandidateOrigin.FRAME, CandidateOrigin.POPUP -> 30
        CandidateOrigin.SCRIPT, CandidateOrigin.ATTRIBUTE -> 10
        CandidateOrigin.LINK -> 0
    }

    private fun extensionScore(candidate: Candidate, config: ScraperConfig): Int = when (candidate.url.extension) {
        in config.audioExtensions -> 100
        in config.playlistExtensions -> 90
        else -> 0
    }

    private fun hostScore(candidate: Candidate, config: ScraperConfig): Int {
        val host = candidate.url.host
        if (config.streamHosts.any { host.isSameOrSubdomainOf(it) }) return 60
        if (config.streamHostKeywords.any { host.contains(it) }) return 40
        return 0
    }

    private fun portScore(candidate: Candidate, config: ScraperConfig): Int =
        if (candidate.url.port in config.streamPorts) 50 else 0

    private fun pathScore(candidate: Candidate, config: ScraperConfig): Int {
        val path = candidate.url.encodedPath.lowercase()
        return if (config.streamPathPatterns.any { path.contains(it) }) 30 else 0
    }

    private companion object {
        const val BASE_SCORE = 1
    }
}
