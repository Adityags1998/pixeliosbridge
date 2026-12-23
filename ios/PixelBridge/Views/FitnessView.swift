import SwiftUI

struct FitnessView: View {
    @EnvironmentObject private var bridge: BridgePeripheralManager

    @State private var confirming = false

    var body: some View {
        NavigationView {
            List {
                if let error = bridge.storageError { Text(error).foregroundColor(.red) }
                if let sync = bridge.lastSync {
                    HStack { Label("Received", systemImage: "checkmark.circle"); Spacer(); Text(sync, style: .time) }
                }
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
                    Text("Daily watch totals replace previous readings. Your last seven recorded days stay on this iPhone. Turn off Share fitness on the watch to stop new updates.")
                        .font(.footnote).foregroundColor(.secondary)
                }
            }
            .navigationTitle("Fitness")
            .toolbar {
                if !bridge.activityDays.isEmpty {
                    Button("Clear") { confirming = true }
                }
            }
            .confirmationDialog("Clear saved activity?", isPresented: $confirming) {
                Button("Delete activity history", role: .destructive) { bridge.clearHistory() }
            } message: { Text("New samples will still arrive if sharing is enabled.") }
        }
    }
}
