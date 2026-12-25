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
        CandidateOrigin.START, CandidateOrigin.PLAYLIST_ENTRY -> DIRECT_ORIGIN_SCORE
        CandidateOrigin.MEDIA_ELEMENT -> MEDIA_ELEMENT_SCORE
        CandidateOrigin.FRAME, CandidateOrigin.POPUP -> EMBEDDED_ORIGIN_SCORE
        CandidateOrigin.SCRIPT, CandidateOrigin.ATTRIBUTE -> INDIRECT_ORIGIN_SCORE
        CandidateOrigin.LINK -> 0
    }

    private fun extensionScore(candidate: Candidate, config: ScraperConfig): Int = when (candidate.url.extension) {
        in config.audioExtensions -> AUDIO_EXTENSION_SCORE
        in config.playlistExtensions -> PLAYLIST_EXTENSION_SCORE
        else -> 0
    }

    private fun hostScore(candidate: Candidate, config: ScraperConfig): Int {
        val host = candidate.url.host
        if (config.streamHosts.any { host.isSameOrSubdomainOf(it) }) return STREAM_HOST_SCORE
        if (config.streamHostKeywords.any { host.contains(it) }) return STREAM_HOST_KEYWORD_SCORE
        return 0
    }

    private fun portScore(candidate: Candidate, config: ScraperConfig): Int =
        if (candidate.url.port in config.streamPorts) STREAM_PORT_SCORE else 0

    private fun pathScore(candidate: Candidate, config: ScraperConfig): Int {
        val path = candidate.url.encodedPath.lowercase()
        return if (config.streamPathPatterns.any { path.contains(it) }) STREAM_PATH_SCORE else 0
    }

    private companion object {
        const val BASE_SCORE = 1
        const val DIRECT_ORIGIN_SCORE = 90
        const val MEDIA_ELEMENT_SCORE = 80
        const val EMBEDDED_ORIGIN_SCORE = 30
        const val INDIRECT_ORIGIN_SCORE = 10
        const val AUDIO_EXTENSION_SCORE = 100
        const val PLAYLIST_EXTENSION_SCORE = 90
        const val STREAM_HOST_SCORE = 60
        const val STREAM_HOST_KEYWORD_SCORE = 40
        const val STREAM_PORT_SCORE = 50
        const val STREAM_PATH_SCORE = 30
    }
}
