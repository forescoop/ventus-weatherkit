import CoreLocation
import Foundation
import OSLog
import Ventus
import WeatherKit

public enum WeatherKitProviderError: Error, Equatable {
    case missingEntitlement
    case permissionDenied
    case network
    case noForecast
    case unavailable(String)
    case searchUnavailable
}

public struct WeatherKitForecast: Sendable, Equatable {
    public let hours: [WeatherKitHour]
    public let expirationDate: Date?

    public init(hours: [WeatherKitHour], expirationDate: Date? = nil) {
        self.hours = hours
        self.expirationDate = expirationDate
    }
}

public struct WeatherKitForecastService: ForecastProviding {
    public typealias Fetcher = @Sendable (_ latitude: Double, _ longitude: Double, _ start: Date, _ end: Date) async throws -> WeatherKitForecast

    static let logger = Logger(subsystem: "org.forescoop.ventus", category: "WeatherKit")

    private let cache: WeatherKitCache
    private let now: @Sendable () -> Date
    private let fetcher: Fetcher

    public init(
        cache: WeatherKitCache = .shared,
        now: @escaping @Sendable () -> Date = { Date() },
        fetcher: @escaping Fetcher = weatherServiceFetcher
    ) {
        self.cache = cache
        self.now = now
        self.fetcher = fetcher
    }

    public static let providerID = "weatherkit"
    public static let forecastHours = 240
    public static let legalPageURL = URL(string: "https://weatherkit.apple.com/legal-attribution.html")!

    public static let option = option()

    public static func option(loader: WeatherKitAttributionLoader = .shared) -> ForecastProviderOption {
        ForecastProviderOption(
            id: providerID,
            name: "Apple Weather",
            requiresAPIKey: false,
            isMixable: true,
            logo: logo(loader: loader)
        ) { WeatherKitForecastService() }
    }

    public static func logo(loader: WeatherKitAttributionLoader = .shared) -> ForecastProviderLogo {
        ForecastProviderLogo(link: legalPageURL, accessibilityLabel: "Apple Weather") {
            guard let attribution = try? await loader.attribution() else { return nil }
            return ForecastProviderRemoteLogo(
                lightURL: attribution.combinedMarkLightURL,
                darkURL: attribution.combinedMarkDarkURL,
                link: attribution.legalPageURL
            )
        }
    }

    public var providerName: String { "Apple Weather" }
    public var providerShortName: String { "APL" }
    public var availableModels: [ForecastModelInfo] {
        WeatherKitModel.catalog.map { ForecastModelInfo(id: $0.id, name: $0.name, provider: $0.provider, summary: $0.summary) }
    }
    public var defaultModelIDs: [String] { WeatherKitModel.defaultModels }

    public func forecast(at location: ForecastLocation, modelIDs: [String]) async throws -> SpotForecast? {
        guard let map = try await forecastMap(at: location) else { return nil }
        return try SpotForecast(map: map)
    }

    public func modelForecasts(at location: ForecastLocation, modelIDs: [String]) async throws -> [SpotForecast] {
        guard let map = try await forecastMap(at: location) else { return [] }
        return [try SpotForecast(map: map)].compactMap { $0 }
    }

    public func searchPlaces(_ query: String) async throws -> [ForecastLocation] {
        throw WeatherKitProviderError.searchUnavailable
    }

    private func forecastMap(at location: ForecastLocation) async throws -> [String: Any]? {
        let latitude = location.latitude
        let longitude = location.longitude
        let (start, end) = Self.window(now: now())
        let fetcher = self.fetcher
        let hours: [WeatherKitHour]
        do {
            hours = try await cache.hours(latitude: latitude, longitude: longitude, now: now()) {
                try await fetcher(latitude, longitude, start, end)
            }
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            let wrapped = Self.wrap(error)
            Self.logger.error("Forecast failed: \(Self.describe(error), privacy: .public) for \(latitude, privacy: .private), \(longitude, privacy: .private)")
            throw wrapped
        }
        let map = WeatherKitForecastTranslator.spotForecastMap(
            hours: hours,
            spotID: location.spotID ?? "0",
            name: location.name,
            country: location.country,
            coordinate: (latitude, longitude),
            timeZone: location.timeZone
        )
        if map == nil {
            Self.logger.error("No usable forecast hours (\(hours.count, privacy: .public)) for \(latitude, privacy: .private), \(longitude, privacy: .private)")
        }
        return map
    }

    static func window(now: Date) -> (Date, Date) {
        let start = Date(timeIntervalSince1970: (now.timeIntervalSince1970 / 3600).rounded(.down) * 3600)
        return (start, start.addingTimeInterval(TimeInterval(forecastHours) * 3600))
    }

    static func wrap(_ error: Error) -> WeatherKitProviderError {
        if let error = error as? WeatherKitProviderError { return error }
        if let error = error as? WeatherError {
            switch error {
            case .permissionDenied: return .permissionDenied
            default: return .unavailable(describe(error))
            }
        }
        if error is URLError { return .network }
        let nsError = error as NSError
        if nsError.domain.contains("WDSJWTAuthenticator") { return .missingEntitlement }
        if nsError.domain == NSURLErrorDomain { return .network }
        return .unavailable(describe(error))
    }

    static func describe(_ error: Error) -> String {
        if let error = error as? WeatherKitProviderError { return "\(error)" }
        let nsError = error as NSError
        return "\(type(of: error)) \(nsError.domain) \(nsError.code)"
    }

    public static let weatherServiceFetcher: Fetcher = { latitude, longitude, start, end in
        let forecast = try await WeatherService.shared.weather(
            for: CLLocation(latitude: latitude, longitude: longitude),
            including: .hourly(startDate: start, endDate: end)
        )
        guard !forecast.forecast.isEmpty else { throw WeatherKitProviderError.noForecast }
        return WeatherKitForecast(hours: forecast.forecast.map(WeatherKitHour.init), expirationDate: forecast.metadata.expirationDate)
    }
}
