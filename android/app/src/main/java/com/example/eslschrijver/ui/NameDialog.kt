package com.example.eslschrijver.ui

import android.content.Context
import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import com.example.eslschrijver.R
import com.example.eslschrijver.databinding.DialogNameBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Vraagt een naam en sluit pas als er iets is ingevuld. */
fun Context.askName(
    title: Int,
    initial: String,
    positive: Int,
    neutral: Int? = null,
    onNeutral: (String) -> Unit = {},
    onPositive: (String) -> Unit,
) {
    val views = DialogNameBinding.inflate(LayoutInflater.from(this))
    views.nameInput.setText(initial)
    val dialog = MaterialAlertDialogBuilder(this)
        .setTitle(title)
        .setView(views.root)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(positive, null)
        .apply { if (neutral != null) setNeutralButton(neutral, null) }
        .show()
    fun confirm(action: (String) -> Unit) {
        val name = views.nameInput.text?.toString()?.trim().orEmpty()
        if (name.isEmpty()) {
            views.nameLayout.error = getString(R.string.name_required)
        } else {
            dialog.dismiss()
            action(name)
        }
    }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { confirm(onPositive) }
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { confirm(onNeutral) }
    views.nameInput.requestFocus()
}