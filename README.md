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

## Setup

1. Configure the desired commands in KDE Connect Android's **Run Commands** plugin for your computer.
2. Build and install the modified KDE Connect Android app using the [Android bridge integration guide](android-bridge/README.md).
3. Pair the phone and computer in KDE Connect and make sure the computer is reachable.
4. In the phone's KDE Connect device settings for that computer, enable **Pebble watch**. This toggle is off by default and is independent for each computer.
5. Install and open KdeConnectRemote on the Pebble while the phone and computer are reachable.

The watch displays the configured command names. Select a command to run it on the computer.

## Tailscale and local KDE Connect networking

Tailscale can remain connected on the Android phone with **Exit node: None**. This keeps the phone on the Tailscale VPN for private access to other Tailscale devices, while ordinary internet traffic uses the phone's normal network connection.

In testing, selecting the GL-MT6000 home router as the phone's Tailscale exit node caused KDE Connect commands to disappear after a delay. With the exit node set to **None**, the commands remained available. Disconnecting Tailscale on the phone also restored KDE Connect, but is not necessary when using **None**.

For this setup, leave the phone's Tailscale exit node set to **None** when using KDE Connect/Pebble commands. The ThinkPad can remain connected to Tailscale. An exit node is only needed when you specifically want the phone's internet traffic routed through that exit node (for example, to use your home internet connection while away).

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

The Android integration uses Rebble PebbleKit 2 client library version 1.3.2. Its service and plugin source, manifest registration, dependency setup, build instructions, and protocol details are documented in [Android bridge integration](android-bridge/README.md).

## Troubleshooting

- **Empty command list:** Confirm that commands are configured in the Android KDE Connect app instance paired with the computer, the computer is reachable, and **Pebble watch** is enabled for that computer.
- **Commands disappear while using Tailscale on Android:** Set the phone's Tailscale **Exit node** to **None**. Tailscale can stay connected; the exit node is not required for private Tailscale device-to-device access.
- **No response:** Check the Pebble-to-phone connection, KDE Connect pairing, and that the modified Android build is installed.
- **Commands differ between regular and debug apps:** Android treats different application IDs as separate app installations with separate data and pairing identities. Configure commands and pair the computer in the app instance that contains the bridge.
- **More than one computer has Pebble watch enabled:** The current bridge selects the first reachable matching computer. There is not yet a device selector on the watch.

## Project status

The Pebble watch app, Android bridge service, native per-device plugin, and integration instructions are included in this repository. The Android source integration must be built into KDE Connect Android; this repository does not provide a standalone Android plugin APK.
