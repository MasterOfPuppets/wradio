package pt.pauloliveira.wradio.data.repository
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import pt.pauloliveira.wradio.domain.repository.PreferencesRepository
import javax.inject.Inject
class PreferencesRepositoryImpl @Inject constructor(
    private val dataStore: DataStore<Preferences>
) : PreferencesRepository {
    private companion object {
        val BUFFER_SECONDS_KEY = intPreferencesKey("buffer_seconds")
        val BLUETOOTH_AUTO_PAUSE_KEY = booleanPreferencesKey("bluetooth_auto_pause")
        val RESET_PENDING_KEY = booleanPreferencesKey("reset_pending")
        const val DEFAULT_BUFFER_SECONDS = 30
        const val DEFAULT_BLUETOOTH_AUTO_PAUSE = true
        val REPORT_PLAYED_STATIONS_KEY = booleanPreferencesKey("report_played_stations")
        const val DEFAULT_REPORT_PLAYED_STATIONS = false
    }
    override fun getBufferSeconds(): Flow<Int> {
        return dataStore.data.map { preferences ->
            preferences[BUFFER_SECONDS_KEY] ?: DEFAULT_BUFFER_SECONDS
        }
    }
    override suspend fun setBufferSeconds(seconds: Int) {
        dataStore.edit { preferences ->
            preferences[BUFFER_SECONDS_KEY] = seconds
        }
    }
    override fun getBluetoothAutoPause(): Flow<Boolean> {
        return dataStore.data.map { preferences ->
            preferences[BLUETOOTH_AUTO_PAUSE_KEY] ?: DEFAULT_BLUETOOTH_AUTO_PAUSE
        }
    }
    override suspend fun setBluetoothAutoPause(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[BLUETOOTH_AUTO_PAUSE_KEY] = enabled
        }
    }
    override fun getReportPlayedStations(): Flow<Boolean> {
        return dataStore.data.map { preferences ->
            preferences[REPORT_PLAYED_STATIONS_KEY] ?: DEFAULT_REPORT_PLAYED_STATIONS
        }
    }
    override suspend fun setReportPlayedStations(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[REPORT_PLAYED_STATIONS_KEY] = enabled
        }
    }
    override suspend fun resetToDefaults() {
        dataStore.edit { preferences ->
            preferences.clear()
        }
    }
    override suspend fun setResetPending(pending: Boolean) {
        dataStore.edit { preferences ->
            preferences[RESET_PENDING_KEY] = pending
        }
    }
    override fun isResetPending(): Flow<Boolean> {
        return dataStore.data.map { preferences ->
            preferences[RESET_PENDING_KEY] ?: false
        }
    }
}
