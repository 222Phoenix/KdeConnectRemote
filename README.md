# KdeConnectRemote

A Pebble watch app that provides wrist access to commands configured in KDE Connect Android's **Run Commands** plugin. Browse command names and execute the selected command on a paired computer.

## How it works

The Pebble app requests the available command list from an Android bridge. The bridge uses KDE Connect's existing Run Commands plugin to retrieve command names and execute the selected command. The watch sends a command index, not a shell command string.

A native **Pebble watch** plugin adds an explicit, per-computer opt-in in KDE Connect Android. The bridge only exposes commands from reachable computers where both **Pebble watch** and **Run Commands** are available and enabled.

## Requirements

- A computer running KDE Connect with Run Commands configured.
- An Android phone paired with that computer.
- A KDE Connect Android build that includes the Pebble bridge service and native Pebble watch plugin.
- A compatible Pebble watch paired with the phone. Developed and tested with Pebble Time 2 (emery).

**Important:** The Pebble bridge is integrated into the KDE Connect Android app; it is not a separately installable plugin APK. The standard, unmodified KDE Connect Android app does not include this integration. Build the modified KDE Connect Android source as described in [Android bridge integration](android-bridge/README.md).

## Using Tailscale (recommended for remote access)

Tailscale makes it possible for the phone and computer to communicate when they are not on the same local Wi-Fi network. It creates a private virtual network between your devices, so the phone can use mobile data while the computer remains connected to Wi-Fi, or the devices can be on entirely different networks.

As long as both devices are online, Tailscale is connected, and KDE Connect is configured to reach the paired computer over its Tailscale address, Pebble commands can continue to work remotely. Tailscale does not carry KDE Connect's local broadcast discovery; use the devices' Tailscale addresses for the connection when automatic local discovery is unavailable.

### Security considerations

The Pebble watch can trigger commands configured in KDE Connect Run Commands, potentially including commands that lock or unlock your computer. Treat the watch and its paired phone as remote controls for your computer. If someone gains access to the watch/phone and the computer, they may be able to invoke those commands while the connection is available.

When using the computer in a public or otherwise unsecured environment, disable the **Pebble watch** plugin for that computer or stop the KDE Connect service if you do not need remote commands. This prevents the watch bridge from reaching the computer while the relevant service or plugin is unavailable. Simply closing the KDE Connect window may not stop its background service.

## This App vs. the Android Widget

In my experience, this Pebble watch app works better than the standard KDE Connect Android Run Commands widget, particularly when managing computers that are not always online.

I've noticed that the Android widget can continue displaying commands even when the computer is asleep or powered off. This can be confusing because the commands appear available even though the computer cannot execute them.

The Pebble app handles this differently. The Android bridge checks computer availability every 5 seconds and automatically updates the watch:

- When a computer becomes unreachable, its commands disappear from the watch.
- When the computer becomes reachable again, its commands return automatically.
- The bridge only sends updates when the available command list changes, avoiding unnecessary Bluetooth traffic.
- It caps the list at the watch's 100-row capacity, ignores selections during updates, and requests a fresh list if Pebble reports a dropped message.

This makes the watch interface more reliable and gives a clearer indication of which computers are currently available for remote commands.

For me, this completely replaces the Android widget. I no longer need the widget because the Pebble watch provides a more convenient interface and a more accurate view of which computers are available.

## Installing

The quickest way to get started is to give ChatGPT the repository link below and ask it to build and install both components:

https://github.com/222Phoenix/KdeConnectRemote/

Use this prompt:

"Please set up and install KdeConnectRemote. Follow the repository instructions to build and install the modified KDE Connect Android APK on my phone, then build and install the KdeConnectRemote Pebble watch app on my watch. Check my development environment and available devices first. Handle as much of the setup, building, and installation as possible.

After installing the modified Android app, pair my phone and computer in KDE Connect, configure the desired commands in the Run Commands plugin, and enable the **Pebble watch** plugin for the computer I want to control. This plugin is a separate per-device toggle and is off by default. Verify that it is enabled before testing the watch app.

Walk me through anything that requires my input or manual action."

## Setup

1. Configure the desired commands in KDE Connect Android's **Run Commands** plugin for your computer.
2. Build and install the modified KDE Connect Android app using the [Android bridge integration guide](android-bridge/README.md).
3. Pair the phone and computer in KDE Connect and make sure the computer is reachable.
4. In the phone's KDE Connect device settings for that computer, enable **Pebble watch**. This toggle is off by default and is independent for each computer.
5. Install and open KdeConnectRemote on the Pebble while the phone and computer are reachable.

The watch displays the configured command names. Select a command to run it on the computer.

## Example Linux commands

- Suspend: `systemctl suspend`
- Lock: `loginctl lock-session`
- Unlock: `loginctl unlock-session` (does not bypass authentication)
- Mute: `pactl set-sink-mute @DEFAULT_SINK@ toggle`
- Play/Pause: `playerctl play-pause`

Use commands appropriate for your own system and test them first.

## Verified behavior

The native **Pebble watch** plugin and bridge have been built and tested together in a modified KDE Connect Android debug build.

The per-device toggle was verified on a paired computer:
- With **Pebble watch** enabled, that computer's Run Commands appear on the watch.
- With **Pebble watch** disabled, that computer's commands are no longer exposed.
- Re-enabling the plugin makes the commands available again.

The watch interface is intentionally unchanged; the plugin adds per-device access control rather than a different watch screen.

## Development

The watch project uses the Pebble SDK and targets `emery`. From the watch project directory:

```bash
pebble build
pebble install
```

For wireless installation, enable the Pebble developer connection and use the options shown by `pebble install --help` for your setup. The build produces a PBW in `build/`.

The Android integration uses Rebble PebbleKit 2 client library version 1.3.2. Its service and plugin source, manifest registration, dependency setup, build instructions, and protocol details are documented in [Android bridge integration](android-bridge/README.md). The modified Android debug build also includes a LAN automatic-reconnect change. Laptop sleep/wake recovery has now been confirmed in a user test; see the [reconnect notes](android-bridge/reconnect/README.md) for the test conditions and remaining validation.

## Troubleshooting

- **Empty command list:** Confirm that commands are configured in the Android KDE Connect app instance paired with the computer, the computer is reachable, and **Pebble watch** is enabled for that computer.
- **No response:** Check the Pebble-to-phone connection, KDE Connect pairing, and that the modified Android build is installed.
- **Commands differ between regular and debug apps:** Android treats different application IDs as separate app installations with separate data and pairing identities. Configure commands and pair the computer in the app instance that contains the bridge.
- **More than one computer has Pebble watch enabled:** The bridge keeps using the previously selected computer while it remains eligible, then chooses a deterministic alphabetical/device-ID fallback. There is not yet a device selector on the watch.

## Project status

The Pebble watch app, Android bridge service, native per-device plugin, and integration instructions are included in this repository. The modified KDE Connect Android debug APK built during development contains both the Pebble bridge and the reconnect change. The APK binary and exact reconnect source diff are not currently published here; build the Android app from its modified source checkout as described in the bridge documentation.
