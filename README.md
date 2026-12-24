# KdeConnectRemote

A simple Pebble watch app equivalent to the KDE Connect Android Run Commands widget. Browse and execute commands configured in KDE Connect from your wrist.

## How it works

The Pebble app displays command names and sends the selected command index to a custom Android KDE Connect bridge. The bridge resolves the selection and asks KDE Connect to run the configured command on the paired computer. The watch does not receive raw command strings.

## Requirements

- A computer running KDE Connect with Run Commands enabled.
- An Android phone paired with the computer, running the modified KDE Connect Android app with the Pebble bridge.
- A compatible Pebble watch paired with the phone. Developed and tested on Pebble Time 2 (emery).

## Setup

1. Pair your computer and phone in KDE Connect and enable Run Commands.
2. Install the modified Android app containing the Pebble bridge. The official app alone does not include it. A debug build has a separate package and pairing identity; pair it separately if using both versions.
3. Configure commands in the Android KDE Connect app for the paired computer.
4. Install the Pebble app and open it while the phone and computer are reachable. Select a command from the menu.

Example commands (Linux):
- Suspend: `systemctl suspend`
- Lock: `loginctl lock-session`
- Unlock: `loginctl unlock-session` (does not bypass authentication)
- Mute: `pactl set-sink-mute @DEFAULT_SINK@ toggle`
- Play/Pause: `playerctl play-pause`

Use commands appropriate for your own system and test them first.

## Development

The watch project uses the Pebble SDK and targets `emery`. From the project directory:

```bash
pebble build
pebble install
```

For wireless installation, enable the Pebble developer connection and use the options shown by `pebble install --help` for your setup. The build produces a PBW in `build/`.

The Android bridge is a separate modification to KDE Connect Android. It registers `PebbleRunCommandService` for `io.rebble.pebblekit2.RECEIVE_DATA_FROM_WATCH`. It sends command names to the watch and invokes the selected command through the Run Commands plugin. The AppMessage keys are 10000 (type), 10001 (index), and 10002 (name). Build the modified Android project with `./gradlew assembleDebug` and install the resulting APK. The bridge source is not included in this repository yet.

## Troubleshooting

- Empty menu: verify commands are configured in the Android app instance paired with the computer, and that the computer is reachable.
- No response: check the watch-to-phone connection, the modified Android build, and the KDE Connect pairing.
- Commands differ between regular and debug apps: each has separate app data and pairing identity.

## Status

The watch app and Android bridge have been tested together. This repository is being assembled; the watch source and modified Android bridge still need to be uploaded before others can build the complete integration.
