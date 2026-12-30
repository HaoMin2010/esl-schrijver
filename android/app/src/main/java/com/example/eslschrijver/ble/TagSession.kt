package com.example.eslschrijver.ble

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
import android.util.Log
import com.example.eslschrijver.R
import com.example.eslschrijver.design.Format
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

open class TagException(message: String) : Exception(message)

/** De telefoon kreeg helemaal geen contact; opnieuw proberen heeft dan zin. */
class TagUnreachableException(message: String) : TagException(message)

/** Eén verbinding met een tag. Alle stappen wachten op het antwoord van Android of de tag. */
@SuppressLint("MissingPermission")
class TagSession(
    private val context: Context, private val device: BluetoothDevice, private val format: Format,
) {

    private enum class Step { CONNECTED, MTU, SERVICES, NOTIFY, WRITTEN, READ }

    private class Event(val step: Step, val ok: Boolean, val value: Int = 0, val data: ByteArray? = null)

    private val events = Channel<Event>(Channel.UNLIMITED)
    private val messages = Channel<ByteArray>(Channel.UNLIMITED)
    private var gatt: BluetoothGatt? = null
    private var characteristic: BluetoothGattCharacteristic? = null

    /** Alleen de grote tag heeft een apart kanaal voor het beeld. */
    private var dataChannel: BluetoothGattCharacteristic? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                events.trySend(Event(Step.CONNECTED, true))
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i("EslSchrijver", "verbroken, status $status")
                val lost = TagException(context.getString(R.string.error_connection_lost))
                events.close(lost)
                messages.close(lost)
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            events.trySend(Event(Step.MTU, status == BluetoothGatt.GATT_SUCCESS, mtu))
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            events.trySend(Event(Step.SERVICES, status == BluetoothGatt.GATT_SUCCESS))
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            events.trySend(Event(Step.NOTIFY, status == BluetoothGatt.GATT_SUCCESS))
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            events.trySend(Event(Step.WRITTEN, status == BluetoothGatt.GATT_SUCCESS))
        }

        @Deprecated("Alleen gebruikt op Android 12 en ouder")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            events.trySend(Event(Step.READ, status == BluetoothGatt.GATT_SUCCESS, data = c.value?.copyOf()))
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) {
            events.trySend(Event(Step.READ, status == BluetoothGatt.GATT_SUCCESS, data = value))
        }

        @Deprecated("Alleen gebruikt op Android 12 en ouder")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            c.value?.let { messages.trySend(it.copyOf()) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            messages.trySend(value)
        }
    }

    suspend fun open() {
        val g = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: fail(R.string.error_connect)
        gatt = g
        try {
            await(Step.CONNECTED, 20_000, R.string.error_connect)
        } catch (_: TagException) {
            throw TagUnreachableException(context.getString(R.string.error_connect))
        }
        check(g.requestMtu(247), R.string.error_connect)
        val mtu = await(Step.MTU, 10_000, R.string.error_connect)
        // De grote tag werkt met kleine pakketten die altijd passen.
        check(format == Format.LARGE || mtu.value >= EslProtocol.MIN_MTU, R.string.error_connect)
        check(g.discoverServices(), R.string.error_connect)
        await(Step.SERVICES, 15_000, R.string.error_connect)
        if (format == Format.LARGE) return openLarge(g)
        val c = g.getService(CHANNEL)?.getCharacteristic(CHANNEL) ?: fail(R.string.error_not_supported)
        val d = c.getDescriptor(NOTIFY_SETTING) ?: fail(R.string.error_not_supported)
        check(g.setCharacteristicNotification(c, true), R.string.error_connect)
        check(writeDescriptor(g, d), R.string.error_connect)
        await(Step.NOTIFY, 10_000, R.string.error_connect)
        characteristic = c
        // De tag is niet meteen klaar voor opdrachten; de webpagina wacht hier ook.
        delay(500)
    }

    /** De grote tag wordt gelezen in plaats van dat hij zelf berichten stuurt. */
    private suspend fun openLarge(g: BluetoothGatt) {
        val service = g.getService(LARGE_SERVICE) ?: fail(R.string.error_not_supported)
        characteristic = service.getCharacteristic(LARGE_COMMAND) ?: fail(R.string.error_not_supported)
        dataChannel = service.getCharacteristic(LARGE_DATA) ?: fail(R.string.error_not_supported)
        delay(500)
        hurry()
    }

    /** Vraagt korte pauzes tussen de berichten. De tag vraagt zelf steeds om lange, om stroom te sparen. */
    fun hurry() {
        gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
    }

    suspend fun write(data: ByteArray) {
        log("naar tag", data)
        send(characteristic, data, confirmed = false)
    }

    /** Wacht tot de tag de opdracht heeft uitgevoerd. */
    suspend fun command(data: ByteArray) {
        log("naar tag", data)
        send(characteristic, data, confirmed = true)
    }

    suspend fun sendBlock(data: ByteArray, confirmed: Boolean) = send(dataChannel, data, confirmed)

    suspend fun readStatus() = read(characteristic)

    suspend fun readReceived() = read(dataChannel)

    /** Modelnaam van de tag, of leeg als hij die niet heeft. */
    suspend fun readModel(): String {
        val c = gatt?.getService(INFO_SERVICE)?.getCharacteristic(INFO_MODEL) ?: return ""
        return String(read(c))
    }

    private suspend fun send(c: BluetoothGattCharacteristic?, data: ByteArray, confirmed: Boolean) {
        val g = gatt ?: fail(R.string.error_connection_lost)
        if (c == null) fail(R.string.error_connection_lost)
        repeat(5) {
            if (writeCharacteristic(g, c, data, confirmed)) {
                await(Step.WRITTEN, if (confirmed) 10_000 else 5_000, R.string.error_no_answer)
                return
            }
            delay(100)
        }
        fail(R.string.error_no_answer)
    }

    private suspend fun read(c: BluetoothGattCharacteristic?): ByteArray {
        val g = gatt ?: fail(R.string.error_connection_lost)
        if (c == null) fail(R.string.error_connection_lost)
        repeat(5) {
            if (g.readCharacteristic(c)) {
                return await(Step.READ, 10_000, R.string.error_no_answer).data ?: fail(R.string.error_no_answer)
            }
            delay(100)
        }
        fail(R.string.error_no_answer)
    }

    /** Eerstvolgende bericht van de tag, of null als het te lang duurt. */
    suspend fun receive(timeoutMs: Long): ByteArray? =
        withTimeoutOrNull(timeoutMs) { messages.receive() }.also { log("van tag", it) }

    suspend fun close() {
        gatt?.let {
            it.disconnect()
            delay(300)
            it.close()
        }
        gatt = null
        characteristic = null
        dataChannel = null
    }

    private suspend fun await(step: Step, timeoutMs: Long, error: Int): Event {
        val event = withTimeoutOrNull(timeoutMs) {
            var e = events.receive()
            while (e.step != step) e = events.receive()
            e
        }
        if (event == null || !event.ok) fail(error)
        return event
    }

    private fun log(direction: String, data: ByteArray?) {
        val start = data?.take(20)?.joinToString("") { "%02X".format(it) } ?: "geen antwoord"
        Log.i("EslSchrijver", "$direction: $start (${data?.size ?: 0} bytes)")
    }

    private fun check(ok: Boolean, error: Int) {
        if (!ok) fail(error)
    }

    private fun fail(error: Int): Nothing = throw TagException(context.getString(error))

    @Suppress("DEPRECATION")
    private fun writeDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor): Boolean {
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return g.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS
        }
        d.value = value
        return g.writeDescriptor(d)
    }

    @Suppress("DEPRECATION")
    private fun writeCharacteristic(
        g: BluetoothGatt, c: BluetoothGattCharacteristic, data: ByteArray, confirmed: Boolean,
    ): Boolean {
        val type = if (confirmed) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return g.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
        }
        c.writeType = type
        c.value = data
        return g.writeCharacteristic(c)
    }

    private companion object {
        val CHANNEL: UUID = UUID.fromString("00001337-0000-1000-8000-00805f9b34fb")
        val LARGE_SERVICE: UUID = UUID.fromString("00001314-0000-1000-8000-00805f9b34fb")
        val LARGE_COMMAND: UUID = UUID.fromString("00001315-0000-1000-8000-00805f9b34fb")
        val LARGE_DATA: UUID = UUID.fromString("00001316-0000-1000-8000-00805f9b34fb")
        val INFO_SERVICE: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
        val INFO_MODEL: UUID = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
        val NOTIFY_SETTING: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}