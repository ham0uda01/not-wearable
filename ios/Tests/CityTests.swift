import XCTest
@testable import NotWearable

/// The same example message as in CitiesTest.kt: change both.
final class CityTests: XCTestCase {
    private func city(_ id: Int, _ name: String, _ region: String = "", _ country: String = "") -> City {
        City(id: id, name: name, region: region, country: country, latitude: 48.86, longitude: 2.35)
    }

    func testSearchURLSendsOnlyTheName() throws {
        let url = try XCTUnwrap(CitySearch.url(for: "  São Paulo "))
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        XCTAssertEqual(items.first { $0.name == "name" }?.value, "São Paulo")
        XCTAssertEqual(Set(items.map(\.name)), ["name", "count", "format"])
        XCTAssertEqual(url.host, "geocoding-api.open-meteo.com")
        XCTAssertNil(CitySearch.url(for: "P"))
        XCTAssertNil(CitySearch.url(for: "   "))
    }

    func testSearchResults() throws {
        let answer = """
        {"results":[
        {"id":2988507,"name":"Paris","latitude":48.85341,"longitude":2.3488,"country":"France","admin1":"Île-de-France"},
        {"id":4717560,"name":"Paris","latitude":33.66094,"longitude":-95.55551,"country":"United States","admin1":"Texas"},
        {"id":1,"name":"Nowhere","latitude":1,"longitude":2}],"generationtime_ms":0.5}
        """
        let found = try CitySearch.cities(from: Data(answer.utf8))
        XCTAssertEqual(found.map(\.detail), ["Île-de-France, France", "Texas, United States", ""])
        XCTAssertEqual(found.map(\.name), ["Paris", "Paris", "Nowhere"])
        XCTAssertNotEqual(found[0].id, found[1].id)
        // No match: Open-Meteo leaves "results" out
        XCTAssertEqual(try CitySearch.cities(from: Data(#"{"generationtime_ms":0.4}"#.utf8)), [])
        XCTAssertThrowsError(try CitySearch.cities(from: Data("not json".utf8)))
        // The region is left out when it is the name: "Berlin, Germany"
        XCTAssertEqual(city(1, "Berlin", "Berlin", "Germany").detail, "Germany")
    }

    func testTheListHoldsFiveInOrder() {
        var list = CityList(cities: [])
        for id in 1...5 { XCTAssertTrue(list.add(city(id, "City \(id)"))) }
        XCTAssertTrue(list.isFull)
        XCTAssertFalse(list.add(city(6, "Too many")))
        list.remove(atOffsets: [0])
        XCTAssertFalse(list.add(city(2, "City 2")), "already there")
        XCTAssertTrue(list.add(city(6, "Now it fits")))
        list.move(fromOffsets: [4], toOffset: 0)
        XCTAssertEqual(list.cities.map(\.id), [6, 2, 3, 4, 5])
    }

    func testOneRequestForAllTheCities() throws {
        let url = CityForecasts.url(for: [city(1, "A"), city(2, "B")], celsius: false)
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        XCTAssertEqual(items.first { $0.name == "latitude" }?.value, "48.86,48.86")
        XCTAssertEqual(items.first { $0.name == "longitude" }?.value, "2.35,2.35")
        XCTAssertEqual(items.first { $0.name == "timezone" }?.value, "auto")
        XCTAssertEqual(items.first { $0.name == "temperature_unit" }?.value, "fahrenheit")
    }

    private func answer(zone: String) -> String {
        """
        {"latitude":48.86,"timezone":"\(zone)","current":{"time":7300,"interval":900,"temperature_2m":24.6,"apparent_temperature":23.4,"weather_code":2,"is_day":1},
        "hourly":{"time":[0,3600,7200,10800],"temperature_2m":[20,21,24.5,26.2],"weather_code":[0,1,2,61],"is_day":[0,0,1,1]},
        "daily":{"time":[0],"weather_code":[61],"temperature_2m_max":[27.5],"temperature_2m_min":[18.2]}}
        """
    }

    @MainActor
    func testForecastsAndTheirMessage() throws {
        // Several coordinates: a list, in the order asked
        let many = "[" + answer(zone: "Europe/Paris") + "," + answer(zone: "America/Chicago") + "]"
        let found = try CityForecasts.forecasts(from: Data(many.utf8))
        XCTAssertEqual(found.map(\.zone), ["Europe/Paris", "America/Chicago"])
        // One: just the answer
        XCTAssertEqual(try CityForecasts.forecasts(from: Data(answer(zone: "Asia/Dubai").utf8)).map(\.zone), ["Asia/Dubai"])
        XCTAssertThrowsError(try CityForecasts.forecasts(from: Data("{}".utf8)))

        let message = Message.cities([
            CityForecast(city: city(1, "Paris", "Île-de-France", "France"), forecast: found[0].forecast, zone: found[0].zone),
            CityForecast(city: city(2, "Paris", "Texas", "United States"), forecast: found[1].forecast, zone: found[1].zone)
        ])
        func entry(_ detail: String, _ zone: String) -> [String: Any] {
            [
                "place": "Paris", "detail": detail, "zone": zone, "at": 7300, "temp": 25, "feels": 23, "code": 2, "day": true,
                "hi": 28, "lo": 18, "hours": [[7200, 25, 2, 1], [10800, 26, 61, 1]], "days": [[0, 61, 28, 18]]
            ]
        }
        let expected: [String: Any] = [
            "t": "cities", "list": [entry("Île-de-France, France", "Europe/Paris"), entry("Texas, United States", "America/Chicago")]
        ]
        let sent = try XCTUnwrap(JSONSerialization.jsonObject(with: message) as? NSDictionary)
        XCTAssertEqual(sent, expected as NSDictionary)
        // The same message with no cities, when they are all removed
        let none: [String: Any] = ["t": "cities", "list": [Any]()]
        XCTAssertEqual(try JSONSerialization.jsonObject(with: Message.cities([])) as? NSDictionary, none as NSDictionary)
    }
}
