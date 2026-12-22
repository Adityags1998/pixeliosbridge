import SwiftUI

struct SettingsView: View {
    @EnvironmentObject var viewModel: BridgeViewModel

    var body: some View {
        NavigationView {
            Form {
                Section("v1 Modules (Calls & Messages)") {
                    Toggle("Phone Calls", isOn: $viewModel.callsEnabled)
                    Toggle("Messages & Chat Apps", isOn: $viewModel.messagesEnabled)
                }

                Section("Planned Expansion (Reserved Protocol Slots)") {
                    PlannedRow(name: "All App Notifications", opcode: "Bit 2")
                    PlannedRow(name: "Quick Replies", opcode: "0x20")
                    PlannedRow(name: "HealthKit / Steps Sync", opcode: "0x30")
                    PlannedRow(name: "Media Controls (AMS)", opcode: "0x40")
                    PlannedRow(name: "Remote Camera Shutter", opcode: "0x50")
                }

                Section("About") {
                    AboutRow(label: "Protocol Version", value: "v1")
                    AboutRow(label: "Keepalive", value: "20s PING / PONG")
                    AboutRow(label: "Background Mode", value: "State Restoration ON")
                }
            }
            .navigationTitle("Settings")
        }
    }
}

private struct AboutRow: View {
    let label: String
    let value: String

    var body: some View {
        HStack {
            Text(label)
            Spacer()
            Text(value)
                .foregroundColor(.secondary)
        }
    }
}

private struct PlannedRow: View {
    let name: String
    let opcode: String

    var body: some View {
        HStack {
            Text(name)
                .foregroundColor(.secondary)
            Spacer()
            Text(opcode)
                .font(.caption.monospaced())
                .foregroundColor(.secondary)
        }
    }
}
