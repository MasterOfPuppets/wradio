package pt.pauloliveira.wradio.data.remote.scraper

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import pt.pauloliveira.wradio.di.ScraperHttpClient
import pt.pauloliveira.wradio.domain.model.ScraperConfig
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface ProbeResult {

    data class Stream(
        val url: HttpUrl,
        val icyName: String?,
        val codec: String?,
        val bitrate: Int,
        val isHls: Boolean = false
    ) : ProbeResult

    class Page(val url: HttpUrl, val body: ByteArray, val charset: String?) : ProbeResult

    data class Text(val url: HttpUrl, val body: String) : ProbeResult

    data object Unsupported : ProbeResult

    data object Unreachable : ProbeResult
}

/**
 * Classifies a URL by what the server answers: audio stream, playlist/text, HTML page or nothing useful.
 * Stream bodies are never read; the connection is closed as soon as headers arrive.
 */
class ResourceProbe @Inject constructor(
    @ScraperHttpClient private val client: OkHttpClient
) {

    suspend fun probe(url: HttpUrl, config: ScraperConfig): ProbeResult {
        val response = try {
            client.newCall(requestFor(url)).await()
        } catch (_: IOException) {
            return ProbeResult.Unreachable
        }
        return try {
            response.use { classify(url, it, config) }
        } catch (_: IOException) {
            ProbeResult.Unreachable
        }
    }

    private fun requestFor(url: HttpUrl): Request = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "*/*")
        .header("Icy-MetaData", "1")
        .build()

    private fun classify(url: HttpUrl, response: Response, config: ScraperConfig): ProbeResult {
        if (!response.isSuccessful) return ProbeResult.Unsupported
        val body = response.body ?: return ProbeResult.Unsupported
        val mediaType = mediaTypeOf(response)
        val extension = url.extension

        return when {
            isPlaylist(mediaType, extension, config) -> playlistOrUnsupported(url, body)
            isStream(mediaType, extension, response, config) -> streamOf(url, mediaType, response)
            mediaType in HTML_TYPES -> ProbeResult.Page(url, body.readBytes(MAX_PAGE_BYTES), body.contentType()?.charset()?.name())
            mediaType in TEXT_TYPES -> ProbeResult.Text(url, body.readText(MAX_TEXT_BYTES))
            else -> ProbeResult.Unsupported
        }
    }

    private fun mediaTypeOf(response: Response): String =
        response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()

    private fun isPlaylist(mediaType: String, extension: String, config: ScraperConfig): Boolean {
        if (mediaType in PLAYLIST_TYPES) return true
        val looselyTyped = mediaType.isEmpty() || mediaType.startsWith("text/") || mediaType == OCTET_STREAM
        return looselyTyped && extension in config.playlistExtensions
    }

    private fun isStream(mediaType: String, extension: String, response: Response, config: ScraperConfig): Boolean {
        if (hasIcyHeaders(response)) return true
        if (mediaType.startsWith("audio/") || mediaType in STREAM_TYPES) return true
        val untyped = mediaType.isEmpty() || mediaType == OCTET_STREAM
        return untyped && extension in config.audioExtensions
    }

    private fun hasIcyHeaders(response: Response): Boolean =
        response.headers.names().any { it.lowercase().startsWith("icy-") }

    private fun playlistOrUnsupported(url: HttpUrl, body: ResponseBody): ProbeResult {
        val text = body.readText(MAX_TEXT_BYTES)
        if (text.contains(HLS_MARKER)) return ProbeResult.Stream(url, icyName = null, codec = null, bitrate = 0, isHls = true)
        return ProbeResult.Text(url, text)
    }

    private fun streamOf(url: HttpUrl, mediaType: String, response: Response) = ProbeResult.Stream(
        url = url,
        icyName = response.header("icy-name")?.trim()?.takeIf { it.isNotEmpty() },
        codec = codecOf(mediaType),
        bitrate = bitrateOf(response)
    )

    private fun codecOf(mediaType: String): String? = when (mediaType) {
        "audio/mpeg", "audio/mp3" -> "MP3"
        "audio/aac", "audio/aacp", "audio/x-aac" -> "AAC"
        "audio/ogg", "application/ogg" -> "OGG"
        "audio/opus" -> "OPUS"
        "audio/flac", "audio/x-flac" -> "FLAC"
        else -> null
    }

    private fun bitrateOf(response: Response): Int =
        response.header("icy-br")?.substringBefore(',')?.trim()?.toIntOrNull() ?: 0

    private fun ResponseBody.readBytes(maxBytes: Long): ByteArray {
        val source = source()
        source.request(maxBytes)
        return source.buffer.readByteArray(minOf(source.buffer.size, maxBytes))
    }

    private fun ResponseBody.readText(maxBytes: Long): String =
        String(readBytes(maxBytes), contentType()?.charset() ?: Charsets.UTF_8)

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { response.close() }
            }
        })
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android) WRadio"
        const val OCTET_STREAM = "application/octet-stream"
        const val HLS_MARKER = "#EXT-X-"
        const val MAX_PAGE_BYTES = 2L * 1024 * 1024
        const val MAX_TEXT_BYTES = 256L * 1024

        val PLAYLIST_TYPES = setOf(
            "audio/mpegurl", "audio/x-mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl",
            "audio/x-scpls", "audio/scpls", "application/pls+xml", "application/xspf+xml",
            "video/x-ms-asf", "video/x-ms-asx", "audio/x-ms-wax"
        )
        val STREAM_TYPES = setOf("application/ogg")
        val HTML_TYPES = setOf("text/html", "application/xhtml+xml")
        val TEXT_TYPES = setOf("application/json", "text/plain", "text/xml", "application/xml")
    }
}
