package pt.pauloliveira.wradio.domain.repository

import pt.pauloliveira.wradio.domain.model.ScraperConfig

interface ScraperConfigRepository {

    /**
     * Returns the current scraper config (local cache > bundled fallback).
     */
    suspend fun getConfig(): ScraperConfig

    /**
     * Checks remote for a newer version and updates local cache if found.
     * Returns true if an update was applied.
     */
    suspend fun refreshFromRemote(): Boolean
}
