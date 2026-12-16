import XCTest
@testable import Ventus
@testable import VentusWeatherKit

final class WeatherKitForecastServiceTests: XCTestCase {
    private let bariloche = ForecastLocation(latitude: -41.1281, longitude: -71.348, name: "Bariloche", region: "Río Negro", country: "Argentina", timeZone: "America/Argentina/Salta")
    private let now = Date(timeIntervalSince1970: 1_797_163_200 + 1_234)

    private func forecast(expires: Date? = nil) -> WeatherKitForecast {
        WeatherKitForecast(hours: (0..<3).map { WeatherKitHour(time: Date(timeIntervalSince1970: 1_797_163_200 + TimeInterval($0 * 3600)), temperature: 5, windSpeed: 18.52) }, expirationDate: expires)
    }

    private func service(clock: Clock, calls: Counter, cache: WeatherKitCache = WeatherKitCache(), result: @escaping @Sendable () throws -> WeatherKitForecast) -> WeatherKitForecastService {
        WeatherKitForecastService(cache: cache, now: { clock.now }) { _, _, start, end in
            await calls.record(start: start, end: end)
            return try result()
        }
    }

    func testOptionDescribesTheProvider() {
        let option = WeatherKitForecastService.option
        XCTAssertEqual(option.id, "weatherkit")
        XCTAssertEqual(option.name, "Apple Weather")
        XCTAssertFalse(option.requiresAPIKey)
        XCTAssertTrue(option.isMixable)
        XCTAssertEqual(option.logo?.isRemote, true)
        XCTAssertEqual(option.logo?.link, WeatherKitForecastService.legalPageURL)
        XCTAssertEqual(option.logo?.accessibilityLabel, "Apple Weather")
        let provider = option.make()
        XCTAssertEqual(provider.providerName, "Apple Weather")
        XCTAssertEqual(provider.providerShortName, "APL")
        XCTAssertEqual(provider.availableModels.map(\.id), ["weatherkit"])
        XCTAssertEqual(provider.defaultModelIDs, ["weatherkit"])
        XCTAssertTrue(provider.recognizes(modelID: "weatherkit"))
    }

    func testSummariesAreTranslated() {
        for language in ["en", "es", "de", "fr", "pt"] {
            XCTAssertNotNil(WeatherKitModel.summaries[language]?["weatherkit"], language)
        }
        XCTAssertEqual(WeatherKitModel.summary(id: "weatherkit", language: "xx"), WeatherKitModel.summary(id: "weatherkit", language: "en"))
    }

    func testForecastAsksForTenDaysFromTheCurrentHour() async throws {
        let calls = Counter()
        let forecast = forecast()
        let service = service(clock: Clock(now), calls: calls) { forecast }
        let spot = try await XCTUnwrapAsync(try await service.forecast(at: bariloche, modelIDs: ["weatherkit"]))
        XCTAssertEqual(spot.spotname, "Bariloche")
        XCTAssertEqual(spot.country, "Argentina")
        XCTAssertEqual(spot.forecast?.windSpeed(hh: "0"), 10)
        let windows = await calls.windows
        XCTAssertEqual(windows.count, 1)
        XCTAssertEqual(windows.first?.0, Date(timeIntervalSince1970: 1_797_163_200))
        XCTAssertEqual(windows.first?.1, Date(timeIntervalSince1970: 1_797_163_200 + 240 * 3600))
    }

    func testForecastsAreCachedPerRoundedCoordinateForAnHour() async throws {
        let calls = Counter()
        let clock = Clock(now)
        let forecast = forecast()
        let service = service(clock: clock, calls: calls) { forecast }
        _ = try await service.forecast(at: bariloche, modelIDs: [])
        let nearby = ForecastLocation(latitude: -41.12812, longitude: -71.34801, name: "Bariloche")
        _ = try await service.modelForecasts(at: nearby, modelIDs: [])
        clock.advance(59 * 60)
        _ = try await service.forecast(at: bariloche, modelIDs: [])
        var count = await calls.windows.count
        XCTAssertEqual(count, 1)
        clock.advance(2 * 60)
        _ = try await service.forecast(at: bariloche, modelIDs: [])
        count = await calls.windows.count
        XCTAssertEqual(count, 2)
        let elsewhere = ForecastLocation(latitude: -41.2, longitude: -71.348, name: "Elsewhere")
        _ = try await service.forecast(at: elsewhere, modelIDs: [])
        count = await calls.windows.count
        XCTAssertEqual(count, 3)
    }

    func testLaterExpirationIsHonoured() async throws {
        let calls = Counter()
        let clock = Clock(now)
        let forecast = forecast(expires: now.addingTimeInterval(3 * 3600))
        let service = service(clock: clock, calls: calls) { forecast }
        _ = try await service.forecast(at: bariloche, modelIDs: [])
        clock.advance(2 * 3600)
        _ = try await service.forecast(at: bariloche, modelIDs: [])
        var count = await calls.windows.count
        XCTAssertEqual(count, 1)
        clock.advance(3600 + 1)
        _ = try await service.forecast(at: bariloche, modelIDs: [])
        count = await calls.windows.count
        XCTAssertEqual(count, 2)
    }

    func testEarlierExpirationStillKeepsAnHour() {
        let expiry = WeatherKitCache.expiry(now.addingTimeInterval(60), now: now)
        XCTAssertEqual(expiry, now.addingTimeInterval(3600))
        XCTAssertEqual(WeatherKitCache.expiry(nil, now: now), now.addingTimeInterval(3600))
    }

    func testConcurrentRequestsShareOneCall() async throws {
        let calls = Counter()
        let forecast = forecast()
        let now = now
        let service = WeatherKitForecastService(cache: WeatherKitCache(), now: { now }) { _, _, start, end in
            await calls.record(start: start, end: end)
            try await Task.sleep(for: .milliseconds(100))
            return forecast
        }
        let location = bariloche
        async let first = service.forecast(at: location, modelIDs: [])
        async let second = service.modelForecasts(at: location, modelIDs: [])
        _ = try await (first, second)
        let count = await calls.windows.count
        XCTAssertEqual(count, 1)
    }

    func testFailuresAreWrappedAndNotCached() async throws {
        let calls = Counter()
        let service = service(clock: Clock(now), calls: calls) {
            throw NSError(domain: "WeatherDaemon.WDSJWTAuthenticatorServiceListener.Errors", code: 2)
        }
        do {
            _ = try await service.forecast(at: bariloche, modelIDs: [])
            XCTFail("Expected an error")
        } catch {
            XCTAssertEqual(error as? WeatherKitProviderError, .missingEntitlement)
        }
        _ = try? await service.forecast(at: bariloche, modelIDs: [])
        let count = await calls.windows.count
        XCTAssertEqual(count, 2)
    }

    func testErrorMapping() {
        XCTAssertEqual(WeatherKitForecastService.wrap(URLError(.notConnectedToInternet)), .network)
        XCTAssertEqual(WeatherKitForecastService.wrap(WeatherKitProviderError.noForecast), .noForecast)
        XCTAssertEqual(WeatherKitForecastService.wrap(NSError(domain: "Other", code: 9)), .unavailable("NSError Other 9"))
    }

    func testEmptyForecastGivesNothing() async throws {
        let service = service(clock: Clock(now), calls: Counter()) { WeatherKitForecast(hours: []) }
        let spot = try await service.forecast(at: bariloche, modelIDs: [])
        XCTAssertNil(spot)
        let models = try await service.modelForecasts(at: bariloche, modelIDs: [])
        XCTAssertTrue(models.isEmpty)
    }

    func testSearchIsUnsupported() async {
        do {
            _ = try await WeatherKitForecastService().searchPlaces("Bariloche")
            XCTFail("Expected an error")
        } catch {
            XCTAssertEqual(error as? WeatherKitProviderError, .searchUnavailable)
        }
    }

    func testAttributionIsLoadedOnce() async throws {
        let calls = Counter()
        let attribution = WeatherKitAttribution(
            serviceName: "Apple Weather",
            combinedMarkLightURL: URL(string: "https://example.com/light.png")!,
            combinedMarkDarkURL: URL(string: "https://example.com/dark.png")!,
            legalPageURL: WeatherKitForecastService.legalPageURL
        )
        let loader = WeatherKitAttributionLoader {
            await calls.record(start: .distantPast, end: .distantPast)
            return attribution
        }
        let first = try await loader.attribution()
        let second = try await loader.attribution()
        XCTAssertEqual(first, second)
        XCTAssertEqual(first.markURL(dark: true).lastPathComponent, "dark.png")
        XCTAssertEqual(first.markURL(dark: false).lastPathComponent, "light.png")
        let count = await calls.windows.count
        XCTAssertEqual(count, 1)
    }
}

final class WeatherKitLogoTests: XCTestCase {
    func testLogoLoadsTheAppleWeatherMarks() async throws {
        let attribution = WeatherKitAttribution(
            serviceName: "Apple Weather",
            combinedMarkLightURL: URL(string: "https://example.com/light.png")!,
            combinedMarkDarkURL: URL(string: "https://example.com/dark.png")!,
            legalPageURL: URL(string: "https://example.com/legal")!
        )
        let option = WeatherKitForecastService.option(loader: WeatherKitAttributionLoader { attribution })
        let logo = try XCTUnwrap(option.logo)
        let remote = try await XCTUnwrapAsync(await logo.loadRemote())
        XCTAssertEqual(remote.imageURL(isDark: false), attribution.combinedMarkLightURL)
        XCTAssertEqual(remote.imageURL(isDark: true), attribution.combinedMarkDarkURL)
        XCTAssertEqual(logo.destination(for: remote), attribution.legalPageURL)
    }

    func testLogoIsNilWhenAttributionFails() async throws {
        let logo = WeatherKitForecastService.logo(loader: WeatherKitAttributionLoader { throw URLError(.notConnectedToInternet) })
        let remote = await logo.loadRemote()
        XCTAssertNil(remote)
        XCTAssertEqual(logo.destination(for: nil), WeatherKitForecastService.legalPageURL)
    }
}

final class Clock: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Date

    init(_ value: Date) { self.value = value }

    var now: Date { lock.withLock { value } }

    func advance(_ seconds: TimeInterval) { lock.withLock { value += seconds } }
}

actor Counter {
    private(set) var windows = [(Date, Date)]()

    func record(start: Date, end: Date) { windows.append((start, end)) }
}

func XCTUnwrapAsync<T>(_ expression: @autoclosure () async throws -> T?, file: StaticString = #filePath, line: UInt = #line) async throws -> T {
    let value = try await expression()
    return try XCTUnwrap(value, file: file, line: line)
}
