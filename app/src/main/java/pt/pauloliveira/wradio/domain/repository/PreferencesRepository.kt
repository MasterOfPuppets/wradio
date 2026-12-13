package pt.pauloliveira.wradio.domain.repository

import kotlinx.coroutines.flow.Flow

interface PreferencesRepository {

    fun getBufferSeconds(): Flow<Int>

    suspend fun setBufferSeconds(seconds: Int)

    fun getBluetoothAutoPause(): Flow<Boolean>

    suspend fun setBluetoothAutoPause(enabled: Boolean)

    fun getReportPlayedStations(): Flow<Boolean>

    suspend fun setReportPlayedStations(enabled: Boolean)

    suspend fun resetToDefaults()

    suspend fun setResetPending(pending: Boolean)

    fun isResetPending(): Flow<Boolean>
}