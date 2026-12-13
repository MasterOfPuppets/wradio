package pt.pauloliveira.wradio.data.remote.scraper

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import javax.inject.Inject

data class PageMetadata(
    val siteName: String? = null,
    val title: String? = null,
    val logoUrl: String? = null
)

/**
 * Reads the station name and logo a page declares for itself (Open Graph, title, icons).
 */
class PageMetadataExtractor @Inject constructor() {

    fun extract(document: Document): PageMetadata = PageMetadata(
        siteName = metaContent(document, "og:site_name"),
        title = document.title().trim().takeIf { it.isNotEmpty() },
        logoUrl = logoUrl(document)
    )

    /** Pages rarely declare a square icon, so the header logo image is preferred over banners and favicons. */
    private fun logoUrl(document: Document): String? =
        absoluteUrl(document, "link[rel~=(?i)apple-touch-icon]", "href")
            ?: absoluteUrl(document, LOGO_IMAGE_QUERY, "src")
            ?: absoluteUrl(document, "meta[property=og:image], meta[name=og:image]", "content")
            ?: absoluteUrl(document, "link[rel~=(?i)^(shortcut )?icon$]", "href")
            ?: conventionalFavicon(document)

    private fun metaContent(document: Document, property: String): String? =
        document.selectFirst("meta[property=$property], meta[name=$property]")
            ?.attr("content")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun conventionalFavicon(document: Document): String? =
        document.baseUri().toHttpUrlOrNull()?.resolve("/favicon.ico")?.toString()

    /** Normalised through HttpUrl so paths with spaces or accents are percent-encoded. */
    private fun absoluteUrl(document: Document, query: String, attribute: String): String? =
        document.selectFirst(query)?.absUrl(attribute)?.toHttpUrlOrNull()?.toString()

    private companion object {
        const val LOGO_IMAGE_QUERY = "img[src~=(?i)logo], img[class~=(?i)logo], img[id~=(?i)logo]"
    }
}
