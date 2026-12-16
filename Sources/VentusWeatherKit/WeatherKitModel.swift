import Foundation
import Ventus

public struct WeatherKitModel: Sendable, Equatable {
    public let id: String
    public let name: String
    public let provider: String

    public var summary: String? { Self.summary(id: id) }

    public static var currentLanguage: String {
        String((AppLanguageStore.currentLocale.language.languageCode?.identifier ?? "en").prefix(2))
    }

    public static func summary(id: String, language: String = currentLanguage) -> String? {
        summaries[language]?[id] ?? summaries["en"]?[id]
    }

    public static let summaries: [String: [String: String]] = [
        "en": [
            "weatherkit": "Apple Weather's hourly forecast from WeatherKit, blended from global and regional models. Up to 10 days.",
        ],
        "es": [
            "weatherkit": "Pronóstico horario de Apple Weather a través de WeatherKit, combinado a partir de modelos globales y regionales. Hasta 10 días.",
        ],
        "de": [
            "weatherkit": "Stündliche Vorhersage von Apple Weather über WeatherKit, kombiniert aus globalen und regionalen Modellen. Bis zu 10 Tage.",
        ],
        "fr": [
            "weatherkit": "Prévisions horaires d'Apple Weather via WeatherKit, combinées à partir de modèles mondiaux et régionaux. Jusqu'à 10 jours.",
        ],
        "pt": [
            "weatherkit": "Previsão horária do Apple Weather através do WeatherKit, combinada a partir de modelos globais e regionais. Até 10 dias.",
        ],
    ]

    public static let catalog: [WeatherKitModel] = [
        WeatherKitModel(id: "weatherkit", name: "Apple Weather", provider: "Apple Weather"),
    ]

    public static let defaultModels = catalog.map(\.id)

    public static func model(id: String) -> WeatherKitModel? {
        catalog.first { $0.id == id }
    }
}
