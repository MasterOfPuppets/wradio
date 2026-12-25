package pt.pauloliveira.wradio.domain.repository

import kotlinx.coroutines.flow.Flow

interface PreferencesRepository {

    companion object {
        const val DEFAULT_BUFFER_SECONDS = 30
        const val DEFAULT_BLUETOOTH_AUTO_PAUSE = true
        const val DEFAULT_REPORT_PLAYED_STATIONS = false
    }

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