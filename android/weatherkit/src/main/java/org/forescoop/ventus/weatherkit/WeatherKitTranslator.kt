package org.forescoop.ventus.weatherkit

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.forescoop.ventus.data.model.TypeOfWeather
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan

object WeatherKitTranslator {
    const val BASE_URL = "https://weatherkit.apple.com"
    const val LEGAL_PAGE_URL = "https://weatherkit.apple.com/legal-attribution.html"
    const val KILOMETERS_PER_HOUR_PER_KNOT = 1.852
    const val FORECAST_HOURS = 240

    private val compass = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")

    private fun coordinate(value: Double) = String.format(Locale.US, "%.4f", value)

    fun coordinateKey(latitude: Double, longitude: Double): String = "${coordinate(latitude)},${coordinate(longitude)}"

    fun window(nowMillis: Long): Pair<Instant, Instant> {
        val start = Instant.ofEpochSecond(Math.floorDiv(nowMillis / 1000, 3600L) * 3600)
        return start to start.plusSeconds(FORECAST_HOURS * 3600L)
    }

    fun weatherUrl(language: String, latitude: Double, longitude: Double, start: Instant, end: Instant, timeZone: String?): HttpUrl =
        BASE_URL.toHttpUrl().newBuilder()
            .addPathSegments("api/v1/weather")
            .addPathSegment(language)
            .addPathSegment(coordinate(latitude))
            .addPathSegment(coordinate(longitude))
            .addQueryParameter("dataSets", "forecastHourly")
            .addQueryParameter("hourlyStart", start.toString())
            .addQueryParameter("hourlyEnd", end.toString())
            .addQueryParameter("timezone", timeZone?.takeIf { zone -> runCatching { ZoneId.of(zone) }.isSuccess } ?: "UTC")
            .build()

    fun attributionUrl(language: String): HttpUrl =
        BASE_URL.toHttpUrl().newBuilder().addPathSegment("attribution").addPathSegment(language).build()

    fun forecast(json: JsonObject): WeatherKitForecast? {
        val hourly = json.obj("forecastHourly") ?: return null
        val hours = hourly.get("hours")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val expires = (hourly.obj("metadata") ?: json.obj("metadata"))?.string("expireTime")?.let(::epochMillis)
        return WeatherKitForecast(hours.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject?.let(::hour) }, expires)
    }

    fun hour(json: JsonObject): WeatherKitHour? {
        val time = json.string("forecastStart")?.let(::epochMillis) ?: return null
        return WeatherKitHour(
            time = time / 1000,
            temperature = number(json.get("temperature")),
            apparentTemperature = number(json.get("temperatureApparent")),
            windSpeed = number(json.get("windSpeed")),
            windGust = number(json.get("windGust")),
            windDirection = number(json.get("windDirection")),
            precipitationAmount = number(json.get("precipitationAmount")),
            cloudCover = number(json.get("cloudCover")),
            humidity = number(json.get("humidity")),
            pressure = number(json.get("pressure")),
            isDaylight = json.get("daylight")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean,
        )
    }

    fun attribution(json: JsonObject): WeatherKitAttribution {
        fun urls(prefix: String): Map<Int, String> = (1..3).mapNotNull { scale ->
            json.string("$prefix@${scale}x")?.let { scale to absolute(it) }
        }.toMap()
        return WeatherKitAttribution(
            serviceName = json.string("serviceName") ?: "Apple Weather",
            lightLogoUrls = urls("logoLight"),
            darkLogoUrls = urls("logoDark"),
            squareLogoUrls = urls("logoSquare"),
            legalPageUrl = json.string("legalPageURL")?.let(::absolute) ?: LEGAL_PAGE_URL,
        )
    }

    fun absolute(path: String): String = BASE_URL.toHttpUrl().resolve(path)?.toString() ?: path

    fun spotForecastJson(
        hours: List<WeatherKitHour>,
        spotId: String = "0",
        name: String? = null,
        country: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        altitude: Double? = null,
        timeZone: String? = null,
    ): JsonObject? {
        val steps = hours.sortedBy { it.time }
        val start = steps.firstOrNull()?.time ?: return null
        val model = WeatherKitModel.catalog.first()
        val fields = linkedMapOf<String, JsonObject>()
        fun set(type: TypeOfWeather, hour: Long, value: JsonPrimitive) {
            fields.getOrPut(type.name) { JsonObject() }.add(hour.toString(), value)
        }
        for (item in steps) {
            val hour = (item.time - start) / 3600
            if (hour < 0) continue
            item.windSpeed.finite()?.let { set(TypeOfWeather.WINDSPD, hour, JsonPrimitive(knots(it))) }
            item.windGust.finite()?.let { set(TypeOfWeather.GUST, hour, JsonPrimitive(knots(it))) }
            item.windDirection.finite()?.let {
                set(TypeOfWeather.WINDDIR, hour, JsonPrimitive(it))
                set(TypeOfWeather.WINDIRNAME, hour, JsonPrimitive(directionName(it)))
            }
            item.temperature.finite()?.let {
                set(TypeOfWeather.TMP, hour, JsonPrimitive(it))
                set(TypeOfWeather.TMPE, hour, JsonPrimitive(it))
            }
            item.pressure.finite()?.let { set(TypeOfWeather.SLP, hour, JsonPrimitive(it)) }
            item.cloudCover.finite()?.let { set(TypeOfWeather.TCDC, hour, JsonPrimitive((it * 100).roundToInt())) }
            item.humidity.finite()?.let { set(TypeOfWeather.RH, hour, JsonPrimitive((it * 100).roundToInt())) }
            item.precipitationAmount.finite()?.let { set(TypeOfWeather.APCP1, hour + 1, JsonPrimitive(it)) }
        }
        val wind = fields[TypeOfWeather.WINDSPD.name]
        if (wind == null || wind.size() == 0) return null
        val info = JsonObject().apply {
            addProperty("initstamp", start)
            addProperty("model_name", model.name)
            fields.forEach { (key, value) -> add(key, value) }
        }
        val lat = latitude ?: 0.0
        val lon = longitude ?: 0.0
        val zone = timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        val startInstant = Instant.ofEpochSecond(start)
        val offsetSeconds = zone?.rules?.getOffset(startInstant)?.totalSeconds ?: ((lon / 15).roundToInt() * 3600)
        return JsonObject().apply {
            addProperty("id_spot", spotId)
            addProperty("spotname", name.orEmpty())
            addProperty("country", country.orEmpty())
            addProperty("lat", lat)
            addProperty("lon", lon)
            addProperty("alt", (altitude ?: 0.0).roundToInt())
            addProperty("gmt_hour_offset", offsetSeconds / 3600)
            add("models", JsonArray().apply { model.id.toIntOrNull()?.let { add(it) } })
            add("forecast", JsonObject().apply { add(model.id, info) })
            if (zone != null) addProperty("tz", timeZone)
            sunTime(true, startInstant, lat, lon, offsetSeconds)?.let { addProperty("sunrise", it) }
            sunTime(false, startInstant, lat, lon, offsetSeconds)?.let { addProperty("sunset", it) }
        }
    }

    internal fun knots(kilometersPerHour: Double): Double = (kilometersPerHour / KILOMETERS_PER_HOUR_PER_KNOT * 10).roundToLong() / 10.0

    internal fun epochMillis(text: String): Long? = runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()

    internal fun sunTime(rising: Boolean, instant: Instant, latitude: Double, longitude: Double, offsetSeconds: Int): String? {
        val day = instant.atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds)).dayOfYear
        val radians = Math.PI / 180
        val longitudeHour = longitude / 15
        val t = day + ((if (rising) 6 else 18) - longitudeHour) / 24
        val anomaly = 0.9856 * t - 3.289
        var trueLongitude = anomaly + 1.916 * sin(anomaly * radians) + 0.020 * sin(2 * anomaly * radians) + 282.634
        trueLongitude = ((trueLongitude % 360) + 360) % 360
        var ascension = atan(0.91764 * tan(trueLongitude * radians)) / radians
        ascension = ((ascension % 360) + 360) % 360
        ascension += (floor(trueLongitude / 90) - floor(ascension / 90)) * 90
        ascension /= 15
        val sinDeclination = 0.39782 * sin(trueLongitude * radians)
        val cosDeclination = cos(asin(sinDeclination))
        val cosHour = (cos(90.833 * radians) - sinDeclination * sin(latitude * radians)) / (cosDeclination * cos(latitude * radians))
        if (cosHour < -1 || cosHour > 1) return null
        val hourAngle = (if (rising) 360 - acos(cosHour) / radians else acos(cosHour) / radians) / 15
        val local = hourAngle + ascension - 0.06571 * t - 6.622
        val universal = local - longitudeHour
        val minutes = Math.round(universal * 60 + offsetSeconds / 60.0).toInt()
        val wrapped = ((minutes % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", wrapped / 60, wrapped % 60)
    }

    fun directionName(degrees: Double): String {
        val normalized = ((degrees % 360) + 360) % 360
        return compass[(normalized / 22.5).roundToInt() % compass.size]
    }

    fun number(value: JsonElement?): Double? {
        if (value == null || !value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return null
        return value.asDouble.takeIf { it.isFinite() }
    }

    private fun Double?.finite(): Double? = this?.takeIf { it.isFinite() }

    private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString
}
