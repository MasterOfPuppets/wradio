package pt.pauloliveira.wradio.data.logo

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class LogoDownloaderTest {

    private val server = MockWebServer()
    private val downloader = LogoDownloader(OkHttpClient())
    private val image = byteArrayOf(1, 2, 3)

    @Before
    fun setup() = server.start()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun `follows redirects`() {
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", server.url("/new.png")))
        server.enqueue(MockResponse().setBody(Buffer().write(image)))

        assertArrayEquals(image, downloader.download(server.url("/old.png").toString()))
    }

    @Test
    fun `rejects images over the size limit`() {
        val oversized = ByteArray(LogoDownloader.MAX_BYTES.toInt() + 1)
        server.enqueue(MockResponse().setBody(Buffer().write(oversized)))

        assertNull(downloader.download(server.url("/big.png").toString()))
    }

    @Test
    fun `returns null for error responses and invalid addresses`() {
        server.enqueue(MockResponse().setResponseCode(404))

        assertNull(downloader.download(server.url("/missing.png").toString()))
        assertNull(downloader.download("not a url"))
    }
}
