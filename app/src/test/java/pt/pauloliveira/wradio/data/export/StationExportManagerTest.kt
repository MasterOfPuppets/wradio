package pt.pauloliveira.wradio.data.export

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationRepository
import java.io.ByteArrayOutputStream
import java.io.IOException

class StationExportManagerTest {

    private val uri: Uri = mockk()
    private val contentResolver: ContentResolver = mockk()
    private val repository: StationRepository = mockk(relaxed = true)
    private val imported = mutableListOf<Station>()

    private lateinit var manager: StationExportManager

    @Before
    fun setup() {
        val context: Context = mockk()
        every { context.contentResolver } returns contentResolver
        coEvery { repository.importStation(capture(imported)) } returns Unit
        manager = StationExportManager(context, repository)
    }

    @Test
    fun `import skips a saved station whose stream URL was changed`() = runTest {
        givenSaved(station("uuid-1", "http://new.example/stream"))
        givenFile(station("uuid-1", "http://old.example/stream"), station("uuid-2", "http://two.example/stream"))

        val result = manager.importFromUri(uri)

        assertEquals(ImportResult(added = 1, skipped = 1), result)
        assertEquals(listOf("uuid-2"), imported.map { it.uuid })
    }

    @Test
    fun `import skips a saved stream with another UUID`() = runTest {
        givenSaved(station("uuid-1", "http://one.example/stream"))
        givenFile(station("uuid-2", "http://ONE.example/stream"))

        assertEquals(ImportResult(added = 0, skipped = 1), manager.importFromUri(uri))
        coVerify(exactly = 0) { repository.importStation(any()) }
    }

    @Test
    fun `import skips stations repeated inside the file`() = runTest {
        givenSaved()
        givenFile(
            station("uuid-1", "http://one.example/stream"),
            station("uuid-1", "http://two.example/stream"),
            station("uuid-2", "http://one.example/stream")
        )

        assertEquals(ImportResult(added = 1, skipped = 2), manager.importFromUri(uri))
        assertEquals(listOf("uuid-1"), imported.map { it.uuid })
    }

    @Test(expected = IOException::class)
    fun `export fails when the file cannot be opened`() = runTest {
        givenSaved(station("uuid-1", "http://one.example/stream"))
        every { contentResolver.openOutputStream(uri, any()) } returns null

        manager.exportToUri(uri, "list")
    }

    @Test
    fun `exported list can be imported back`() = runTest {
        val file = ByteArrayOutputStream()
        val station = station("uuid-1", "http://one.example/stream")
        givenSaved(station)
        every { contentResolver.openOutputStream(uri, "wt") } returns file

        assertEquals(1, manager.exportToUri(uri, "list"))

        givenSaved()
        every { contentResolver.openInputStream(uri) } returns file.toByteArray().inputStream()
        assertEquals(ImportResult(added = 1, skipped = 0), manager.importFromUri(uri))
        assertEquals(listOf(station), imported)
    }

    private fun station(uuid: String, streamUrl: String) =
        Station(uuid = uuid, name = "Radio", streamUrl = streamUrl)

    private fun givenSaved(vararg stations: Station) {
        every { repository.getAllStations() } returns flowOf(stations.toList())
    }

    private fun givenFile(vararg stations: Station) {
        val items = stations.joinToString(",") {
            """{"uuid":"${it.uuid}","name":"${it.name}","streamUrl":"${it.streamUrl}",""" +
                """"tags":[],"totalPlayTime":0,"isManuallyAdded":false}"""
        }
        val json = """{"name":"list","exportedAt":"2026-01-01T00:00:00Z","stations":[$items]}"""
        every { contentResolver.openInputStream(uri) } returns json.byteInputStream()
    }
}
