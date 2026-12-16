import Foundation
import WeatherKit

public struct WeatherKitAttribution: Sendable, Equatable {
    public let serviceName: String
    public let combinedMarkLightURL: URL
    public let combinedMarkDarkURL: URL
    public let legalPageURL: URL

    public init(serviceName: String, combinedMarkLightURL: URL, combinedMarkDarkURL: URL, legalPageURL: URL) {
        self.serviceName = serviceName
        self.combinedMarkLightURL = combinedMarkLightURL
        self.combinedMarkDarkURL = combinedMarkDarkURL
        self.legalPageURL = legalPageURL
    }

    public func markURL(dark: Bool) -> URL {
        dark ? combinedMarkDarkURL : combinedMarkLightURL
    }
}

public actor WeatherKitAttributionLoader {
    public typealias Loader = @Sendable () async throws -> WeatherKitAttribution

    public static let shared = WeatherKitAttributionLoader()

    private let load: Loader
    private var cached: WeatherKitAttribution?

    public init(load: @escaping Loader = weatherServiceLoader) {
        self.load = load
    }

    public func attribution() async throws -> WeatherKitAttribution {
        if let cached { return cached }
        do {
            let attribution = try await load()
            cached = attribution
            return attribution
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            WeatherKitForecastService.logger.error("Attribution failed: \(WeatherKitForecastService.describe(error), privacy: .public)")
            throw WeatherKitForecastService.wrap(error)
        }
    }

    public static let weatherServiceLoader: Loader = {
        let attribution = try await WeatherService.shared.attribution
        return WeatherKitAttribution(
            serviceName: attribution.serviceName,
            combinedMarkLightURL: attribution.combinedMarkLightURL,
            combinedMarkDarkURL: attribution.combinedMarkDarkURL,
            legalPageURL: attribution.legalPageURL
        )
    }
}
