package pt.pauloliveira.wradio.data.remote.scraper

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pt.pauloliveira.wradio.domain.model.ScraperConfig
import pt.pauloliveira.wradio.domain.repository.ScraperConfigRepository

class StationPageScraperImplTest {

    private val server = MockWebServer()
    private val routes = mutableMapOf<String, MockResponse>()

    private val configRepository = mockk<ScraperConfigRepository>()

    private val scraper = StationPageScraperImpl(
        configRepository = configRepository,
        probe = ResourceProbe(OkHttpClient()),
        harvester = UrlHarvester(),
        ranker = CandidateRanker(),
        metadataExtractor = PageMetadataExtractor(),
        stationMapper = ScrapedStationMapper()
    )

    @Before
    fun setUp() {
        coEvery { configRepository.getConfig() } returns ScraperConfig()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                routes[request.path] ?: MockResponse().setResponseCode(404)
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(path: String) = server.url(path).toString()

    private fun html(body: String) = MockResponse()
        .setHeader("Content-Type", "text/html; charset=utf-8")
        .setBody(body)

    private fun audio(icyName: String? = null) = MockResponse()
        .setHeader("Content-Type", "audio/mpeg")
        .apply { if (icyName != null) addHeaderLenient("icy-name", icyName) }
        .setHeader("icy-br", "128")
        .setBody(Buffer().write(ByteArray(4096)))

    @Test
    fun `follows an unlabelled link to a player page and finds the stream in its script`() = runTest {
        routes["/"] = html(
            """<html><head><meta property="og:site_name" content="Rádio Exemplo"></head>
               <body><a href="/about">关于</a><a href="/player">开始</a></body></html>"""
        )
        routes["/about"] = html("<html><body>about</body></html>")
        routes["/player"] = html("""<script>new Player({src: "${url("/live")}"});</script>""")
        routes["/live"] = audio()

        val stations = scraper.scrape(listOf(url("/")))

        assertEquals(1, stations.size)
        val station = stations.single()
        assertEquals(url("/live"), station.streamUrl)
        assertEquals("Rádio Exemplo", station.name)
        assertEquals(128, station.bitrate)
        assertEquals("MP3", station.codec)
        assertEquals(url("/"), station.homepage)
        assertTrue(station.isManuallyAdded)
    }

    @Test
    fun `resolves playlist entries and prefers the stream icy-name`() = runTest {
        routes["/"] = html("""<html><head><title>Exemplo</title></head><body><a href="/listen.pls">x</a></body></html>""")
        routes["/listen.pls"] = MockResponse()
            .setHeader("Content-Type", "text/plain")
            .setBody("[playlist]\nFile1=${url("/hq")}\nFile2=${url("/lq")}\n")
        routes["/hq"] = audio(icyName = "Exemplo FM")
        routes["/lq"] = audio(icyName = "Exemplo FM")

        val stations = scraper.scrape(listOf(url("/")))

        assertEquals(listOf(url("/hq"), url("/lq")), stations.map { it.streamUrl }.sorted())
        assertTrue(stations.all { it.name == "Exemplo FM" })
    }

    @Test
    fun `undecodable icy-name falls back to the page title and missing icons to favicon`() = runTest {
        routes["/"] = html("""<html><head><title>Rádio Exemplo</title></head><body><audio src="/live"></audio></body></html>""")
        routes["/live"] = audio(icyName = "R\uFFFDDIO EXEMPLO")

        val station = scraper.scrape(listOf(url("/"))).single()

        assertEquals("Rádio Exemplo", station.name)
        assertEquals(url("/favicon.ico"), station.faviconUrl)
    }

    @Test
    fun `og site name beats icy-name and the header logo image beats og image`() = runTest {
        routes["/"] = html(
            """<html><head><meta property="og:site_name" content="Rádio de São Miguel">
               <meta property="og:image" content="/banner.jpg"></head>
               <body><img src="/static/Logo Rádio.png" alt="x"><audio src="/live"></audio></body></html>"""
        )
        routes["/live"] = audio(icyName = "RADIO SAO MIGUEL")

        val station = scraper.scrape(listOf(url("/"))).single()

        assertEquals("Rádio de São Miguel", station.name)
        assertEquals(url("/static/Logo%20R%C3%A1dio.png"), station.faviconUrl)
    }

    @Test
    fun `start url that is already a stream is returned as is`() = runTest {
        routes["/stream"] = audio(icyName = "Direct")

        val stations = scraper.scrape(listOf(url("/stream")))

        assertEquals(listOf(url("/stream")), stations.map { it.streamUrl })
    }

    @Test
    fun `falls back to the next start url when the first is unreachable`() = runTest {
        routes["/stream"] = audio(icyName = "Direct")

        val stations = scraper.scrape(listOf("http://127.0.0.1:1/", url("/stream")))

        assertEquals(listOf(url("/stream")), stations.map { it.streamUrl })
    }

    @Test
    fun `returns hls playlists as hls stations`() = runTest {
        routes["/"] = html("""<a href="/hls.m3u8">x</a>""")
        routes["/hls.m3u8"] = MockResponse()
            .setHeader("Content-Type", "application/vnd.apple.mpegurl")
            .setBody("#EXTM3U\n#EXT-X-TARGETDURATION:10\n${url("/seg1.ts")}\n")

        val stations = scraper.scrape(listOf(url("/")))

        assertEquals(listOf(url("/hls.m3u8")), stations.map { it.streamUrl })
        assertTrue(stations.single().isHls)
    }
}
