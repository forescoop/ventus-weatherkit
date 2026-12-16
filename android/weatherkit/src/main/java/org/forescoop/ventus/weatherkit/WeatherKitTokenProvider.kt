package org.forescoop.ventus.weatherkit

fun interface WeatherKitTokenProvider {
    suspend fun token(forceRefresh: Boolean): String?
}
