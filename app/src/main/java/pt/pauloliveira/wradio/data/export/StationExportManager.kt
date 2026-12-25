package pt.pauloliveira.wradio.data.export

import android.content.Context
import android.net.Uri
import android.provider.Settings
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationRepository
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class ImportResult(val added: Int, val skipped: Int)

@Singleton
class StationExportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: StationRepository
) {
    private companion object {
        // The default mode does not truncate on every provider, leaving old content after the new JSON.
        const val TRUNCATE_MODE = "wt"
    }

    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val adapter = moshi.adapter(StationListExport::class.java).indent("  ")

    fun generateDefaultName(): String {
        val deviceName = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?: android.os.Build.MODEL
        val date = LocalDate.now().format(DateTimeFormatter.ofPattern("ddMMM", Locale.getDefault()))
        return "$deviceName-$date"
    }

    suspend fun exportToUri(uri: Uri, listName: String?): Int = withContext(Dispatchers.IO) {
        val stations = repository.getAllStations().first()
        val export = StationListExport(
            name = listName,
            exportedAt = Instant.now().toString(),
            stations = stations.map { StationExportItem.fromDomain(it) }
        )
        val json = adapter.toJson(export)
        val output = context.contentResolver.openOutputStream(uri, TRUNCATE_MODE)
            ?: throw IOException("Cannot write to file")
        output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        stations.size
    }

    suspend fun importFromUri(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val json = context.contentResolver.openInputStream(uri)?.use { stream ->
            stream.bufferedReader(Charsets.UTF_8).readText()
        } ?: throw IllegalStateException("Cannot read file")

        val export = adapter.fromJson(json)
            ?: throw IllegalStateException("Invalid file format")

        val newStations = selectNewStations(export.stations, repository.getAllStations().first())
        newStations.forEach { repository.importStation(it.toDomain()) }

        ImportResult(added = newStations.size, skipped = export.stations.size - newStations.size)
    }

    /** Leaves out stations whose UUID or stream is already saved or appears earlier in the same list. */
    private fun selectNewStations(items: List<StationExportItem>, saved: List<Station>): List<StationExportItem> {
        val savedUuids = saved.map { it.uuid }.toSet()
        val savedUrls = saved.map { it.streamUrl.lowercase() }.toSet()
        return items
            .filterNot { it.uuid in savedUuids || it.streamUrl.lowercase() in savedUrls }
            .distinctBy { it.uuid }
            .distinctBy { it.streamUrl.lowercase() }
    }
}
