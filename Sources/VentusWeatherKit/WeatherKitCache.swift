import Foundation

public actor WeatherKitCache {
    public struct Entry: Sendable, Equatable {
        public let hours: [WeatherKitHour]
        public let expires: Date
    }

    public static let shared = WeatherKitCache()
    public static let minimumLifetime: TimeInterval = 60 * 60
    public static let maximumLifetime: TimeInterval = 24 * 3600

    private var entries = [String: Entry]()
    private var loading = [String: Task<WeatherKitForecast, Error>]()

    public init() {}

    public func hours(
        latitude: Double,
        longitude: Double,
        now: Date,
        load: @escaping @Sendable () async throws -> WeatherKitForecast
    ) async throws -> [WeatherKitHour] {
        let key = Self.coordinateKey(latitude: latitude, longitude: longitude)
        if let entry = entries[key] {
            if entry.expires > now { return entry.hours }
            entries[key] = nil
        }
        if let task = loading[key] { return try await task.value.hours }
        let task = Task { try await load() }
        loading[key] = task
        defer { loading[key] = nil }
        let forecast = try await task.value
        entries = entries.filter { $0.value.expires > now }
        entries[key] = Entry(hours: forecast.hours, expires: Self.expiry(forecast.expirationDate, now: now))
        return forecast.hours
    }

    public func entry(latitude: Double, longitude: Double) -> Entry? {
        entries[Self.coordinateKey(latitude: latitude, longitude: longitude)]
    }

    public func removeAll() {
        entries.removeAll()
    }

    static func expiry(_ expires: Date?, now: Date) -> Date {
        let lifetime = (expires ?? now).timeIntervalSince(now)
        return now.addingTimeInterval(min(max(lifetime, minimumLifetime), maximumLifetime))
    }

    static func coordinateKey(latitude: Double, longitude: Double) -> String {
        String(format: "%.4f,%.4f", latitude, longitude)
    }
}
