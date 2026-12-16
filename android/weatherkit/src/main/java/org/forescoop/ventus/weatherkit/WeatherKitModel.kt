package org.forescoop.ventus.weatherkit

import java.util.Locale

data class WeatherKitModel(val id: String, val name: String, val provider: String) {
    val summary: String? get() = summary(id)

    companion object {
        val catalog = listOf(
            WeatherKitModel("weatherkit", "Apple Weather", "Apple Weather"),
        )

        val defaultModels = catalog.map { it.id }

        val summaries: Map<String, Map<String, String>> = mapOf(
            "en" to mapOf(
                "weatherkit" to "Apple Weather's hourly forecast from WeatherKit, blended from global and regional models. Up to 10 days.",
            ),
            "es" to mapOf(
                "weatherkit" to "Pronóstico horario de Apple Weather a través de WeatherKit, combinado a partir de modelos globales y regionales. Hasta 10 días.",
            ),
            "de" to mapOf(
                "weatherkit" to "Stündliche Vorhersage von Apple Weather über WeatherKit, kombiniert aus globalen und regionalen Modellen. Bis zu 10 Tage.",
            ),
            "fr" to mapOf(
                "weatherkit" to "Prévisions horaires d'Apple Weather via WeatherKit, combinées à partir de modèles mondiaux et régionaux. Jusqu'à 10 jours.",
            ),
            "pt" to mapOf(
                "weatherkit" to "Previsão horária do Apple Weather através do WeatherKit, combinada a partir de modelos globais e regionais. Até 10 dias.",
            ),
        )

        fun summary(id: String, language: String = Locale.getDefault().language): String? =
            summaries[language]?.get(id) ?: summaries["en"]?.get(id)

        fun model(id: String): WeatherKitModel? = catalog.firstOrNull { it.id == id }
    }
}
