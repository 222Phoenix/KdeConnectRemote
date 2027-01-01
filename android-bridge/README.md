# KDE Connect Android Bridge

This directory contains the Android-side integration for KdeConnectRemote. The modified KDE Connect Android debug build used during development also includes a LAN automatic-reconnect change documented in [the reconnect notes](reconnect/README.md); laptop sleep/wake recovery has been confirmed in a user test.

[`PebbleRunCommandService.kt`](PebbleRunCommandService.kt) connects the Pebble watch app to KDE Connect's existing Run Commands plugin using Rebble PebbleKit 2.

## How it works

1. The Pebble app opens and requests its command list.
2. Android keeps using the previously selected reachable KDE Connect device where **Pebble watch** is enabled and Run Commands is available. If it becomes unavailable, Android chooses a deterministic alphabetical/device-ID fallback.
3. Android sends the configured command names to the watch.
4. The user selects a command on the Pebble.
5. Android invokes the selected command through KDE Connect's `RunCommandPlugin`.

The service refreshes the command list when KDE Connect devices, plugins, or Run Commands change. It also rechecks device reachability every 5 seconds because a computer entering sleep does not always produce a device-list or plugin callback. The service caches the last successfully sent state and only updates the watch when the reachable-device state or command list changes (or when the Pebble app opens), avoiding repeated Bluetooth messages during polling. It keeps the currently selected computer while it remains reachable and eligible; if that computer disappears, it chooses a deterministic fallback. When no eligible computer is reachable, Android sends `MSG_EMPTY` once so the watch clears its menu; commands are sent again when a computer becomes reachable. The bridge sends at most 100 commands, matching the watch's menu capacity. The watch ignores selections during an update and requests a fresh list if Pebble reports a dropped inbox message. The native **Pebble watch** plugin is an opt-in per-device toggle, disabled by default; it does not add a new KDE Connect network protocol.

## Requirements

**The bridge is compiled into KDE Connect Android. It is not a separately installable plugin APK.** The standard, unmodified KDE Connect Android app does not include this integration.

- KDE Connect Android source checkout.
- Rebble PebbleKit 2 client library, version 1.3.2.
- Pebble app UUID: `2345bf99-e926-4e16-941c-f785bc4e8522`.
- The modified Android app must use a package ID listed in the Pebble app's `package.json`.

## Integration

Copy the two Kotlin files into the KDE Connect Android source tree:

- [`PebbleRunCommandService.kt`](PebbleRunCommandService.kt) → `src/main/java/org/kde/kdeconnect/pebble/PebbleRunCommandService.kt`
- [`PebblePlugin.kt`](PebblePlugin.kt) → `src/main/java/org/kde/kdeconnect/plugins/pebble/PebblePlugin.kt`

### 1. Add the PebbleKit dependency

In `gradle/libs.versions.toml`, add the version:

```toml
pebblekit = "1.3.2"
```

In the same file's library definitions, add:

```toml
pebblekit = { module = "io.rebble.pebblekit2:client", version.ref = "pebblekit" }
```

In the app module's `build.gradle.kts`, add:

```kotlin
implementation(libs.pebblekit)
```

### 2. Add the plugin name and description

In `src/main/res/values/strings.xml`, add these entries inside `<resources>`:

```xml
<string name="pref_plugin_pebble">Pebble watch</string>
<string name="pref_plugin_pebble_desc">Run KDE Connect commands on this computer from a Pebble watch</string>
```

The `@LoadablePlugin` annotation is discovered by KDE Connect's existing KSP plugin index; no separate plugin registry entry is required.

### 3. Register the Android service

Inside the `<application>` element in `src/main/AndroidManifest.xml`, add:

```xml
<service
    android:name="org.kde.kdeconnect.pebble.PebbleRunCommandService"
    android:exported="true">
    <intent-filter>
        <action android:name="io.rebble.pebblekit2.RECEIVE_DATA_FROM_WATCH" />
    </intent-filter>
</service>
```

### 4. Build and install

From the KDE Connect Android source directory:

```bash
./gradlew assembleDebug
adb install -r build/outputs/apk/debug/kdeconnect-android-debug.apk
```

The tested integration built successfully with Android minimum SDK 24. The debug APK built in the development checkout contains both the Pebble bridge and the LAN reconnect change. See [the reconnect notes](reconnect/README.md) for behavior, test conditions, and remaining validation. The APK binary and exact reconnect source diff are not yet published in this repository. The APK output path above is relative to the KDE Connect Android project root. Other local build configuration changes may be needed depending on the checkout and build environment.

## Command configuration

Configure commands in KDE Connect's Android app under the Run Commands plugin for the paired computer.

Example Linux commands:

- Suspend: `systemctl suspend`
- Lock: `loginctl lock-session`
- Unlock: `loginctl unlock-session`

The watch displays configured command names. KDE Connect handles execution on the computer. Unlocking a locked desktop session does not bypass authentication.

## Verified behavior

The integration has been built and tested in a modified KDE Connect Android debug build. The per-device toggle was verified with a paired computer:

- With **Pebble watch** enabled, that computer's Run Commands appear on the watch.
- With **Pebble watch** disabled, that computer's commands disappear from the watch.
- Re-enabling the plugin makes the commands available again.

The watch interface itself is unchanged; the plugin adds per-device access control.

## Device selection

The implementation keeps using the previously selected computer while it remains reachable and eligible. If it is no longer eligible, it chooses a deterministic alphabetical/device-ID fallback. Enable **Pebble watch** in KDE Connect's plugin settings for the computer you want to control. If enabled on more than one computer, there is no watch-side device selector yet.

## Message protocol

| Key | Meaning |
|---|---|
| 10000 | Message type |
| 10001 | Command index |
| 10002 | Command name |

| Type | Meaning |
|---|---|
| 0 | Empty |
| 1 | Begin command list |
| 2 | Command entry |
| 3 | End command list |
| 4 | Execute selected command |
| 5 | Watch requests command-list refresh |

## Source

The Android integration source is included in this directory: [`PebbleRunCommandService.kt`](PebbleRunCommandService.kt) and [`PebblePlugin.kt`](PebblePlugin.kt).

## Latest build verification (2026-12-29)

The updated `PebbleRunCommandService.kt` was copied into the KDE Connect Android source checkout on a CachyOS ThinkPad T14s and built successfully with:

```bash
./gradlew assembleDebug
```

Gradle reported `BUILD SUCCESSFUL`. The resulting APK was found at:

```
build/outputs/apk/debug/kdeconnect-android-debug.apk
```

It was installed successfully on a Motorola Razr Plus 2025 using ADB:

```bash
adb install -r build/outputs/apk/debug/kdeconnect-android-debug.apk
```

ADB reported `Success`. This confirms compilation and installation; the sleep/wake command-menu behavior still needs an on-device Pebble test. The generated APK itself remains a local build artifact and is not attached to this repository.
