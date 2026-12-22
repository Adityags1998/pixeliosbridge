# PixelBridge BLE & ANCS Protocol Specification (v1)

PixelBridge connects an **iPhone (iOS 15+)** and a **Google Pixel Watch 2 (Wear OS 4+)** over a single bonded Bluetooth Low Energy (BLE) link using two complementary GATT services:

1. **Apple Notification Center Service (ANCS)** — hosted natively by iOS once paired and encrypted with *"Share System Notifications"* enabled.
2. **PixelBridge Control Service** — hosted by the iOS companion app via `CBPeripheralManager` with State Restoration. It solves three real-world problems:
   - Reliable discovery of the iPhone (without scanning for Apple Continuity spam).
   - Triggering encrypted Bluetooth bonding on demand via a protected characteristic.
   - Preventing idle Wear OS GATT timeouts (~30s) via lightweight bidirectional keepalive pings, plus providing a versioned framing channel for future features.

---

## 1. Custom GATT Service (Hosted by iOS App)

| Item | UUID | Properties / Permissions | Purpose |
| --- | --- | --- | --- |
| **PixelBridge Service** | `A8F00001-6E2B-4C9A-9D4E-51B7C3010001` | Primary Service (Advertised) | Discovery beacon & versioned control plane |
| **Heartbeat / Control** | `A8F00002-6E2B-4C9A-9D4E-51B7C3010001` | Write, Notify (encrypted) | Keepalive ping/pong & framed control messages |
| **Capabilities / Config** | `A8F00003-6E2B-4C9A-9D4E-51B7C3010001` | Read, Notify (encrypted) | Protocol version & enabled feature bitmask |
| **Bond Trigger** | `A8F00004-6E2B-4C9A-9D4E-51B7C3010001` | Read (`readEncryptionRequired`) | Forces iOS pairing/encryption dialog on first connect |

### Frame Format (`Heartbeat / Control` Characteristic)

All packets are little-endian binary frames:

| Offset | Size | Field | Description |
| --- | --- | --- | --- |
| `0` | 1 byte | `version` | Protocol version (`0x01`) |
| `1` | 1 byte | `opcode` | Message type (table below) |
| `2..3` | 2 bytes | `sequence` | Wrapping `uint16` sequence ID for RTT & drop detection |
| `4` | 1 byte | `length` | Payload length `N` (0..240 bytes) |
| `5..5+N-1` | `N` bytes | `payload` | Opcode-specific payload |

### Opcodes (v1 + Reserved Expansion Slots)

| Opcode | Name | Direction | Payload |
| --- | --- | --- | --- |
| `0x01` | `PING` | Watch → iPhone | Optional `uint8` watch battery percent (`0..100`, `0xFF` unknown) |
| `0x02` | `PONG` | iPhone → Watch | `uint8` iPhone battery percent + `uint8` flags (`bit0`: charging) |
| `0x10` | `CONFIG_UPDATE` | iPhone → Watch | `uint32` feature mask (see below) |
| `0x20` | *(Reserved)* | Bidirectional | Quick reply / message composer (v2) |
| `0x30` | *(Reserved)* | Watch → iPhone | Health / HealthKit sync frames (v2) |
| `0x40` | *(Reserved)* | Bidirectional | Media / Now Playing controls (v2) |
| `0x50` | *(Reserved)* | Watch → iPhone | Remote camera shutter (v2) |

### Feature Bitmask (`Capabilities / Config`)

Payload: 4 bytes little-endian `uint32` (after 1-byte version):
- `byte 0`: protocol version (`0x01`)
- `bytes 1..4`: `uint32` LE feature mask:
  - `1 << 0` (`0x00000001`): Calls (ANCS Incoming/Missed/Voicemail)
  - `1 << 1` (`0x00000002`): Messages (ANCS Social & messaging apps)
  - `1 << 2` (`0x00000004`): *(Reserved)* Email / Calendar / General Notifications
  - `1 << 3` (`0x00000008`): *(Reserved)* Quick Replies
  - `1 << 4` (`0x00000010`): *(Reserved)* Health Sync
  - `1 << 5` (`0x00000020`): *(Reserved)* Media Controls

---

## 2. Apple ANCS Service (Hosted Natively by iOS)

| Item | UUID | Properties |
| --- | --- | --- |
| **ANCS Service** | `7905F431-B5CE-4E99-A40F-4B1E122D00D0` | Primary Service (OS-managed) |
| **Notification Source** | `9FBF120D-6301-42D9-8C58-25E699A21DBD` | Notify (auth required) |
| **Control Point** | `69D1D8F3-45E1-49A8-9821-9BBDFDAAD9D9` | Write with Response (auth required) |
| **Data Source** | `22EAC6E9-24D6-4BB5-BE44-B36ACE7C7BFB` | Notify (auth required) |

### Watch Subscription Order (Critical for Zero-Drop Setup)

1. Request MTU (`247` bytes preferred).
2. Read **Bond Trigger** (`A8F00004-...`) to ensure encrypted pairing is established.
3. Subscribe to Generic Attribute **Service Changed** (`0x1801` / `0x2A05`) so iOS ANCS re-publication triggers automatic re-discovery.
4. Subscribe to ANCS **Data Source** (`22EAC6E9-...`) *before* Notification Source.
5. Subscribe to ANCS **Notification Source** (`9FBF120D-...`).
6. Subscribe to PixelBridge **Heartbeat / Control** (`A8F00002-...`) and **Capabilities** (`A8F00003-...`).
7. Start periodic `PING` timer every `20s` (reset whenever any GATT notification arrives).

### ANCS Scope Filtering (v1: Calls & Messages Only)

| Category ID | Name | v1 Action |
| --- | --- | --- |
| `1` | IncomingCall | **Accept** — Full-screen/high-priority call alert with Answer (`0x00`) & Decline (`0x01`) actions |
| `2` | MissedCall | **Accept** — Log as call alert & show badge |
| `3` | Voicemail | **Accept** — Log as call alert |
| `4` | Social | **Accept** — Show message if app bundle matches messaging allowlist (or all Social if toggle enabled) |
| All others | News, Email, etc. | **Ignore** in v1 (extensible via config mask) |

---

## 3. Known Platform Boundaries

- **Two-way Call Audio on Watch Wrist**: ANCS provides caller ID, ringing notifications, and Answer/Decline control over BLE. Routing live two-way voice audio to the Pixel Watch 2 speaker/microphone requires Bluetooth Classic **HFP (Hands-Free Profile)**, which is separate from BLE GATT and constrained by Wear OS system Bluetooth role policies.
- **Sending New SMS/iMessage Replies**: iOS sandboxes SMS/iMessage APIs; third-party iOS apps cannot send SMS silently. ANCS supports dismissing/clearing notifications and triggering iOS-exposed positive/negative notification actions (like Answer/Decline on calls).
