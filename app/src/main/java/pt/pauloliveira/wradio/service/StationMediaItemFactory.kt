package pt.pauloliveira.wradio.service

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import pt.pauloliveira.wradio.data.content.LogoContentProvider
import pt.pauloliveira.wradio.domain.model.Station
import pt.pauloliveira.wradio.service.connection.WRadioPlayerClient

internal object StationMediaItemFactory {

    private val ICY_SCHEME = Regex("^icyx?://")

    /** Entry of the Android Auto list; the playable item is resolved when it is chosen. */
    fun browsableItem(station: Station): MediaItem = MediaItem.Builder()
        .setMediaId(station.uuid)
        .setMediaMetadata(libraryMetadata(station))
        .build()

    fun playableItem(station: Station): MediaItem = streamBuilder(station)
        .setMediaMetadata(libraryMetadata(station))
        .build()

    /** Item sent by the app through the MediaController, which needs the URL in the request metadata. */
    fun controllerItem(station: Station, preview: Boolean): MediaItem = streamBuilder(station)
        .setRequestMetadata(
            MediaItem.RequestMetadata.Builder()
                .setMediaUri(playableUrl(station).toUri())
                .build()
        )
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(station.name)
                .setExtras(stationExtras(station).apply { putBoolean(WRadioPlayerClient.EXTRA_PREVIEW, preview) })
                .build()
        )
        .build()

    private fun streamBuilder(station: Station): MediaItem.Builder = MediaItem.Builder()
        .setMediaId(station.uuid)
        .setUri(playableUrl(station))
        .setMimeType(hlsMimeTypeOrNull(station))

    private fun libraryMetadata(station: Station): MediaMetadata {
        val genre = station.tags.firstOrNull().orEmpty()
        return MediaMetadata.Builder()
            .setTitle(station.name)
            .setArtist(genre)
            .setAlbumTitle(genre)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setExtras(stationExtras(station))
            .setArtworkUri(station.logoBlob?.let { LogoContentProvider.getLogoUri(station.uuid) })
            .build()
    }

    private fun stationExtras(station: Station): Bundle = Bundle().apply {
        putString(WRadioPlayerClient.EXTRA_STATION_UUID, station.uuid)
    }

    private fun playableUrl(station: Station): String =
        station.streamUrl.replaceFirst(ICY_SCHEME, "http://")

    /** Forces the HLS source for stations flagged as HLS whose URL has no .m3u8 extension. */
    private fun hlsMimeTypeOrNull(station: Station): String? =
        if (station.isHls) MimeTypes.APPLICATION_M3U8 else null
}
