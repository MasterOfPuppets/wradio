package pt.pauloliveira.wradio.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tells Radio Browser that a station was played (GET /json/url/{uuid}), which feeds its
 * popularity ranking. Only called when the user opted in.
 */
@Singleton
class RadioBrowserClickReporter @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val serverDiscovery: RadioBrowserServerDiscovery
) {

    suspend fun reportClick(stationUuid: String) = withContext(Dispatchers.IO) {
        val baseUrl = serverDiscovery.primaryBaseUrl() ?: FALLBACK_BASE_URL
        val request = Request.Builder().url("${baseUrl}json/url/$stationUuid").build()
        try {
            okHttpClient.newCall(request).execute().close()
        } catch (e: IOException) {
            Log.w(TAG, "Radio Browser click report failed", e)
        }
    }

    private companion object {
        const val TAG = "RadioBrowserClick"
        const val FALLBACK_BASE_URL = "https://de1.api.radio-browser.info/"
    }
}
