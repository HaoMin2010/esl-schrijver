package com.example.eslschrijver.ble

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.example.eslschrijver.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Regelt toestemming en ingeschakelde Bluetooth en voert daarna pas de actie uit. */
class BluetoothGate(private val activity: AppCompatActivity) {

    private var pending: (() -> Unit)? = null

    private val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private val askPermission =
        activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasPermission()) proceed() else explainPermission()
        }

    private val askBluetooth =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (isBluetoothOn()) proceed() else pending = null
        }

    fun run(action: () -> Unit) {
        pending = action
        proceed()
    }

    private fun proceed() {
        when {
            !hasPermission() -> askPermission.launch(permissions)
            !isBluetoothOn() -> askBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            needsLocationSwitch() -> explainLocation()
            else -> {
                val action = pending
                pending = null
                action?.invoke()
            }
        }
    }

    private fun hasPermission() = permissions.all {
        ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun isBluetoothOn() =
        activity.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    /** Tot en met Android 11 vindt een telefoon alleen tags als locatie aanstaat. */
    private fun needsLocationSwitch() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
        !LocationManagerCompat.isLocationEnabled(activity.getSystemService(LocationManager::class.java))

    private fun explainPermission() {
        pending = null
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.permission_title)
            .setMessage(R.string.permission_text)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                activity.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", activity.packageName, null),
                    )
                )
            }
            .show()
    }

    private fun explainLocation() {
        pending = null
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.location_title)
            .setMessage(R.string.location_text)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                activity.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            .show()
    }
}