package com.example.eslschrijver.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.TypedValue
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import com.example.eslschrijver.R
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.Shapes
import com.google.android.material.dialog.MaterialAlertDialogBuilder

fun Context.askSticker(onPick: (Int) -> Unit) {
    val density = resources.displayMetrics.density
    val icon = (32 * density).toInt()
    val names = resources.getStringArray(R.array.stickers)
    val ripple = TypedValue().also {
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
    }
    val grid = GridLayout(this).apply {
        columnCount = 4
        val edge = (16 * density).toInt()
        setPadding(edge, edge / 2, edge, 0)
    }
    var dialog: AlertDialog? = null
    for (sticker in 0 until Shapes.stickerCount) {
        val (w, h) = Shapes.stickerSize(sticker, icon)
        val bitmap = Bitmap.createBitmap(icon, icon, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            translate((icon - w) / 2f, (icon - h) / 2f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            drawPath(Shapes.path(Part.STICKER, w.toFloat(), h.toFloat(), sticker), paint)
        }
        val button = ImageButton(this).apply {
            setImageBitmap(bitmap)
            setBackgroundResource(ripple.resourceId)
            contentDescription = names[sticker]
            setOnClickListener {
                onPick(sticker)
                dialog?.dismiss()
            }
        }
        val cell = GridLayout.LayoutParams(
            GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f),
        ).apply {
            width = 0
            height = (64 * density).toInt()
        }
        grid.addView(button, cell)
    }
    dialog = MaterialAlertDialogBuilder(this)
        .setTitle(R.string.add_sticker)
        .setView(ScrollView(this).apply { addView(grid) })
        .setNegativeButton(R.string.cancel, null)
        .show()
}