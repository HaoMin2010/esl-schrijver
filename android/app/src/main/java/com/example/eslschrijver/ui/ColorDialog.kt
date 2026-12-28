package com.example.eslschrijver.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.LayoutInflater
import android.widget.ImageView
import com.example.eslschrijver.R
import com.example.eslschrijver.databinding.DialogColorBinding
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PixelMapper
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Kiest een eigen kleur en laat meteen zien hoe de tag die met stippen nabootst. */
fun Context.askColor(start: Int, onClose: () -> Unit, onPick: (Int) -> Unit) {
    val views = DialogColorBinding.inflate(LayoutInflater.from(this))
    val hsv = FloatArray(3)
    Color.colorToHSV(
        when {
            start >= Part.CUSTOM -> start - Part.CUSTOM or PixelMapper.BLACK
            start == Part.WHITE -> PixelMapper.WHITE
            start == Part.BLACK -> PixelMapper.BLACK
            else -> PixelMapper.RED
        },
        hsv,
    )
    fun picked() = Color.HSVToColor(
        floatArrayOf(views.hueSlider.value, views.saturationSlider.value / 100, views.valueSlider.value / 100)
    )
    fun show() {
        val pixels = IntArray(SWATCH_W * SWATCH_H) { picked() }
        views.colorPicked.setPixels(pixels)
        PixelMapper.stipple(pixels, SWATCH_W)
        views.colorOnTag.setPixels(pixels)
    }
    views.hueSlider.value = hsv[0].toInt().coerceIn(0, 359).toFloat()
    views.saturationSlider.value = (hsv[1] * 100).toInt().toFloat()
    views.valueSlider.value = (hsv[2] * 100).toInt().toFloat()
    listOf(views.hueSlider, views.saturationSlider, views.valueSlider).forEach {
        it.addOnChangeListener { _, _, _ -> show() }
    }
    show()
    MaterialAlertDialogBuilder(this)
        .setTitle(R.string.own_color)
        .setView(views.root)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.choose) { _, _ -> onPick(Part.CUSTOM + (picked() and 0xFFFFFF)) }
        .setOnDismissListener { onClose() }
        .show()
}

private const val SWATCH_W = 32
private const val SWATCH_H = 16

private fun ImageView.setPixels(pixels: IntArray) {
    val bitmap = Bitmap.createBitmap(pixels, SWATCH_W, SWATCH_H, Bitmap.Config.ARGB_8888)
    setImageDrawable(BitmapDrawable(resources, bitmap).apply { isFilterBitmap = false })
}