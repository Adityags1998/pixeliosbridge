# PixelBridge 0.2.0 | Test guide

Use the 0.2.1 Fast APK or later. The 0.2.0 optimized APK could crash on startup with fitness enabled. Keep the existing pairing. No iPhone companion is required for calls or Outlook.

1. Wear and unlock the watch. Enable Messages in PixelBridge Fast. With the phone locked, try a new Outlook email, a calendar reminder and a WhatsApp message. Check that each appears in iPhone Notification Center first. Focus, Outlook filters and work policies can prevent delivery or hide details. Old alerts are skipped on reconnect.
2. Answer and decline separate calls. Check both speaker and microphone. Hands-free connected reports the watch-wide HFP client profile, not the active sound route. If calls stay on the phone, record the displayed status. Try again after Bluetooth reconnects.
3. Fitness requires the matching iOS build from this source. The original GitHub IPA lacks the dashboard. Build ios/project.yml with XcodeGen and Xcode on macOS or run the included GitHub Actions workflow on this revision. The workflow makes an unsigned IPA requiring signing for your iPhone. No HealthKit entitlement is needed.
4. Open the iPhone app, allow Bluetooth, keep it open and tap Reconnect Now on the watch. Verify the companion heartbeat. In watch Settings turn on Share fitness and allow physical activity. Walk for several minutes. Wear OS batches samples. Check Fitness on the iPhone for steps, distance and sample time. Toggle off to stop sharing.
5. The dashboard holds up to seven daily snapshots in memory. Closing the process loses history. The next sample restores current daily totals. No cloud or Apple Health upload. Watch transfers require consent, a saved phone, encrypted writes and a compatible companion. Keep both devices on the same time zone.

## Build notes
Base commit 617ac20. In wear-os run gradle testFastUnitTest assembleFast using Gradle 8.9, JDK 21 and Android SDK 35. Fast uses local debug signing and release optimization. Updating in place requires the same signing key. CI uses a different signing key from a local install. Keys are excluded.

Health frame v1 uses opcode 0x30 and capability bit 4. The 12-byte little-endian payload contains Unix seconds (uint32), daily steps and daily metres (int32 each, -1 if unavailable). The watch retries the latest snapshot on heartbeats at most once per minute. Dashboard replaces same-day totals. See ios/Tests/main.swift for the shared test vector.
