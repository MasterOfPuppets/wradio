package pt.pauloliveira.wradio.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import androidx.concurrent.futures.SuspendToFutureAdapter
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pt.pauloliveira.wradio.data.remote.RadioBrowserClickReporter
import pt.pauloliveira.wradio.domain.repository.PreferencesRepository
import pt.pauloliveira.wradio.domain.repository.StationRepository
import pt.pauloliveira.wradio.service.connection.WRadioPlayerClient
import javax.inject.Inject
import kotlin.math.round

@AndroidEntryPoint
class RadioService : MediaLibraryService() {

    companion object {
        private const val MEDIA_ROOT_ID = "wradio_root"
        private const val MEDIA_MY_RADIOS_ID = "wradio_my_radios"
        private const val DEFAULT_BLUETOOTH_AUTO_PAUSE = true
    }

    @Inject
    lateinit var player: Player
    @Inject
    lateinit var repository: StationRepository
    @Inject
    lateinit var preferencesRepository: PreferencesRepository
    @Inject
    lateinit var clickReporter: RadioBrowserClickReporter

    private var mediaLibrarySession: MediaLibrarySession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sessionStartTime: Long = 0
    private var currentPlayingUuid: String? = null
    private val MIN_LISTEN_THRESHOLD = 60000L

    // Cached so the noisy broadcast can pause synchronously, before audio is rerouted to the speaker.
    private lateinit var bluetoothAutoPause: StateFlow<Boolean>
    private lateinit var reportPlayedStations: StateFlow<Boolean>

    // Pause/resume of the same station must not count as a new click.
    private var lastReportedUuid: String? = null

    // Audio becoming noisy receiver (BT disconnected, headphones unplugged)
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (bluetoothAutoPause.value) pauseRequestedPlayback(player)
            }
        }
    }

    private val playerListener = object : Player.Listener {

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                startSession(player.currentMediaItem)
            } else {
                endSession()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (player.isPlaying) {
                endSession()
                startSession(mediaItem)
            }
        }

        @OptIn(UnstableApi::class)
        override fun onMetadata(metadata: Metadata) {
            for (i in 0 until metadata.length()) {
                val entry = metadata.get(i)
                if (entry is IcyInfo) {
                    val streamTitle = entry.title
                    if (!streamTitle.isNullOrBlank()) {
                        val currentItem = player.currentMediaItem ?: return
                        val currentMeta = currentItem.mediaMetadata

                        if (currentMeta.artist?.toString() == streamTitle) return

                        val newMeta = currentMeta.buildUpon()
                            .setArtist(streamTitle)
                            .build()

                        val newItem = currentItem.buildUpon()
                            .setMediaMetadata(newMeta)
                            .build()

                        player.replaceMediaItem(player.currentMediaItemIndex, newItem)
                    }
                }
            }
        }
    }

    private val librarySessionCallback = object : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = MediaItem.Builder()
                .setMediaId(MEDIA_ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("WRadio")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }

        @OptIn(UnstableApi::class)
        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            return when (parentId) {
                MEDIA_ROOT_ID -> {
                    val myRadiosFolder = MediaItem.Builder()
                        .setMediaId(MEDIA_MY_RADIOS_ID)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle("My Radios")
                                .setIsBrowsable(true)
                                .setIsPlayable(false)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                                .build()
                        )
                        .build()
                    Futures.immediateFuture(
                        LibraryResult.ofItemList(ImmutableList.of(myRadiosFolder), params)
                    )
                }
                MEDIA_MY_RADIOS_ID -> launchLibraryFuture {
                    val mediaItems = loadStationsByPlayTime().map { buildBrowsableMediaItem(it) }
                    LibraryResult.ofItemList(ImmutableList.copyOf(mediaItems), params)
                }
                else -> {
                    Futures.immediateFuture(
                        LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                    )
                }
            }
        }

        @OptIn(UnstableApi::class)
        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            return launchLibraryFuture {
                val station = repository.getAllStations().first().find { it.uuid == mediaId }
                if (station != null) {
                    LibraryResult.ofItem(buildPlayableMediaItem(station), null)
                } else {
                    LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                }
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val needsResolution = mediaItems.any { it.localConfiguration?.uri == null && it.requestMetadata.mediaUri == null }

            if (!needsResolution) {
                return Futures.immediateFuture(mediaItems)
            }

            // Android Auto envia só mediaId — construir playlist completa para next/prev
            val request = mediaItems.firstOrNull()
            return launchLibraryFuture {
                val stations = loadStationsByPlayTime()
                val startId = resolveStartId(stations, request?.mediaId, request?.requestMetadata?.searchQuery)
                rotateToStart(stations.map { buildPlayableMediaItem(it) }, startId)
            }
        }

        @OptIn(UnstableApi::class)
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = launchLibraryFuture {
            val stations = loadStationsByPlayTime()
            val playlist = rotateToStart(stations.map { buildPlayableMediaItem(it) }, lastPlayedId(stations))
            MediaSession.MediaItemsWithStartPosition(playlist, 0, C.TIME_UNSET)
        }
    }

    private fun <T> launchLibraryFuture(block: suspend () -> T): ListenableFuture<T> =
        SuspendToFutureAdapter.launchFuture(serviceScope.coroutineContext) { block() }

    private suspend fun loadStationsByPlayTime(): List<pt.pauloliveira.wradio.domain.model.Station> =
        repository.getAllStations().first().sortedByDescending { it.totalPlayTime }

    // Voice search ("play X on wRadio") arrives as a searchQuery without a mediaId.
    private fun resolveStartId(stations: List<pt.pauloliveira.wradio.domain.model.Station>, mediaId: String?, searchQuery: String?): String? {
        if (searchQuery == null) return mediaId
        return findStationByName(stations, searchQuery)?.uuid ?: lastPlayedId(stations)
    }

    private fun findStationByName(stations: List<pt.pauloliveira.wradio.domain.model.Station>, query: String): pt.pauloliveira.wradio.domain.model.Station? {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isEmpty()) return null
        return stations.firstOrNull { it.name.contains(normalizedQuery, ignoreCase = true) }
    }

    private fun lastPlayedId(stations: List<pt.pauloliveira.wradio.domain.model.Station>): String? =
        stations.maxByOrNull { it.lastPlayed ?: 0L }?.uuid

    private fun rotateToStart(playlist: List<MediaItem>, mediaId: String?): MutableList<MediaItem> {
        val startIndex = playlist.indexOfFirst { it.mediaId == mediaId }
        if (startIndex <= 0) return playlist.toMutableList()
        return (playlist.subList(startIndex, playlist.size) + playlist.subList(0, startIndex)).toMutableList()
    }

    private fun buildBrowsableMediaItem(station: pt.pauloliveira.wradio.domain.model.Station): MediaItem {
        val extras = Bundle().apply {
            putString(WRadioPlayerClient.EXTRA_STATION_UUID, station.uuid)
        }
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(station.name)
            .setArtist(station.tags.firstOrNull() ?: "")
            .setAlbumTitle(station.tags.firstOrNull() ?: "")
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setExtras(extras)
        if (station.logoBlob != null) {
            metadataBuilder.setArtworkUri(
                pt.pauloliveira.wradio.data.content.LogoContentProvider.getLogoUri(station.uuid)
            )
        }
        return MediaItem.Builder()
            .setMediaId(station.uuid)
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun buildPlayableMediaItem(station: pt.pauloliveira.wradio.domain.model.Station): MediaItem {
        var cleanUrl = station.streamUrl
        if (cleanUrl.startsWith("icy://") || cleanUrl.startsWith("icyx://")) {
            cleanUrl = cleanUrl.replace("icy://", "http://")
                .replace("icyx://", "http://")
        }
        val extras = Bundle().apply {
            putString(WRadioPlayerClient.EXTRA_STATION_UUID, station.uuid)
        }
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(station.name)
            .setArtist(station.tags.firstOrNull() ?: "")
            .setAlbumTitle(station.tags.firstOrNull() ?: "")
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setExtras(extras)
        if (station.logoBlob != null) {
            metadataBuilder.setArtworkUri(
                pt.pauloliveira.wradio.data.content.LogoContentProvider.getLogoUri(station.uuid)
            )
        }
        return MediaItem.Builder()
            .setMediaId(station.uuid)
            .setUri(cleanUrl)
            .setMimeType(WRadioPlayerClient.hlsMimeTypeOrNull(station))
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        mediaLibrarySession = MediaLibrarySession.Builder(this, player, librarySessionCallback).build()
        player.addListener(playerListener)
        bluetoothAutoPause = preferencesRepository.getBluetoothAutoPause()
            .stateIn(serviceScope, SharingStarted.Eagerly, DEFAULT_BLUETOOTH_AUTO_PAUSE)
        reportPlayedStations = preferencesRepository.getReportPlayedStations()
            .stateIn(serviceScope, SharingStarted.Eagerly, false)
        registerBluetoothReceiver()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onDestroy() {
        runCatching {
            unregisterReceiver(noisyReceiver)
        }
        mediaLibrarySession?.run {
            shutdownSharedPlayer(player, playerListener)
            release()
            mediaLibrarySession = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun registerBluetoothReceiver() {
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(noisyReceiver, filter)
        }
    }

    private fun startSession(mediaItem: MediaItem?) {
        val isPreview = mediaItem?.mediaMetadata?.extras?.getBoolean(WRadioPlayerClient.EXTRA_PREVIEW, false) ?: false
        if (isPreview) {
            sessionStartTime = 0
            currentPlayingUuid = null
            return
        }
        sessionStartTime = System.currentTimeMillis()
        currentPlayingUuid = mediaItem?.mediaMetadata?.extras?.getString(WRadioPlayerClient.EXTRA_STATION_UUID)
        currentPlayingUuid?.let { reportClickIfAllowed(it) }
    }

    private fun reportClickIfAllowed(uuid: String) {
        if (!reportPlayedStations.value || uuid == lastReportedUuid) return
        lastReportedUuid = uuid
        serviceScope.launch {
            if (isRadioBrowserStation(uuid)) clickReporter.reportClick(uuid)
        }
    }

    // Manually added and scraped stations have local UUIDs unknown to Radio Browser.
    private suspend fun isRadioBrowserStation(uuid: String): Boolean =
        repository.getStation(uuid)?.isManuallyAdded == false

    private fun endSession() {
        if (sessionStartTime == 0L || currentPlayingUuid == null) return

        val endTime = System.currentTimeMillis()
        val durationMs = endTime - sessionStartTime
        val uuidToUpdate = currentPlayingUuid!!

        sessionStartTime = 0
        currentPlayingUuid = null

        if (durationMs < MIN_LISTEN_THRESHOLD) return

        val minutesToAdd = round(durationMs / 60000.0).toLong()
        if (minutesToAdd > 0) {
            updateStationStatistics(uuidToUpdate, minutesToAdd)
        }
    }

    private fun updateStationStatistics(uuid: String, minutesToAdd: Long) {
        serviceScope.launch {
            val station = repository.getStation(uuid)
            if (station != null) {
                repository.updateStats(
                    uuid = uuid,
                    lastPlayed = System.currentTimeMillis(),
                    totalPlayTime = station.totalPlayTime + minutesToAdd
                )
            }
        }
    }
}

/**
 * Checks `playWhenReady` because `isPlaying` is false while buffering: playback would then resume on
 * the phone speaker once the buffer fills.
 */
internal fun pauseRequestedPlayback(player: Player) {
    if (player.playWhenReady) player.pause()
}

/**
 * Safely shuts down a [Player] that is a **@Singleton** shared across [RadioService] recreations.
 *
 * Uses `pause()` instead of `stop()` to keep the AudioTrack alive — this prevents
 * the A2DP stream from being torn down, which can cause car head units to not
 * re-activate their BT audio input on subsequent plays.
 *
 * `clearMediaItems()` is still called to reset the playlist state.
 */
internal fun shutdownSharedPlayer(player: Player, listener: Player.Listener) {
    player.removeListener(listener)
    player.pause()
    player.clearMediaItems()
}
