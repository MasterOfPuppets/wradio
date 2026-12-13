package pt.pauloliveira.wradio.data.remote.scraper

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test
import pt.pauloliveira.wradio.domain.model.ScraperConfig

class CandidateRankerTest {

    private val ranker = CandidateRanker()
    private val config = ScraperConfig(ignoredHosts = listOf("facebook.com"))

    private fun candidate(url: String, origin: CandidateOrigin = CandidateOrigin.LINK) =
        Candidate(url.toHttpUrl(), origin, depth = 1)

    @Test
    fun `stream-like urls come before plain links`() {
        val ranked = ranker.rank(
            listOf(
                candidate("https://radio.example.pt/about"),
                candidate("https://radio.example.pt/live.mp3"),
                candidate("https://cast.example.org:8000/"),
                candidate("https://radio.example.pt/player", CandidateOrigin.FRAME)
            ),
            config,
            alreadyProbed = emptySet()
        )

        assertEquals(
            listOf(
                "https://radio.example.pt/live.mp3",
                "https://cast.example.org:8000/",
                "https://radio.example.pt/player",
                "https://radio.example.pt/about"
            ),
            ranked.map { it.url.toString() }
        )
    }

    @Test
    fun `excludes ignored hosts, ignored extensions and already probed urls`() {
        val ranked = ranker.rank(
            listOf(
                candidate("https://www.facebook.com/radio"),
                candidate("https://radio.example.pt/style.css"),
                candidate("https://radio.example.pt/seen"),
                candidate("https://radio.example.pt/new")
            ),
            config,
            alreadyProbed = setOf("https://radio.example.pt/seen")
        )

        assertEquals(listOf("https://radio.example.pt/new"), ranked.map { it.url.toString() })
    }

    @Test
    fun `duplicates keep the best scored origin`() {
        val ranked = ranker.rank(
            listOf(
                candidate("https://radio.example.pt/x"),
                candidate("https://radio.example.pt/x", CandidateOrigin.MEDIA_ELEMENT)
            ),
            config,
            alreadyProbed = emptySet()
        )

        assertEquals(listOf(CandidateOrigin.MEDIA_ELEMENT), ranked.map { it.origin })
    }
}
