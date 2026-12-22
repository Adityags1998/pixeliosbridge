import SwiftUI

struct FitnessView: View {
    @EnvironmentObject private var bridge: BridgePeripheralManager

    var body: some View {
        NavigationView {
            List {
                if bridge.activityDays.isEmpty {
                    Section {
                        Label("Waiting for activity", systemImage: "figure.walk")
                            .font(.headline)
                        Text("On your paired watch, open PixelBridge Fast â†’ Settings â†’ Share fitness. Allow physical activity access. Keep this app open for the first sync.")
                        Text("Wear OS sends updates in batches. Walking for a few minutes can help.")
                            .foregroundColor(.secondary)
                    }
                }
                ForEach(bridge.activityDays, id: \.date) { day in
                    Section(header: Text(day.date, style: .date)) {
                        HStack {
                            Label("Steps", systemImage: "figure.walk")
                            Spacer()
                            Text(day.steps.map { $0.formatted() } ?? "â€”")
                                .font(.title2.bold()).monospacedDigit()
                        }
                        HStack {
                            Label("Distance", systemImage: "map")
                            Spacer()
                            Text(day.metres.map { String(format: "%.2f km", Double($0) / 1000) } ?? "â€”")
                                .font(.title2.bold()).monospacedDigit()
                        }
                        HStack {
                            Text("Watch sample")
                            Spacer()
                            Text(day.date, style: .time)
                        }.foregroundColor(.secondary)
                    }
                }
                Section {
                    Text("Daily watch totals, not additional steps. Up to seven days stay in memory while PixelBridge runs. No Apple Health or cloud export.")
                        .font(.footnote).foregroundColor(.secondary)
                }
            }
            .navigationTitle("Fitness")
        }
    }
}
