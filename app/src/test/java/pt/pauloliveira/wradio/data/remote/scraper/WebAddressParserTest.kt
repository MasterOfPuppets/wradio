package pt.pauloliveira.wradio.data.remote.scraper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebAddressParserTest {

    private val parser = WebAddressParser()

    @Test
    fun `bare domain tries https then http and searches by domain name`() {
        val address = parser.parse("bragantia.pt")!!

        assertEquals(listOf("https://bragantia.pt/", "http://bragantia.pt/"), address.startUrls)
        assertEquals("bragantia", address.searchTerm)
    }

    @Test
    fun `www prefix is ignored in the search term`() {
        assertEquals("bragantia", parser.parse("www.bragantia.pt")!!.searchTerm)
    }

    @Test
    fun `explicit scheme is kept as the only start url`() {
        val address = parser.parse("http://bragantia.pt/direto")!!

        assertEquals(listOf("http://bragantia.pt/direto"), address.startUrls)
        assertEquals("bragantia", address.searchTerm)
    }

    @Test
    fun `composite public suffix uses the registrable name`() {
        assertEquals("radiox", parser.parse("radiox.com.br")!!.searchTerm)
    }

    @Test
    fun `plain words are not addresses`() {
        assertNull(parser.parse("bragantia"))
        assertNull(parser.parse("radio bragantia.pt"))
        assertNull(parser.parse("98.5"))
        assertNull(parser.parse(""))
    }
}
