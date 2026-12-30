package com.example.eslschrijver.design

import com.example.eslschrijver.ble.EslProtocol
import com.example.eslschrijver.ble.LargeProtocol
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max

/** Kleuren omzetten en draaien, zonder Android-afhankelijkheden zodat het te testen is. */
object PixelMapper {
    const val WHITE = 0xFFFFFFFF.toInt()
    const val BLACK = 0xFF000000.toInt()
    const val RED = 0xFFFF0000.toInt()

    /** Manieren om een afbeelding om te zetten. */
    const val NO_PATTERN = 0
    const val FINE = 1
    const val GRID = 2
    const val DOTS = 3

    private val BAYER = IntArray(64) { i ->
        val x = i % 8
        val y = i / 8
        (0 until 3).fold(0) { sum, bit ->
            sum or (((x xor y) shr bit and 1) shl (5 - 2 * bit)) or ((y shr bit and 1) shl (4 - 2 * bit))
        }
    }

    fun quantize(pixels: IntArray, width: Int, pattern: Int, red: Boolean) {
        if (pattern != GRID && pattern != DOTS) return quantize(pixels, width, pattern == FINE, red)
        for (i in pixels.indices) {
            val threshold = if (pattern == GRID) grid(i % width, i / width) else dots(i % width, i / width)
            pixels[i] = mix(pixels[i], threshold, red)
        }
    }

    /** Bootst alle kleuren die de tag niet kent na met een vast stippenpatroon. */
    fun stipple(pixels: IntArray, width: Int) {
        for (i in pixels.indices) {
            val p = pixels[i]
            if (p != WHITE && p != BLACK && p != RED) pixels[i] = mix(p, grid(i % width, i / width), true)
        }
    }

    private fun grid(x: Int, y: Int) = (BAYER[y % 8 * 8 + x % 8] + 0.5f) / 64

    /** Ronde stippen die groeien, zoals in een oude krant. */
    private fun dots(x: Int, y: Int): Float {
        val step = 2 * PI / 6
        return (0.5 + (cos(x * step) + cos(y * step)) / 4).toFloat().coerceIn(0.01f, 0.99f)
    }

    /** Verdeelt een kleur over rood, wit en zwart; [threshold] kiest welke deze pixel wordt. */
    private fun mix(color: Int, threshold: Float, red: Boolean): Int {
        val r = (color shr 16 and 0xFF) / 255f
        val g = (color shr 8 and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val redPart = if (red) (r - max(g, b)).coerceAtLeast(0f) else 0f
        val whitePart = r * 0.299f + g * 0.587f + b * 0.114f - redPart * 0.299f
        return when {
            threshold < redPart -> RED
            threshold < redPart + whitePart -> WHITE
            else -> BLACK
        }
    }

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

    /** Hetzelfde voor de grote tag: 400 breed, 300 hoog, zonder draaiing gelijk aan het ontwerp. */
    fun toLargeTag(pixels: IntArray, width: Int, height: Int, rotation: Int): ByteArray {
        val out = ByteArray(LargeProtocol.WIDTH * LargeProtocol.HEIGHT)
        for (y in 0 until height) for (x in 0 until width) {
            val color = when (pixels[y * width + x]) {
                BLACK -> EslProtocol.BLACK
                RED -> EslProtocol.RED
                else -> continue
            }
            val tagX: Int
            val tagY: Int
            when (rotation.mod(4)) {
                0 -> { tagX = x; tagY = y }
                1 -> { tagX = height - 1 - y; tagY = x }
                2 -> { tagX = width - 1 - x; tagY = height - 1 - y }
                else -> { tagX = y; tagY = width - 1 - x }
            }
            out[tagY * LargeProtocol.WIDTH + tagX] = color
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