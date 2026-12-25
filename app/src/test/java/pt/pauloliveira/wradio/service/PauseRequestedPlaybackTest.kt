package pt.pauloliveira.wradio.service

import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class PauseRequestedPlaybackTest {

    private val player: Player = mockk(relaxed = true)

    @Test
    fun `pauses while playing`() {
        givenPlayer(playWhenReady = true, isPlaying = true)

        pauseRequestedPlayback(player)

        verify(exactly = 1) { player.pause() }
    }

    @Test
    fun `pauses while buffering`() {
        givenPlayer(playWhenReady = true, isPlaying = false)

        pauseRequestedPlayback(player)

        verify(exactly = 1) { player.pause() }
    }

    @Test
    fun `does nothing when already paused`() {
        givenPlayer(playWhenReady = false, isPlaying = false)

        pauseRequestedPlayback(player)

        verify(exactly = 0) { player.pause() }
    }

    private fun givenPlayer(playWhenReady: Boolean, isPlaying: Boolean) {
        every { player.playWhenReady } returns playWhenReady
        every { player.isPlaying } returns isPlaying
    }
}
