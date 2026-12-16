package org.forescoop.ventus.weatherkit

data class WeatherKitAttribution(
    val serviceName: String,
    val lightLogoUrls: Map<Int, String>,
    val darkLogoUrls: Map<Int, String>,
    val squareLogoUrls: Map<Int, String>,
    val legalPageUrl: String,
) {
    fun logoUrl(dark: Boolean, scale: Int = 1): String? = pick(if (dark) darkLogoUrls else lightLogoUrls, scale)

    fun squareLogoUrl(scale: Int = 1): String? = pick(squareLogoUrls, scale)

    private fun pick(urls: Map<Int, String>, scale: Int): String? =
        urls[scale] ?: urls.keys.filter { it >= scale }.minOrNull()?.let(urls::get) ?: urls.keys.maxOrNull()?.let(urls::get)
}
