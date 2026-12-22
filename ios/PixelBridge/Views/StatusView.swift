import SwiftUI

struct StatusView: View {
    @EnvironmentObject var peripheral: BridgePeripheralManager
    @EnvironmentObject var viewModel: BridgeViewModel

    private var statusColor: Color {
        switch peripheral.state {
        case .connected: return .green
        case .advertising: return .blue
        case .poweredOff, .unauthorized: return .red
        case .unknown: return .orange
        }
    }

    var body: some View {
        NavigationView {
            List {
                Section {
                    HStack(spacing: 14) {
                        Circle()
                            .fill(statusColor)
                            .frame(width: 14, height: 14)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(peripheral.state.rawValue)
                                .font(.headline)
                            Text(peripheral.isAdvertising ? "Advertising PixelBridge BLE" : "BLE standby")
                                .font(.caption)
                                .foregroundColor(.secondary)
                        }
                    }
                    .padding(.vertical, 4)

                    if let bat = peripheral.lastWatchBatteryPercent {
                        KeyValueRow(label: "Pixel Watch 2 Battery", value: "\(bat)%")
                    }
                    KeyValueRow(label: "Keepalive Pings", value: "\(peripheral.heartbeatCount)")
                    if let last = peripheral.lastHeartbeatAt {
                        HStack {
                            Text("Last Heartbeat")
                            Spacer()
                            Text(last, style: .time)
                                .foregroundColor(.secondary)
                        }
                    }
                } header: {
                    Text("Connection Health")
                }

                Section {
                    KeyValueRow(label: "Incoming & Missed Calls", value: viewModel.callsEnabled ? "Active" : "Paused")
                    KeyValueRow(label: "Messages & Chat Apps", value: viewModel.messagesEnabled ? "Active" : "Paused")
                } header: {
                    Text("v1 Scope")
                } footer: {
                    Text("ANCS runs at the iOS system level once paired, so calls and messages keep delivering even if this app is suspended in the background.")
                }

                Section {
                    Button {
                        peripheral.startAdvertisingIfReady()
                    } label: {
                        Label("Restart BLE Beacon", systemImage: "antenna.radiowaves.left.and.right")
                    }

                    Button {
                        viewModel.sendTestMessageNotification()
                    } label: {
                        Label("Send Test Notification (2s)", systemImage: "bell.badge")
                    }
                }

                Section("Activity Log") {
                    if peripheral.logs.isEmpty {
                        Text("Waiting for watch events...")
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(peripheral.logs.prefix(12), id: \.self) { entry in
                            Text(entry)
                                .font(.system(.caption2, design: .monospaced))
                                .foregroundColor(.secondary)
                        }
                    }
                }
            }
            .navigationTitle("PixelBridge")
        }
    }
}

private struct KeyValueRow: View {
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
