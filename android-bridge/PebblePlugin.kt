/*
 * SPDX-FileCopyrightText: 2026 KdeConnectRemote contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.pebble

import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory.LoadablePlugin
import org.kde.kdeconnect_tp.R

/**
 * Per-device opt-in for exposing a computer's Run Commands to a Pebble watch.
 * PebbleKit binds PebbleRunCommandService when the watch app is opened; this
 * plugin controls which KDE Connect devices the bridge considers eligible.
 */
@LoadablePlugin
class PebblePlugin : Plugin() {

    override val displayName: String
        get() = context.getString(R.string.pref_plugin_pebble)

    override val description: String
        get() = context.getString(R.string.pref_plugin_pebble_desc)

    override val isEnabledByDefault: Boolean = false

    // This plugin does not consume KDE Connect packets.
    override val supportedPacketTypes: Array<String> = emptyArray()

    // Match peers that can receive the existing Run Commands request packet.
    // RunCommandPlugin already advertises this capability as well.
    override val outgoingPacketTypes: Array<String> =
        arrayOf("kdeconnect.runcommand.request")
}
