package pt.pauloliveira.wradio.data.logo

import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** Uses OkHttp because, unlike HttpURLConnection, it follows redirects from http to https. */
class LogoDownloader @Inject constructor(okHttpClient: OkHttpClient) {

    private val client = okHttpClient.newBuilder()
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** Returns null when the image is unreachable or larger than [MAX_BYTES]. */
    fun download(url: String): ByteArray? {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return null
        return try {
            client.newCall(Request.Builder().url(httpUrl).build()).execute().use { readBody(it) }
        } catch (e: IOException) {
            Log.w(TAG, "Logo download failed", e)
            null
        }
    }

    private fun readBody(response: Response): ByteArray? {
        val source = response.body?.source()
        if (!response.isSuccessful || source == null) return null
        val isTooLarge = source.request(MAX_BYTES + 1)
        return if (isTooLarge) null else source.readByteArray()
    }

    internal companion object {
        const val MAX_BYTES = 5L * 1024 * 1024
        private const val TIMEOUT_SECONDS = 10L
        private const val TAG = "LogoDownloader"
    }
}
