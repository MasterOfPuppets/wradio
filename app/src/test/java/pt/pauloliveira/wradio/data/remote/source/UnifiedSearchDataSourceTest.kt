package pt.pauloliveira.wradio.data.remote.source

import android.util.Log
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import pt.pauloliveira.wradio.data.remote.RadioBrowserServerDiscovery
import pt.pauloliveira.wradio.data.remote.scraper.WebAddressParser
import pt.pauloliveira.wradio.domain.model.Source
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationPageScraper
import java.io.IOException

class UnifiedSearchDataSourceTest {

    private val server = MockWebServer()
    private val serverDiscovery: RadioBrowserServerDiscovery = mockk()
    private val scraper: StationPageScraper = mockk()
    private val responses = mutableMapOf<String, MockResponse>()

    private lateinit var dataSource: UnifiedSearchDataSource

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.w(any(), any(), any()) } returns 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                responses.getValue(request.requestUrl!!.pathSegments.first())
        }
        server.start()
        coEvery { serverDiscovery.withDiscoveredServers(any()) } returns
            listOf(source(PRIMARY, fallbackOnly = false), source(FALLBACK, fallbackOnly = true))
        dataSource = UnifiedSearchDataSource(
            mockk(relaxed = true),
            OkHttpClient(),
            Moshi.Builder().add(KotlinJsonAdapterFactory()).build(),
            WebAddressParser(),
            scraper,
            serverDiscovery
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        unmockkAll()
    }

    @Test
    fun `fallback is used when the primary fails`() = runTest {
        responses[PRIMARY] = unavailable()
        responses[FALLBACK] = stations(station("uuid-1", "Radio", "http://one.example/s"))

        assertEquals(listOf("uuid-1"), foundUuids("radio"))
    }

    @Test
    fun `no results when a directory answers with none`() = runTest {
        responses[PRIMARY] = unavailable()
        responses[FALLBACK] = stations()

        assertEquals(emptyList<String>(), foundUuids("radio"))
    }

    @Test(expected = IOException::class)
    fun `search fails when no directory can be reached`() = runTest {
        responses[PRIMARY] = unavailable()
        responses[FALLBACK] = unavailable()

        dataSource.search("radio")
    }

    @Test
    fun `page results are kept when no directory can be reached`() = runTest {
        responses[PRIMARY] = unavailable()
        responses[FALLBACK] = unavailable()
        coEvery { scraper.scrape(any()) } returns listOf(Station("page-1", "Page", "http://page.example/s"))

        assertEquals(listOf("page-1"), foundUuids("radio.example.com"))
    }

    @Test
    fun `stations without name or stream are left out`() = runTest {
        responses[PRIMARY] = stations(
            station("uuid-1", " ", "http://one.example/s"),
            station("uuid-2", "Radio", ""),
            station("uuid-3", "Radio", "http://three.example/s")
        )

        assertEquals(listOf("uuid-3"), foundUuids("radio"))
    }

    private suspend fun foundUuids(query: String) = dataSource.search(query).map { it.station.uuid }

    private fun source(path: String, fallbackOnly: Boolean) =
        Source(path, "radio-browser", server.url("/$path/").toString(), enabled = true, fallbackOnly = fallbackOnly)

    private fun unavailable() = MockResponse().setResponseCode(503)

    private fun stations(vararg items: String) = MockResponse().setBody("[${items.joinToString(",")}]")

    private fun station(uuid: String, name: String, url: String) =
        """{"stationuuid":"$uuid","name":"$name","url_resolved":"$url"}"""

    private companion object {
        const val PRIMARY = "primary"
        const val FALLBACK = "fallback"
    }
}
