package pt.pauloliveira.wradio.service.connection

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.concurrent.futures.await
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.domain.repository.StationRepository
import pt.pauloliveira.wradio.service.RadioService
import pt.pauloliveira.wradio.service.diagnostics.PlaybackDiagnosticsLogger
import javax.inject.Inject
import javax.inject.Singleton
import androidx.core.net.toUri

@Singleton
class WRadioPlayerClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: StationRepository
) {

    companion object {
        const val EXTRA_STATION_UUID = "pt.pauloliveira.wradio.STATION_UUID"
        const val EXTRA_PREVIEW = "pt.pauloliveira.wradio.PREVIEW"

        /** Forces the HLS source for stations flagged as HLS whose URL has no .m3u8 extension. */
        fun hlsMimeTypeOrNull(station: Station): String? =
            if (station.isHls) MimeTypes.APPLICATION_M3U8 else null

        /**
         * How long the player may stay in STATE_BUFFERING before the watchdog forces a retry.
         * 30 s is generous enough for slow mobile data but short enough to recover quickly
         * after a Bluetooth reconnect where the underlying TCP stream is stale.
         */
        internal const val BUFFERING_WATCHDOG_MS = 30_000L

        private const val TAG = "WRadioPlayerClient"
    }

    private val _playerState = MutableStateFlow(PlayerState())
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()
    private val diagnostics = PlaybackDiagnosticsLogger(context)

    private var connection: Deferred<MediaController>? = null
    private var controller: MediaController? = null

    private var currentPlaylist: List<Station> = emptyList()

    /**
     * UUID of the station being retried as HLS; persisted as HLS once it reaches STATE_READY.
     * Must be cleared when the retry fails or a new playback starts: otherwise a later progressive
     * playback of the same station would be persisted as HLS and never play again.
     */
    private var hlsRetryUuid: String? = null

    /**
     * Coroutine scope for the buffering watchdog.
     * Uses Dispatchers.Main so MediaController calls are issued on the main thread (required by Media3).
     *
     * Exposed as `internal var` so unit tests can inject a TestScope directly, giving full
     * deterministic control over virtual time without relying on Dispatchers.setMain.
     */
    internal var clientScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var bufferingWatchdogJob: Job? = null

    // internal so tests can invoke callbacks directly
    internal val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            diagnostics.log(
                event = "client.player.on_is_playing_changed",
                details = mapOf("isPlaying" to isPlaying)
            )
            _playerState.update { it.copy(isPlaying = isPlaying) }
        }

        // The watchdog gives up while paused, so it must be re-armed when resuming a stalled stream.
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady && _playerState.value.isBuffering) startBufferingWatchdog()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            diagnostics.log(
                event = "client.player.on_playback_state_changed",
                details = mapOf("playbackState" to playbackState)
            )
            val isBuffering = playbackState == Player.STATE_BUFFERING
            _playerState.update { it.copy(isBuffering = isBuffering) }

            if (isBuffering) startBufferingWatchdog() else cancelBufferingWatchdog()
            if (playbackState == Player.STATE_READY) persistHlsRetry()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Player error: ${error.errorCodeName} - ${error.message}")
            diagnostics.log(
                event = "client.player.error",
                details = mapOf(
                    "errorCode" to error.errorCode,
                    "errorCodeName" to error.errorCodeName,
                    "message" to error.message
                )
            )
            cancelBufferingWatchdog()
            if (retryAsHls(error)) return
            hlsRetryUuid = null
            val friendlyMessage = getUserFriendlyErrorMessage(error)
            _playerState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMsg = friendlyMessage
                )
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            super.onMediaItemTransition(mediaItem, reason)
            showStationOf(mediaItem)
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            super.onMediaMetadataChanged(mediaMetadata)
            _playerState.update { it.copy(metadata = metadataText(mediaMetadata, it.station?.name)) }
        }
    }

    // ─── HLS fallback ──────────────────────────────────────────────────────────

    /**
     * Stations saved before HLS support (or HLS URLs without .m3u8) are played as progressive
     * streams and fail with an unrecognized container. Retry them once as HLS; the retried
     * station has isHls = true, so a second failure falls through to the normal error.
     */
    private fun retryAsHls(error: PlaybackException): Boolean {
        val ctrl = controller ?: return false
        val station = _playerState.value.station ?: return false
        val alreadyTriedAsHls = station.isHls || station.uuid == hlsRetryUuid
        if (alreadyTriedAsHls || !isUnrecognizedContainer(error)) return false

        diagnostics.log(event = "client.hls_retry", details = mapOf("uuid" to station.uuid))
        val hlsStation = station.copy(isHls = true)
        currentPlaylist = currentPlaylist.map { if (it.uuid == station.uuid) hlsStation else it }
        hlsRetryUuid = station.uuid
        _playerState.update { it.copy(station = hlsStation, isBuffering = true, errorMsg = null) }

        val isPreview = ctrl.currentMediaItem?.mediaMetadata?.extras?.getBoolean(EXTRA_PREVIEW) ?: false
        ctrl.replaceMediaItem(ctrl.currentMediaItemIndex, createMediaItem(hlsStation, isPreview))
        ctrl.prepare()
        ctrl.play()
        return true
    }

    private fun isUnrecognizedContainer(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED

    private fun persistHlsRetry() {
        val uuid = hlsRetryUuid ?: return
        hlsRetryUuid = null
        if (_playerState.value.station?.uuid != uuid) return
        clientScope.launch {
            try {
                repository.markAsHls(uuid)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to persist HLS flag for $uuid", e)
            }
        }
    }

    // ─── Buffering watchdog ────────────────────────────────────────────────────

    private fun startBufferingWatchdog() {
        diagnostics.log(event = "client.watchdog.start")
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = clientScope.launch {
            delay(BUFFERING_WATCHDOG_MS)
            retryCurrentStream()
        }
    }

    private fun cancelBufferingWatchdog() {
        diagnostics.log(event = "client.watchdog.cancel")
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
    }

    /**
     * Called by the watchdog after BUFFERING_WATCHDOG_MS.
     * If the controller is still connected, restart the current stream from scratch
     * (fresh HTTP connection — the old one is likely stale after a BT reconnect), keeping the
     * playlist so next/previous still work. A paused player is left alone.
     * If the controller is disconnected, clear the stale state so the UI is unblocked.
     */
    private fun retryCurrentStream() {
        val ctrl = controller ?: return
        diagnostics.log(
            event = "client.watchdog.fire",
            details = mapOf(
                "controllerConnected" to ctrl.isConnected,
                "isBuffering" to _playerState.value.isBuffering,
                "hasCurrentMediaItem" to (ctrl.currentMediaItem != null)
            )
        )

        if (!ctrl.isConnected) {
            Log.w(TAG, "Buffering watchdog: controller disconnected — clearing stale state")
            clearStaleController()
            return
        }

        if (!isStalled(ctrl)) return

        Log.w(TAG, "Buffering watchdog fired — forcing stream retry")
        ctrl.stop()
        ctrl.seekToDefaultPosition()
        ctrl.prepare()
    }

    private fun isStalled(ctrl: MediaController): Boolean =
        _playerState.value.isBuffering && ctrl.playWhenReady && ctrl.currentMediaItem != null

    private fun clearStaleController() {
        diagnostics.log(event = "client.controller.clear_stale")
        controller?.removeListener(playerListener)
        controller = null
        connection = null
        _playerState.update { it.copy(isBuffering = false) }
    }

    // ─── Error messages ────────────────────────────────────────────────────────

    private fun getUserFriendlyErrorMessage(error: PlaybackException): String {
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                context.getString(pt.pauloliveira.wradio.R.string.error_player_network)

            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ->
                context.getString(pt.pauloliveira.wradio.R.string.error_player_stream_offline)

            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                context.getString(pt.pauloliveira.wradio.R.string.error_player_unsupported)

            else -> context.getString(pt.pauloliveira.wradio.R.string.error_player_unknown, error.errorCodeName)
        }
    }

    fun clearError() {
        _playerState.update { it.copy(errorMsg = null) }
    }

    // ─── Controller management ─────────────────────────────────────────────────

    private suspend fun getController(): MediaController {
        discardDisconnectedController()
        return controller ?: pendingConnection().await()
    }

    // A stale controller (service was destroyed and recreated after BT disconnect)
    // silently drops all commands, causing permanent buffering.
    private fun discardDisconnectedController() {
        val cached = controller ?: return
        if (cached.isConnected) return
        Log.w(TAG, "Cached MediaController is disconnected — reconnecting")
        diagnostics.log(event = "client.controller.cached_disconnected")
        clearStaleController()
    }

    // A failed connection counts as cancelled, so the next command tries again instead of reusing it.
    private fun pendingConnection(): Deferred<MediaController> =
        connection?.takeUnless { it.isCancelled }
            ?: connectToService().also { connection = it }

    // Runs in clientScope so a caller that goes away does not cancel the connection for the others.
    private fun connectToService(): Deferred<MediaController> = clientScope.async {
        diagnostics.log(event = "client.controller.build_async")
        val sessionToken = SessionToken(context, ComponentName(context, RadioService::class.java))
        MediaController.Builder(context, sessionToken).buildAsync().await().also { attachController(it) }
    }

    /** Starts following [ctrl], which may already be playing (e.g. started from Android Auto). */
    internal fun attachController(ctrl: MediaController) {
        controller = ctrl
        ctrl.addListener(playerListener)
        diagnostics.log(
            event = "client.controller.connected",
            details = mapOf("logPath" to diagnostics.getAbsolutePath())
        )
        _playerState.update { it.copy(isPlaying = ctrl.isPlaying) }
        playerListener.onPlaybackStateChanged(ctrl.playbackState)
        showStationOf(ctrl.currentMediaItem)
    }

    // ─── Current station ───────────────────────────────────────────────────────

    /** Playback started outside the app (Android Auto, media buttons) is not in [currentPlaylist]. */
    private fun showStationOf(mediaItem: MediaItem?) {
        val uuid = stationUuidOf(mediaItem) ?: return
        val station = currentPlaylist.find { it.uuid == uuid }
        if (station != null) showStation(station) else clientScope.launch { showSavedStation(uuid) }
    }

    private suspend fun showSavedStation(uuid: String) {
        val station = repository.getStation(uuid) ?: return
        val isStillCurrent = stationUuidOf(controller?.currentMediaItem) == uuid
        if (isStillCurrent) showStation(station)
    }

    private fun showStation(station: Station) {
        val metadata = controller?.mediaMetadata?.let { metadataText(it, station.name) }
        _playerState.update { it.copy(station = station, metadata = metadata, errorMsg = null) }
    }

    private fun stationUuidOf(mediaItem: MediaItem?): String? =
        mediaItem?.mediaMetadata?.extras?.getString(EXTRA_STATION_UUID)

    private fun metadataText(mediaMetadata: MediaMetadata, stationName: String?): String? {
        val title = mediaMetadata.title?.toString()?.takeIf { it != stationName }
        return listOf(title, mediaMetadata.artist?.toString(), mediaMetadata.displayTitle?.toString())
            .firstOrNull { !it.isNullOrBlank() }
    }

    // ─── Public API ────────────────────────────────────────────────────────────

    /** Connects to the player so playback started outside the app is shown. Failing is not fatal. */
    suspend fun connect() {
        try {
            getController()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not connect to the player", e)
        }
    }

    suspend fun play(stations: List<Station>, startIndex: Int = 0, preview: Boolean = false) {
        diagnostics.log(
            event = "client.play",
            details = mapOf(
                "count" to stations.size,
                "startIndex" to startIndex,
                "preview" to preview
            )
        )
        val ctrl = getController()

        hlsRetryUuid = null
        currentPlaylist = stations
        if (stations.isNotEmpty()) {
            _playerState.update {
                it.copy(
                    station = stations[startIndex],
                    isBuffering = true,
                    errorMsg = null,
                    metadata = null
                )
            }
        }
        val mediaItems = stations.map { station ->
            createMediaItem(station, preview)
        }

        ctrl.setMediaItems(mediaItems, startIndex, 0L)
        ctrl.prepare()
        ctrl.play()
    }

    suspend fun play(station: Station, preview: Boolean = false) {
        play(listOf(station), 0, preview)
    }

    suspend fun resume() {
        diagnostics.log(event = "client.resume")
        getController().play()
    }

    suspend fun pause() {
        diagnostics.log(event = "client.pause")
        getController().pause()
    }

    suspend fun stop() {
        diagnostics.log(event = "client.stop")
        cancelBufferingWatchdog()
        getController().stop()
        _playerState.update { it.copy(isPlaying = false, isBuffering = false) }
    }

    /** Para o player e limpa o state (card desaparece). Usar em DELETE/IMPORT/RESET. */
    suspend fun stopAndClear() {
        diagnostics.log(event = "client.stop_and_clear")
        cancelBufferingWatchdog()
        val ctrl = getController()
        ctrl.stop()
        ctrl.clearMediaItems()
        currentPlaylist = emptyList()
        _playerState.update { PlayerState() }
    }

    /** Absolute path of playback diagnostics file. Useful for support/export scripts. */
    fun getDiagnosticsLogPath(): String = diagnostics.getAbsolutePath()

    private fun createMediaItem(station: Station, preview: Boolean = false): MediaItem {
        var cleanUrl = station.streamUrl
        if (cleanUrl.startsWith("icy://") || cleanUrl.startsWith("icyx://")) {
            cleanUrl = cleanUrl.replace("icy://", "http://")
                .replace("icyx://", "http://")
        }

        val extras = Bundle().apply {
            putString(EXTRA_STATION_UUID, station.uuid)
            putBoolean(EXTRA_PREVIEW, preview)
        }

        return MediaItem.Builder()
            .setMediaId(station.uuid)
            .setUri(cleanUrl)
            .setMimeType(hlsMimeTypeOrNull(station))
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setMediaUri(cleanUrl.toUri())
                    .build()
            )
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(station.name)
                    .setExtras(extras)
                    .build()
            )
            .build()
    }
}