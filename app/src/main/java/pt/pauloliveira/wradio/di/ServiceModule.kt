package pt.pauloliveira.wradio.di

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import pt.pauloliveira.wradio.R
import pt.pauloliveira.wradio.domain.repository.PreferencesRepository
import pt.pauloliveira.wradio.service.SafeMediaSourceFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ServiceModule {

    private const val MILLIS_PER_SECOND = 1000
    private const val BUFFER_TO_START_MS = 1500
    private const val BUFFER_TO_RESUME_MS = 2000
    private const val STREAM_TIMEOUT_SECONDS = 30L

    @Provides
    @Singleton
    @OptIn(UnstableApi::class)
    fun provideAudioPlayer(
        @ApplicationContext context: Context,
        preferencesRepository: PreferencesRepository
    ): Player {

        val bufferSeconds = runBlocking {
            preferencesRepository.getBufferSeconds().first()
        }
        val bufferMs = bufferSeconds * MILLIS_PER_SECOND

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                bufferMs,
                bufferMs,
                BUFFER_TO_START_MS,
                BUFFER_TO_RESUME_MS
            )
            .build()

        // No logging interceptor: it would buffer the endless stream body
        val streamingClient = OkHttpClient.Builder()
            .connectTimeout(STREAM_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(STREAM_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        val userAgent = Util.getUserAgent(context, context.getString(R.string.app_name))

        val dataSourceFactory = OkHttpDataSource.Factory(streamingClient)
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(mapOf("Icy-MetaData" to "1"))

        val mediaSourceFactory = SafeMediaSourceFactory(
            DefaultMediaSourceFactory(context).setDataSourceFactory(dataSourceFactory),
            dataSourceFactory
        )

        // USAGE_MEDIA makes Android route the audio to the media output rather than other sinks
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            // Without it the device may sleep while buffering with the screen off and never recover.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.setAudioAttributes(audioAttributes, /* handleAudioFocus= */ true)

        return player
    }
}