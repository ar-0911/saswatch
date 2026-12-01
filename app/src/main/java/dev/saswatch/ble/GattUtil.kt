package dev.saswatch.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothStatusCodes
import dev.saswatch.BridgeLog
import java.util.UUID

/** Standard "Client Characteristic Configuration" descriptor: the on/off switch for push updates. */
val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/**
 * Subscribe to push updates ("notifications") from one characteristic.
 * Two steps: tell our own stack to deliver them, then tell the iPhone to send them
 * by writing 0x0001 to the characteristic's CCCD. Like opening a firewall port
 * locally AND asking the remote side to start sending.
 */
@SuppressLint("MissingPermission")
fun GattOpQueue.subscribe(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, label: String) {
    enqueue("subscribe $label") {
        if (!gatt.setCharacteristicNotification(ch, true)) return@enqueue false
        val cccd = ch.getDescriptor(CCCD) ?: run {
            BridgeLog.w("$label has no CCCD")
            return@enqueue false
        }
        gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
            BluetoothStatusCodes.SUCCESS
    }
}

/** Write a value to a characteristic, waiting for the iPhone's acknowledgement. */
@SuppressLint("MissingPermission")
fun GattOpQueue.write(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, label: String) {
    enqueue("write $label") {
        gatt.writeCharacteristic(ch, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
            BluetoothStatusCodes.SUCCESS
    }
}

fun ByteArray.hex(): String = joinToString(" ") { "%02x".format(it) }
