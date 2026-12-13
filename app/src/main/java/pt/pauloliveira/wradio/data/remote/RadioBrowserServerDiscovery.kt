package pt.pauloliveira.wradio.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pt.pauloliveira.wradio.domain.model.Source
import java.net.InetAddress
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Finds the current Radio Browser API servers through DNS, as the API documentation recommends,
 * instead of relying only on the mirrors pinned in sources.json.
 */
@Singleton
class RadioBrowserServerDiscovery @Inject constructor() {

    private val mutex = Mutex()
    private var cachedBaseUrls: List<String> = emptyList()

    /**
     * Replaces the configured Radio Browser sources with the discovered servers: the first one
     * becomes primary and the rest fallback only. Keeps the configured ones if discovery fails.
     */
    suspend fun withDiscoveredServers(sources: List<Source>): List<Source> {
        val template = sources.firstOrNull { isEnabledRadioBrowser(it) } ?: return sources
        val baseUrls = discoverBaseUrls()
        if (baseUrls.isEmpty()) return sources

        val otherSources = sources.filterNot { it.parser == RADIO_BROWSER_PARSER }
        return baseUrls.mapIndexed { index, baseUrl -> template.toServer(baseUrl, index) } + otherSources
    }

    /** First discovered server, or null when discovery fails. */
    suspend fun primaryBaseUrl(): String? = discoverBaseUrls().firstOrNull()

    private suspend fun discoverBaseUrls(): List<String> = mutex.withLock {
        if (cachedBaseUrls.isEmpty()) {
            cachedBaseUrls = withContext(Dispatchers.IO) { lookupBaseUrls() }
        }
        cachedBaseUrls
    }

    private fun lookupBaseUrls(): List<String> = try {
        InetAddress.getAllByName(DISCOVERY_HOST)
            .map { it.canonicalHostName }
            .filter { isRadioBrowserHost(it) }
            .distinct()
            .shuffled()
            .map { "https://$it/" }
    } catch (e: UnknownHostException) {
        Log.w(TAG, "Radio Browser server discovery failed", e)
        emptyList()
    } catch (e: SecurityException) {
        Log.w(TAG, "Radio Browser server discovery not allowed", e)
        emptyList()
    }

    // A failed reverse lookup returns the IP address itself, which would break TLS host checks.
    private fun isRadioBrowserHost(hostName: String): Boolean =
        hostName.endsWith(HOST_SUFFIX) && hostName != DISCOVERY_HOST

    private fun isEnabledRadioBrowser(source: Source): Boolean =
        source.enabled && source.parser == RADIO_BROWSER_PARSER

    private fun Source.toServer(baseUrl: String, index: Int): Source = copy(
        id = "$RADIO_BROWSER_PARSER-${baseUrl.removePrefix("https://").substringBefore('.')}",
        baseUrl = baseUrl,
        fallbackOnly = index > 0
    )

    private companion object {
        const val TAG = "RadioBrowserDiscovery"
        const val DISCOVERY_HOST = "all.api.radio-browser.info"
        const val HOST_SUFFIX = ".api.radio-browser.info"
        const val RADIO_BROWSER_PARSER = "radio-browser"
    }
}
