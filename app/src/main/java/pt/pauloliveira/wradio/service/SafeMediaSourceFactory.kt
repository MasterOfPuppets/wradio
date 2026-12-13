package pt.pauloliveira.wradio.service

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Keeps `setMediaItems` from throwing when a stream needs a media module the app does not ship
 * (e.g. HLS/DASH). A throw there makes the session reject the command while the MediaController
 * has already masked the new playlist, which desyncs both sides and crashes the controller.
 * Falling back to a progressive source turns it into a regular playback error instead.
 */
@OptIn(UnstableApi::class)
class SafeMediaSourceFactory(
    private val delegate: DefaultMediaSourceFactory,
    dataSourceFactory: DataSource.Factory
) : MediaSource.Factory {

    private val fallback = ProgressiveMediaSource.Factory(dataSourceFactory)

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory {
        delegate.setDrmSessionManagerProvider(provider)
        fallback.setDrmSessionManagerProvider(provider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory {
        delegate.setLoadErrorHandlingPolicy(policy)
        fallback.setLoadErrorHandlingPolicy(policy)
        return this
    }

    override fun getSupportedTypes(): IntArray = delegate.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        return try {
            delegate.createMediaSource(mediaItem)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Unsupported media type for ${mediaItem.localConfiguration?.uri}, using progressive fallback", e)
            fallback.createMediaSource(mediaItem)
        }
    }

    private companion object {
        const val TAG = "SafeMediaSourceFactory"
    }
}
