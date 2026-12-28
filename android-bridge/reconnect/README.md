# LAN automatic reconnect patch

This documents the LAN reconnect change included in the modified KDE Connect Android debug APK used alongside the Pebble bridge.

## Purpose

When a trusted KDE Connect device loses its LAN link (for example, when the computer sleeps and later wakes), the Android app periodically re-announces its identity. This gives the desktop another opportunity to discover the phone and initiate a fresh TCP connection without requiring the user to open KDE Connect on the phone.

## Implementation

The change is in KDE Connect Android:

`src/main/java/org/kde/kdeconnect/backends/lan/LanLinkProvider.kt`

It adds a reconnect job per disconnected device:

- When a trusted device's visible LAN link is removed, schedule a retry job for that device.
- Retry by calling the existing `broadcastUdpIdentityPacket(null)` path.
- Start at a 2-second delay and exponentially back off, capped at 60 seconds.
- Stop retrying when the device becomes visible again, the provider stops, or the coroutine is cancelled.
- Cancel the device's retry job when a new link is established.
- Cancel all retry jobs when the LAN link provider stops.

The existing identity-broadcast path includes configured custom device addresses. This is relevant when a manually configured address, such as a Tailscale address, is used.

## Build

The change was built together with the Pebble bridge in the KDE Connect Android checkout:

```bash
./gradlew assembleDebug
adb install -r build/outputs/apk/debug/kdeconnect-android-debug.apk
```

The resulting debug APK contains both the Pebble integration and this LAN reconnect change; they are not separate APKs.

## Verification status

**Sleep/wake reconnect has now been confirmed in a user test.**

The laptop was put to sleep and resumed, and the connection recovered without manually opening KDE Connect on the phone. During the earlier unsuccessful test, Android Wireless debugging was not enabled on that Wi-Fi network; it is now enabled. Because that setting changed between tests, record it as part of the test conditions rather than assuming it was irrelevant.

This is a successful confirmation of the observed sleep/wake scenario, but broader reliability across network changes, longer sleep periods, and different connection paths still needs testing.

## Source availability

The change is made in KDE Connect Android's `LanLinkProvider.kt`, not in the Pebble watch application. The exact local source diff should be exported from the modified KDE Connect Android checkout and committed here as a patch before treating this documentation as a reproducible source release. Do not apply a hand-reconstructed patch over a different KDE Connect revision.
