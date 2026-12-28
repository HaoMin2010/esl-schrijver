package com.example.eslschrijver.design

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Omtrekken van alle vormen en stickers. */
object Shapes {

    /** Een vorm die precies in een vak van [w] bij [h] past. */
    fun path(kind: Int, w: Float, h: Float, sticker: Int = 0) = Path().apply {
        when (kind) {
            Part.ROUNDED -> min(14f, min(w, h) / 3).let { addRoundRect(0f, 0f, w, h, it, it, Path.Direction.CW) }
            Part.OVAL -> addOval(0f, 0f, w, h, Path.Direction.CW)
            Part.TRIANGLE -> polygon(w, h, 0.5f, 0f, 1f, 1f, 0f, 1f)
            Part.HEXAGON -> polygon(w, h, 0.25f, 0f, 0.75f, 0f, 1f, 0.5f, 0.75f, 1f, 0.25f, 1f, 0f, 0.5f)
            Part.ARROW -> polygon(w, h, 0f, 0.3f, 0.6f, 0.3f, 0.6f, 0f, 1f, 0.5f, 0.6f, 1f, 0.6f, 0.7f, 0f, 0.7f)
            Part.STAR -> {
                for (i in 0 until 10) {
                    val radius = if (i % 2 == 0) 1.0 else 0.42
                    val x = (radius * sin(i * PI / 5)).toFloat()
                    val y = (-radius * cos(i * PI / 5)).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
                stretch(w, h)
            }
            Part.HEART -> {
                moveTo(0.5f, 0.25f)
                cubicTo(0.5f, -0.05f, 0f, -0.05f, 0f, 0.32f)
                cubicTo(0f, 0.62f, 0.35f, 0.8f, 0.5f, 1f)
                cubicTo(0.65f, 0.8f, 1f, 0.62f, 1f, 0.32f)
                cubicTo(1f, -0.05f, 0.5f, -0.05f, 0.5f, 0.25f)
                close()
                stretch(w, h)
            }
            Part.BUBBLE -> {
                val body = h * 0.78f
                min(12f, min(w, body) / 3).let { addRoundRect(0f, 0f, w, body, it, it, Path.Direction.CW) }
                val tail = Path().apply {
                    moveTo(w * 0.2f, body - 1)
                    lineTo(w * 0.42f, body - 1)
                    lineTo(w * 0.18f, h)
                    close()
                }
                op(tail, Path.Op.UNION)
            }
            Part.STICKER -> {
                read(STICKERS[sticker.coerceIn(STICKERS.indices)])
                stretch(w, h)
            }
            else -> addRect(0f, 0f, w, h, Path.Direction.CW)
        }
    }

    /** Maat van een sticker in zijn eigen verhouding, met [longest] als langste zijde. */
    fun stickerSize(sticker: Int, longest: Int): Pair<Int, Int> {
        val bounds = RectF()
        @Suppress("DEPRECATION")
        Path().apply { read(STICKERS[sticker]) }.computeBounds(bounds, true)
        val scale = longest / max(bounds.width(), bounds.height())
        return (bounds.width() * scale).roundToInt() to (bounds.height() * scale).roundToInt()
    }

    private fun Path.polygon(w: Float, h: Float, vararg points: Float) {
        for (i in points.indices step 2) {
            if (i == 0) moveTo(points[0] * w, points[1] * h) else lineTo(points[i] * w, points[i + 1] * h)
        }
        close()
    }

    private fun Path.stretch(w: Float, h: Float) {
        val bounds = RectF()
        @Suppress("DEPRECATION")
        computeBounds(bounds, true)
        transform(Matrix().apply { setRectToRect(bounds, RectF(0f, 0f, w, h), Matrix.ScaleToFit.FILL) })
    }

    private val TOKEN = Regex("[A-Za-z]|[-+]?(?:\\d*\\.\\d+|\\d+)")

    /** Leest een SVG-pad met de opdrachten M, L, H, V, C, S en Z. */
    private fun Path.read(data: String) {
        val tokens = TOKEN.findAll(data).map { it.value }.toList()
        var i = 0
        var command = 'M'
        var x = 0f
        var y = 0f
        var startX = 0f
        var startY = 0f
        // Het laatste hulppunt, dat S spiegelt.
        var controlX = 0f
        var controlY = 0f
        while (i < tokens.size) {
            if (tokens[i][0].isLetter()) command = tokens[i++][0]
            val relative = command.isLowerCase()
            fun nextX() = tokens[i++].toFloat() + if (relative) x else 0f
            fun nextY() = tokens[i++].toFloat() + if (relative) y else 0f
            var smooth = false
            when (command.uppercaseChar()) {
                'M' -> {
                    val newX = nextX()
                    y = nextY()
                    x = newX
                    startX = x
                    startY = y
                    moveTo(x, y)
                    // Volgende punten zonder letter zijn lijnen.
                    command = if (relative) 'l' else 'L'
                }
                'L' -> {
                    val newX = nextX()
                    y = nextY()
                    x = newX
                    lineTo(x, y)
                }
                'H' -> { x = nextX(); lineTo(x, y) }
                'V' -> { y = nextY(); lineTo(x, y) }
                'C', 'S' -> {
                    val short = command.uppercaseChar() == 'S'
                    val x1 = if (short) 2 * x - controlX else nextX()
                    val y1 = if (short) 2 * y - controlY else nextY()
                    controlX = nextX()
                    controlY = nextY()
                    val newX = nextX()
                    y = nextY()
                    x = newX
                    cubicTo(x1, y1, controlX, controlY, x, y)
                    smooth = true
                }
                'Z' -> { close(); x = startX; y = startY }
                else -> error("Onbekende opdracht $command")
            }
            if (!smooth) { controlX = x; controlY = y }
        }
    }

    /** Iconen uit Material Icons van Google (Apache-licentie 2.0), in de volgorde van R.array.stickers. */
    private val STICKERS = listOf(
        "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM15.5,11c0.83,0 1.5,-0.67 1.5,-1.5S16.33,8 15.5,8 14,8.67 14,9.5s0.67,1.5 1.5,1.5zM8.5,11c0.83,0 1.5,-0.67 1.5,-1.5S9.33,8 8.5,8 7,8.67 7,9.5 7.67,11 8.5,11zM12,17.5c2.33,0 4.31,-1.46 5.11,-3.5H6.89c0.8,2.04 2.78,3.5 5.11,3.5z",
        "M20,3H4v10c0,2.21 1.79,4 4,4h6c2.21,0 4,-1.79 4,-4v-3h2c1.11,0 2,-0.89 2,-2V5c0,-1.11 -0.89,-2 -2,-2zM20,8h-2V5h2v3zM2,21h18v-2H2v2z",
        "M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z",
        "M1,9l2,2c4.97,-4.97 13.03,-4.97 18,0l2,-2C16.93,2.93 7.08,2.93 1,9zM9,17l3,3 3,-3c-1.65,-1.66 -4.34,-1.66 -6,0zM5,13l2,2c2.76,-2.76 7.24,-2.76 10,0l2,-2C15.14,9.14 8.87,9.14 5,13z",
        "M7,18c-1.1,0 -1.99,0.9 -1.99,2S5.9,22 7,22s2,-0.9 2,-2 -0.9,-2 -2,-2zM1,2v2h2l3.6,7.59 -1.35,2.45c-0.16,0.28 -0.25,0.61 -0.25,0.96 0,1.1 0.9,2 2,2h12v-2H7.42c-0.14,0 -0.25,-0.11 -0.25,-0.25l0.03,-0.12 0.9,-1.63h7.45c0.75,0 1.41,-0.41 1.75,-1.03l3.58,-6.49c0.08,-0.14 0.12,-0.31 0.12,-0.48 0,-0.55 -0.45,-1 -1,-1H5.21l-0.94,-2H1zM17,18c-1.1,0 -1.99,0.9 -1.99,2s0.89,2 1.99,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        "M6.62,10.79c1.44,2.83 3.76,5.14 6.59,6.59l2.2,-2.2c0.27,-0.27 0.67,-0.36 1.02,-0.24 1.12,0.37 2.33,0.57 3.57,0.57 0.55,0 1,0.45 1,1V20c0,0.55 -0.45,1 -1,1 -9.39,0 -17,-7.61 -17,-17 0,-0.55 0.45,-1 1,-1h3.5c0.55,0 1,0.45 1,1 0,1.25 0.2,2.45 0.57,3.57 0.11,0.35 0.03,0.74 -0.25,1.02l-2.2,2.2z",
        "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z",
        "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z",
        "M1,21h22L12,2 1,21zM13,18h-2v-2h2v2zM13,14h-2v-4h2v4z",
        "M7,2v11h3v9l7,-12h-4l4,-8z",
        "M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55 -2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4V7h4V3h-6z",
        "M18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10c0,-1.1 -0.9,-2 -2,-2zM12,17c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2zM15.1,8H8.9V6c0,-1.71 1.39,-3.1 3.1,-3.1 1.71,0 3.1,1.39 3.1,3.1v2z",
        "M12,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4 -4,1.79 -4,4 1.79,4 4,4zM12,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z",
        "M12,3c-4.97,0 -9,4.03 -9,9s4.03,9 9,9 9,-4.03 9,-9c0,-0.46 -0.04,-0.92 -0.1,-1.36 -0.98,1.37 -2.58,2.26 -4.4,2.26 -2.98,0 -5.4,-2.42 -5.4,-5.4 0,-1.81 0.89,-3.42 2.26,-4.4 -0.44,-0.06 -0.9,-0.1 -1.36,-0.1z",
    )

    val stickerCount = STICKERS.size
}