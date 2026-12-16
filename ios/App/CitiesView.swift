import SwiftUI

/// Search for a city and choose which ones the watch shows after the current location.
struct CitiesView: View {
    @ObservedObject var cities: CityForecasts
    @State private var typed = ""
    @State private var state = Search.idle
    @State private var searching: Task<Void, Never>?

    enum Search: Equatable {
        case idle, searching, found([City]), nothing, noConnection
    }

    var body: some View {
        ThemedList {
            Section {
                VStack(alignment: .leading, spacing: 2) {
                    IconLabel("Current Location", symbol: "location.fill", color: .blue)
                    Text("Always first").font(.footnote).foregroundStyle(.secondary)
                }
                ForEach(cities.list.cities) { city in
                    CityLabel(city: city)
                }
                .onDelete { cities.remove(atOffsets: $0) }
                .onMove { cities.move(fromOffsets: $0, toOffset: $1) }
            } header: {
                Text("On Watch")
            } footer: {
                Text(footer)
            }

            if state != .idle {
                Section {
                    results
                } header: {
                    Text("Results")
                } footer: {
                    Text("Only the name you typed is sent to Open-Meteo.com.")
                }
            }
        }
        .navigationTitle("Cities")
        .toolbar { EditButton() }
        .searchable(text: $typed, prompt: "Search for a City")
        .onSubmit(of: .search) { search() }
        .onChange(of: typed) { if typed.isEmpty { searching?.cancel(); state = .idle } }
    }

    private var footer: String {
        if cities.problem != nil { return "The forecast couldn't be loaded." }
        return "Up to \(CityList.limit) cities, after your current location. Tap Edit to change the order."
    }

    @ViewBuilder
    private var results: some View {
        switch state {
        case .idle:
            EmptyView()
        case .searching:
            ProgressView()
        case .nothing:
            Text("No cities found.").foregroundStyle(.secondary)
        case .noConnection:
            Text("The search couldn't be reached. Check your connection.").foregroundStyle(.secondary)
        case .found(let found):
            if cities.list.isFull {
                Text("You can add up to \(CityList.limit) cities. Remove one first.").foregroundStyle(.secondary)
            }
            ForEach(found) { city in
                let added = cities.list.contains(city)
                Button { cities.add(city) } label: {
                    HStack {
                        CityLabel(city: city)
                        Spacer()
                        Image(systemName: added ? "checkmark" : "plus.circle")
                    }
                }
                .disabled(added || cities.list.isFull)
            }
        }
    }

    private func search() {
        searching?.cancel()
        let name = typed
        guard CitySearch.url(for: name) != nil else {
            state = .idle
            return
        }
        state = .searching
        searching = Task {
            do {
                let found = try await CitySearch.search(name)
                if !Task.isCancelled { state = found.isEmpty ? .nothing : .found(found) }
            } catch {
                if !Task.isCancelled { state = .noConnection }
            }
        }
    }
}

/// The name, and under it the region and country: two cities can share a name.
private struct CityLabel: View {
    var city: City

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(city.name)
            if !city.detail.isEmpty {
                Text(city.detail).font(.footnote).foregroundStyle(.secondary)
            }
        }
    }
}
