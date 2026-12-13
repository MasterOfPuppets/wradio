package pt.pauloliveira.wradio.data.remote.scraper

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.IDN
import javax.inject.Inject

/**
 * A search query that is a valid web address.
 * [startUrls] holds the address to scrape (https first, then http when no scheme was typed).
 * [searchTerm] is the domain name without "www." and suffix, used for the directory search.
 */
data class WebAddress(
    val startUrls: List<String>,
    val searchTerm: String
)

class WebAddressParser @Inject constructor() {

    fun parse(input: String): WebAddress? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null

        val hasScheme = HAS_HTTP_SCHEME.containsMatchIn(text)
        val url = (if (hasScheme) text else "https://$text").toHttpUrlOrNull() ?: return null
        if (!hasValidHost(url)) return null

        val domain = url.topPrivateDomain() ?: return null
        return WebAddress(
            startUrls = startUrlsFor(url, hasScheme),
            searchTerm = IDN.toUnicode(domain.substringBefore('.'))
        )
    }

    private fun hasValidHost(url: HttpUrl): Boolean {
        val host = url.host
        if (!host.contains('.')) return false
        val topLevelDomain = host.substringAfterLast('.')
        return topLevelDomain.length >= 2 && topLevelDomain.all { it.isLetterOrDigit() || it == '-' } &&
            !topLevelDomain.all { it.isDigit() }
    }

    private fun startUrlsFor(url: HttpUrl, hasScheme: Boolean): List<String> {
        if (hasScheme) return listOf(url.toString())
        val httpUrl = url.newBuilder().scheme("http").build()
        return listOf(url.toString(), httpUrl.toString())
    }

    private companion object {
        val HAS_HTTP_SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)
    }
}
