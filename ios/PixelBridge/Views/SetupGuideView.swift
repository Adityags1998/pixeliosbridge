import SwiftUI

struct SetupGuideView: View {
    var body: some View {
        NavigationView {
            List {
                Section("One-Time Setup") {
                    StepRow(
                        number: 1,
                        title: "Activate Pixel Watch 2 once",
                        detail: "Google requires initial watch setup on an Android phone (Android 9+). After that, install PixelBridge on the watch via ADB over Wi-Fi."
                    )
                    StepRow(
                        number: 2,
                        title: "Pair from PixelBridge on Watch",
                        detail: "Keep this iPhone app open, tap Pair iPhone on the watch, select \"PixelBridge iPhone\", and accept the Bluetooth pairing prompt on both screens."
                    )
                    StepRow(
                        number: 3,
                        title: "Enable Share System Notifications",
                        detail: "On iPhone, open Settings → Bluetooth → tap (i) next to Pixel Watch 2 → turn ON \"Share System Notifications\". This unlocks calls & messages over ANCS."
                    )
                    StepRow(
                        number: 4,
                        title: "Allow Lock Screen Previews",
                        detail: "Open Settings → Notifications → Messages (and WhatsApp/etc.) and set \"Show Previews\" to Always or When Unlocked so message text arrives on your wrist."
                    )
                    StepRow(
                        number: 5,
                        title: "Keep Watch Service Alive",
                        detail: "On Pixel Watch 2, open PixelBridge → Settings → Keep Alive to disable battery optimization for uninterrupted auto-reconnect."
                    )
                }

                Section("Known v1 Boundaries") {
                    Text("Incoming calls ring on your watch with Caller ID plus Answer and Decline controls. Two-way voice audio on the watch speaker requires Bluetooth Classic HFP, planned for a later milestone.")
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
