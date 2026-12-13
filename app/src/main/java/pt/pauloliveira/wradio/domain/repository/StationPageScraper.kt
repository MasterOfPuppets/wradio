package pt.pauloliveira.wradio.domain.repository

import pt.pauloliveira.wradio.domain.model.Station

interface StationPageScraper {

    /**
     * Finds audio streams reachable from a radio's web page.
     * [startUrls] are tried in order until one is reachable (e.g. https before http).
     */
    suspend fun scrape(startUrls: List<String>): List<Station>
}
