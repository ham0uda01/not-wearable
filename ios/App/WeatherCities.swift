import SwiftUI

/// A city found with Open-Meteo's search, as kept on the iPhone.
struct City: Codable, Equatable, Identifiable {
    var id: Int
    var name: String
    var region: String
    var country: String
    var latitude: Double
    var longitude: Double

    /// Region and country, to tell two cities with the same name apart: "Texas, United States".
    var detail: String { [region, country].filter { !$0.isEmpty && $0 != name }.joined(separator: ", ") }
}

/// The cities to show after the current location: at most five, in the order chosen.
struct CityList: Equatable {
    static let limit = 5
    private(set) var cities: [City]

    var isFull: Bool { cities.count >= Self.limit }

    func contains(_ city: City) -> Bool { cities.contains { $0.id == city.id } }

    /// False when the list is full or has the city already.
    @discardableResult
    mutating func add(_ city: City) -> Bool {
        guard !isFull, !contains(city) else { return false }
        cities.append(city)
        return true
    }

    mutating func remove(atOffsets offsets: IndexSet) { cities.remove(atOffsets: offsets) }

    mutating func move(fromOffsets offsets: IndexSet, toOffset destination: Int) {
        cities.move(fromOffsets: offsets, toOffset: destination)
    }
}

/// Looks for a city by name with Open-Meteo's search: free, without an account.
/// Only the typed name is sent.
enum CitySearch {
    static func url(for name: String) -> URL? {
        let typed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        // Open-Meteo answers nothing for a single letter
        guard typed.count >= 2 else { return nil }
        var parts = URLComponents(string: "https://geocoding-api.open-meteo.com/v1/search")!
        parts.queryItems = [
            URLQueryItem(name: "name", value: typed),
            URLQueryItem(name: "count", value: "10"),
            URLQueryItem(name: "format", value: "json")
        ]
        return parts.url
    }

    private struct Answer: Decodable {
        struct Result: Decodable {
            var id: Int, name: String, latitude: Double, longitude: Double
            var admin1: String?, country: String?
        }
        /// Missing when nothing matches
        var results: [Result]?
    }

    /// Empty when nothing matches.
    static func cities(from data: Data) throws -> [City] {
        try JSONDecoder().decode(Answer.self, from: data).results?.map {
            City(
                id: $0.id, name: $0.name, region: $0.admin1 ?? "", country: $0.country ?? "",
                latitude: $0.latitude, longitude: $0.longitude
            )
        } ?? []
    }

    static func search(_ name: String) async throws -> [City] {
        guard let url = url(for: name) else { return [] }
        let (data, _) = try await URLSession.shared.data(from: url)
        return try cities(from: data)
    }
}

/// One city's forecast, with the time zone its hours and days are in.
struct CityForecast: Equatable {
    var city: City
    var forecast: Forecast
    var zone: String
}

extension Message {
    /// The forecasts of the chosen cities, in order: each like "weather" without its "t", with the
    /// region and country in "detail" and the city's time zone in "zone". Must match PhoneLink.kt.
    static func cities(_ entries: [CityForecast]) -> Data {
        json("cities", ["list": entries.map { entry -> [String: Any] in
            var object = (try? JSONSerialization.jsonObject(with: weather(entry.forecast, place: entry.city.name))
                as? [String: Any]) ?? [:]
            object["t"] = nil
            object["detail"] = entry.city.detail
            object["zone"] = entry.zone
            return object
        }])
    }
}

/// The weather of the chosen cities, fetched when the current location's is, and in one request.
/// A city has no need for the iPhone's location.
@MainActor
final class CityForecasts: ObservableObject {
    enum Problem: Equatable { case noConnection }

    @Published private(set) var list: CityList
    @Published private(set) var problem: Problem?
    private var isOn = UserDefaults.standard.bool(forKey: "weatherOn")
    var onUpdate: ((Data) -> Void)?

    private struct Saved: Codable {
        var id: Int
        var forecast: Forecast
        var zone: String
    }
    private var forecasts: [Int: Saved]
    private var updatedAt = UserDefaults.standard.object(forKey: "weatherCitiesAt") as? Date ?? .distantPast
    private var isLoading = false

    init() {
        let defaults = UserDefaults.standard
        let cities = defaults.data(forKey: "weatherCities").flatMap { try? JSONDecoder().decode([City].self, from: $0) } ?? []
        list = CityList(cities: Array(cities.prefix(CityList.limit)))
        let saved = defaults.data(forKey: "weatherCityForecasts").flatMap { try? JSONDecoder().decode([Saved].self, from: $0) } ?? []
        forecasts = Dictionary(saved.map { ($0.id, $0) }, uniquingKeysWith: { $1 })
    }

    /// What the watch is told: nothing when weather is off.
    var message: Data? {
        guard isOn else { return nil }
        return Message.cities(list.cities.compactMap { city in
            forecasts[city.id].map { CityForecast(city: city, forecast: $0.forecast, zone: $0.zone) }
        })
    }

    func set(on: Bool) {
        isOn = on
        problem = nil
        if on {
            refresh(olderThan: 0)
        } else {
            forecasts = [:]
            updatedAt = .distantPast
            UserDefaults.standard.removeObject(forKey: "weatherCityForecasts")
            UserDefaults.standard.removeObject(forKey: "weatherCitiesAt")
        }
    }

    func refresh(olderThan age: TimeInterval) {
        guard isOn, !list.cities.isEmpty, !isLoading, -updatedAt.timeIntervalSinceNow >= age else { return }
        Task { await load() }
    }

    /// False when the list is full or has the city already.
    @discardableResult
    func add(_ city: City) -> Bool {
        guard list.add(city) else { return false }
        saveList()
        refresh(olderThan: 0)
        return true
    }

    func remove(atOffsets offsets: IndexSet) {
        list.remove(atOffsets: offsets)
        saveList()
        send()
    }

    func move(fromOffsets offsets: IndexSet, toOffset destination: Int) {
        list.move(fromOffsets: offsets, toOffset: destination)
        saveList()
        send()
    }

    private func send() {
        if let message { onUpdate?(message) }
    }

    private func saveList() {
        let defaults = UserDefaults.standard
        defaults.set(try? JSONEncoder().encode(list.cities), forKey: "weatherCities")
        // What isn't in the list any more isn't kept
        let ids = Set(list.cities.map(\.id))
        forecasts = forecasts.filter { ids.contains($0.key) }
        defaults.set(try? JSONEncoder().encode(Array(forecasts.values)), forKey: "weatherCityForecasts")
    }

    private func load() async {
        isLoading = true
        defer { isLoading = false }
        let asked = list.cities
        guard !asked.isEmpty else { return }
        do {
            let (data, _) = try await URLSession.shared.data(from: Self.url(for: asked, celsius: Self.usesCelsius))
            guard isOn else { return }
            let found = try Self.forecasts(from: data)
            guard found.count == asked.count else { throw URLError(.cannotParseResponse) }
            for (city, result) in zip(asked, found) {
                forecasts[city.id] = Saved(id: city.id, forecast: result.forecast, zone: result.zone)
            }
            updatedAt = .now
            problem = nil
            let defaults = UserDefaults.standard
            defaults.set(updatedAt, forKey: "weatherCitiesAt")
            saveList()
            send()
        } catch {
            problem = .noConnection
            return
        }
        // A city was added while this loaded
        if isOn, list.cities.contains(where: { forecasts[$0.id] == nil }) { await load() }
    }

    private static var usesCelsius: Bool { UnitTemperature(forLocale: .current) == .celsius }

    /// All the cities in one request: Open-Meteo answers a list for a list of coordinates.
    nonisolated static func url(for cities: [City], celsius: Bool) -> URL {
        func joined(_ value: (City) -> Double) -> String {
            cities.map { String(format: "%.2f", value($0)) }.joined(separator: ",")
        }
        var parts = URLComponents(string: "https://api.open-meteo.com/v1/forecast")!
        parts.queryItems = [
            URLQueryItem(name: "latitude", value: joined(\.latitude)),
            URLQueryItem(name: "longitude", value: joined(\.longitude)),
            URLQueryItem(name: "current", value: "temperature_2m,apparent_temperature,weather_code,is_day"),
            URLQueryItem(name: "hourly", value: "temperature_2m,weather_code,is_day"),
            URLQueryItem(name: "daily", value: "weather_code,temperature_2m_max,temperature_2m_min"),
            URLQueryItem(name: "forecast_days", value: "5"),
            URLQueryItem(name: "timeformat", value: "unixtime"),
            // Each city's own, so that its hours and days are its own
            URLQueryItem(name: "timezone", value: "auto"),
            URLQueryItem(name: "temperature_unit", value: celsius ? "celsius" : "fahrenheit")
        ]
        return parts.url!
    }

    /// One answer for each city, in the order asked. With a single city Open-Meteo doesn't send a list.
    static func forecasts(from data: Data) throws -> [(forecast: Forecast, zone: String)] {
        let decoder = JSONDecoder()
        let responses: [WeatherService.Response]
        if let many = try? decoder.decode([WeatherService.Response].self, from: data) {
            responses = many
        } else {
            responses = [try decoder.decode(WeatherService.Response.self, from: data)]
        }
        return responses.map { (WeatherService.forecast(of: $0), $0.timezone ?? "") }
    }
}
