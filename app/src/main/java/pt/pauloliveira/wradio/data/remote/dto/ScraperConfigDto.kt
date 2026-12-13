package pt.pauloliveira.wradio.data.remote.dto

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class ScraperConfigDto(
    @Json(name = "version")
    val version: Int,
    @Json(name = "audioExtensions")
    val audioExtensions: List<String>? = null,
    @Json(name = "playlistExtensions")
    val playlistExtensions: List<String>? = null,
    @Json(name = "ignoredExtensions")
    val ignoredExtensions: List<String>? = null,
    @Json(name = "streamPorts")
    val streamPorts: List<Int>? = null,
    @Json(name = "streamPathPatterns")
    val streamPathPatterns: List<String>? = null,
    @Json(name = "streamHosts")
    val streamHosts: List<String>? = null,
    @Json(name = "streamHostKeywords")
    val streamHostKeywords: List<String>? = null,
    @Json(name = "ignoredHosts")
    val ignoredHosts: List<String>? = null,
    @Json(name = "maxProbes")
    val maxProbes: Int? = null,
    @Json(name = "maxDepth")
    val maxDepth: Int? = null,
    @Json(name = "maxPages")
    val maxPages: Int? = null,
    @Json(name = "probeConcurrency")
    val probeConcurrency: Int? = null,
    @Json(name = "timeoutSeconds")
    val timeoutSeconds: Int? = null
)
