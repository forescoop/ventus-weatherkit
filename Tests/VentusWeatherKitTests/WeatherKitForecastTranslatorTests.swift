import XCTest
@testable import Ventus
@testable import VentusWeatherKit

final class WeatherKitForecastTranslatorTests: XCTestCase {
    private let start = Date(timeIntervalSince1970: 1_797_163_200)

    private func hour(_ offset: Int, speed: Double? = 18.52, gust: Double? = nil, direction: Double? = nil, temperature: Double? = nil, precipitation: Double? = nil, cloud: Double? = nil, humidity: Double? = nil, pressure: Double? = nil) -> WeatherKitHour {
        WeatherKitHour(
            time: start.addingTimeInterval(TimeInterval(offset * 3600)),
            temperature: temperature,
            apparentTemperature: temperature.map { $0 - 2 },
            windSpeed: speed,
            windGust: gust,
            windDirection: direction,
            precipitationAmount: precipitation,
            cloudCover: cloud,
            humidity: humidity,
            pressure: pressure,
            isDaylight: true
        )
    }

    private func info(_ map: [String: Any]?) throws -> [String: Any] {
        let forecast = try XCTUnwrap(map?["forecast"] as? [String: Any])
        return try XCTUnwrap(forecast["weatherkit"] as? [String: Any])
    }

    private func field(_ info: [String: Any], _ type: TypeOfWeather) -> [String: Any]? {
        info[type.rawValue] as? [String: Any]
    }

    func testTimesBecomeHourOffsetsFromTheFirstHour() throws {
        let map = WeatherKitForecastTranslator.spotForecastMap(hours: [hour(2), hour(0), hour(1)])
        let info = try info(map)
        XCTAssertEqual(info["initstamp"] as? Int, 1_797_163_200)
        XCTAssertEqual(info["model_name"] as? String, "Apple Weather")
        XCTAssertEqual(field(info, .WINDSPD)?.keys.sorted(), ["0", "1", "2"])
    }

    func testWindIsConvertedFromKilometersPerHourToKnots() throws {
        let info = try info(WeatherKitForecastTranslator.spotForecastMap(hours: [hour(0, speed: 18.52, gust: 37.04, direction: 270)]))
        XCTAssertEqual((field(info, .WINDSPD)?["0"] as? NSNumber)?.doubleValue, 10)
        XCTAssertEqual((field(info, .GUST)?["0"] as? NSNumber)?.doubleValue, 20)
        XCTAssertEqual((field(info, .WINDDIR)?["0"] as? NSNumber)?.doubleValue, 270)
        XCTAssertEqual(field(info, .WINDIRNAME)?["0"] as? String, "W")
    }

    func testOtherUnitsAreConverted() throws {
        let info = try info(WeatherKitForecastTranslator.spotForecastMap(hours: [hour(0, temperature: 7.5, cloud: 0.456, humidity: 0.82, pressure: 1013.2)]))
        XCTAssertEqual((field(info, .TMP)?["0"] as? NSNumber)?.doubleValue, 7.5)
        XCTAssertEqual((field(info, .TMPE)?["0"] as? NSNumber)?.doubleValue, 7.5)
        XCTAssertEqual((field(info, .TCDC)?["0"] as? NSNumber)?.intValue, 46)
        XCTAssertEqual((field(info, .RH)?["0"] as? NSNumber)?.intValue, 82)
        XCTAssertEqual((field(info, .SLP)?["0"] as? NSNumber)?.doubleValue, 1013.2)
    }

    func testMissingValuesStayMissing() throws {
        let info = try info(WeatherKitForecastTranslator.spotForecastMap(hours: [hour(0), hour(1, gust: 30, temperature: .nan)]))
        XCTAssertNil(field(info, .TMP))
        XCTAssertNil(field(info, .TCDC))
        XCTAssertNil(field(info, .RH))
        XCTAssertNil(field(info, .SLP))
        XCTAssertNil(field(info, .APCP1))
        XCTAssertNil(field(info, .WINDDIR))
        XCTAssertEqual(field(info, .GUST)?.keys.sorted(), ["1"])
    }

    func testPrecipitationCoversThePrecedingHour() throws {
        let info = try info(WeatherKitForecastTranslator.spotForecastMap(hours: [hour(0, precipitation: 1.2), hour(1, precipitation: 0)]))
        XCTAssertEqual((field(info, .APCP1)?["1"] as? NSNumber)?.doubleValue, 1.2)
        XCTAssertEqual((field(info, .APCP1)?["2"] as? NSNumber)?.doubleValue, 0)
        XCTAssertNil(field(info, .APCP1)?["0"])
    }

    func testNoWindMeansNoForecast() {
        XCTAssertNil(WeatherKitForecastTranslator.spotForecastMap(hours: []))
        XCTAssertNil(WeatherKitForecastTranslator.spotForecastMap(hours: [hour(0, speed: nil, temperature: 3)]))
    }

    func testLocationTimeZoneAndSun() throws {
        let map = try XCTUnwrap(WeatherKitForecastTranslator.spotForecastMap(
            hours: [hour(0)], spotID: "7", name: "Bariloche", country: "Argentina",
            coordinate: (-41.1281, -71.348), timeZone: "America/Argentina/Salta"))
        XCTAssertEqual(map["id_spot"] as? String, "7")
        XCTAssertEqual(map["spotname"] as? String, "Bariloche")
        XCTAssertEqual(map["country"] as? String, "Argentina")
        XCTAssertEqual(map["lat"] as? Double, -41.1281)
        XCTAssertEqual(map["tz"] as? String, "America/Argentina/Salta")
        XCTAssertEqual(map["gmt_hour_offset"] as? Int, -3)
        XCTAssertNotNil(map["sunrise"] as? String)
        XCTAssertNotNil(map["sunset"] as? String)
    }

    func testUnknownTimeZoneFallsBackToLongitude() throws {
        let map = try XCTUnwrap(WeatherKitForecastTranslator.spotForecastMap(hours: [hour(0)], coordinate: (-41.1281, -71.348), timeZone: "Nowhere/Here"))
        XCTAssertNil(map["tz"])
        XCTAssertEqual(map["gmt_hour_offset"] as? Int, -5)
    }

    func testTranslatesIntoASpotForecast() throws {
        let map = try XCTUnwrap(WeatherKitForecastTranslator.spotForecastMap(hours: [hour(0, direction: 90, temperature: 4), hour(1, speed: 9.26)], name: "Bariloche"))
        let spot = try XCTUnwrap(try SpotForecast(map: map))
        XCTAssertEqual(spot.spotname, "Bariloche")
        XCTAssertEqual(spot.forecast?.windSpeed(hh: "0"), 10)
        XCTAssertEqual(spot.forecast?.windSpeed(hh: "1"), 5)
    }
}
