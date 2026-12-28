package com.example.eslschrijver.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.example.eslschrijver.ble.LedPlayer
import com.example.eslschrijver.ble.LedProgram

/** Speelt een lampjesprogramma op het scherm, met een rondje per tag. */
class LedPreviewView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        color = Color.GRAY
    }
    private var player: LedPlayer? = null
    private var tags = 1
    private var start = 0L

    fun show(program: LedProgram, count: Int) {
        tags = if (program.walk) count.coerceAtLeast(2) else 1
        // In het voorbeeld begint ook een eenmalig programma steeds opnieuw.
        player = if (program.isPlayable) LedPlayer(program.copy(loop = true), tags) else null
        start = SystemClock.elapsedRealtime()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val ms = SystemClock.elapsedRealtime() - start
        val radius = height * 0.36f
        val step = radius * 2 + 24 * density
        for (tag in 0 until tags) {
            val mask = player?.colorAt(ms, tag) ?: 0
            val x = width / 2f + (tag - (tags - 1) / 2f) * step
            paint.color = ledRgb(mask)
            canvas.drawCircle(x, height / 2f, radius, paint)
            canvas.drawCircle(x, height / 2f, radius, rim)
        }
        player?.let { postInvalidateDelayed((it.endAt(ms) - ms).coerceAtLeast(16)) }
    }
}

fun ledRgb(mask: Int) = Color.rgb(
    if (mask and 1 != 0) 255 else 30, if (mask and 2 != 0) 255 else 30, if (mask and 4 != 0) 255 else 30,
)
