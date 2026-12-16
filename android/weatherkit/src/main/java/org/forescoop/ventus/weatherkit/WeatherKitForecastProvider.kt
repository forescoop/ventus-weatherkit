package org.forescoop.ventus.weatherkit

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import org.forescoop.ventus.data.location.ForecastLocations
import org.forescoop.ventus.data.model.Forecast
import org.forescoop.ventus.data.model.ForecastDeserializer
import org.forescoop.ventus.data.model.SpotForecast
import org.forescoop.ventus.data.model.SpotForecastDeserializer
import org.forescoop.ventus.data.model.TimeWeather
import org.forescoop.ventus.data.model.TimeWeatherDeserializer
import org.forescoop.ventus.data.provider.ForecastLocation
import org.forescoop.ventus.data.provider.ForecastModelInfo
import org.forescoop.ventus.data.provider.ForecastProvider
import org.forescoop.ventus.data.provider.ProviderLogo
import org.forescoop.ventus.data.provider.RemoteProviderLogo
import java.util.Locale

class WeatherKitForecastProvider(
    private val tokenProvider: WeatherKitTokenProvider,
    private val client: WeatherKitClient = WeatherKitClient(),
    private val language: () -> String = { Locale.getDefault().language.ifEmpty { "en" } }
) : ForecastProvider {
    override val id = ID
    override val name = "Apple Weather"
    override val shortName = "APL"
    override val models = WeatherKitModel.catalog.map { ForecastModelInfo(it.id, it.name, it.provider, it.summary) }
    override val defaultModelIds = WeatherKitModel.defaultModels
    override val requiresApiKey = false
    override val isMixable = true
    override val logo = ProviderLogo(LEGAL_PAGE_URL, "Apple Weather") {
        runCatching { attribution() }.getOrNull()?.let { attribution ->
            attribution.logoUrl(dark = false, scale = LOGO_SCALE)?.let { light ->
                RemoteProviderLogo(light, attribution.logoUrl(dark = true, scale = LOGO_SCALE), attribution.legalPageUrl)
            }
        }
    }

    override suspend fun forecast(location: ForecastLocation, modelIds: List<String>): SpotForecast {
        val hours = client.hours(location.latitude, location.longitude, language(), location.timeZone, tokenProvider)
        val json = WeatherKitTranslator.spotForecastJson(
            hours,
            location.spotId ?: ForecastLocations.coordinateId(location.latitude, location.longitude),
            location.name,
            location.country,
            location.latitude,
            location.longitude,
            null,
            location.timeZone
        ) ?: throw WeatherKitException(null, "No forecast data for this location")
        return gson.fromJson(json, SpotForecast::class.java)
    }

    override suspend fun searchPlaces(query: String, languageCode: String): List<ForecastLocation> =
        throw WeatherKitException(null, "Apple Weather place search is not used")

    suspend fun attribution(): WeatherKitAttribution = client.attribution(language())

    companion object {
        const val ID = "weatherkit"
        const val LEGAL_PAGE_URL = WeatherKitTranslator.LEGAL_PAGE_URL
        const val LOGO_SCALE = 3

        val gson: Gson = GsonBuilder()
            .registerTypeAdapter(TimeWeather::class.java, TimeWeatherDeserializer())
            .registerTypeAdapter(Forecast::class.java, ForecastDeserializer())
            .registerTypeAdapter(SpotForecast::class.java, SpotForecastDeserializer())
            .create()
    }
}
