package pt.pauloliveira.wradio.domain.repository

import kotlinx.coroutines.flow.Flow
import pt.pauloliveira.wradio.domain.model.Station

interface StationRepository {

    fun getAllStations(): Flow<List<Station>>
    suspend fun getStation(uuid: String): Station?

    /** Creates a manually added station with a new UUID. */
    suspend fun createStation(name: String, streamUrl: String, logoBlob: ByteArray? = null, countryCode: String? = null, tags: List<String> = emptyList()): Station

    /** Saves a station keeping its UUID. Fails if it already exists. */
    suspend fun importStation(station: Station)

    /** Updates the editable fields. Fails if the name or URL is blank. */
    suspend fun updateStation(uuid: String, name: String, streamUrl: String, logoBlob: ByteArray? = null, countryCode: String? = null, tags: List<String> = emptyList())

    suspend fun updateStats(uuid: String, lastPlayed: Long?, totalPlayTime: Long)

    suspend fun markAsHls(uuid: String)

    suspend fun deleteStation(uuid: String)

    suspend fun deleteAllStations()
}