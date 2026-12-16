package org.forescoop.ventus.weatherkit

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

class WeatherKitTranslatorTest {
    private val start = 1_797_163_200L

    private fun hour(
        offset: Int,
        speed: Double? = 18.52,
        gust: Double? = null,
        direction: Double? = null,
        temperature: Double? = null,
        precipitation: Double? = null,
        cloud: Double? = null,
        humidity: Double? = null,
        pressure: Double? = null
    ) = WeatherKitHour(start + offset * 3600L, temperature, temperature?.minus(2), speed, gust, direction, precipitation, cloud, humidity, pressure, true)

    private fun info(json: JsonObject?): JsonObject = json!!.getAsJsonObject("forecast").getAsJsonObject("weatherkit")

    private fun field(info: JsonObject, name: String): JsonObject? = info.get(name)?.asJsonObject

    @Test
    fun timesBecomeHourOffsetsFromTheFirstHour() {
        val info = info(WeatherKitTranslator.spotForecastJson(listOf(hour(2), hour(0), hour(1))))
        assertEquals(start, info.get("initstamp").asLong)
        assertEquals("Apple Weather", info.get("model_name").asString)
        assertEquals(setOf("0", "1", "2"), field(info, "WINDSPD")!!.keySet())
    }

    @Test
    fun windIsConvertedFromKilometersPerHourToKnots() {
        val info = info(WeatherKitTranslator.spotForecastJson(listOf(hour(0, speed = 18.52, gust = 37.04, direction = 270.0))))
        assertEquals(10.0, field(info, "WINDSPD")!!.get("0").asDouble, 0.0)
        assertEquals(20.0, field(info, "GUST")!!.get("0").asDouble, 0.0)
        assertEquals(270.0, field(info, "WINDDIR")!!.get("0").asDouble, 0.0)
        assertEquals("W", field(info, "WINDIRNAME")!!.get("0").asString)
    }

    @Test
    fun otherUnitsAreConverted() {
        val info = info(WeatherKitTranslator.spotForecastJson(listOf(hour(0, temperature = 7.5, cloud = 0.456, humidity = 0.82, pressure = 1013.2))))
        assertEquals(7.5, field(info, "TMP")!!.get("0").asDouble, 0.0)
        assertEquals(7.5, field(info, "TMPE")!!.get("0").asDouble, 0.0)
        assertEquals(46, field(info, "TCDC")!!.get("0").asInt)
        assertEquals(82, field(info, "RH")!!.get("0").asInt)
        assertEquals(1013.2, field(info, "SLP")!!.get("0").asDouble, 0.0)
    }

    @Test
    fun missingValuesStayMissing() {
        val info = info(WeatherKitTranslator.spotForecastJson(listOf(hour(0), hour(1, gust = 30.0, temperature = Double.NaN))))
        listOf("TMP", "TCDC", "RH", "SLP", "APCP1", "WINDDIR").forEach { assertNull(it, field(info, it)) }
        assertEquals(setOf("1"), field(info, "GUST")!!.keySet())
    }

    @Test
    fun precipitationCoversThePrecedingHour() {
        val info = info(WeatherKitTranslator.spotForecastJson(listOf(hour(0, precipitation = 1.2), hour(1, precipitation = 0.0))))
        val rain = field(info, "APCP1")!!
        assertEquals(1.2, rain.get("1").asDouble, 0.0)
        assertEquals(0.0, rain.get("2").asDouble, 0.0)
        assertFalse(rain.has("0"))
    }

    @Test
    fun noWindMeansNoForecast() {
        assertNull(WeatherKitTranslator.spotForecastJson(emptyList()))
        assertNull(WeatherKitTranslator.spotForecastJson(listOf(hour(0, speed = null, temperature = 3.0))))
    }

    @Test
    fun locationTimeZoneAndSun() {
        val json = WeatherKitTranslator.spotForecastJson(listOf(hour(0)), "7", "Bariloche", "Argentina", -41.1281, -71.348, null, "America/Argentina/Salta")!!
        assertEquals("7", json.get("id_spot").asString)
        assertEquals("Bariloche", json.get("spotname").asString)
        assertEquals("Argentina", json.get("country").asString)
        assertEquals(-41.1281, json.get("lat").asDouble, 0.0)
        assertEquals("America/Argentina/Salta", json.get("tz").asString)
        assertEquals(-3, json.get("gmt_hour_offset").asInt)
        assertNotNull(json.get("sunrise"))
        assertNotNull(json.get("sunset"))
    }

    @Test
    fun unknownTimeZoneFallsBackToLongitude() {
        val json = WeatherKitTranslator.spotForecastJson(listOf(hour(0)), latitude = -41.1281, longitude = -71.348, timeZone = "Nowhere/Here")!!
        assertFalse(json.has("tz"))
        assertEquals(-5, json.get("gmt_hour_offset").asInt)
    }

    @Test
    fun parsesTheHourlyResponse() {
        val forecast = WeatherKitTranslator.forecast(JsonParser.parseString(fixtureText()).asJsonObject)!!
        assertEquals(Instant.parse("2026-12-15T22:00:00Z").toEpochMilli(), forecast.expiresMillis)
        assertEquals(3, forecast.hours.size)
        val first = forecast.hours[0]
        assertEquals(Instant.parse("2026-12-15T20:00:00Z").epochSecond, first.time)
        assertEquals(7.5, first.temperature!!, 0.0)
        assertEquals(5.5, first.apparentTemperature!!, 0.0)
        assertEquals(18.52, first.windSpeed!!, 0.0)
        assertEquals(37.04, first.windGust!!, 0.0)
        assertEquals(270.0, first.windDirection!!, 0.0)
        assertEquals(1.2, first.precipitationAmount!!, 0.0)
        assertEquals(0.456, first.cloudCover!!, 0.0)
        assertEquals(0.82, first.humidity!!, 0.0)
        assertEquals(1013.2, first.pressure!!, 0.0)
        assertEquals(true, first.isDaylight)
        val second = forecast.hours[1]
        assertNull(second.windGust)
        assertNull(second.windDirection)
        assertNull(second.precipitationAmount)
        assertNull(second.isDaylight)
    }

    @Test
    fun responseWithoutHourlyIsNotAForecast() {
        assertNull(WeatherKitTranslator.forecast(JsonParser.parseString("""{"currentWeather":{}}""").asJsonObject))
    }

    @Test
    fun requestAsksForTenDaysFromTheCurrentHour() {
        val (from, to) = WeatherKitTranslator.window(start * 1000 + 1_234_000)
        val url = WeatherKitTranslator.weatherUrl("en", -41.1281, -71.348, from, to, "America/Argentina/Salta")
        assertEquals(
            "https://weatherkit.apple.com/api/v1/weather/en/-41.1281/-71.3480?dataSets=forecastHourly&hourlyStart=2026-12-13T12%3A00%3A00Z&hourlyEnd=2026-12-23T12%3A00%3A00Z&timezone=America%2FArgentina%2FSalta",
            url.toString()
        )
        assertTrue(WeatherKitTranslator.weatherUrl("en", 0.0, 0.0, from, to, null).toString().endsWith("timezone=UTC"))
        assertTrue(WeatherKitTranslator.weatherUrl("en", 0.0, 0.0, from, to, "Nowhere/Here").toString().endsWith("timezone=UTC"))
    }

    @Test
    fun attributionUrlsAreAbsolute() {
        val attribution = WeatherKitTranslator.attribution(JsonParser.parseString(fixtureText("weatherkit-attribution-sample.json")).asJsonObject)
        assertEquals("Apple Weather", attribution.serviceName)
        assertEquals("https://weatherkit.apple.com/assets/branding/en/light-2x.png", attribution.logoUrl(dark = false, scale = 2))
        assertEquals("https://weatherkit.apple.com/assets/branding/en/dark-3x.png", attribution.logoUrl(dark = true, scale = 3))
        assertEquals("https://weatherkit.apple.com/assets/branding/square@2x.png", attribution.squareLogoUrl(3))
        assertEquals(WeatherKitTranslator.LEGAL_PAGE_URL, attribution.legalPageUrl)
        assertEquals("https://weatherkit.apple.com/attribution/en", WeatherKitTranslator.attributionUrl("en").toString())
    }

    companion object {
        fun fixtureText(name: String = "weatherkit-hourly-sample.json"): String = File("../../Fixtures/$name").readText()
    }
}
