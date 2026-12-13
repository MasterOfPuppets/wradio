package pt.pauloliveira.wradio.data.remote.scraper

import okhttp3.HttpUrl
import pt.pauloliveira.wradio.domain.model.Station
import java.util.UUID
import javax.inject.Inject

class ScrapedStationMapper @Inject constructor() {

    /**
     * The UUID derives from the stream URL so the same stream maps to the same station across searches.
     */
    fun toStation(stream: ProbeResult.Stream, page: PageMetadata, homepage: HttpUrl?): Station {
        val streamUrl = stream.url.toString()
        return Station(
            uuid = UUID.nameUUIDFromBytes(streamUrl.toByteArray()).toString(),
            name = nameFor(stream, page, homepage ?: stream.url),
            streamUrl = streamUrl,
            faviconUrl = page.logoUrl,
            homepage = homepage?.toString(),
            codec = stream.codec,
            bitrate = stream.bitrate,
            isManuallyAdded = true,
            isHls = stream.isHls
        )
    }

    private fun nameFor(stream: ProbeResult.Stream, page: PageMetadata, site: HttpUrl): String =
        (listOf(page.siteName, stream.icyName, page.title).firstOrNull { isMeaningfulName(it) }
            ?: site.host.removePrefix("www."))
            .trim()
            .take(MAX_NAME_LENGTH)

    private fun isMeaningfulName(name: String?): Boolean =
        !name.isNullOrBlank() && !hasUndecodableCharacters(name) && name.trim().lowercase() !in GENERIC_STREAM_NAMES

    /** Some servers send icy-name in Latin-1; OkHttp decodes headers as UTF-8 and the original text is lost. */
    private fun hasUndecodableCharacters(name: String): Boolean = name.contains(REPLACEMENT_CHARACTER)

    private companion object {
        const val MAX_NAME_LENGTH = 80
        const val REPLACEMENT_CHARACTER = '\uFFFD'
        val GENERIC_STREAM_NAMES = setOf("no name", "unnamed", "unspecified name", "stream", "radio", "autodj")
    }
}
