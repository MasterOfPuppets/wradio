package pt.pauloliveira.wradio.ui.settings

import android.app.backup.BackupManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pt.pauloliveira.wradio.data.export.ImportResult
import pt.pauloliveira.wradio.data.export.StationExportManager
import pt.pauloliveira.wradio.data.remote.AppUpdate
import pt.pauloliveira.wradio.BuildConfig
import pt.pauloliveira.wradio.data.remote.UpdateCheckResult
import pt.pauloliveira.wradio.data.remote.UpdateChecker
import pt.pauloliveira.wradio.domain.repository.PreferencesRepository
import pt.pauloliveira.wradio.domain.repository.SourceConfigRepository
import pt.pauloliveira.wradio.domain.repository.SourcesRefreshResult
import pt.pauloliveira.wradio.domain.repository.StationRepository
import pt.pauloliveira.wradio.service.connection.WRadioPlayerClient
import pt.pauloliveira.wradio.ui.common.WhileUiSubscribed
import javax.inject.Inject

private const val TAG = "SettingsViewModel"

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val stationRepository: StationRepository,
    private val preferencesRepository: PreferencesRepository,
    private val sourceConfigRepository: SourceConfigRepository,
    private val updateChecker: UpdateChecker,
    private val playerClient: WRadioPlayerClient,
    val exportManager: StationExportManager
) : ViewModel() {

    val bufferSize: StateFlow<Int> = preferencesRepository.getBufferSeconds()
        .stateIn(
            scope = viewModelScope,
            started = WhileUiSubscribed,
            initialValue = PreferencesRepository.DEFAULT_BUFFER_SECONDS
        )

    val bluetoothAutoPause: StateFlow<Boolean> = preferencesRepository.getBluetoothAutoPause()
        .stateIn(
            scope = viewModelScope,
            started = WhileUiSubscribed,
            initialValue = PreferencesRepository.DEFAULT_BLUETOOTH_AUTO_PAUSE
        )

    val reportPlayedStations: StateFlow<Boolean> = preferencesRepository.getReportPlayedStations()
        .stateIn(
            scope = viewModelScope,
            started = WhileUiSubscribed,
            initialValue = PreferencesRepository.DEFAULT_REPORT_PLAYED_STATIONS
        )

    fun saveReportPlayedStations(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setReportPlayedStations(enabled)
        }
    }

    suspend fun saveBufferSize(seconds: Int) {
        preferencesRepository.setBufferSeconds(seconds)
    }

    fun saveBluetoothAutoPause(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setBluetoothAutoPause(enabled)
        }
    }

    fun clearAllData() {
        viewModelScope.launch {
            playerClient.stopAndClear()
            stationRepository.deleteAllStations()
            preferencesRepository.resetToDefaults()
            // Set flag AFTER clearing preferences so it persists
            preferencesRepository.setResetPending(true)
            BackupManager.dataChanged(context.packageName)
        }
    }

    private val _sourcesRefreshState = MutableStateFlow<SourcesRefreshState>(SourcesRefreshState.Idle)
    val sourcesRefreshState: StateFlow<SourcesRefreshState> = _sourcesRefreshState


    fun refreshSources() {
        viewModelScope.launch {
            _sourcesRefreshState.value = SourcesRefreshState.Loading
            _sourcesRefreshState.value = when (sourceConfigRepository.refreshFromRemote()) {
                SourcesRefreshResult.Updated -> SourcesRefreshState.Updated
                SourcesRefreshResult.UpToDate -> SourcesRefreshState.AlreadyUpToDate
                SourcesRefreshResult.Failed -> SourcesRefreshState.Failed
            }
        }
    }

    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState

    fun checkForUpdate() {
        if (!BuildConfig.UPDATE_CHECK_ENABLED) return
        viewModelScope.launch {
            _updateState.value = UpdateState.Checking
            _updateState.value = when (val result = updateChecker.checkForUpdate()) {
                is UpdateCheckResult.Available -> UpdateState.Available(result.update)
                UpdateCheckResult.UpToDate -> UpdateState.UpToDate
                UpdateCheckResult.Failed -> UpdateState.Failed
            }
        }
    }

    // Export/Import
    private val _exportImportState = MutableStateFlow<ExportImportState>(ExportImportState.Idle)
    val exportImportState: StateFlow<ExportImportState> = _exportImportState

    fun generateExportName(): String = exportManager.generateDefaultName()

    fun exportStations(uri: Uri, listName: String?) {
        viewModelScope.launch {
            try {
                val count = exportManager.exportToUri(uri, listName)
                _exportImportState.value = ExportImportState.ExportSuccess(count)
            } catch (e: Exception) {
                Log.w(TAG, "Export failed", e)
                _exportImportState.value = ExportImportState.Error(e.message ?: "Export failed")
            }
        }
    }

    fun importStations(uri: Uri) {
        viewModelScope.launch {
            try {
                val result = exportManager.importFromUri(uri)
                _exportImportState.value = ExportImportState.ImportSuccess(result)
            } catch (e: Exception) {
                Log.w(TAG, "Import failed", e)
                _exportImportState.value = ExportImportState.Error(e.message ?: "Import failed")
            }
        }
    }

    fun clearExportImportState() {
        _exportImportState.value = ExportImportState.Idle
    }
}

sealed interface SourcesRefreshState {
    data object Idle : SourcesRefreshState
    data object Loading : SourcesRefreshState
    data object Updated : SourcesRefreshState
    data object AlreadyUpToDate : SourcesRefreshState
    data object Failed : SourcesRefreshState
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object Failed : UpdateState
    data class Available(val update: AppUpdate) : UpdateState
}

sealed interface ExportImportState {
    data object Idle : ExportImportState
    data class ExportSuccess(val count: Int) : ExportImportState
    data class ImportSuccess(val result: ImportResult) : ExportImportState
    data class Error(val message: String) : ExportImportState
}
