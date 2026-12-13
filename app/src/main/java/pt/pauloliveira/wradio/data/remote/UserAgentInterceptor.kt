package pt.pauloliveira.wradio.data.remote

import okhttp3.Interceptor
import okhttp3.Response
import pt.pauloliveira.wradio.BuildConfig

class UserAgentInterceptor(
    private val userAgent: String = DEFAULT_USER_AGENT
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder()
            .header(USER_AGENT_HEADER, userAgent)
            .build()
        return chain.proceed(request)
    }

    private companion object {
        const val USER_AGENT_HEADER = "User-Agent"
        const val DEFAULT_USER_AGENT = "WRadio/${BuildConfig.VERSION_NAME}"
    }
}
