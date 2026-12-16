import Foundation
import Ventus

public enum WeatherKitForecastTranslator {
    public static let kilometersPerHourPerKnot = 1.852

    public static func spotForecastMap(
        hours: [WeatherKitHour],
        spotID: String = "0",
        name: String? = nil,
        country: String? = nil,
        coordinate: (latitude: Double, longitude: Double)? = nil,
        altitude: Double? = nil,
        timeZone identifier: String? = nil
    ) -> [String: Any]? {
        let steps = hours.map { (Int($0.time.timeIntervalSince1970), $0) }.sorted { $0.0 < $1.0 }
        guard let start = steps.first?.0, let model = WeatherKitModel.catalog.first else { return nil }
        var fields = [String: [String: Any]]()
        func set(_ type: TypeOfWeather, _ hour: Int, _ value: Any) {
            fields[type.rawValue, default: [:]][String(hour)] = value
        }
        for (time, item) in steps {
            let hour = (time - start) / 3600
            guard hour >= 0 else { continue }
            if let speed = item.windSpeed { set(.WINDSPD, hour, NSNumber(value: knots(speed))) }
            if let gust = item.windGust { set(.GUST, hour, NSNumber(value: knots(gust))) }
            if let degrees = item.windDirection {
                set(.WINDDIR, hour, NSNumber(value: degrees))
                set(.WINDIRNAME, hour, directionName(degrees))
            }
            if let temperature = item.temperature {
                set(.TMP, hour, NSNumber(value: temperature))
                set(.TMPE, hour, NSNumber(value: temperature))
            }
            if let pressure = item.pressure { set(.SLP, hour, NSNumber(value: pressure)) }
            if let cloud = item.cloudCover { set(.TCDC, hour, NSNumber(value: Int((cloud * 100).rounded()))) }
            if let humidity = item.humidity { set(.RH, hour, NSNumber(value: Int((humidity * 100).rounded()))) }
            if let amount = item.precipitationAmount { set(.APCP1, hour + 1, NSNumber(value: amount)) }
        }
        guard let wind = fields[TypeOfWeather.WINDSPD.rawValue], !wind.isEmpty else { return nil }
        var info: [String: Any] = ["initstamp": start, "model_name": model.name]
        for (key, value) in fields { info[key] = value }
        let latitude = coordinate?.latitude ?? 0
        let longitude = coordinate?.longitude ?? 0
        let zone = identifier.flatMap(TimeZone.init(identifier:))
        let startDate = Date(timeIntervalSince1970: TimeInterval(start))
        let offsetSeconds = zone?.secondsFromGMT(for: startDate) ?? Int((longitude / 15).rounded()) * 3600
        var map: [String: Any] = [
            "id_spot": spotID,
            "spotname": name ?? "",
            "country": country ?? "",
            "lat": latitude,
            "lon": longitude,
            "alt": Int((altitude ?? 0).rounded()),
            "gmt_hour_offset": offsetSeconds / 3600,
            "models": [Int(model.id)].compactMap { $0 },
            "forecast": [model.id: info],
        ]
        if zone != nil, let identifier { map["tz"] = identifier }
        if let sunrise = sunTime(rising: true, on: startDate, latitude: latitude, longitude: longitude, offsetSeconds: offsetSeconds) { map["sunrise"] = sunrise }
        if let sunset = sunTime(rising: false, on: startDate, latitude: latitude, longitude: longitude, offsetSeconds: offsetSeconds) { map["sunset"] = sunset }
        return map
    }

    static func knots(_ kilometersPerHour: Double) -> Double {
        (kilometersPerHour / kilometersPerHourPerKnot * 10).rounded() / 10
    }

    static func sunTime(rising: Bool, on date: Date, latitude: Double, longitude: Double, offsetSeconds: Int) -> String? {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: offsetSeconds) ?? .gmt
        guard let day = calendar.ordinality(of: .day, in: .year, for: date) else { return nil }
        let radians = Double.pi / 180
        let longitudeHour = longitude / 15
        let t = Double(day) + ((rising ? 6 : 18) - longitudeHour) / 24
        let anomaly = 0.9856 * t - 3.289
        var trueLongitude = anomaly + 1.916 * sin(anomaly * radians) + 0.020 * sin(2 * anomaly * radians) + 282.634
        trueLongitude = (trueLongitude.truncatingRemainder(dividingBy: 360) + 360).truncatingRemainder(dividingBy: 360)
        var ascension = atan(0.91764 * tan(trueLongitude * radians)) / radians
        ascension = (ascension.truncatingRemainder(dividingBy: 360) + 360).truncatingRemainder(dividingBy: 360)
        ascension += (floor(trueLongitude / 90) - floor(ascension / 90)) * 90
        ascension /= 15
        let sinDeclination = 0.39782 * sin(trueLongitude * radians)
        let cosDeclination = cos(asin(sinDeclination))
        let cosHour = (cos(90.833 * radians) - sinDeclination * sin(latitude * radians)) / (cosDeclination * cos(latitude * radians))
        guard (-1...1).contains(cosHour) else { return nil }
        let hourAngle = (rising ? 360 - acos(cosHour) / radians : acos(cosHour) / radians) / 15
        let local = hourAngle + ascension - 0.06571 * t - 6.622
        let universal = local - longitudeHour
        let minutes = Int((universal * 60 + Double(offsetSeconds) / 60).rounded())
        let wrapped = ((minutes % 1440) + 1440) % 1440
        return String(format: "%02d:%02d", wrapped / 60, wrapped % 60)
    }

    static func directionName(_ degrees: Double) -> String {
        let compass = ["N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"]
        let normalized = (degrees.truncatingRemainder(dividingBy: 360) + 360).truncatingRemainder(dividingBy: 360)
        return compass[Int((normalized / 22.5).rounded()) % compass.count]
    }
}
