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
                            TimelineView(.periodic(from: .now, by: 10)) { clock in
                                Text(peripheral.state == .connected &&
                                    clock.date.timeIntervalSince(peripheral.lastHeartbeatAt ?? .distantPast) > 90
                                    ? "Waiting for watch ping" : peripheral.state.rawValue)
                            }
                                .font(.headline)
                            Text(peripheral.isAdvertising ? "Advertising PixelBridge BLE" : "BLE standby")
                                .font(.caption)
                                .foregroundColor(.secondary)
                        }
                    }
                    .padding(.vertical, 4)

                    if peripheral.state != .connected {
                        Text("Already paired? Keep this screen open and tap Reconnect Now on the watch.")
                            .font(.footnote).foregroundColor(.secondary)
                    }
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
                    KeyValueRow(label: "Incoming & Missed Calls", value: viewModel.callsEnabled ? "Allowed" : "Paused")
                    KeyValueRow(label: "Messages & Chat Apps", value: viewModel.messagesEnabled ? "Allowed" : "Paused")
                } header: {
                    Text("Companion permissions")
                } footer: {
                    Text("ANCS runs at the iOS system level once paired, so calls and messages keep delivering even if this app is suspended in the background.")
                }

                Section {
                    Button {
                        peripheral.restartBeacon()
                    } label: {
                        Label("Restart BLE Beacon", systemImage: "antenna.radiowaves.left.and.right")
                    }

                    if let result = viewModel.testStatus {
                        Text(result).font(.footnote).foregroundColor(.secondary)
                    }
                    Button {
                        viewModel.sendTestMessageNotification()
                    } label: {
                        Label("Send test alert in 8 seconds", systemImage: "bell.badge")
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
