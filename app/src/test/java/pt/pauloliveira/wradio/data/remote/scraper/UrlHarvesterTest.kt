package pt.pauloliveira.wradio.data.remote.scraper

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UrlHarvesterTest {

    private val harvester = UrlHarvester()

    private val html = """
        <html><body>
          <audio src="/live.mp3"></audio>
          <iframe src="https://player.example.net/embed/42"></iframe>
          <a href="/开始">开始</a>
          <a href="javascript:void(0)">x</a>
          <button onclick="window.open('/popup/player.php','p','width=300')">começar</button>
          <div data-stream="https://cast.example.org:8000/;"></div>
          <script>var cfg = {"file":"https:\/\/stream.example.com\/radio.aac"};</script>
        </body></html>
    """.trimIndent()

    private fun harvest(): Map<String, CandidateOrigin> {
        val document = Jsoup.parse(html, "https://radio.example.pt/")
        return harvester.fromDocument(document, depth = 1).associate { it.url.toString() to it.origin }
    }

    @Test
    fun `collects urls from every kind of reference without reading labels`() {
        val urls = harvest()

        assertEquals(CandidateOrigin.MEDIA_ELEMENT, urls["https://radio.example.pt/live.mp3"])
        assertEquals(CandidateOrigin.FRAME, urls["https://player.example.net/embed/42"])
        assertEquals(CandidateOrigin.LINK, urls["https://radio.example.pt/%E5%BC%80%E5%A7%8B"])
        assertEquals(CandidateOrigin.POPUP, urls["https://radio.example.pt/popup/player.php"])
        assertEquals(CandidateOrigin.ATTRIBUTE, urls["https://cast.example.org:8000/;"])
        assertEquals(CandidateOrigin.SCRIPT, urls["https://stream.example.com/radio.aac"])
    }

    @Test
    fun `ignores non http links`() {
        assertFalse(harvest().keys.any { it.startsWith("javascript") })
    }

    @Test
    fun `extracts entries from playlist text`() {
        val pls = "[playlist]\nFile1=http://cast.example.org:8000/live\nTitle1=Live\n"

        val candidates = harvester.fromText(
            pls, "https://radio.example.pt/listen.pls".toHttpUrl(), CandidateOrigin.PLAYLIST_ENTRY, depth = 1
        )

        assertEquals(listOf("http://cast.example.org:8000/live"), candidates.map { it.url.toString() })
    }
}
