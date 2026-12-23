# PixelBridge — iPhone ↔ Google Pixel Watch 2

**Wear OS 0.2.1** fixes a startup crash when fitness sharing is enabled. Build the optimized watch variant with `gradle testFastUnitTest assembleFast` in `wear-os`. Keep the same signing key to update an existing install. See the [test guide](TESTING-0.2.md) for Outlook, hands-free status and optional daily steps and distance in the iPhone dashboard. Fitness requires the updated iOS app. The dashboard is in-memory only.

A dual-app Bluetooth Low Energy (BLE) + Apple Notification Center Service (ANCS) bridge connecting an **iPhone (iOS 15+)** to a **Google Pixel Watch 2 (Wear OS 4+)**.

> **v1 Scope:** Reliable, drop-resistant connection + **incoming/missed calls** (with Caller ID and Answer/Decline controls) and **messages** (iMessage, SMS, WhatsApp, Telegram, Signal, etc.). Built with a versioned framing protocol so future modules (quick replies, HealthKit sync, media controls, remote camera shutter) drop in cleanly later.

---

## Project Layout

```
pixelwatch-ios-bridge/
├── wear-os/            # Kotlin + Jetpack Compose for Wear OS companion app (Pixel Watch 2)
├── ios/                # Swift 5.9 + SwiftUI + CoreBluetooth app (iPhone, XcodeGen ready)
├── protocol/           # Shared BLE UUIDs, ANCS byte layouts, and heartbeat framing spec
├── ARCHITECTURE.md     # Anti-drop engineering design & expansion roadmap
└── .github/workflows/  # CI: Wear OS APK build/tests + macOS XcodeGen iOS build
```

---

## Honest Platform Notes (Read First)

1. **One-time Android setup for Pixel Watch 2:** Google requires activating a brand-new Pixel Watch once on an Android phone (Android 9+). After activation, enable Developer Options → ADB Debugging (over Wi-Fi) to install `PixelBridge` directly from your computer.
2. **Incoming Calls & Messages via ANCS:** iOS exposes calls and messages natively over BLE ANCS once paired with *"Share System Notifications"* enabled. This works **even if the iOS app is suspended or killed** and requires no jailbreak or private APIs.
3. **Call Audio on Watch Wrist:** v1 gives you ringing alerts, Caller ID, and **Answer / Decline** buttons from the watch over BLE ANCS. Routing two-way voice audio to the Pixel Watch 2 speaker/microphone requires Bluetooth Classic **HFP (Hands-Free Profile)**, which is tracked as a future milestone.
4. **Building the iOS app:** Compiling and signing an iOS app requires **macOS + Xcode** (or a GitHub Actions `macos-latest` runner). This repo includes `ios/project.yml` so you can generate the Xcode project in one command.

---

## Quick Start

### 1. Build & Install the Watch App (Pixel Watch 2)

```bash
cd wear-os
gradle testDebugUnitTest assembleDebug
# Output: wear-os/app/build/outputs/apk/debug/app-debug.apk

# Connect to Pixel Watch 2 over Wi-Fi ADB (Settings → Developer options → Wireless debugging)
adb connect <WATCH_IP>:<PORT>
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 2. Install the iOS App on iPhone

#### Option A — No Mac? (Windows / Sideloadly — Recommended)
1. Open the latest **PixelBridge CI** run on GitHub Actions and download **`pixelbridge-ios-unsigned-ipa`**.
2. Unzip it to get `PixelBridge-unsigned.ipa`.
3. Install **Sideloadly** on Windows (free) and connect your iPhone by USB.
4. Drag `PixelBridge-unsigned.ipa` into Sideloadly, enter your Apple ID, and click **Start** to sign & install it.
5. On iPhone: **Settings → General → VPN & Device Management** → trust your Apple ID, and enable **Developer Mode** if prompted.

*(Note: Free Apple ID signatures expire every 7 days; Sideloadly can auto-refresh over Wi-Fi.)*

#### Option B — Watch-Only Mode (No iPhone App Needed!)
Because iOS hosts **ANCS** natively, the Wear OS app can receive **calls and messages without installing anything on your iPhone**:
1. Pair your **Pixel Watch 2** directly with your **iPhone** over Bluetooth.
2. On iPhone: **Settings → Bluetooth → `(i)` next to Pixel Watch 2 → turn ON `Share System Notifications`**.
3. On Pixel Watch 2: open **PixelBridge → Pair iPhone** → select your already-paired iPhone from the list.
*(Installing the iPhone companion app later adds the 20s heartbeat keepalive, iPhone battery level on the watch, and future expansion modules.)*

#### Option C — Mac with Xcode 15+
```bash
brew install xcodegen
cd ios
xcodegen generate
open PixelBridge.xcodeproj
```
Select your Apple Developer team under **Signing & Capabilities**, connect your iPhone, and press **Run**.

### 3. Pair & Lock In Zero-Drop Connection

1. Open **PixelBridge** on your iPhone (keep it open for initial pairing).
2. Open **PixelBridge** on your Pixel Watch 2 → tap **Pair iPhone** → select **PixelBridge iPhone**.
3. Accept the Bluetooth pairing prompt on **both** devices.
4. On iPhone: **Settings → Bluetooth → (i) next to Pixel Watch 2 → turn ON "Share System Notifications"**.
5. On iPhone: **Settings → Notifications → Messages → Show Previews → Always (or When Unlocked)**.
6. On Pixel Watch 2: **PixelBridge → Settings → Keep Alive** (disables battery optimization).

---

## Why It Stays Connected Without Drops

- **Serialized `GattCommandQueue`** prevents Android GATT Error 133 caused by overlapping BLE calls.
- **Encrypted bonding** lets Wear OS resolve Apple's rotating BLE Resolvable Private Addresses (RPAs).
- **20-second `PING`/`PONG` heartbeat** keeps Wear OS from tearing down idle GATT connections (~30s OEM timeout).
- **`autoConnect = true` + `CompanionDeviceService` + `WorkManager` watchdog + `BootReceiver`** recover automatically from range loss, Doze, and watch reboots.
- **iOS `CBPeripheralManagerOptionRestoreIdentifierKey`** preserves BLE state across background suspension.
- **ANCS `Service Changed` (0x2A05)** subscription automatically re-discovers ANCS whenever iOS republishes it.

See [ARCHITECTURE.md](ARCHITECTURE.md) and [protocol/ble-protocol.md](protocol/ble-protocol.md) for full details.

### Watch 0.3.1 · Hands-free reconnection

On Android API 37 or later, the watch can request reconnection of the paired phone's enabled Bluetooth profiles using the public BluetoothDevice.connect() API. This requires a Companion Device Manager association for the installed app and that phone, separate from Bluetooth pairing. The current watch build requires one-time developer setup on watches without the companion approval UI. Reinstalling or switching package names may require reauthorization.

Under PixelBridge Fast → Settings, Auto call link controls automatic requests and Retry call link requests an immediate connection. The automatic path waits for notification setup, skips an already connected hands-free profile and retries once after 20 seconds when an accepted request has not connected. It also responds to a Classic disconnect while notifications remain active. This does not force a live call's audio route. The iPhone 0.3.0 app remains compatible.
