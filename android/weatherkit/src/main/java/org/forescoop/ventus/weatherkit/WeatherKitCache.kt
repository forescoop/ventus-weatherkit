package org.forescoop.ventus.weatherkit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class WeatherKitCache(private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
    data class Entry(val hours: List<WeatherKitHour>, val expiresMillis: Long)

    private val mutex = Mutex()
    private val entries = HashMap<String, Entry>()
    private val loading = HashMap<String, Deferred<WeatherKitForecast>>()

    suspend fun hours(latitude: Double, longitude: Double, now: Long, load: suspend () -> WeatherKitForecast): List<WeatherKitHour> {
        val key = WeatherKitTranslator.coordinateKey(latitude, longitude)
        val deferred = mutex.withLock {
            entries[key]?.let { entry ->
                if (entry.expiresMillis > now) return entry.hours
                entries.remove(key)
            }
            loading.getOrPut(key) { scope.async { load() } }
        }
        val forecast = try {
            deferred.await()
        } finally {
            mutex.withLock { if (loading[key] === deferred) loading.remove(key) }
        }
        mutex.withLock {
            entries.entries.removeIf { it.value.expiresMillis <= now }
            entries[key] = Entry(forecast.hours, expiry(forecast.expiresMillis, now))
        }
        return forecast.hours
    }

    suspend fun entry(latitude: Double, longitude: Double): Entry? =
        mutex.withLock { entries[WeatherKitTranslator.coordinateKey(latitude, longitude)] }

    suspend fun clear() {
        mutex.withLock { entries.clear() }
    }

    companion object {
        const val MINIMUM_LIFETIME_MILLIS = 60 * 60 * 1000L
        const val MAXIMUM_LIFETIME_MILLIS = 24 * 3600 * 1000L

        val shared = WeatherKitCache()

        fun expiry(expiresMillis: Long?, now: Long): Long =
            now + ((expiresMillis ?: now) - now).coerceIn(MINIMUM_LIFETIME_MILLIS, MAXIMUM_LIFETIME_MILLIS)
    }
}
