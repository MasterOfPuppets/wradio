package pt.pauloliveira.wradio.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import pt.pauloliveira.wradio.BuildConfig
import java.io.IOException
import javax.inject.Inject

data class AppUpdate(
    val latestVersion: String,
    val downloadUrl: String
)

sealed interface UpdateCheckResult {
    data class Available(val update: AppUpdate) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data object Failed : UpdateCheckResult
}

class UpdateChecker @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    companion object {
        private const val TAG = "UpdateChecker"
        private const val RELEASES_URL =
            "https://api.github.com/repos/MasterOfPuppets/wradio/releases/latest"
    }

    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            resultFor(fetchLatestRelease())
        } catch (e: IOException) {
            Log.w(TAG, "Update check failed", e)
            UpdateCheckResult.Failed
        } catch (e: JSONException) {
            Log.w(TAG, "Unexpected release data", e)
            UpdateCheckResult.Failed
        }
    }

    private fun fetchLatestRelease(): AppUpdate {
        val request = Request.Builder()
            .url(RELEASES_URL)
            .header("Accept", "application/vnd.github.v3+json")
            .header("Cache-Control", "no-cache, no-store, must-revalidate")
            .header("Pragma", "no-cache")
            .build()

        return okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} fetching latest release")
            parseRelease(JSONObject(response.body?.string().orEmpty()))
        }
    }

    private fun parseRelease(json: JSONObject): AppUpdate = AppUpdate(
        latestVersion = json.getString("tag_name").removePrefix("v"),
        downloadUrl = json.getString("html_url")
    )

    private fun resultFor(latest: AppUpdate): UpdateCheckResult =
        if (isNewer(latest.latestVersion, BuildConfig.VERSION_NAME)) {
            UpdateCheckResult.Available(latest)
        } else {
            UpdateCheckResult.UpToDate
        }

    private fun isNewer(remote: String, current: String): Boolean {
        val remoteParts = remote.split(".").mapNotNull { it.toIntOrNull() }
        val currentParts = current.split(".").mapNotNull { it.toIntOrNull() }

        for (i in 0 until maxOf(remoteParts.size, currentParts.size)) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }
}

