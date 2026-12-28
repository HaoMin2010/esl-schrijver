package com.example.eslschrijver.design

import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.roundToInt

typealias Stroke = List<Pair<Float, Float>>

/** Vrije tekening. Lijnen worden bewaard in duizendsten van het vak, zodat ze meegroeien. */
object Drawing {
    private const val SCALE = 1000f
    private const val MAX_POINTS = 20_000

    /** Maakt een onderdeel van lijnen in pixels van het ontwerp. */
    fun part(id: Int, strokes: List<Stroke>, color: Int, width: Int): Part {
        val points = strokes.flatten()
        val left = floor(points.minOf { it.first }).toInt()
        val top = floor(points.minOf { it.second }).toInt()
        val w = (ceil(points.maxOf { it.first }).toInt() - left).coerceIn(1, Part.MAX_SIZE)
        val h = (ceil(points.maxOf { it.second }).toInt() - top).coerceIn(1, Part.MAX_SIZE)
        val lines = strokes.joinToString(";") { stroke ->
            stroke.joinToString(" ") { (x, y) ->
                "${((x - left) / w * SCALE).roundToInt()},${((y - top) / h * SCALE).roundToInt()}"
            }
        }
        return Part(id, Part.DRAWING, Box(left, top, w, h), stroke = color, strokeWidth = width, lines = lines)
    }

    /** Lijnen met punten van 0 tot en met 1. */
    fun strokes(lines: String): List<Stroke> {
        var left = MAX_POINTS
        return lines.split(';').map { line ->
            line.split(' ').take(left).mapNotNull { point ->
                val x = point.substringBefore(',').toIntOrNull()
                val y = point.substringAfter(',').toIntOrNull()
                if (x == null || y == null) null else x.coerceIn(0, 1000) / SCALE to y.coerceIn(0, 1000) / SCALE
            }.also { left -= it.size }
        }.filter { it.isNotEmpty() }
    }
}
