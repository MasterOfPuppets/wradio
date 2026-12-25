package pt.pauloliveira.wradio.di

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import pt.pauloliveira.wradio.data.remote.scraper.StationPageScraperImpl
import pt.pauloliveira.wradio.data.repository.ScraperConfigRepositoryImpl
import pt.pauloliveira.wradio.domain.repository.ScraperConfigRepository
import pt.pauloliveira.wradio.domain.repository.StationPageScraper
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * OkHttp client for the page scraper. It must not log bodies: probed URLs may be endless audio streams.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ScraperHttpClient

@Module
@InstallIn(SingletonComponent::class)
abstract class ScraperModule {

    @Binds
    @Singleton
    abstract fun bindScraperConfigRepository(impl: ScraperConfigRepositoryImpl): ScraperConfigRepository

    @Binds
    abstract fun bindStationPageScraper(impl: StationPageScraperImpl): StationPageScraper
}

@Module
@InstallIn(SingletonComponent::class)
object ScraperNetworkModule {

    private const val CONNECTION_TIMEOUT_SECONDS = 5L
    private const val CALL_TIMEOUT_SECONDS = 10L

    @Provides
    @Singleton
    @ScraperHttpClient
    fun provideScraperHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECTION_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(CONNECTION_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
}
