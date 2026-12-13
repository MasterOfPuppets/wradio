package pt.pauloliveira.wradio.domain.model

/**
 * Hints used by the web page scraper to rank stream candidates.
 * The final decision on whether a URL is a stream always comes from the server response.
 */
data class ScraperConfig(
    val version: Int = 0,
    val audioExtensions: Set<String> = setOf("mp3", "aac", "aacp", "ogg", "opus", "flac", "m4a"),
    val playlistExtensions: Set<String> = setOf("m3u", "m3u8", "pls", "xspf", "asx"),
    val ignoredExtensions: Set<String> = setOf("css", "js", "png", "jpg", "jpeg", "gif", "svg", "webp", "ico", "woff", "woff2"),
    val streamPorts: Set<Int> = setOf(8000, 8080, 8443, 9000),
    val streamPathPatterns: List<String> = listOf("/;", "/stream", "/live", "/listen"),
    val streamHosts: List<String> = emptyList(),
    val streamHostKeywords: List<String> = listOf("stream", "icecast", "shoutcast"),
    val ignoredHosts: List<String> = emptyList(),
    val maxProbes: Int = 30,
    val maxDepth: Int = 2,
    val maxPages: Int = 6,
    val probeConcurrency: Int = 4,
    val timeoutSeconds: Int = 20
)
