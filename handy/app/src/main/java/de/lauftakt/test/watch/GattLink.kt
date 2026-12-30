package de.lauftakt.test.watch

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

/**
 * Bluetooth-Verbindung zur Uhr. Android teilt eine bestehende Verbindung zwischen den Apps, deshalb
 * gilt: nichts koppeln oder entkoppeln und die Benachrichtigungen der Uhr nie abschalten. Das träfe
 * auch Garmin Connect.
 */
@SuppressLint("MissingPermission") // WatchFetcher prüft die Erlaubnis vorher
class GattLink(
    private val context: Context,
    private val device: BluetoothDevice,
    private val log: (String) -> Unit,
    private val connected: () -> Unit,
    private val received: (ByteArray) -> Unit,
    private val lost: (String) -> Unit,
) : Link {
    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var notify: BluetoothGattCharacteristic? = null
    private var write: BluetoothGattCharacteristic? = null
    private val queue = ArrayDeque<ByteArray>()
    private var writing = false
    private var discovering = false
    private var closed = false
    private var enabled: ((Boolean) -> Unit)? = null
    private var mtu = 23

    override val payload get() = minOf(mtu - 3, 512)

    fun open() {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        main.postDelayed(connectTimeout, 20_000)
    }

    private val connectTimeout = Runnable { end("Keine Verbindung innerhalb von 20 Sekunden. Ist die Uhr in der Nähe?") }

    /** Schickt noch Ausstehendes ab und gibt die Verbindung frei. */
    fun close() {
        if (closed) return
        main.postDelayed({ release() }, 700)
    }

    private fun release() {
        if (closed) return
        closed = true
        main.removeCallbacks(connectTimeout)
        gatt?.disconnect()
        gatt?.close()
    }

    private fun end(reason: String) {
        if (closed) return
        release()
        lost(reason)
    }

    override fun switchTo(channel: Int, ready: (Boolean) -> Unit) {
        val service = gatt?.getService(SERVICE)
        val from = service?.getCharacteristic(uuid(channel))
        val to = service?.getCharacteristic(uuid(channel + 0x10)) ?: from
        val descriptor = from?.getDescriptor(CLIENT_CONFIG)
        if (from == null || to == null || descriptor == null) return ready(false)
        notify = from
        write = to
        enabled = ready
        gatt?.setCharacteristicNotification(from, true)
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val started = if (Build.VERSION.SDK_INT >= 33) {
            gatt?.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION") descriptor.setValue(value)
            @Suppress("DEPRECATION") gatt?.writeDescriptor(descriptor) == true
        }
        if (!started) { enabled = null; ready(false) }
    }

    override fun send(packet: ByteArray) {
        queue += packet
        pump()
    }

    private fun pump() {
        val target = write ?: return
        val packet = queue.firstOrNull() ?: return
        if (writing || closed) return
        val type = if (target.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val started = if (Build.VERSION.SDK_INT >= 33) {
            gatt?.writeCharacteristic(target, packet, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION") target.setValue(packet)
            target.writeType = type
            @Suppress("DEPRECATION") gatt?.writeCharacteristic(target) == true
        }
        if (started) {
            writing = true
            queue.removeFirst()
        } else main.postDelayed({ pump() }, 20) // Bluetooth ist gerade beschäftigt
    }

    private fun discover() {
        if (discovering || closed) return
        discovering = true
        if (gatt?.discoverServices() != true) end("Die Dienste der Uhr lassen sich nicht abfragen.")
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            main.post {
                if (closed) return@post
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    log("Bluetooth verbunden")
                    if (!g.requestMtu(517)) discover() else main.postDelayed({ discover() }, 3000)
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) end("Bluetooth-Verbindung getrennt (Status $status).")
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, size: Int, status: Int) {
            main.post {
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = size
                log("Paketgröße $size (Status $status)")
                discover()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (closed) return@post
                val service = g.getService(SERVICE)
                    ?: return@post end("Die Uhr bietet den Garmin-Dienst nicht an (Status $status).")
                val channels = service.characteristics.map { it.uuid.toString().substring(4, 8) }
                log("Garmin-Dienst mit ${channels.joinToString()}")
                val first = (0x2810..0x2814).firstOrNull { service.getCharacteristic(uuid(it)) != null }
                    ?: return@post end("Die Uhr hat keinen passenden Datenkanal.")
                main.removeCallbacks(connectTimeout)
                switchTo(first) { ok ->
                    if (ok) connected() else end("Der Datenkanal der Uhr lässt sich nicht öffnen.")
                }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post {
                if (status != BluetoothGatt.GATT_SUCCESS) log("Datenkanal: Status $status")
                val ready = enabled ?: return@post
                enabled = null
                ready(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.post {
                if (status != BluetoothGatt.GATT_SUCCESS) log("Senden: Status $status")
                writing = false
                pump()
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = arrived(c, value)

        @Deprecated("Bis Android 12")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) arrived(c, c.value.clone())
        }

        private fun arrived(c: BluetoothGattCharacteristic, value: ByteArray) {
            main.post { if (!closed && c.uuid == notify?.uuid) received(value) }
        }
    }

    private companion object {
        fun uuid(short: Int): UUID = UUID.fromString("6a4e%04x-667b-11e3-949a-0800200c9a66".format(short))
        val SERVICE = uuid(0x2800)
        val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
