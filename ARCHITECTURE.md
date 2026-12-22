# PixelBridge Architecture

## Why a Dual-App + ANCS Architecture?

Google's Pixel Watch 2 (Wear OS) does not officially support iPhones, and Apple's iOS sandbox prevents third-party apps from reading SMS/iMessage databases or intercepting cellular calls directly.

PixelBridge works cleanly **without jailbreaking, rooting, or private APIs** by combining:

```
┌──────────────────────────────────┐            Single Encrypted BLE Bond            ┌──────────────────────────────────┐
│            iPhone (iOS)          │◄───────────────────────────────────────────────►│      Pixel Watch 2 (Wear OS)     │
│                                  │                                                 │                                  │
│  ┌────────────────────────────┐  │  ANCS (7905F431-...)                            │  ┌────────────────────────────┐  │
│  │   iOS System ANCS Server   │──┼─ Calls (Incoming/Missed/Voicemail) + Actions ──►│  │  AncsProtocol & Assembler  │  │
│  │  ("Share System Notifs")   │  │  Messages (iMessage/SMS/WhatsApp/Social)        │  │  (Strict v1 Filter)        │  │
│  └────────────────────────────┘  │                                                 │  └─────────────┬──────────────┘  │
│                                  │                                                 │                ▼                 │
│  ┌────────────────────────────┐  │  PixelBridge Service (A8F00001-...)             │  ┌────────────────────────────┐  │
│  │ PixelBridge iOS App        │  │◄─ 20s Heartbeat PING/PONG (prevents 30s drop) ─►│  │  GattCommandQueue          │  │
│  │ CBPeripheralManager        │  │  Bond trigger + Versioned feature bitmask       │  │  (Zero GATT-133 races)     │  │
│  │ + State Restoration        │  │  (Future: replies, health, media, camera)       │  └─────────────┬──────────────┘  │
│  └────────────────────────────┘  │                                                 │                ▼                 │
│                                  │                                                 │  ┌────────────────────────────┐  │
│                                  │                                                 │  │  BridgeForegroundService   │  │
│                                  │                                                 │  │  + CompanionDeviceService  │  │
│                                  │                                                 │  │  + WorkManager Watchdog    │  │
│                                  │                                                 │  └─────────────┬──────────────┘  │
│                                  │                                                 │                ▼                 │
│                                  │                                                 │  ┌────────────────────────────┐  │
│                                  │                                                 │  │  WatchNotifier + Compose   │  │
│                                  │                                                 │  │  Call Alert / Msg Inbox    │  │
│                                  │                                                 │  └────────────────────────────┘  │
└──────────────────────────────────┘                                                 └──────────────────────────────────┘
```

## How Connection Drops Are Eliminated

Wear OS + iOS BLE links commonly drop for 5 specific reasons. PixelBridge directly addresses every one:

1. **Android GATT Error 133 (concurrent operations)**
   - **Fix**: Every GATT read, write, descriptor write, and MTU request goes through `GattCommandQueue`, executing strictly one in-flight operation at a time with explicit timeouts.
2. **Idle 30-second GATT disconnects on Wear OS**
   - **Fix**: Lightweight 20-second `PING`/`PONG` heartbeat frames over the custom PixelBridge characteristic keep the link active with negligible battery impact.
3. **Rotating iOS Resolvable Private Addresses (RPAs)**
   - **Fix**: Reading the `readEncryptionRequired` Bond Trigger characteristic enforces persistent BLE bonding so Android caches the iPhone's IRK (Identity Resolving Key) and reconnects cleanly even after address rotation.
4. **Wear OS Doze & Background Service Kills**
   - **Fix**: Layered resilience:
     - `BridgeForegroundService` (`foregroundServiceType="connectedDevice"`)
     - `autoConnect = true` offloaded to the Bluetooth controller
     - `BridgeCompanionService` (`CompanionDeviceService`) wake-up on device presence
     - `ReconnectWorker` (`WorkManager` 15-minute watchdog)
     - `BootReceiver` auto-start after watch reboot
     - Battery-optimization exemption prompt in setup UI
5. **iOS App Suspension / Termination**
   - **Fix**:
     - ANCS is served by **iOS itself**, so calls and messages keep flowing even if the PixelBridge iOS app is suspended or killed!
     - `CBPeripheralManager` uses `CBPeripheralManagerOptionRestoreIdentifierKey` + `bluetooth-peripheral` background mode so iOS restores advertising and GATT subscriptions seamlessly.

## Future Expansion Path

Because the control channel (`A8F00002-...`) is already framed with `(version, opcode, sequence, length, payload)` and feature flags (`A8F00003-...`), adding future capabilities does **not** require re-pairing or breaking v1:

- **v1.1**: Per-app notification toggles synced from iOS → Watch.
- **v2.0**: HealthKit / Fitbit-exported step & heart-rate sync (opcode `0x30`).
- **v2.1**: Apple Media Service (AMS `89D3502B-...`) client on Watch for Now Playing & volume controls.
- **v2.2**: Remote iPhone camera shutter (opcode `0x50`).
- **v2.3**: Optional Bluetooth Classic HFP guidance/integration for wrist call audio.
