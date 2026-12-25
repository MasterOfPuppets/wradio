package pt.pauloliveira.wradio.data.remote

import android.util.Log
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import pt.pauloliveira.wradio.data.repository.SourceConfigRepositoryImpl
import pt.pauloliveira.wradio.domain.repository.SourcesRefreshResult
import java.io.IOException

class OfflineChecksTest {

    private val offlineClient = OkHttpClient.Builder()
        .addInterceptor { throw IOException("offline") }
        .build()

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.w(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `update check reports failure instead of up to date`() = runTest {
        assertEquals(UpdateCheckResult.Failed, UpdateChecker(offlineClient).checkForUpdate())
    }

    @Test
    fun `source refresh reports failure instead of up to date`() = runTest {
        val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
        val repository = SourceConfigRepositoryImpl(mockk(), moshi, offlineClient)

        assertEquals(SourcesRefreshResult.Failed, repository.refreshFromRemote())
    }
}
