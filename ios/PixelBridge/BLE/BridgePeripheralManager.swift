import CoreBluetooth
import Foundation
import UIKit

/// Hosts the PixelBridge BLE Peripheral service with CoreBluetooth State Restoration.
///
/// Important: On iOS, ANCS (`7905F431-...`) is hosted automatically by the operating system once
/// the Pixel Watch 2 bonds over Bluetooth LE and the user enables "Share System Notifications".
/// This peripheral provides:
/// 1. Discoverable advertising beacon so the watch finds this iPhone reliably.
/// 2. Encrypted `Bond Trigger` characteristic that invokes the native iOS pairing prompt.
/// 3. `Control / Heartbeat` PING/PONG channel preventing Wear OS 30s idle GATT timeouts.
/// 4. Versioned `Capabilities` characteristic ready for future features (health, media, replies).
final class BridgePeripheralManager: NSObject, ObservableObject {

    enum PeripheralState: String {
        case unknown = "Starting..."
        case poweredOff = "Bluetooth Off"
        case unauthorized = "Permission Denied"
        case advertising = "Ready for Watch"
        case connected = "Watch Connected"
    }

    @Published private(set) var activityDays = [ActivitySnapshot]()
    @Published private(set) var storageError: String?
    @Published private(set) var lastSync: Date?

    private var historyURL: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("WatchActivity", isDirectory: true)
            .appendingPathComponent("daily.json")
    }

    func clearHistory() {
        do {
            if FileManager.default.fileExists(atPath: historyURL.path) {
                try FileManager.default.removeItem(at: historyURL)
            }
            activityDays = []
            storageError = nil
            lastSync = nil
        } catch { storageError = "Could not clear saved activity." }
    }

    private func save(_ sample: ActivitySnapshot) -> Bool {
        let days = ActivitySnapshot.merging(sample, into: activityDays)
        if days != activityDays {
            do {
                var folder = historyURL.deletingLastPathComponent()
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                var options = URLResourceValues()
                options.isExcludedFromBackup = true
                try folder.setResourceValues(options)
                try JSONEncoder().encode(days).write(to: historyURL,
                    options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
                activityDays = days
                storageError = nil
            } catch {
                storageError = "Could not save activity. Unlock your phone and try again."
                return false
            }
        }
        lastSync = Date()
        return true
    }

    func restartBeacon() {
        guard peripheralManager.state == .poweredOn else { return }
        stopAdvertising()
        if serviceAdded { startAdvertisingIfReady() } else { setupService() }
    }
    @Published var state: PeripheralState = .unknown
    @Published var isAdvertising: Bool = false
    @Published var connectedCentralsCount: Int = 0
    @Published var lastHeartbeatAt: Date?
    @Published var lastWatchBatteryPercent: Int?
    @Published var lastSequence: UInt16 = 0
    @Published var heartbeatCount: Int = 0
    @Published var logs: [String] = []

    var callsEnabled: Bool = true { didSet { publishCapabilities() } }
    var messagesEnabled: Bool = true { didSet { publishCapabilities() } }

    private var peripheralManager: CBPeripheralManager!
    private var controlCharacteristic: CBMutableCharacteristic?
    private var capabilitiesCharacteristic: CBMutableCharacteristic?
    private var bondTriggerCharacteristic: CBMutableCharacteristic?
    private var subscribedCentrals: [CBCentral] = []
    private var pendingOutgoingFrames: [Data] = []
    private var serviceAdded = false

    override init() {
        super.init()
        if let data = try? Data(contentsOf: historyURL),
           let saved = try? JSONDecoder().decode([ActivitySnapshot].self, from: data) {
            activityDays = Array(saved.prefix(7))
        }
        UIDevice.current.isBatteryMonitoringEnabled = true
        peripheralManager = CBPeripheralManager(
            delegate: self,
            queue: nil,
            options: [
                CBPeripheralManagerOptionRestoreIdentifierKey: BridgeUuids.restoreIdentifier,
                CBPeripheralManagerOptionShowPowerAlertKey: true
            ]
        )
        log("CoreBluetooth peripheral initialized (State Restoration ON)")
    }

    func startAdvertisingIfReady() {
        guard peripheralManager.state == .poweredOn, serviceAdded else { return }
        if !peripheralManager.isAdvertising {
            peripheralManager.startAdvertising([
                CBAdvertisementDataServiceUUIDsKey: [BridgeUuids.service],
                CBAdvertisementDataLocalNameKey: "PixelBridge iPhone"
            ])
            log("Started advertising PixelBridge BLE service")
        }
    }

    func stopAdvertising() {
        if peripheralManager.isAdvertising {
            peripheralManager.stopAdvertising()
            isAdvertising = false
            log("Stopped advertising")
        }
    }

    func currentFeatureFlags() -> BridgeProtocol.FeatureFlags {
        var flags: BridgeProtocol.FeatureFlags = []
        if callsEnabled { flags.insert(.calls) }
        if messagesEnabled { flags.insert(.messages) }
        flags.insert(.healthSync)
        return flags
    }

    private func setupService() {
        guard !serviceAdded else { return }

        let control = CBMutableCharacteristic(
            type: BridgeUuids.controlCharacteristic,
            properties: [.write, .writeWithoutResponse, .notify, .notifyEncryptionRequired],
            value: nil,
            permissions: [.writeEncryptionRequired]
        )

        let caps = CBMutableCharacteristic(
            type: BridgeUuids.capabilitiesCharacteristic,
            properties: [.read, .notify],
            value: nil,
            permissions: [.readEncryptionRequired]
        )

        // Reading this characteristic forces iOS to pop the Bluetooth pairing dialog
        // and establish an encrypted bond required for ANCS.
        let bondTrigger = CBMutableCharacteristic(
            type: BridgeUuids.bondTriggerCharacteristic,
            properties: [.read],
            value: nil,
            permissions: [.readEncryptionRequired]
        )

        let service = CBMutableService(type: BridgeUuids.service, primary: true)
        service.characteristics = [control, caps, bondTrigger]

        controlCharacteristic = control
        capabilitiesCharacteristic = caps
        bondTriggerCharacteristic = bondTrigger

        peripheralManager.add(service)
    }

    private func publishCapabilities() {
        guard let ctrl = controlCharacteristic else { return }
        let payload = BridgeProtocol.encodeCapabilities(flags: currentFeatureFlags())
        guard !subscribedCentrals.isEmpty else { return }
        enqueueOrSend(BridgeProtocol.encode(opcode: .configUpdate, sequence: 0, payload: payload), on: ctrl)
    }

    private func enqueueOrSend(_ data: Data, on characteristic: CBMutableCharacteristic) {
        let sent = peripheralManager.updateValue(data, for: characteristic, onSubscribedCentrals: nil)
        if !sent {
            if pendingOutgoingFrames.count >= 12 { pendingOutgoingFrames.removeFirst() }
            pendingOutgoingFrames.append(data)
        }
    }

    private func flushPendingFrames() {
        guard let ctrl = controlCharacteristic else { return }
        while !pendingOutgoingFrames.isEmpty {
            let next = pendingOutgoingFrames.first!
            if peripheralManager.updateValue(next, for: ctrl, onSubscribedCentrals: nil) {
                pendingOutgoingFrames.removeFirst()
            } else {
                break
            }
        }
    }

    private func readBatteryInfo() -> (percent: Int?, charging: Bool) {
        let level = UIDevice.current.batteryLevel
        let pct = level >= 0 ? Int(round(level * 100)) : nil
        let state = UIDevice.current.batteryState
        let charging = state == .charging || state == .full
        return (pct, charging)
    }

    private func log(_ message: String) {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        let line = "\(formatter.string(from: Date()))  \(message)"
        DispatchQueue.main.async {
            self.logs.insert(line, at: 0)
            if self.logs.count > 80 {
                self.logs.removeLast(self.logs.count - 80)
            }
        }
    }
}

extension BridgePeripheralManager: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        DispatchQueue.main.async {
            switch peripheral.state {
            case .poweredOn:
                self.log("Bluetooth powered on")
                self.setupService()
                self.startAdvertisingIfReady()
                self.state = self.subscribedCentrals.isEmpty ? .advertising : .connected
            case .poweredOff:
                self.subscribedCentrals.removeAll()
                self.pendingOutgoingFrames.removeAll()
                self.connectedCentralsCount = 0
                self.serviceAdded = false
                self.controlCharacteristic = nil
                self.capabilitiesCharacteristic = nil
                self.bondTriggerCharacteristic = nil
                self.state = .poweredOff
                self.isAdvertising = false
                self.log("Bluetooth powered off")
            case .unauthorized:
                self.state = .unauthorized
                self.log("Bluetooth permission denied")
            default:
                self.state = .unknown
            }
        }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, willRestoreState dict: [String: Any]) {
        if let restoredServices = dict[CBPeripheralManagerRestoredStateServicesKey] as? [CBMutableService] {
            if let svc = restoredServices.first(where: { $0.uuid == BridgeUuids.service }) {
                serviceAdded = true
                for char in svc.characteristics ?? [] {
                    guard let mutable = char as? CBMutableCharacteristic else { continue }
                    switch mutable.uuid {
                    case BridgeUuids.controlCharacteristic:
                        controlCharacteristic = mutable
                        subscribedCentrals = mutable.subscribedCentrals ?? []
                        connectedCentralsCount = subscribedCentrals.count
                    case BridgeUuids.capabilitiesCharacteristic:
                        capabilitiesCharacteristic = mutable
                    case BridgeUuids.bondTriggerCharacteristic:
                        bondTriggerCharacteristic = mutable
                    default:
                        break
                    }
                }
            }
        }
        log("Restored CoreBluetooth state after background wakeup")
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        if let error = error {
            log("Failed to add service: \(error.localizedDescription)")
            return
        }
        serviceAdded = true
        log("Added PixelBridge GATT service")
        startAdvertisingIfReady()
    }

    func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
        DispatchQueue.main.async {
            if let error = error {
                self.isAdvertising = false
                self.log("Advertising error: \(error.localizedDescription)")
            } else {
                self.isAdvertising = true
                if self.subscribedCentrals.isEmpty {
                    self.state = .advertising
                }
            }
        }
    }

    func peripheralManager(
        _ peripheral: CBPeripheralManager,
        central: CBCentral,
        didSubscribeTo characteristic: CBCharacteristic
    ) {
        guard characteristic.uuid == BridgeUuids.controlCharacteristic else { return }
        if !subscribedCentrals.contains(where: { $0.identifier == central.identifier }) {
            subscribedCentrals.append(central)
        }
        DispatchQueue.main.async {
            self.connectedCentralsCount = self.subscribedCentrals.count
            self.state = .connected
        }
        log("Pixel Watch subscribed to \(characteristic.uuid.uuidString.prefix(8))")
    }

    func peripheralManager(
        _ peripheral: CBPeripheralManager,
        central: CBCentral,
        didUnsubscribeFrom characteristic: CBCharacteristic
    ) {
        guard characteristic.uuid == BridgeUuids.controlCharacteristic else { return }
        pendingOutgoingFrames.removeAll()
        subscribedCentrals.removeAll { $0.identifier == central.identifier }
        DispatchQueue.main.async {
            self.connectedCentralsCount = self.subscribedCentrals.count
            if self.subscribedCentrals.isEmpty {
                self.state = peripheral.isAdvertising ? .advertising : .unknown
            }
        }
        log("Pixel Watch unsubscribed (ready to auto-reconnect)")
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        switch request.characteristic.uuid {
        case BridgeUuids.capabilitiesCharacteristic:
            let data = BridgeProtocol.encodeCapabilities(flags: currentFeatureFlags())
            request.value = data
            peripheral.respond(to: request, withResult: .success)
            log("Watch read capabilities")
        case BridgeUuids.bondTriggerCharacteristic:
            request.value = Data([BridgeProtocol.version])
            peripheral.respond(to: request, withResult: .success)
            log("Encrypted bond trigger verified")
        default:
            peripheral.respond(to: request, withResult: .requestNotSupported)
        }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        guard let first = requests.first else { return }
        guard requests.count == 1, first.offset == 0, first.characteristic.uuid == BridgeUuids.controlCharacteristic,
              let raw = first.value, BridgeProtocol.decode(raw) != nil else {
            peripheral.respond(to: first, withResult: .invalidAttributeValueLength)
            return
        }
        for request in requests {
            if request.characteristic.uuid == BridgeUuids.controlCharacteristic,
               let data = request.value,
               let frame = BridgeProtocol.decode(data),
               let opcode = BridgeProtocol.Opcode(rawValue: frame.opcode) {

                switch opcode {
                case .healthSync:
                    guard frame.version == BridgeProtocol.version, data.count == 17,
                          request.offset == 0,
                          subscribedCentrals.contains(where: { $0.identifier == request.central.identifier }),
                          let snapshot = ActivitySnapshot(payload: frame.payload) else {
                        peripheral.respond(to: request, withResult: .invalidAttributeValueLength)
                        continue
                    }
                    guard save(snapshot) else {
                        peripheral.respond(to: request, withResult: .unlikelyError)
                        return
                    }
                    if let ctrl = controlCharacteristic {
                        let ack = BridgeProtocol.encode(opcode: .healthSync, sequence: frame.sequence, payload: Data([1]))
                        enqueueOrSend(ack, on: ctrl)
                    }
                case .ping:
                    let watchBat: Int? = frame.payload.first.flatMap { $0 <= 100 ? Int($0) : nil }
                    let (phoneBat, isCharging) = readBatteryInfo()
                    let pong = BridgeProtocol.encodePong(
                        sequence: frame.sequence,
                        batteryPercent: phoneBat,
                        isCharging: isCharging, flags: currentFeatureFlags()
                    )
                    if let ctrl = controlCharacteristic {
                        enqueueOrSend(pong, on: ctrl)
                    }
                    DispatchQueue.main.async {
                        self.lastHeartbeatAt = Date()
                        self.lastSequence = frame.sequence
                        self.lastWatchBatteryPercent = watchBat
                        self.heartbeatCount += 1
                        self.state = .connected
                    }
                default:
                    log("Received opcode 0x\(String(frame.opcode, radix: 16)) (reserved for future)")
                }
            }
            peripheral.respond(to: request, withResult: .success)
        }
    }

    func peripheralManagerIsReady(toUpdateSubscribers peripheral: CBPeripheralManager) {
        flushPendingFrames()
    }
}
