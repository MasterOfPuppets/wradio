package pt.pauloliveira.wradio.service.connection

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationRepository

@OptIn(ExperimentalCoroutinesApi::class)
class WRadioPlayerClientHlsRetryTest {

    @get:Rule
    val filesDir = TemporaryFolder()

    private val repository: StationRepository = mockk(relaxed = true)
    private val controller: MediaController = mockk(relaxed = true)
    private val station = Station(uuid = "uuid-1", name = "Radio", streamUrl = "http://radio.example/stream")

    private lateinit var client: WRadioPlayerClient
    private lateinit var unrecognizedContainer: PlaybackException

    @Before
    fun setup() {
        mockAndroidFramework()
        val context: Context = mockk(relaxed = true)
        every { context.filesDir } returns filesDir.root
        every { controller.isConnected } returns true
        every { controller.currentMediaItem } returns null
        unrecognizedContainer =
            PlaybackException(null, null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)

        client = WRadioPlayerClient(context, repository)
        client.clientScope = CoroutineScope(UnconfinedTestDispatcher())
        connectController()
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `station is persisted as HLS when the HLS retry plays`() = runTest {
        client.play(station)
        client.playerListener.onPlayerError(unrecognizedContainer)
        client.playerListener.onPlaybackStateChanged(Player.STATE_READY)

        verify(exactly = 1) { controller.replaceMediaItem(any(), any()) }
        coVerify(exactly = 1) { repository.markAsHls(station.uuid) }
    }

    @Test
    fun `station is not persisted as HLS when it plays after a failed HLS retry`() = runTest {
        client.play(station)
        client.playerListener.onPlayerError(unrecognizedContainer)
        client.playerListener.onPlayerError(unrecognizedContainer)
        client.playerListener.onPlaybackStateChanged(Player.STATE_READY)

        coVerify(exactly = 0) { repository.markAsHls(any()) }
    }

    @Test
    fun `station is not persisted as HLS when played again during the HLS retry`() = runTest {
        client.play(station)
        client.playerListener.onPlayerError(unrecognizedContainer)
        client.play(station)
        client.playerListener.onPlaybackStateChanged(Player.STATE_READY)

        coVerify(exactly = 0) { repository.markAsHls(any()) }
    }

    private fun mockAndroidFramework() {
        mockkStatic(Log::class, Uri::class, SystemClock::class)
        every { Log.e(any(), any()) } returns 0
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        every { SystemClock.elapsedRealtime() } returns 0L
        mockkConstructor(Bundle::class)
        every { anyConstructed<Bundle>().putString(any(), any()) } returns Unit
        every { anyConstructed<Bundle>().putBoolean(any(), any()) } returns Unit
    }

    // The real controller needs a bound service, so a connected one is put in place directly.
    private fun connectController() {
        WRadioPlayerClient::class.java.getDeclaredField("controller").apply {
            isAccessible = true
            set(client, controller)
        }
    }
}
