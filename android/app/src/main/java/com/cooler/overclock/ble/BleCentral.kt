package com.cooler.overclock.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import java.util.UUID

/**
 * Minimal Android BLE GATT transport for the Flydigi cooler family.
 *
 * It only moves bytes: scanning with an empty hardware filter (model matching
 * is done by Rust `matchDeviceJson`), connecting on `TRANSPORT_LE`, discovering
 * `FFE0 / FFE1 / FFE4`, enabling CCCD notifications, and writing frames with
 * `WRITE_TYPE_DEFAULT`. No protocol parsing happens here.
 *
 * Every connection attempt gets a monotonic [gattGeneration]; all listener
 * callbacks carry that generation so stale callbacks from a torn-down GATT can
 * never pollute a newer connection (or a demo session).
 */
class BleCentral(private val context: Context) {

    interface Listener {
        fun onScanningChanged(scanning: Boolean, error: String?)
        fun onDeviceFound(mac: String, advertisedName: String, rssi: Int)
        fun onGattConnecting(mac: String)
        fun onGattReady(generation: Long)
        fun onGattDisconnected(generation: Long, reportedError: Boolean)
        fun onNotifyData(generation: Long, bytes: ByteArray)
        fun onWriteComplete(generation: Long, status: Int)
        fun onError(message: String)
    }

    var listener: Listener? = null

    private val adapter: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    /** Guards every switch/read of the GATT session pointers below. */
    private val gattLock = Any()

    /**
     * Monotonic connection generation, only mutated under [gattLock]. Starts
     * at 0 (no connection) and is bumped for each [connect] attempt.
     */
    private var gattGeneration: Long = 0L

    /** Guards [scanner] / [scanning] across scan start/stop and scan callbacks. */
    private val scanLock = Any()

    @Volatile
    private var scanner: BluetoothLeScanner? = null

    @Volatile
    private var scanning = false

    @Volatile
    private var gatt: BluetoothGatt? = null

    @Volatile
    private var writeCharacteristic: BluetoothGattCharacteristic? = null

    // ------------------------------------------------------------------
    // Permissions
    // ------------------------------------------------------------------

    fun hasPermissions(): Boolean = Permissions.required().all {
        context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    // ------------------------------------------------------------------
    // Scan
    // ------------------------------------------------------------------

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            if (!scanning) return
            val device = result?.device ?: return
            val record = result.scanRecord
            var advertised = record?.deviceName?.replace('|', ' ') ?: ""
            if (advertised.isEmpty()) {
                // Some phones only expose the name via BluetoothDevice after the
                // first advertisement; fall back to it so matching still works.
                advertised = try {
                    device.name?.replace('|', ' ') ?: ""
                } catch (_: SecurityException) {
                    ""
                }
            }
            val mac = try {
                device.address
            } catch (_: SecurityException) {
                return
            }
            if (mac.isNullOrEmpty()) return
            listener?.onDeviceFound(mac, advertised, result.rssi)
        }

        override fun onScanFailed(errorCode: Int) {
            synchronized(scanLock) {
                scanning = false
                scanner = null
            }
            listener?.onScanningChanged(false, "扫描失败（错误码 $errorCode）")
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (!hasPermissions()) {
            listener?.onScanningChanged(false, "缺少蓝牙扫描权限")
            return
        }
        val a = adapter
        if (a == null) {
            listener?.onScanningChanged(false, "此设备不支持蓝牙")
            return
        }
        if (!a.isEnabled) {
            listener?.onScanningChanged(false, "蓝牙未开启，请先打开蓝牙")
            return
        }
        val s = try {
            a.bluetoothLeScanner
        } catch (e: SecurityException) {
            null
        }
        if (s == null) {
            listener?.onScanningChanged(false, "无法获取蓝牙扫描器")
            return
        }
        stopScanInternal()
        synchronized(scanLock) {
            scanner = s
            scanning = true
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setReportDelay(0L)
            .build()
        try {
            // Empty hardware filter: all 10 official Flydigi cooler names are
            // filtered in Rust by matchDeviceJson(name, rssi).
            s.startScan(emptyList<ScanFilter>(), settings, scanCallback)
            listener?.onScanningChanged(true, null)
        } catch (e: Exception) {
            synchronized(scanLock) {
                scanner = null
                scanning = false
            }
            listener?.onScanningChanged(false, "启动扫描失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanInternal() {
        val s = synchronized(scanLock) {
            val current = scanner
            scanner = null
            current
        }
        if (s != null) {
            try {
                s.stopScan(scanCallback)
            } catch (_: Exception) {
            }
        }
    }

    fun stopScan() {
        val wasScanning = synchronized(scanLock) {
            val was = scanning
            scanning = false
            was
        }
        stopScanInternal()
        if (wasScanning) listener?.onScanningChanged(false, null)
    }

    // ------------------------------------------------------------------
    // Connect / disconnect
    // ------------------------------------------------------------------

    /**
     * Start a GATT connection to [mac]. Returns the connection generation
     * (`> 0`) for this attempt, or `0L` when the attempt failed synchronously.
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun connect(mac: String): Long {
        if (!hasPermissions()) {
            listener?.onError("缺少蓝牙连接权限")
            return 0L
        }
        val a = adapter
        if (a == null || !a.isEnabled) {
            listener?.onError("蓝牙未开启，请先打开蓝牙")
            return 0L
        }
        stopScan()
        disconnectGatt()
        val device = try {
            a.getRemoteDevice(mac)
        } catch (e: Exception) {
            listener?.onError("无效的设备地址：$mac")
            return 0L
        }
        val gen = synchronized(gattLock) {
            gattGeneration += 1L
            gattGeneration
        }
        listener?.onGattConnecting(mac)
        return try {
            val created = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            if (created == null) {
                listener?.onError("连接失败")
                0L
            } else {
                val attached = synchronized(gattLock) {
                    if (gattGeneration == gen) {
                        gatt = created
                        true
                    } else {
                        false
                    }
                }
                if (attached) {
                    gen
                } else {
                    try {
                        created.disconnect()
                    } catch (_: Exception) {
                    }
                    try {
                        created.close()
                    } catch (_: Exception) {
                    }
                    0L
                }
            }
        } catch (e: SecurityException) {
            listener?.onError("缺少蓝牙连接权限")
            0L
        } catch (e: Exception) {
            listener?.onError("连接失败：${e.message ?: e.javaClass.simpleName}")
            0L
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        stopScan()
        disconnectGatt()
    }

    @SuppressLint("MissingPermission")
    private fun disconnectGatt() {
        val g = synchronized(gattLock) {
            val current = gatt
            gatt = null
            writeCharacteristic = null
            current
        }
        if (g != null) {
            try {
                g.disconnect()
            } catch (_: Exception) {
            }
            try {
                g.close()
            } catch (_: Exception) {
            }
        }
    }

    /** True only while [candidate] is still the active GATT connection. */
    private fun isCurrentGatt(candidate: BluetoothGatt): Boolean =
        synchronized(gattLock) { gatt === candidate }

    /** Generation of [candidate] while it is the active GATT, else `0L`. */
    private fun generationFor(candidate: BluetoothGatt): Long =
        synchronized(gattLock) { if (gatt === candidate) gattGeneration else 0L }

    // ------------------------------------------------------------------
    // Write
    // ------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    fun write(frame: ByteArray): Boolean {
        if (frame.isEmpty()) return false
        val (g, ch) = synchronized(gattLock) {
            val currentGatt = gatt ?: return false
            val currentCh = writeCharacteristic ?: return false
            currentGatt to currentCh
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(ch, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                ch.value = frame
                @Suppress("DEPRECATION")
                g.writeCharacteristic(ch)
            }
        } catch (e: SecurityException) {
            false
        } catch (e: Exception) {
            false
        }
    }

    // ------------------------------------------------------------------
    // GATT callbacks
    // ------------------------------------------------------------------

    private val gattCallback = object : BluetoothGattCallback() {

        /** Report a failure, tear the GATT link down and notify the listener so the
         *  UI never stays stuck in "connecting". */
        @SuppressLint("MissingPermission")
        private fun failAndDisconnect(g: BluetoothGatt, message: String) {
            var gen = 0L
            val wasCurrent = synchronized(gattLock) {
                if (gatt === g) {
                    gatt = null
                    writeCharacteristic = null
                    gen = gattGeneration
                    true
                } else {
                    false
                }
            }
            if (!wasCurrent) return
            try {
                g.close()
            } catch (_: Exception) {
            }
            listener?.onError(message)
            listener?.onGattDisconnected(gen, reportedError = true)
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt?, status: Int, newState: Int) {
            if (g == null) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    if (!isCurrentGatt(g)) return
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        failAndDisconnect(g, "GATT 连接异常（status=$status）")
                        return
                    }
                    try {
                        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                    } catch (_: Exception) {
                    }
                    val discovered = try {
                        g.discoverServices()
                    } catch (e: Exception) {
                        failAndDisconnect(g, "服务发现失败：${e.message ?: e.javaClass.simpleName}")
                        return
                    }
                    if (!discovered) {
                        failAndDisconnect(g, "服务发现启动失败")
                    }
                }

                BluetoothProfile.STATE_DISCONNECTED -> {
                    val statusTxt = if (status == BluetoothGatt.GATT_SUCCESS) "" else "（status=$status）"
                    var gen = 0L
                    val wasCurrent = synchronized(gattLock) {
                        if (gatt === g) {
                            gatt = null
                            writeCharacteristic = null
                            gen = gattGeneration
                            true
                        } else {
                            false
                        }
                    }
                    if (wasCurrent) {
                        try {
                            g.close()
                        } catch (_: Exception) {
                        }
                        if (statusTxt.isNotEmpty()) listener?.onError("连接已断开$statusTxt")
                        listener?.onGattDisconnected(gen, reportedError = statusTxt.isNotEmpty())
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt?, status: Int) {
            if (g == null || !isCurrentGatt(g)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                failAndDisconnect(g, "发现服务失败（status=$status）")
                return
            }
            val svc: BluetoothGattService? = g.getService(UUID_SVC)
            if (svc == null) {
                failAndDisconnect(g, "未找到散热器服务 FFE0")
                return
            }
            val w = svc.getCharacteristic(UUID_CHR_WRITE)
            val n = svc.getCharacteristic(UUID_CHR_NOTIFY) ?: svc.getCharacteristic(UUID_CHR_WRITE)
            if (w == null || n == null) {
                failAndDisconnect(g, "未找到 FFE1/FFE4 特征")
                return
            }
            synchronized(gattLock) {
                writeCharacteristic = w
            }
            enableNotify(g, n)
        }

        @SuppressLint("MissingPermission")
        private fun enableNotify(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            var ok = false
            try {
                ok = g.setCharacteristicNotification(characteristic, true)
            } catch (_: Exception) {
            }
            val cccd = characteristic.getDescriptor(BleCentral.UUID_CCCD)
            if (cccd == null) {
                // Some firmware revisions expose a notify characteristic without CCCD.
                if (ok) {
                    val gen = generationFor(g)
                    if (gen != 0L) listener?.onGattReady(gen)
                } else {
                    failAndDisconnect(g, "无法启用通知")
                }
                return
            }
            try {
                val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                        BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
                if (!started) {
                    failAndDisconnect(g, "订阅通知失败（CCCD 写入被拒绝）")
                }
            } catch (e: Exception) {
                failAndDisconnect(g, "订阅通知失败：${e.message ?: e.javaClass.simpleName}")
            }
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt?,
            descriptor: BluetoothGattDescriptor?,
            status: Int,
        ) {
            if (g == null || !isCurrentGatt(g)) return
            if (descriptor?.uuid != BleCentral.UUID_CCCD) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                val gen = generationFor(g)
                if (gen != 0L) listener?.onGattReady(gen)
            } else {
                failAndDisconnect(g, "订阅通知失败（status=$status）")
            }
        }

        // Android 13+ (API 33) delivers the value directly.
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            val gen = generationFor(g)
            if (gen == 0L) return
            if (characteristic.uuid == BleCentral.UUID_CHR_NOTIFY || characteristic.uuid == BleCentral.UUID_CHR_WRITE) {
                if (value.isNotEmpty()) listener?.onNotifyData(gen, value.copyOf())
            }
        }

        // API 26-32.
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            val gen = generationFor(g)
            if (gen == 0L) return
            if (characteristic.uuid == BleCentral.UUID_CHR_NOTIFY || characteristic.uuid == BleCentral.UUID_CHR_WRITE) {
                val value = characteristic.value
                if (value != null && value.isNotEmpty()) listener?.onNotifyData(gen, value.copyOf())
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt?,
            characteristic: BluetoothGattCharacteristic?,
            status: Int,
        ) {
            if (g == null) return
            val gen = generationFor(g)
            if (gen == 0L) return
            if (characteristic?.uuid == BleCentral.UUID_CHR_WRITE) {
                listener?.onWriteComplete(gen, if (status == BluetoothGatt.GATT_SUCCESS) 0 else status)
            }
        }
    }

    companion object {
        val UUID_SVC: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val UUID_CHR_WRITE: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        val UUID_CHR_NOTIFY: UUID = UUID.fromString("0000ffe4-0000-1000-8000-00805f9b34fb")
        val UUID_CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

object Permissions {
    /** Runtime permissions needed for BLE scan + connect on this API level. */
    fun required(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
}
