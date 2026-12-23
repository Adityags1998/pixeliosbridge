import Foundation
import UserNotifications

@MainActor
final class BridgeViewModel: ObservableObject {
    let peripheral = BridgePeripheralManager()

    @Published var callsEnabled: Bool {
        didSet {
            UserDefaults.standard.set(callsEnabled, forKey: "callsEnabled")
            peripheral.callsEnabled = callsEnabled
        }
    }

    @Published var messagesEnabled: Bool {
        didSet {
            UserDefaults.standard.set(messagesEnabled, forKey: "messagesEnabled")
            peripheral.messagesEnabled = messagesEnabled
        }
    }

    init() {
        let savedCalls = UserDefaults.standard.object(forKey: "callsEnabled") as? Bool ?? true
        let savedMessages = UserDefaults.standard.object(forKey: "messagesEnabled") as? Bool ?? true
        self.callsEnabled = savedCalls
        self.messagesEnabled = savedMessages
        peripheral.callsEnabled = savedCalls
        peripheral.messagesEnabled = savedMessages
    }

    @Published var testStatus: String?

    func sendTestMessageNotification() {
        testStatus = "Checking notification permission…"
        let center = UNUserNotificationCenter.current()
        center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
            guard granted else {
                DispatchQueue.main.async { self.testStatus = "Allow notifications for PixelBridge in iPhone Settings." }
                return
            }
            let content = UNMutableNotificationContent()
            content.title = "PixelBridge Test"
            content.body = "If you see this on your Pixel Watch 2, ANCS messages are working!"
            content.sound = .default
            let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 8, repeats: false)
            let req = UNNotificationRequest(
                identifier: "pixelbridge.test.\(UUID().uuidString)",
                content: content,
                trigger: trigger
            )
            center.add(req) { error in
                DispatchQueue.main.async {
                    self.testStatus = error == nil ? "Lock your iPhone now. Check the watch in 8 seconds." : "Could not schedule the alert."
                }
            }
        }
    }
}
