import SwiftUI

struct SetupGuideView: View {
    var body: some View {
        NavigationView {
            List {
                Section("Connect your watch") {
                    StepRow(number: 1, title: "Open the bridge", detail: "Allow Bluetooth on this iPhone and keep PixelBridge open. If already paired, tap Reconnect Now on the watch. Otherwise choose Pair iPhone and confirm pairing on both devices.")
                    StepRow(number: 2, title: "Allow alerts", detail: "In iPhone Settings → Bluetooth, open the information button beside the watch and enable Share System Notifications. Allow Notification Center for Outlook and your chat apps.")
                    StepRow(number: 3, title: "Test delivery", detail: "Wait for a heartbeat on the Bridge tab. Send a test alert and lock the phone. Wear the watch for popups. Focus and work policies may limit alerts.")
                    StepRow(number: 4, title: "Share activity", detail: "In PixelBridge Fast → Settings, enable Share fitness and grant activity access. Check Fitness after walking. Updates arrive in batches.")
                    StepRow(number: 5, title: "Control media", detail: "Start music on the iPhone. Supported playback and volume controls appear on the watch home screen when iOS makes them available.")
                }
                Section("Call audio") {
                    Text("Answer and Decline control your iPhone. To use the watch speaker and microphone, a separate hands-free connection must be available as an audio destination during the call.")
                        .font(.footnote)
                        .foregroundColor(.secondary)
                }
            }
            .navigationTitle("Setup Guide")
        }
    }
}

private struct StepRow: View {
    let number: Int
    let title: String
    let detail: String

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Text("\(number)")
                .font(.caption.bold())
                .foregroundColor(.white)
                .frame(width: 24, height: 24)
                .background(Circle().fill(Color.accentColor))
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.subheadline.weight(.semibold))
                Text(detail)
                    .font(.caption)
                    .foregroundColor(.secondary)
            }
        }
        .padding(.vertical, 4)
    }
}
