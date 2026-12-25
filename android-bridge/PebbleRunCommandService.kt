package org.kde.kdeconnect.pebble

import android.util.Log
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.DataLogSession
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.plugins.runcommand.RunCommandPlugin
import org.kde.kdeconnect.plugins.pebble.PebblePlugin
import java.util.UUID

class PebbleRunCommandService : BasePebbleListenerService() {

    private val serviceScope = MainScope()
    private lateinit var pebbleSender: DefaultPebbleSender

    override val coroutineScope: CoroutineScope
        get() = serviceScope

    private val kdeConnect by lazy { KdeConnect.getInstance() }

    private val deviceListeners = mutableMapOf<String, Device.PluginsChangedListener>()
    private val commandCallbacks =
        mutableMapOf<String, Pair<RunCommandPlugin, RunCommandPlugin.CommandsChangedCallback>>()

    private val deviceListCallback = KdeConnect.DeviceListChangedCallback {
        serviceScope.launch { refreshDevices() }
    }

    override fun onCreate() {
        super.onCreate()
        pebbleSender = DefaultPebbleSender(applicationContext)
        kdeConnect.addDeviceListChangedCallback(TAG, deviceListCallback)
        refreshDevices()
    }

    private fun refreshDevices() {
        val currentDevices = kdeConnect.devices.values.toList()

        deviceListeners.keys.toList().forEach { id ->
            if (currentDevices.none { it.deviceId == id }) {
                deviceListeners.remove(id)?.let { listener ->
                    kdeConnect.devices[id]?.removePluginsChangedListener(listener)
                }
                commandCallbacks.remove(id)?.let { (plugin, callback) ->
                    plugin.removeCommandsUpdatedCallback(callback)
                }
            }
        }

        currentDevices.forEach { device ->
            if (!deviceListeners.containsKey(device.deviceId)) {
                val listener = Device.PluginsChangedListener {
                    serviceScope.launch { refreshDevice(device) }
                }
                deviceListeners[device.deviceId] = listener
                device.addPluginsChangedListener(listener)
            }
            refreshDevice(device)
        }
    }

    private fun refreshDevice(device: Device) {
        val id = device.deviceId
        val plugin = if (device.isReachable && device.getPlugin<PebblePlugin>() != null) {
            device.getPlugin<RunCommandPlugin>()
        } else null
        val old = commandCallbacks[id]

        if (old?.first !== plugin) {
            old?.first?.removeCommandsUpdatedCallback(old.second)
            commandCallbacks.remove(id)

            if (plugin != null) {
                val callback = RunCommandPlugin.CommandsChangedCallback {
                    serviceScope.launch {
                        refreshDevice(device)
                        syncCommands()
                    }
                }
                plugin.addCommandsUpdatedCallback(callback)
                commandCallbacks[id] = plugin to callback
            }
        }

        if (plugin != null) {
            Log.d(TAG, "Device ${device.name}: ${plugin.commandList.size} Run Commands")
        }

        serviceScope.launch { syncCommands() }
    }

    private suspend fun syncCommands() {
        val devices = kdeConnect.devices.values
            .filter {
                it.isReachable &&
                    it.getPlugin<PebblePlugin>() != null &&
                    it.getPlugin<RunCommandPlugin>() != null
            }

        val device = devices.firstOrNull()
        val plugin = device?.getPlugin<RunCommandPlugin>()

        if (device == null || plugin == null) {
            sendMessage(
                10000 to PebbleDictionaryItem.Int32(MSG_EMPTY),
            )
            return
        }

        val commands = plugin.commandList
        sendMessage(
            10000 to PebbleDictionaryItem.Int32(MSG_BEGIN),
        )

        commands.forEachIndexed { index, command ->
            sendMessage(
                10000 to PebbleDictionaryItem.Int32(MSG_COMMAND),
                10001 to PebbleDictionaryItem.Int32(index),
                10002 to PebbleDictionaryItem.Text(command.name.take(40)),
            )
        }

        sendMessage(
            10000 to PebbleDictionaryItem.Int32(MSG_END),
        )

        Log.d(TAG, "Sent ${commands.size} commands from ${device.name}")
    }

    private suspend fun sendMessage(vararg entries: Pair<Int, PebbleDictionaryItem>) {
        val dictionary = entries.associate { (key, value) -> key.toUInt() to value }
        try {
            pebbleSender.sendDataToPebble(WATCH_APP_UUID, dictionary)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to send Pebble message", e)
        }
    }

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != WATCH_APP_UUID) return ReceiveResult.Ack

        val messageType = (data[10000u] as? PebbleDictionaryItem.Int32)?.value

        if (messageType == MSG_SELECT) {
            val index = (data[10001u] as? PebbleDictionaryItem.Int32)?.value

            if (index == null || index < 0) {
                Log.w(TAG, "Invalid command selection: $index")
                return ReceiveResult.Ack
            }

            val device = kdeConnect.devices.values
                .firstOrNull {
                    it.isReachable &&
                        it.getPlugin<PebblePlugin>() != null &&
                        it.getPlugin<RunCommandPlugin>() != null
                }

            val plugin = device?.getPlugin<RunCommandPlugin>()
            val command = plugin?.commandList?.getOrNull(index)

            if (command != null) {
                Log.i(TAG, "Running Pebble-selected command: ${command.name}")
                plugin.runCommand(command.key)
            } else {
                Log.w(TAG, "Command index $index is no longer available")
                serviceScope.launch { syncCommands() }
            }
        } else {
            Log.d(TAG, "Pebble message received: $data")
        }

        return ReceiveResult.Ack
    }

    override suspend fun onDataLogReceived(
        watchappUUID: UUID,
        session: DataLogSession,
        data: ByteArray,
        itemsLeft: Long,
        watch: WatchIdentifier,
    ): ReceiveResult = ReceiveResult.Ack

    override suspend fun onDataLogSessionFinished(
        watchappUUID: UUID,
        session: DataLogSession,
        watch: WatchIdentifier,
    ): ReceiveResult = ReceiveResult.Ack

    override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID != WATCH_APP_UUID) return
        Log.d(TAG, "Pebble app opened")
        serviceScope.launch {
            try {
                pebbleSender.startAppOnTheWatch(WATCH_APP_UUID)
                refreshDevices()
                syncCommands()
            } catch (e: Exception) {
                Log.e(TAG, "Unable to open Pebble app", e)
            }
        }
    }

    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == WATCH_APP_UUID) {
            Log.d(TAG, "Pebble app closed")
        }
    }

    override fun onDestroy() {
        kdeConnect.removeDeviceListChangedCallback(TAG)

        deviceListeners.forEach { (id, listener) ->
            kdeConnect.devices[id]?.removePluginsChangedListener(listener)
        }

        commandCallbacks.values.forEach { (plugin, callback) ->
            plugin.removeCommandsUpdatedCallback(callback)
        }

        commandCallbacks.clear()
        deviceListeners.clear()

        if (::pebbleSender.isInitialized) pebbleSender.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PebbleRunCommand"

        const val MSG_EMPTY = 0
        const val MSG_BEGIN = 1
        const val MSG_COMMAND = 2
        const val MSG_END = 3
        const val MSG_SELECT = 4

        val WATCH_APP_UUID: UUID =
            UUID.fromString("2345bf99-e926-4e16-941c-f785bc4e8522")
    }
}
