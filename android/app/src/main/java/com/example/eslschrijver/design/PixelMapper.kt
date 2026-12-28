package com.example.eslschrijver.design

import com.example.eslschrijver.ble.EslProtocol

/** Kleuren omzetten en draaien, zonder Android-afhankelijkheden zodat het te testen is. */
object PixelMapper {
    const val WHITE = 0xFFFFFFFF.toInt()
    const val BLACK = 0xFF000000.toInt()
    const val RED = 0xFFFF0000.toInt()

    /** Beperkt ARGB-pixels ter plekke tot zwart, wit en eventueel rood. */
    fun quantize(pixels: IntArray, width: Int, dither: Boolean, red: Boolean) {
        if (dither) dither(pixels, width, red) else threshold(pixels, red)
    }

    /** Draait het ontwerp naar de vaste pixelvolgorde van de tag: 128 breed, 250 hoog. */
    fun toTag(pixels: IntArray, width: Int, height: Int, rotation: Int): ByteArray {
        val out = ByteArray(EslProtocol.WIDTH * EslProtocol.HEIGHT)
        for (y in 0 until height) for (x in 0 until width) {
            val color = when (pixels[y * width + x]) {
                BLACK -> EslProtocol.BLACK
                RED -> EslProtocol.RED
                else -> continue
            }
            val tagX: Int
            val tagY: Int
            when (rotation.mod(4)) {
                0 -> { tagX = height - 1 - y; tagY = x }
                1 -> { tagX = width - 1 - x; tagY = height - 1 - y }
                2 -> { tagX = y; tagY = width - 1 - x }
                else -> { tagX = x; tagY = y }
            }
            out[tagY * EslProtocol.WIDTH + tagX] = color
        }
        return out
    }

    private fun threshold(pixels: IntArray, red: Boolean) {
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = p shr 16 and 0xFF
            val g = p shr 8 and 0xFF
            val b = p and 0xFF
            pixels[i] = when {
                red && r > 128 && g < 128 && b < 128 -> RED
                (r * 299 + g * 587 + b * 114) / 1000 < 128 -> BLACK
                else -> WHITE
            }
        }
    }

    private fun dither(pixels: IntArray, width: Int, red: Boolean) {
        val height = pixels.size / width
        val channels = Array(3) { c ->
            FloatArray(pixels.size) { (pixels[it] shr (16 - 8 * c) and 0xFF).toFloat() }
        }
        if (!red) {
            for (i in pixels.indices) {
                val gray = channels[0][i] * 0.299f + channels[1][i] * 0.587f + channels[2][i] * 0.114f
                for (c in channels) c[i] = gray
            }
        }
        val palette = if (red) intArrayOf(BLACK, WHITE, RED) else intArrayOf(BLACK, WHITE)
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            val best = palette.minBy { color ->
                var distance = 0f
                for (c in 0 until 3) {
                    val d = channels[c][i].coerceIn(0f, 255f) - (color shr (16 - 8 * c) and 0xFF)
                    distance += d * d
                }
                distance
            }
            pixels[i] = best
            for (c in 0 until 3) {
                val error = channels[c][i].coerceIn(0f, 255f) - (best shr (16 - 8 * c) and 0xFF)
                val values = channels[c]
                if (x + 1 < width) values[i + 1] += error * 7 / 16
                if (y + 1 < height) {
                    if (x > 0) values[i + width - 1] += error * 3 / 16
                    values[i + width] += error * 5 / 16
                    if (x + 1 < width) values[i + width + 1] += error / 16
                }
            }
        }
    }
}