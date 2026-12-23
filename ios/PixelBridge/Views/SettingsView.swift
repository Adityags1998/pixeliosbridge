import SwiftUI

struct SettingsView: View {
    @EnvironmentObject var viewModel: BridgeViewModel
    @EnvironmentObject var peripheral: BridgePeripheralManager

    var body: some View {
        NavigationView {
            Form {
                Section {
                    Toggle("Calls and voicemail", isOn: $viewModel.callsEnabled)
                    Toggle("Messages and Outlook", isOn: $viewModel.messagesEnabled)
                } header: {
                    Text("Watch alerts")
                } footer: {
                    Text("Both devices must allow an alert. These switches apply while linked to the companion. The watch uses its own settings when disconnected.")
                }
                Section("Connection") {
                    Label(peripheral.state.rawValue, systemImage: "applewatch")
                    Button("Restart Bluetooth advertising") { peripheral.restartBeacon() }
                    Link("Open iPhone app settings", destination: URL(string: UIApplication.openSettingsURLString)!)
                }
                Section("Privacy") {
                    Text("Messages and calls go directly from iOS to the watch. PixelBridge on this phone saves only the activity totals you choose to share. Clear saved totals under Fitness.")
                }
                Section("About") {
                    Text("PixelBridge 0.3.0")
                    Text("Answering on the watch controls the iPhone call. The phone selects its audio output separately.")
                }
            }
            .navigationTitle("Settings")
        }
    }
}
