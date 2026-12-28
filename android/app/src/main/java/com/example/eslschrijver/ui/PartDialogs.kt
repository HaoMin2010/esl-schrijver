package com.example.eslschrijver.ui

import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import com.example.eslschrijver.R
import com.example.eslschrijver.databinding.DialogPlaceBinding
import com.example.eslschrijver.databinding.DialogWifiBinding
import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Codes
import com.example.eslschrijver.design.Part
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Vraagt een wifi-netwerk en geeft de inhoud voor een QR-code. */
fun AppCompatActivity.askWifi(onPick: (String) -> Unit) {
    val views = DialogWifiBinding.inflate(layoutInflater)
    MaterialAlertDialogBuilder(this).setTitle(R.string.wifi_title).setView(views.root)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.choose) { _, _ ->
            val name = views.wifiName.text.toString()
            if (name.isNotBlank()) onPick(Codes.wifi(name, views.wifiPassword.text.toString()))
        }.show()
}

/** Plaats, maat en hoek als getallen. */
fun AppCompatActivity.askPlace(part: Part, onPick: (Box, degrees: Int) -> Unit) {
    val views = DialogPlaceBinding.inflate(layoutInflater)
    val old = part.box
    fun EditText.number(default: Int) = text.toString().toIntOrNull()?.coerceIn(-9_999, 9_999) ?: default
    with(views) {
        placeX.setText(old.x.toString())
        placeY.setText(old.y.toString())
        placeWidth.setText(old.w.toString())
        placeHeight.setText(old.h.toString())
        placeAngle.setText(part.degrees.toString())
        MaterialAlertDialogBuilder(this@askPlace).setTitle(R.string.place_title).setView(root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.choose) { _, _ ->
                val box = Box(
                    placeX.number(old.x), placeY.number(old.y), placeWidth.number(old.w), placeHeight.number(old.h),
                )
                onPick(box, placeAngle.number(part.degrees))
            }.show()
    }
}

/** Kiest welke onderdelen samen met [part] een groep vormen. */
fun AppCompatActivity.askGroup(parts: List<Part>, part: Part, onPick: (Set<Int>) -> Unit) {
    val frontFirst = parts.reversed()
    val chosen = frontFirst.map { it.id == part.id || part.group != 0 && it.group == part.group }.toBooleanArray()
    MaterialAlertDialogBuilder(this).setTitle(R.string.group_title)
        .setMultiChoiceItems(frontFirst.map { it.label(this) }.toTypedArray(), chosen) { _, i, on -> chosen[i] = on }
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.choose) { _, _ ->
            onPick(frontFirst.filterIndexed { i, _ -> chosen[i] }.map { it.id }.toSet())
        }.show()
}
