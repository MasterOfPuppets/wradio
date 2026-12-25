package pt.pauloliveira.wradio.service.connection

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationRepository

@OptIn(ExperimentalCoroutinesApi::class)
class WRadioPlayerClientTest {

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
        client.attachController(controller)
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

    @Test
    fun `watchdog restarts a stalled stream without replacing the playlist`() = runTest {
        givenStalledStream(playWhenReady = true)

        waitForWatchdog()

        verifyOrder {
            controller.stop()
            controller.seekToDefaultPosition()
            controller.prepare()
        }
        verify(exactly = 0) { controller.setMediaItem(any()) }
    }

    @Test
    fun `watchdog does not restart a paused stream`() = runTest {
        givenStalledStream(playWhenReady = false)

        waitForWatchdog()

        verifyNotRestarted()
    }

    @Test
    fun `watchdog is armed again when a stalled stream is resumed`() = runTest {
        givenStalledStream(playWhenReady = false)
        waitForWatchdog()

        every { controller.playWhenReady } returns true
        client.playerListener.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        waitForWatchdog()

        verify(exactly = 1) { controller.stop() }
    }

    @Test
    fun `watchdog does nothing when the stream recovers in time`() = runTest {
        givenStalledStream(playWhenReady = true)
        client.playerListener.onPlaybackStateChanged(Player.STATE_READY)

        waitForWatchdog()

        verifyNotRestarted()
    }

    @Test
    fun `playback started outside the app is shown when connecting`() = runTest {
        coEvery { repository.getStation(station.uuid) } returns station
        every { controller.currentMediaItem } returns mediaItemOf(station)
        every { controller.isPlaying } returns true

        client.attachController(controller)

        assertEquals(station, client.playerState.value.station)
        assertTrue(client.playerState.value.isPlaying)
    }

    @Test
    fun `station changed outside the app replaces the one shown`() = runTest {
        val other = station.copy(uuid = "uuid-2", name = "Other")
        coEvery { repository.getStation(other.uuid) } returns other
        client.play(station)

        every { controller.currentMediaItem } returns mediaItemOf(other)
        client.playerListener.onMediaItemTransition(mediaItemOf(other), Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)

        assertEquals(other, client.playerState.value.station)
    }

    @Test
    fun `slow station lookup does not replace a station played meanwhile`() = runTest {
        val external = station.copy(uuid = "uuid-2", name = "External")
        val lookup = CompletableDeferred<Station?>()
        coEvery { repository.getStation(external.uuid) } coAnswers { lookup.await() }
        client.playerListener.onMediaItemTransition(mediaItemOf(external), Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)

        client.play(station)
        every { controller.currentMediaItem } returns mediaItemOf(station)
        lookup.complete(external)

        assertEquals(station, client.playerState.value.station)
    }

    @Test
    fun `HLS is tried only once for a station played outside the app`() = runTest {
        coEvery { repository.getStation(station.uuid) } returns station
        every { controller.currentMediaItem } returns mediaItemOf(station)
        client.attachController(controller)

        client.playerListener.onPlayerError(unrecognizedContainer)
        client.playerListener.onMediaItemTransition(mediaItemOf(station), Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        client.playerListener.onPlayerError(unrecognizedContainer)

        verify(exactly = 1) { controller.replaceMediaItem(any(), any()) }
    }

    private fun TestScope.givenStalledStream(playWhenReady: Boolean) {
        client.clientScope = CoroutineScope(StandardTestDispatcher(testScheduler))
        every { controller.currentMediaItem } returns mockk()
        every { controller.playWhenReady } returns playWhenReady
        client.playerListener.onPlaybackStateChanged(Player.STATE_BUFFERING)
    }

    private fun TestScope.waitForWatchdog() {
        advanceTimeBy(WRadioPlayerClient.BUFFERING_WATCHDOG_MS)
        runCurrent()
    }

    private fun verifyNotRestarted() {
        verify(exactly = 0) { controller.stop() }
        verify(exactly = 0) { controller.prepare() }
    }

    private fun mockAndroidFramework() {
        mockkStatic(Log::class, Uri::class, SystemClock::class)
        every { Log.e(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        every { SystemClock.elapsedRealtime() } returns 0L
        mockkConstructor(Bundle::class)
        every { anyConstructed<Bundle>().putString(any(), any()) } returns Unit
        every { anyConstructed<Bundle>().putBoolean(any(), any()) } returns Unit
        every { anyConstructed<Bundle>().getBoolean(any()) } returns false
    }

    private fun mediaItemOf(station: Station): MediaItem {
        val extras: Bundle = mockk(relaxed = true)
        every { extras.getString(WRadioPlayerClient.EXTRA_STATION_UUID) } returns station.uuid
        val metadata = MediaMetadata.Builder().setTitle(station.name).setExtras(extras).build()
        return MediaItem.Builder().setMediaMetadata(metadata).build()
    }
}
