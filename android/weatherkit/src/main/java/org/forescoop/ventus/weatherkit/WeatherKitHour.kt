package org.forescoop.ventus.weatherkit

data class WeatherKitHour(
    val time: Long,
    val temperature: Double? = null,
    val apparentTemperature: Double? = null,
    val windSpeed: Double? = null,
    val windGust: Double? = null,
    val windDirection: Double? = null,
    val precipitationAmount: Double? = null,
    val cloudCover: Double? = null,
    val humidity: Double? = null,
    val pressure: Double? = null,
    val isDaylight: Boolean? = null,
)

data class WeatherKitForecast(val hours: List<WeatherKitHour>, val expiresMillis: Long? = null)
