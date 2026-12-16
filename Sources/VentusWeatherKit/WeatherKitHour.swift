import Foundation
import WeatherKit

public struct WeatherKitHour: Sendable, Equatable {
    public let time: Date
    public let temperature: Double?
    public let apparentTemperature: Double?
    public let windSpeed: Double?
    public let windGust: Double?
    public let windDirection: Double?
    public let precipitationAmount: Double?
    public let cloudCover: Double?
    public let humidity: Double?
    public let pressure: Double?
    public let isDaylight: Bool?

    public init(
        time: Date,
        temperature: Double? = nil,
        apparentTemperature: Double? = nil,
        windSpeed: Double? = nil,
        windGust: Double? = nil,
        windDirection: Double? = nil,
        precipitationAmount: Double? = nil,
        cloudCover: Double? = nil,
        humidity: Double? = nil,
        pressure: Double? = nil,
        isDaylight: Bool? = nil
    ) {
        self.time = time
        self.temperature = Self.finite(temperature)
        self.apparentTemperature = Self.finite(apparentTemperature)
        self.windSpeed = Self.finite(windSpeed)
        self.windGust = Self.finite(windGust)
        self.windDirection = Self.finite(windDirection)
        self.precipitationAmount = Self.finite(precipitationAmount)
        self.cloudCover = Self.finite(cloudCover)
        self.humidity = Self.finite(humidity)
        self.pressure = Self.finite(pressure)
        self.isDaylight = isDaylight
    }

    init(_ hour: HourWeather) {
        self.init(
            time: hour.date,
            temperature: hour.temperature.converted(to: .celsius).value,
            apparentTemperature: hour.apparentTemperature.converted(to: .celsius).value,
            windSpeed: hour.wind.speed.converted(to: .kilometersPerHour).value,
            windGust: hour.wind.gust?.converted(to: .kilometersPerHour).value,
            windDirection: hour.wind.direction.converted(to: .degrees).value,
            precipitationAmount: hour.precipitationAmount.converted(to: .millimeters).value,
            cloudCover: hour.cloudCover,
            humidity: hour.humidity,
            pressure: hour.pressure.converted(to: .hectopascals).value,
            isDaylight: hour.isDaylight
        )
    }

    private static func finite(_ value: Double?) -> Double? {
        guard let value, value.isFinite else { return nil }
        return value
    }
}
