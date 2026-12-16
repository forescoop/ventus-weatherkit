package org.forescoop.ventus.weatherkit

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

open class WeatherKitException(val statusCode: Int?, message: String, cause: Throwable? = null) : IOException(message, cause)

class WeatherKitMissingTokenException(cause: Throwable? = null) : WeatherKitException(null, "No WeatherKit token", cause)

data class WeatherKitResponse(val code: Int, val body: String)

open class WeatherKitClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val cache: WeatherKitCache = WeatherKitCache.shared,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retryDelaysMillis: List<Long> = listOf(1_000, 3_000)
) {
    private val attributions = ConcurrentHashMap<String, WeatherKitAttribution>()

    suspend fun hours(
        latitude: Double,
        longitude: Double,
        language: String,
        timeZone: String?,
        tokenProvider: WeatherKitTokenProvider
    ): List<WeatherKitHour> = cache.hours(latitude, longitude, clock()) {
        val (start, end) = WeatherKitTranslator.window(clock())
        val url = WeatherKitTranslator.weatherUrl(language, latitude, longitude, start, end, timeZone)
        val body = authorized(url, tokenProvider).body
        WeatherKitTranslator.forecast(parseObject(body)) ?: throw WeatherKitException(null, "No hourly forecast in the WeatherKit response")
    }

    suspend fun attribution(language: String): WeatherKitAttribution {
        attributions[language]?.let { return it }
        val response = retrying { checked(send(WeatherKitTranslator.attributionUrl(language), null)) }
        val attribution = WeatherKitTranslator.attribution(parseObject(response.body))
        attributions[language] = attribution
        return attribution
    }

    private suspend fun authorized(url: HttpUrl, tokenProvider: WeatherKitTokenProvider): WeatherKitResponse {
        val first = token(tokenProvider, false)
        return try {
            retrying { checked(send(url, first)) }
        } catch (e: WeatherKitException) {
            if (e.statusCode != 401) throw e
            val refreshed = token(tokenProvider, true)
            retrying { checked(send(url, refreshed)) }
        }
    }

    private suspend fun token(tokenProvider: WeatherKitTokenProvider, forceRefresh: Boolean): String {
        val token = try {
            tokenProvider.token(forceRefresh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw WeatherKitMissingTokenException(e)
        }
        return token?.trim()?.takeIf { it.isNotEmpty() } ?: throw WeatherKitMissingTokenException()
    }

    private fun checked(response: WeatherKitResponse): WeatherKitResponse {
        if (response.code !in 200..299) throw WeatherKitException(response.code, message(response.code))
        return response
    }

    private suspend fun retrying(operation: suspend () -> WeatherKitResponse): WeatherKitResponse {
        var attempt = 0
        while (true) {
            try {
                return operation()
            } catch (e: WeatherKitException) {
                if (!isRetryable(e.statusCode) || attempt >= retryDelaysMillis.size) throw e
            } catch (e: InterruptedIOException) {
                if (attempt >= retryDelaysMillis.size) throw e
            }
            delay(retryDelaysMillis[attempt++])
        }
    }

    protected open suspend fun send(url: HttpUrl, token: String?): WeatherKitResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("Accept", "application/json")
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .build()
        http.newCall(request).execute().use { response ->
            WeatherKitResponse(response.code, response.body?.string().orEmpty())
        }
    }

    companion object {
        fun isRetryable(statusCode: Int?): Boolean = statusCode == 429 || statusCode in 500..599

        fun message(statusCode: Int): String = when (statusCode) {
            400 -> "WeatherKit rejected the request"
            401 -> "WeatherKit rejected the token"
            else -> "HTTP $statusCode"
        }

        fun parseObject(body: String): JsonObject {
            val element: JsonElement? = runCatching { JsonParser.parseString(body) }.getOrNull()
            if (element == null || !element.isJsonObject) throw WeatherKitException(null, "Invalid response")
            return element.asJsonObject
        }
    }
}
