package com.notwearable.app.phone

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Sends settings straight from the watch to the earbuds. The link lasts well under a second: earbuds
 * that another device held on to for long left the iPhone they were playing from. Between settings the
 * watch neither scans nor stays connected, so this costs no battery while nothing is tapped.
 */
@SuppressLint("MissingPermission")
internal object BudsDirect {
    enum class Result(val code: String, val say: String) {
        SENT("sent", "Sent"),
        /** A newer tap on the same setting took its place. */
        REPLACED("replaced", "Sent"),
        NOT_FOUND("notFound", "Buds not found. Take them out of the case."),
        UNCLEAR("unclear", "Another pair like yours is near. Move away from it."),
        NO_LINK("noLink", "Buds didn’t answer. Try again."),
        REFUSED("refused", "Buds refused this setting"),
        BLUETOOTH("bluetooth", "Bluetooth is off")
    }

    private const val TAG = "BudsDirect"
    private val SERVICE = UUID.fromString("a7a473e9-19c6-491b-aea6-7ea92b8f043a")
    private val WRITE = UUID.fromString("a7a48311-19c6-491b-aea6-7ea92b8f043a")
    private const val SAMSUNG = 0x0075
    private const val SCAN_MS = 8_000L
    private const val SECOND_SCAN_MS = 4_000L
    private const val CONNECT_MS = 4_000L
    private const val REMEMBERED_CONNECT_MS = 2_500L
    private const val WRITE_MS = 1_500L
    /** No link is kept longer than this, however many settings wait. */
    private const val LINK_MS = 4_000L
    /** The address an earbud uses changes every few minutes. Until then no scan is needed. */
    private const val REMEMBER_MS = 4 * 60_000L
    /** Android gives no results after five scans in half a minute. */
    private const val SCANS = 4
    private const val SCAN_WINDOW_MS = 31_000L
    private const val RING_MS = 12_000L

    private class Task(val pair: String, val color: Int?, val slot: String, val frames: List<ByteArray>) {
        val done = CompletableDeferred<Result>()
    }

    private class Remembered(val pair: String, val device: BluetoothDevice, val tag: String, val at: Long)

    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("buds_direct", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val waiting = mutableListOf<Task>()
    private var working = false
    private var remembered: Remembered? = null
    private val scans = ArrayDeque<Long>()
    private val addresses = LinkedHashSet<String>()
    private var ringing: Job? = null

    fun init(context: Context) {
        app = context.applicationContext
    }

    /** Every Bluetooth server on the watch hears of every link. These aren't the iPhone. */
    fun isBuds(address: String): Boolean = synchronized(addresses) { address in addresses }

    /** Another pair was chosen, or none: what was learned about the old one is of no use. */
    fun forget(keeping: String? = null) {
        val old = prefs.all.keys.filter { it != keeping }
        if (old.isNotEmpty()) prefs.edit().apply { old.forEach(::remove) }.apply()
    }

    /** [slot] is the setting it changes: only the last of several quick taps on it is sent. */
    suspend fun send(pair: String, color: Int?, slot: String, frames: List<String>): Result {
        val task = Task(pair, color, slot, frames.map { BudsFrames.bytes(it) ?: return Result.REFUSED })
        if (task.frames.isEmpty() || task.frames.any { BudsFrames.kind(it) == null }) return Result.REFUSED
        synchronized(waiting) {
            waiting.filter { it.pair == pair && it.slot == slot }.forEach {
                waiting -= it
                it.done.complete(Result.REPLACED)
            }
            waiting += task
            if (!working) {
                working = true
                scope.launch { work() }
            }
        }
        return task.done.await()
    }

    private suspend fun work() {
        val lock = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NotWearable:Buds").apply { setReferenceCounted(false) }
        try {
            while (true) {
                val next = synchronized(waiting) {
                    waiting.firstOrNull().also { if (it == null) working = false }
                } ?: return
                lock.acquire(40_000)
                runCatching { deliver(next.pair, next.color) }.onFailure {
                    Log.w(TAG, "Couldn't send to the Buds", it)
                    fail(next.pair, Result.NO_LINK)
                }
            }
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private suspend fun deliver(pair: String, color: Int?) {
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        if (adapter?.isEnabled != true) return fail(pair, Result.BLUETOOTH)
        var avoid: String? = null
        var scanned = 0
        while (true) {
            val known = remembered?.takeIf { it.pair == pair && SystemClock.elapsedRealtime() - it.at < REMEMBER_MS }
            remembered = null
            val device: BluetoothDevice
            val tag: String
            if (known != null) {
                device = known.device
                tag = known.tag
            } else {
                if (scanned == 2) return fail(pair, Result.NO_LINK)
                val found = find(pair, color, avoid, if (scanned++ == 0) SCAN_MS else SECOND_SCAN_MS)
                device = found.first ?: return fail(pair, found.second)
                tag = found.third
            }
            val link = Link(device)
            try {
                if (link.open(if (known != null) REMEMBERED_CONNECT_MS else CONNECT_MS)) {
                    val start = SystemClock.elapsedRealtime()
                    var works = true
                    while (works && SystemClock.elapsedRealtime() - start < LINK_MS) {
                        val task = take(pair) ?: break
                        works = task.frames.all { link.write(it) }
                        when {
                            works -> {
                                prefs.edit().putString(pair, tag).apply()
                                remembered = Remembered(pair, device, tag, SystemClock.elapsedRealtime())
                                watchRinging(task)
                                task.done.complete(Result.SENT)
                            }
                            link.refused -> {
                                works = true
                                task.done.complete(Result.REFUSED)
                            }
                            else -> putBack(task)
                        }
                    }
                    if (works) return
                } else if (link.lacksSettings) {
                    return fail(pair, Result.REFUSED)
                }
            } finally {
                link.close()
            }
            remembered = null
            avoid = device.address
        }
    }

    private fun take(pair: String): Task? = synchronized(waiting) {
        waiting.firstOrNull { it.pair == pair }?.also { waiting -= it }
    }

    private fun putBack(task: Task) = synchronized(waiting) {
        if (waiting.any { it.pair == task.pair && it.slot == task.slot }) task.done.complete(Result.REPLACED)
        else waiting.add(0, task)
    }

    private fun fail(pair: String, result: Result) {
        Log.i(TAG, "Not sent: ${result.code}")
        synchronized(waiting) { waiting.filter { it.pair == pair }.also { waiting.removeAll(it) } }
            .forEach { it.done.complete(result) }
    }

    /** The loud sound must end, also if the iPhone that started it goes away. */
    private fun watchRinging(task: Task) {
        val kinds = task.frames.map(BudsFrames::kind)
        if (BudsFrames.STOP_RINGING in kinds) ringing?.cancel()
        if (BudsFrames.RING !in kinds) return
        ringing?.cancel()
        ringing = scope.launch {
            delay(RING_MS)
            repeat(5) {
                // On its own, or stopping would cancel what is sending the stop
                val stopped = scope.launch {
                    send(task.pair, task.color, task.slot, listOf(BudsFrames.hex(BudsFrames.build(BudsFrames.STOP_RINGING))))
                }
                stopped.join()
                delay(3_000)
            }
        }
    }

    // --- Finding them ----------------------------------------------------------------------------

    private suspend fun find(
        pair: String, color: Int?, avoid: String?, limit: Long
    ): Triple<BluetoothDevice?, Result, String> {
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        val scanner = adapter?.bluetoothLeScanner ?: return Triple(null, Result.BLUETOOTH, "")
        while (scans.size >= SCANS) {
            val wait = scans.first() + SCAN_WINDOW_MS - SystemClock.elapsedRealtime()
            if (wait > 0) delay(wait)
            scans.removeFirst()
        }
        scans.addLast(SystemClock.elapsedRealtime())

        val matcher = BudsMatcher(
            pair, color, prefs.getString(pair, null),
            adapter.bondedDevices.orEmpty().mapNotNull { BudsMatcher.tagOf(it.address) }.toSet()
        )
        val devices = mutableMapOf<String, BluetoothDevice>()
        val failed = CompletableDeferred<Unit>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val record = result.scanRecord ?: return
                synchronized(matcher) {
                    devices[result.device.address] = result.device
                    matcher.hear(
                        result.device.address, result.rssi, record.bytes,
                        record.getServiceData(ParcelUuid(SERVICE)).takeIf { result.isConnectable },
                        SystemClock.elapsedRealtime()
                    )
                }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "Scan failed: $errorCode")
                failed.complete(Unit)
            }
        }
        // Filtered by the Bluetooth chip, so the watch sleeps on and it works with the screen off
        scanner.startScan(
            listOf(
                ScanFilter.Builder().setServiceData(ParcelUuid(SERVICE), byteArrayOf(), byteArrayOf()).build(),
                ScanFilter.Builder().setManufacturerData(SAMSUNG, byteArrayOf(0x42, 0x09)).build()
            ),
            // The entry that takes settings is an extended broadcast
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setLegacy(false)
                .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED).build(),
            callback
        )
        try {
            val end = SystemClock.elapsedRealtime() + limit
            while (SystemClock.elapsedRealtime() < end && !failed.isCompleted) {
                delay(60)
                val found = synchronized(matcher) {
                    matcher.pick(SystemClock.elapsedRealtime(), avoid)?.let { devices[it.address] to it.tag }
                }
                if (found != null) return Triple(found.first, Result.SENT, found.second)
            }
            val unclear = synchronized(matcher) { matcher.isUnclear }
            return Triple(null, if (unclear) Result.UNCLEAR else Result.NOT_FOUND, "")
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
    }

    // --- The link --------------------------------------------------------------------------------

    private class Link(private val device: BluetoothDevice) : BluetoothGattCallback() {
        private val ready = CompletableDeferred<Boolean>()
        private val closed = CompletableDeferred<Unit>()
        @Volatile private var written: CompletableDeferred<Boolean>? = null
        private var gatt: BluetoothGatt? = null
        private var target: BluetoothGattCharacteristic? = null
        @Volatile var lacksSettings = false
            private set
        @Volatile var refused = false
            private set

        suspend fun open(limit: Long): Boolean {
            synchronized(addresses) {
                addresses -= device.address
                addresses += device.address
                if (addresses.size > 12) addresses -= addresses.first()
            }
            gatt = device.connectGatt(app, false, this, BluetoothDevice.TRANSPORT_LE) ?: return false
            return withTimeoutOrNull(limit) { ready.await() } == true
        }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                // Without this, looking up the services alone takes seconds
                gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                if (!gatt.discoverServices()) ready.complete(false)
            } else {
                ready.complete(false)
                written?.complete(false)
                closed.complete(Unit)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            target = gatt.getService(SERVICE)?.getCharacteristic(WRITE)
            lacksSettings = status == BluetoothGatt.GATT_SUCCESS && target == null
            ready.complete(target != null)
        }

        suspend fun write(frame: ByteArray): Boolean {
            val gatt = gatt ?: return false
            val target = target ?: return false
            if (closed.isCompleted) return false
            val answer = CompletableDeferred<Boolean>().also { written = it }
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(target, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == 0
            } else {
                @Suppress("DEPRECATION")
                target.run { value = frame; writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; gatt.writeCharacteristic(this) }
            }
            return started && withTimeoutOrNull(WRITE_MS) { answer.await() } == true
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) Log.w(TAG, "Write status $status")
            refused = status in REFUSALS
            written?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        suspend fun close() {
            val gatt = gatt ?: return
            gatt.disconnect()
            withTimeoutOrNull(700) { closed.await() }
            gatt.close()
        }

        private companion object {
            /** The earbuds answered, and said no. */
            val REFUSALS = setOf(
                BluetoothGatt.GATT_WRITE_NOT_PERMITTED, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,
                BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION,
                BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH
            )
        }
    }
}
