package pt.pauloliveira.wradio.data.remote.scraper

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import javax.inject.Inject

/**
 * Collects every URL a page or text document references, regardless of any visible label.
 */
class UrlHarvester @Inject constructor() {

    fun fromDocument(document: Document, depth: Int): List<Candidate> = buildList {
        addAll(fromElements(document, "audio[src], video[src], source[src]", "src", CandidateOrigin.MEDIA_ELEMENT, depth))
        addAll(fromElements(document, "iframe[src], frame[src], embed[src]", "src", CandidateOrigin.FRAME, depth))
        addAll(fromElements(document, "object[data]", "data", CandidateOrigin.FRAME, depth))
        addAll(fromElements(document, "a[href], area[href]", "href", CandidateOrigin.LINK, depth))
        addAll(fromAttributes(document, depth))
        addAll(fromScripts(document, depth))
    }

    fun fromText(text: String, baseUrl: HttpUrl, origin: CandidateOrigin, depth: Int): List<Candidate> =
        absoluteUrlsIn(text)
            .mapNotNull { baseUrl.resolve(it) }
            .map { Candidate(it, origin, depth) }

    private fun fromElements(
        document: Document,
        query: String,
        attribute: String,
        origin: CandidateOrigin,
        depth: Int
    ): List<Candidate> = document.select(query).mapNotNull { element ->
        element.absUrl(attribute).toHttpUrlOrNull()?.let { Candidate(it.withoutFragment(), origin, depth) }
    }

    private fun fromAttributes(document: Document, depth: Int): List<Candidate> =
        document.allElements.flatMap { element -> urlsInAttributes(element, depth) }

    private fun urlsInAttributes(element: Element, depth: Int): List<Candidate> =
        element.attributes().flatMap { attribute ->
            val key = attribute.key.lowercase()
            when {
                key.startsWith("data-") -> resolveAll(element, valueUrls(attribute.value), CandidateOrigin.ATTRIBUTE, depth)
                key.startsWith("on") -> resolveAll(element, quotedPaths(attribute.value), CandidateOrigin.POPUP, depth)
                else -> emptyList()
            }
        }

    private fun fromScripts(document: Document, depth: Int): List<Candidate> =
        document.select("script").flatMap { script ->
            resolveAll(script, absoluteUrlsIn(script.data()), CandidateOrigin.SCRIPT, depth)
        }

    private fun resolveAll(
        element: Element,
        values: List<String>,
        origin: CandidateOrigin,
        depth: Int
    ): List<Candidate> {
        val baseUrl = element.baseUri().toHttpUrlOrNull() ?: return emptyList()
        return values.mapNotNull { baseUrl.resolve(it)?.withoutFragment() }
            .map { Candidate(it, origin, depth) }
    }

    private fun valueUrls(value: String): List<String> {
        val urls = absoluteUrlsIn(value)
        return if (looksLikePath(value)) urls + value.trim() else urls
    }

    private fun looksLikePath(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        if (trimmed.startsWith('{') || trimmed.startsWith('[')) return false
        return trimmed.contains('/') || trimmed.contains('.')
    }

    private fun quotedPaths(value: String): List<String> =
        QUOTED_PATH.findAll(unescape(value)).map { it.groupValues[1] }.toList()

    private fun absoluteUrlsIn(text: String): List<String> =
        ABSOLUTE_URL.findAll(unescape(text)).map { it.value.trimEnd(*TRAILING_JUNK) }.toList()

    private fun unescape(text: String): String = text.replace("\\/", "/")

    private fun HttpUrl.withoutFragment(): HttpUrl = newBuilder().fragment(null).build()

    private companion object {
        val ABSOLUTE_URL = Regex("""(?:https?:)?//[^\s"'<>\\`]+""", RegexOption.IGNORE_CASE)
        val QUOTED_PATH = Regex("""['"]([^'"\s]*/[^'"\s]*)['"]""")
        val TRAILING_JUNK = charArrayOf(')', ',', ']', '}')
    }
}
