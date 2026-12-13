package pt.pauloliveira.wradio.data.repository

import android.content.Context
import android.util.Log
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import pt.pauloliveira.wradio.data.remote.dto.ScraperConfigDto
import pt.pauloliveira.wradio.domain.model.ScraperConfig
import pt.pauloliveira.wradio.domain.repository.ScraperConfigRepository
import java.io.File
import java.io.IOException
import javax.inject.Inject

class ScraperConfigRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    moshi: Moshi,
    private val okHttpClient: OkHttpClient
) : ScraperConfigRepository {

    companion object {
        private const val TAG = "ScraperConfig"
        private const val REMOTE_URL =
            "https://raw.githubusercontent.com/MasterOfPuppets/wradio/main/scraper.json"
        private const val BUNDLED_FILENAME = "scraper.json"
        private const val LOCAL_FILENAME = "scraper_cache.json"
    }

    private val adapter = moshi.adapter(ScraperConfigDto::class.java)

    override suspend fun getConfig(): ScraperConfig = withContext(Dispatchers.IO) {
        (readLocalCache() ?: readBundled()).toDomain()
    }

    override suspend fun refreshFromRemote(): Boolean = withContext(Dispatchers.IO) {
        try {
            val remote = fetchRemote() ?: return@withContext false
            val current = readLocalCache() ?: readBundled()
            if (remote.version <= current.version) return@withContext false
            writeLocalCache(remote)
            true
        } catch (e: IOException) {
            Log.w(TAG, "Remote scraper config unavailable", e)
            false
        } catch (e: JsonDataException) {
            Log.w(TAG, "Remote scraper config is invalid", e)
            false
        }
    }

    private fun fetchRemote(): ScraperConfigDto? {
        val request = Request.Builder().url(REMOTE_URL).build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return adapter.fromJson(response.body?.string() ?: return null)
        }
    }

    private fun readLocalCache(): ScraperConfigDto? {
        val file = File(context.filesDir, LOCAL_FILENAME)
        if (!file.exists()) return null
        return try {
            adapter.fromJson(file.readText())
        } catch (e: IOException) {
            Log.w(TAG, "Discarding unreadable scraper config cache", e)
            null
        } catch (e: JsonDataException) {
            Log.w(TAG, "Discarding invalid scraper config cache", e)
            null
        }
    }

    private fun writeLocalCache(config: ScraperConfigDto) {
        File(context.filesDir, LOCAL_FILENAME).writeText(adapter.toJson(config))
    }

    private fun readBundled(): ScraperConfigDto {
        val json = context.assets.open(BUNDLED_FILENAME).bufferedReader().use { it.readText() }
        return requireNotNull(adapter.fromJson(json)) { "Bundled $BUNDLED_FILENAME is empty" }
    }

    private fun ScraperConfigDto.toDomain(): ScraperConfig {
        val defaults = ScraperConfig()
        return ScraperConfig(
            version = version,
            audioExtensions = audioExtensions?.toLowerSet() ?: defaults.audioExtensions,
            playlistExtensions = playlistExtensions?.toLowerSet() ?: defaults.playlistExtensions,
            ignoredExtensions = ignoredExtensions?.toLowerSet() ?: defaults.ignoredExtensions,
            streamPorts = streamPorts?.toSet() ?: defaults.streamPorts,
            streamPathPatterns = streamPathPatterns ?: defaults.streamPathPatterns,
            streamHosts = streamHosts ?: defaults.streamHosts,
            streamHostKeywords = streamHostKeywords ?: defaults.streamHostKeywords,
            ignoredHosts = ignoredHosts ?: defaults.ignoredHosts,
            maxProbes = maxProbes ?: defaults.maxProbes,
            maxDepth = maxDepth ?: defaults.maxDepth,
            maxPages = maxPages ?: defaults.maxPages,
            probeConcurrency = probeConcurrency ?: defaults.probeConcurrency,
            timeoutSeconds = timeoutSeconds ?: defaults.timeoutSeconds
        )
    }

    private fun List<String>.toLowerSet(): Set<String> = map { it.lowercase() }.toSet()
}
