package pt.pauloliveira.wradio.data.remote.scraper

import okhttp3.HttpUrl

/**
 * Where a candidate URL was found. Used only to rank candidates, never to decide if they are streams.
 */
enum class CandidateOrigin {
    START,
    PLAYLIST_ENTRY,
    MEDIA_ELEMENT,
    FRAME,
    POPUP,
    SCRIPT,
    ATTRIBUTE,
    LINK
}

/**
 * A URL worth probing. [depth] is the number of HTML pages crossed to reach it from the start page.
 */
data class Candidate(
    val url: HttpUrl,
    val origin: CandidateOrigin,
    val depth: Int
)

internal val HttpUrl.extension: String
    get() = pathSegments.lastOrNull()
        ?.substringAfterLast('.', missingDelimiterValue = "")
        ?.lowercase()
        .orEmpty()

internal fun String.isSameOrSubdomainOf(domain: String): Boolean =
    this == domain || endsWith(".$domain")
