package pt.pauloliveira.wradio.ui.explore

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import pt.pauloliveira.wradio.data.remote.source.SearchResult
import pt.pauloliveira.wradio.data.remote.source.UnifiedSearchDataSource
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationRepository
import pt.pauloliveira.wradio.service.connection.WRadioPlayerClient

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreViewModelTest {

    private val repository: StationRepository = mockk(relaxed = true)
    private val playerClient: WRadioPlayerClient = mockk(relaxed = true)
    private val searchDataSource: UnifiedSearchDataSource = mockk()

    private val remoteStation = Station(uuid = "uuid-1", name = "Radio", streamUrl = "http://radio.example/stream")

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { searchDataSource.search(any(), any()) } returns listOf(SearchResult(remoteStation, "radio-browser-de1"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `station edited locally is shown as saved`() = runTest {
        val edited = remoteStation.copy(name = "My name", streamUrl = "http://other.example/stream")

        assertEquals(StationStatus.Saved, searchedStatus(savedStations = listOf(edited)))
    }

    @Test
    fun `unknown station is shown as not saved`() = runTest {
        assertEquals(StationStatus.NotSaved, searchedStatus(savedStations = emptyList()))
    }

    @Test
    fun `importing a new station saves it`() = runTest {
        coEvery { repository.getStation(remoteStation.uuid) } returns null

        createViewModel().importStation(remoteStation)

        coVerify(exactly = 1) { repository.importStation(remoteStation) }
    }

    @Test
    fun `importing a saved station neither inserts it nor stops the player`() = runTest {
        coEvery { repository.getStation(remoteStation.uuid) } returns remoteStation

        createViewModel().importStation(remoteStation)

        coVerify(exactly = 0) { repository.importStation(any()) }
        coVerify(exactly = 0) { playerClient.stopAndClear() }
    }

    @Test
    fun `repeated import while the first is running is ignored`() = runTest {
        val playerStopped = CompletableDeferred<Unit>()
        coEvery { repository.getStation(remoteStation.uuid) } returns null
        coEvery { playerClient.stopAndClear() } coAnswers { playerStopped.await() }
        val viewModel = createViewModel()

        viewModel.importStation(remoteStation)
        viewModel.importStation(remoteStation)
        playerStopped.complete(Unit)

        coVerify(exactly = 1) { repository.importStation(any()) }
    }

    private suspend fun searchedStatus(savedStations: List<Station>): StationStatus {
        val viewModel = createViewModel(savedStations)
        viewModel.search("radio")
        return viewModel.uiState.filterIsInstance<ExploreUiState.Success>().first().stations.single().status
    }

    private fun createViewModel(savedStations: List<Station> = emptyList()): ExploreViewModel {
        every { repository.getAllStations() } returns flowOf(savedStations)
        return ExploreViewModel(repository, playerClient, mockk(relaxed = true), searchDataSource, mockk())
    }
}
