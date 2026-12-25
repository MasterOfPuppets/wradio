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
import pt.pauloliveira.wradio.data.remote.dto.SourceConfigDto
import pt.pauloliveira.wradio.data.remote.dto.SourceDto
import pt.pauloliveira.wradio.domain.model.Source
import pt.pauloliveira.wradio.domain.model.SourceConfig
import pt.pauloliveira.wradio.domain.repository.SourceConfigRepository
import pt.pauloliveira.wradio.domain.repository.SourcesRefreshResult
import java.io.File
import java.io.IOException
import javax.inject.Inject

class SourceConfigRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val moshi: Moshi,
    private val okHttpClient: OkHttpClient
) : SourceConfigRepository {

    companion object {
        private const val TAG = "SourceConfig"
        private const val REMOTE_URL =
            "https://raw.githubusercontent.com/MasterOfPuppets/wradio/main/sources.json"
        private const val LOCAL_FILENAME = "sources_cache.json"
    }

    private val adapter = moshi.adapter(SourceConfigDto::class.java)

    override suspend fun getConfig(): SourceConfig = withContext(Dispatchers.IO) {
        val cached = readLocalCache()
        if (cached != null) return@withContext cached.toDomain()

        val bundled = readBundled()
        bundled.toDomain()
    }

    override suspend fun refreshFromRemote(): SourcesRefreshResult = withContext(Dispatchers.IO) {
        try {
            applyIfNewer(fetchRemote())
        } catch (e: IOException) {
            Log.w(TAG, "Remote source config unavailable", e)
            SourcesRefreshResult.Failed
        } catch (e: JsonDataException) {
            Log.w(TAG, "Remote source config is invalid", e)
            SourcesRefreshResult.Failed
        }
    }

    private fun applyIfNewer(remote: SourceConfigDto): SourcesRefreshResult {
        val current = readLocalCache() ?: readBundled()
        if (remote.version <= current.version) return SourcesRefreshResult.UpToDate
        writeLocalCache(remote)
        return SourcesRefreshResult.Updated
    }

    private fun fetchRemote(): SourceConfigDto {
        val request = Request.Builder().url(REMOTE_URL).build()
        return okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} fetching source config")
            adapter.fromJson(response.body?.string().orEmpty()) ?: throw IOException("Empty source config")
        }
    }

    private fun readLocalCache(): SourceConfigDto? {
        val file = File(context.filesDir, LOCAL_FILENAME)
        if (!file.exists()) return null
        return try {
            adapter.fromJson(file.readText())
        } catch (e: IOException) {
            Log.w(TAG, "Discarding unreadable source config cache", e)
            null
        } catch (e: JsonDataException) {
            Log.w(TAG, "Discarding invalid source config cache", e)
            null
        }
    }

    private fun writeLocalCache(config: SourceConfigDto) {
        val file = File(context.filesDir, LOCAL_FILENAME)
        file.writeText(adapter.toJson(config))
    }

    private fun readBundled(): SourceConfigDto {
        val json = context.assets.open("sources.json").bufferedReader().readText()
        return adapter.fromJson(json)!!
    }

    private fun SourceConfigDto.toDomain(): SourceConfig {
        return SourceConfig(
            version = this.version,
            sources = this.sources.map { it.toDomain() }
        )
    }

    private fun SourceDto.toDomain(): Source {
        return Source(
            id = this.id,
            parser = this.parser,
            baseUrl = this.baseUrl,
            enabled = this.enabled,
            fallbackOnly = this.fallbackOnly
        )
    }
}

