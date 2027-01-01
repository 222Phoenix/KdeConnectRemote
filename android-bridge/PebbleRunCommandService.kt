package org.kde.kdeconnect.pebble

import android.util.Log
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.DataLogSession
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.TransmissionResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.plugins.runcommand.RunCommandPlugin
import org.kde.kdeconnect.plugins.pebble.PebblePlugin
import java.util.UUID

class PebbleRunCommandService : BasePebbleListenerService() {

    private val serviceScope = MainScope()
    private lateinit var pebbleSender: DefaultPebbleSender
    private val syncMutex = Mutex()
    private var lastSentSnapshot: String? = null
    private var lastSentDeviceId: String? = null
    private var lastSentCommandKeys: List<String> = emptyList()
    private val activeWatches = mutableSetOf<WatchIdentifier>()

    override val coroutineScope: CoroutineScope
        get() = serviceScope

    private val kdeConnect by lazy { KdeConnect.getInstance() }

    private val deviceListeners =
        mutableMapOf<String, Pair<Device, Device.PluginsChangedListener>>()
    private val commandCallbacks =
        mutableMapOf<String, Pair<RunCommandPlugin, RunCommandPlugin.CommandsChangedCallback>>()

    private val deviceListCallback = KdeConnect.DeviceListChangedCallback {
        serviceScope.launch {
            try {
                refreshDevices()
            } catch (e: Exception) {
                Log.e(TAG, "Device-list refresh failed", e)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service created")
        pebbleSender = DefaultPebbleSender(applicationContext)
        kdeConnect.addDeviceListChangedCallback(TAG, deviceListCallback)
        Log.d(TAG, "Registered KDE Connect device-list callback")
        refreshDevices()

        // KDE Connect reachability can change without a device-list or plugin callback.
        // Poll it so stale commands are cleared from the watch after a computer sleeps,
        // and restored automatically when that computer becomes reachable again.
        serviceScope.launch {
            while (isActive) {
                kotlinx.coroutines.delay(5_000)
                try {
                    syncCommands()
                } catch (e: Exception) {
                    Log.e(TAG, "Periodic command sync failed", e)
                }
            }
        }
    }

    private fun refreshDevices() {
        Log.d(TAG, "refreshDevices() started")
        val currentDevices = kdeConnect.devices.values.toList()
        Log.d(TAG, "KDE Connect currently reports ${currentDevices.size} device(s)")

        deviceListeners.toMap().forEach { (id, registered) ->
            val currentDevice = currentDevices.firstOrNull { it.deviceId == id }
            if (currentDevice !== registered.first) {
                deviceListeners.remove(id)?.let { (oldDevice, listener) ->
                    oldDevice.removePluginsChangedListener(listener)
                }
                commandCallbacks.remove(id)?.let { (plugin, callback) ->
                    plugin.removeCommandsUpdatedCallback(callback)
                }
            }
        }

        currentDevices.forEach { device ->
            Log.d(TAG, "Checking device ${device.name}: reachable=${device.isReachable}, PebblePlugin=${device.getPlugin<PebblePlugin>() != null}, RunCommandPlugin=${device.getPlugin<RunCommandPlugin>() != null}")
            if (!deviceListeners.containsKey(device.deviceId)) {
                val listener = Device.PluginsChangedListener {
                    serviceScope.launch {
                        try {
                            refreshDevice(device)
                        } catch (e: Exception) {
                            Log.e(TAG, "Plugin refresh failed for ${device.name}", e)
                        }
                    }
                }
                deviceListeners[device.deviceId] = device to listener
                device.addPluginsChangedListener(listener)
            }
            refreshDevice(device)
        }
        Log.d(TAG, "refreshDevices() finished")
    }

    private fun refreshDevice(device: Device) {
        val id = device.deviceId
        if (kdeConnect.devices[id] !== device) {
            Log.d(TAG, "Ignoring refresh from a replaced or removed device: ${device.name}")
            return
        }
        Log.d(TAG, "refreshDevice(${device.name}) started: reachable=${device.isReachable}")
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
                        try {
                            refreshDevice(device)
                            syncCommands()
                        } catch (e: Exception) {
                            Log.e(TAG, "Command-list refresh failed for ${device.name}", e)
                        }
                    }
                }
                plugin.addCommandsUpdatedCallback(callback)
                commandCallbacks[id] = plugin to callback
            }
        }

        if (plugin != null) {
            Log.d(TAG, "Device ${device.name}: ${plugin.commandList.size} Run Commands")
        } else {
            Log.d(TAG, "Device ${device.name}: no eligible Run Command plugin")
        }

        serviceScope.launch {
            try {
                Log.d(TAG, "refreshDevice() requesting command sync")
                syncCommands()
            } catch (e: Exception) {
                Log.e(TAG, "Command sync failed after refreshing ${device.name}", e)
            }
        }
        Log.d(TAG, "refreshDevice(${device.name}) finished")
    }

    private suspend fun syncCommands(force: Boolean = false) = syncMutex.withLock {
        Log.d(TAG, "syncCommands() started")
        val devices = kdeConnect.devices.values
            .filter {
                it.isReachable &&
                    it.getPlugin<PebblePlugin>() != null &&
                    it.getPlugin<RunCommandPlugin>() != null
            }

        Log.d(TAG, "syncCommands(): ${devices.size} eligible device(s)")
        // Keep using the currently selected computer while it remains eligible.
        // If it disappears, choose a deterministic fallback rather than relying
        // on map iteration order.
        val device = devices.firstOrNull { it.deviceId == lastSentDeviceId }
            ?: devices.sortedWith(compareBy<Device> { it.name.lowercase() }.thenBy { it.deviceId }).firstOrNull()
        val plugin = device?.getPlugin<RunCommandPlugin>()

        if (device == null || plugin == null) {
            if (!force && lastSentSnapshot == EMPTY_SNAPSHOT) {
                Log.d(TAG, "syncCommands(): empty state unchanged; skipping watch update")
                return@withLock
            }
            Log.d(TAG, "syncCommands(): no eligible device; sending MSG_EMPTY")
            val watches = activeWatchSnapshot()
            if (watches.isNotEmpty() &&
                sendMessage(watches, 10000 to PebbleDictionaryItem.Int32(MSG_EMPTY))
            ) {
                lastSentSnapshot = EMPTY_SNAPSHOT
                lastSentDeviceId = null
                lastSentCommandKeys = emptyList()
            }
            Log.d(TAG, "syncCommands() finished with empty device list")
            return@withLock
        }

        val availableCommands = plugin.commandList.toList()
        if (availableCommands.size > MAX_COMMANDS) {
            Log.w(TAG, "Device ${device.name} has ${availableCommands.size} commands; sending the first $MAX_COMMANDS")
        }
        val commands = availableCommands.take(MAX_COMMANDS)
        val snapshot = device.deviceId + "|" + commands.joinToString("\u001F") {
            "${it.key}\u001E${it.name}"
        }
        if (!force && snapshot == lastSentSnapshot) {
            Log.d(TAG, "syncCommands(): command list unchanged; skipping watch update")
            return@withLock
        }

        Log.d(TAG, "syncCommands(): using ${device.name}, ${commands.size} command(s)")
        val watches = activeWatchSnapshot()
        if (watches.isEmpty()) {
            Log.d(TAG, "syncCommands(): no Pebble app currently open; deferring update")
            return@withLock
        }

        var sent = sendMessage(watches, 10000 to PebbleDictionaryItem.Int32(MSG_BEGIN))

        commands.forEachIndexed { index, command ->
            if (sent) {
                sent = sendMessage(
                    watches,
                    10000 to PebbleDictionaryItem.Int32(MSG_COMMAND),
                    10001 to PebbleDictionaryItem.Int32(index),
                    10002 to PebbleDictionaryItem.Text(command.name.take(40)),
                )
            }
        }

        if (sent) {
            sent = sendMessage(watches, 10000 to PebbleDictionaryItem.Int32(MSG_END))
        }

        if (sent) {
            lastSentSnapshot = snapshot
            lastSentDeviceId = device.deviceId
            lastSentCommandKeys = commands.map { it.key }
            Log.d(TAG, "Sent ${commands.size} commands from ${device.name}")
        } else {
            // A failed multi-message transfer may still have reached some
            // watches. Invalidate the selection map so no partially updated
            // menu can accidentally execute a command at the wrong index.
            lastSentSnapshot = null
            lastSentDeviceId = null
            lastSentCommandKeys = emptyList()
            Log.w(TAG, "Command sync incomplete; selection disabled until a complete retry")
        }
        Log.d(TAG, "syncCommands() finished")
    }

    private fun activeWatchSnapshot(): Set<WatchIdentifier> =
        synchronized(activeWatches) { activeWatches.toSet() }

    private suspend fun sendMessage(
        expectedWatches: Set<WatchIdentifier>,
        vararg entries: Pair<Int, PebbleDictionaryItem>,
    ): Boolean {
        if (expectedWatches.isEmpty()) {
            Log.d(TAG, "Skipping Pebble send because no watch app is open")
            return false
        }
        val dictionary = entries.associate { (key, value) -> key.toUInt() to value }
        val messageType = (dictionary[10000u] as? PebbleDictionaryItem.Int32)?.value
        try {
            Log.d(TAG, "Sending Pebble message type=$messageType")
            val result = pebbleSender.sendDataToPebble(WATCH_APP_UUID, dictionary)
            Log.d(TAG, "Pebble message type=$messageType transmission result=$result")
            // PebbleKit returns a result per watch. Only watches that have
            // reported this app as open are required to accept this message.
            if (expectedWatches.all { result?.get(it) == TransmissionResult.Success }) {
                return true
            }
            Log.w(TAG, "Pebble message type=$messageType was not delivered to every active watch; expected=$expectedWatches result=$result")
            return false
        } catch (e: Exception) {
            Log.e(TAG, "Unable to send Pebble message type=$messageType", e)
            return false
        }
    }

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != WATCH_APP_UUID) return ReceiveResult.Ack

        val messageType = (data[10000u] as? PebbleDictionaryItem.Int32)?.value

        if (messageType == MSG_REFRESH) {
            if (watch in activeWatchSnapshot()) {
                Log.i(TAG, "Pebble requested a command-list refresh")
                serviceScope.launch { syncCommands(force = true) }
            } else {
                Log.w(TAG, "Ignoring refresh request from a watch that has not opened this app")
            }
        } else if (messageType == MSG_SELECT) {
            if (watch !in activeWatchSnapshot()) {
                Log.w(TAG, "Ignoring command selection from a watch that has not opened this app")
                return ReceiveResult.Ack
            }
            val index = (data[10001u] as? PebbleDictionaryItem.Int32)?.value

            if (index == null || index < 0) {
                Log.w(TAG, "Invalid command selection: $index")
                return ReceiveResult.Ack
            }

            val deviceId = lastSentDeviceId
            val commandKey = lastSentCommandKeys.getOrNull(index)
            val device = deviceId?.let { kdeConnect.devices[it] }
            val plugin = device?.takeIf {
                it.isReachable && it.getPlugin<PebblePlugin>() != null
            }?.getPlugin<RunCommandPlugin>()
            val command = commandKey?.let { key ->
                plugin?.commandList?.firstOrNull { it.key == key }
            }

            if (command != null && plugin != null) {
                try {
                    Log.i(TAG, "Running Pebble-selected command: ${command.name}")
                    plugin.runCommand(command.key)
                } catch (e: Exception) {
                    Log.e(TAG, "Unable to run Pebble-selected command: ${command.name}", e)
                }
            } else {
                Log.w(TAG, "Command index $index is stale or its device is unavailable")
                serviceScope.launch { syncCommands(force = true) }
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
        synchronized(activeWatches) { activeWatches.add(watch) }
        Log.d(TAG, "Pebble app opened on $watch; launching startup coroutine")
        serviceScope.launch {
            Log.d(TAG, "Startup coroutine entered")
            try {
                // The watch has already opened this app before invoking this callback.
                // Do not issue another start command; just refresh and send its data.
                Log.d(TAG, "Calling refreshDevices() from app-open handler")
                refreshDevices()
                Log.d(TAG, "Calling syncCommands() from app-open handler")
                syncCommands(force = true)
                Log.d(TAG, "App-open startup sequence completed")
            } catch (e: Exception) {
                Log.e(TAG, "App-open startup sequence failed", e)
            }
        }
    }

    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == WATCH_APP_UUID) {
            synchronized(activeWatches) { activeWatches.remove(watch) }
            Log.d(TAG, "Pebble app closed on $watch")
        }
    }

    override fun onDestroy() {
        kdeConnect.removeDeviceListChangedCallback(TAG)

        deviceListeners.values.forEach { (device, listener) ->
            device.removePluginsChangedListener(listener)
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
        private const val EMPTY_SNAPSHOT = "<empty>"
        private const val MAX_COMMANDS = 100

        const val MSG_EMPTY = 0
        const val MSG_BEGIN = 1
        const val MSG_COMMAND = 2
        const val MSG_END = 3
        const val MSG_SELECT = 4
        const val MSG_REFRESH = 5

        val WATCH_APP_UUID: UUID =
            UUID.fromString("2345bf99-e926-4e16-941c-f785bc4e8522")
    }
}
