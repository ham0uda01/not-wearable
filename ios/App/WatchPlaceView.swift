import MapKit
import SwiftUI

/// Where the watch was last connected, and ringing it.
struct FindWatchView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var keeper: WatchPlaceKeeper
    @State private var now = Date.now

    private let clock = Timer.publish(every: 30, on: .main, in: .common).autoconnect()

    var body: some View {
        ThemedList {
            if keeper.isOn { placeSection }

            Section {
                Button {
                    companion.findWatch(!companion.isWatchRinging)
                } label: {
                    IconLabel(
                        companion.isWatchRinging ? "Stop Sound" : "Ring Watch",
                        symbol: "speaker.wave.2.fill", color: .green
                    )
                }
                .disabled(!link.canTalk)
            } footer: {
                Text(link.canTalk
                    ? "The watch rings for a minute."
                    : "Your watch isn't connected, so it can't ring. A watch that's away can't be located live: there's no server to ask.")
            }

            Section {
                Toggle(isOn: Binding(get: { keeper.isOn }, set: { companion.setWatchPlace($0) })) {
                    IconLabel("Remember the Last Place", symbol: "mappin.and.ellipse", color: .blue)
                }
            } footer: {
                Text("Saves where this iPhone is when your watch connects or goes away. Only the last place is kept, on this iPhone and not in backups. Turning this off deletes it.")
            }

            if keeper.isOn { accessSection }
        }
        .navigationTitle("Find My Watch")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { now = .now }
        .onReceive(clock) { now = $0 }
    }

    @ViewBuilder private var placeSection: some View {
        if let place = keeper.place {
            Section {
                Map(initialPosition: .region(region(of: place))) {
                    MapCircle(center: place.coordinate, radius: place.radius)
                        .foregroundStyle(Color.blue.opacity(0.15))
                        .stroke(Color.blue, lineWidth: 1)
                    if place.showsPin(now: now), !place.isOutdated(by: keeper.lastConnected) {
                        Marker("Watch", systemImage: "applewatch", coordinate: place.coordinate)
                    }
                }
                .id(place.date)
                .frame(height: 260)
                .listRowInsets(EdgeInsets())

                LabeledContent("Saved", value: place.ageText(now: now))
                LabeledContent("Accuracy", value: place.accuracyText())
                Button { directions(to: place) } label: {
                    IconLabel("Directions", symbol: "arrow.triangle.turn.up.right.diamond.fill", color: .blue)
                }
            } header: {
                Text(header(for: place))
            } footer: {
                if place.isOutdated(by: keeper.lastConnected) {
                    Text("Your watch was connected after this, but no place could be saved then. It may not be here.")
                } else if let caution = place.caution(now: now) {
                    Text(caution)
                }
            }
        } else {
            Section {
                Text("No place saved yet. It's saved the next time your watch is connected while Not Wearable can see where you are.")
                    .foregroundStyle(.secondary)
            }
        }
    }

    @ViewBuilder private var accessSection: some View {
        if keeper.isDenied {
            Section {
                Button("Open Settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }
            } footer: {
                Text("Location is off for Not Wearable, so no place can be saved.")
            }
        } else if !keeper.isPrecise {
            Section {
                Button("Open Settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }
            } footer: {
                Text("Precise Location is off for Not Wearable. Without it, places are too rough to save.")
            }
        } else if keeper.access == .authorizedWhenInUse {
            Section {
                Button("Allow Location Always") { keeper.askForAlways() }
            } footer: {
                Text("Now the place is saved only while Not Wearable is open. You usually leave a watch behind while it's closed: iOS then wakes Not Wearable for Bluetooth, but only with location set to Always can it see where you are. It asks for one position at a time and doesn't follow you.")
            }
        }
    }

    private func header(for place: WatchPlace) -> String {
        if link.link == .connected { return "Connected Now" }
        return place.isOutdated(by: keeper.lastConnected) ? "Last Saved Place" : "Last Connected Here"
    }

    private func region(of place: WatchPlace) -> MKCoordinateRegion {
        let across = max(place.radius * 4, 400)
        return MKCoordinateRegion(center: place.coordinate, latitudinalMeters: across, longitudinalMeters: across)
    }

    private func directions(to place: WatchPlace) {
        let item = MKMapItem(placemark: MKPlacemark(coordinate: place.coordinate))
        item.name = "Galaxy Watch"
        item.openInMaps(launchOptions: [MKLaunchOptionsDirectionsModeKey: MKLaunchOptionsDirectionsModeDefault])
    }
}
