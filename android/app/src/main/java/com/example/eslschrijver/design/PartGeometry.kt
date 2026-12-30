package com.example.eslschrijver.design

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Rekenwerk voor slepen, maat aanpassen en draaien, zonder Android zodat het te testen is. */
object PartGeometry {
    const val GRID = 10
    private const val SNAP = 4
    private const val MIN_SIZE = 4

    /** Zoveel pixels van een onderdeel blijven altijd in beeld. */
    private const val KEEP_VISIBLE = 8

    /** [guideX] en [guideY] zijn de hulplijnen waarop het onderdeel vastklikt. */
    data class Placed(val box: Box, val guideX: Int? = null, val guideY: Int? = null)

    /** Een schuin onderdeel klikt alleen met zijn midden vast. */
    fun move(start: Box, dx: Int, dy: Int, width: Int, height: Int, tilted: Boolean = false): Placed {
        val (x, guideX) = snapPosition(start.x + dx, start.w, width, tilted)
        val (y, guideY) = snapPosition(start.y + dy, start.h, height, tilted)
        return Placed(keepVisible(start.copy(x = x, y = y), width, height), guideX, guideY)
    }

    /**
     * Versleept een greep. [hx] en [hy] zijn -1, 0 of 1 en wijzen naar de zijde of hoek.
     * Bij [proportional] houdt een hoekgreep de verhouding vast.
     */
    fun resize(
        start: Box, hx: Int, hy: Int, dx: Int, dy: Int, width: Int, height: Int, proportional: Boolean,
        angle: Int = 0, largest: Int = max(width, height),
    ): Placed {
        if (angle != 0) return Placed(resizeTilted(start, hx, hy, dx, dy, proportional, angle, largest))
        if (proportional && hx != 0 && hy != 0) return Placed(scale(start, hx, hy, dx, dy, largest))
        val x = resizeSide(start.x, start.w, hx, dx, width, largest)
        val y = resizeSide(start.y, start.h, hy, dy, height, largest)
        return Placed(Box(x.at, y.at, x.size, y.size), x.guide, y.guide)
    }

    /** Een schuin onderdeel draait om zijn midden; de kant tegenover de greep moet blijven liggen. */
    private fun resizeTilted(
        start: Box, hx: Int, hy: Int, dx: Int, dy: Int, proportional: Boolean, angle: Int, largest: Int,
    ): Box {
        val (x, y) = rotate(dx.toFloat(), dy.toFloat(), -angle)
        val local = if (proportional && hx != 0 && hy != 0) {
            scale(start, hx, hy, x.roundToInt(), y.roundToInt(), largest)
        } else {
            val w = (start.w + hx * x.roundToInt()).coerceIn(min(MIN_SIZE, start.w), largest)
            val h = (start.h + hy * y.roundToInt()).coerceIn(min(MIN_SIZE, start.h), largest)
            Box(if (hx < 0) start.x + start.w - w else start.x, if (hy < 0) start.y + start.h - h else start.y, w, h)
        }
        val centerX = start.x + start.w / 2f
        val centerY = start.y + start.h / 2f
        val (shiftX, shiftY) = rotate(local.x + local.w / 2f - centerX, local.y + local.h / 2f - centerY, angle)
        return local.copy(
            x = (centerX + shiftX - local.w / 2f).roundToInt(), y = (centerY + shiftY - local.h / 2f).roundToInt(),
        )
    }

    /** Draait een verschuiving met de klok mee. */
    fun rotate(x: Float, y: Float, degrees: Int): Pair<Float, Float> {
        val a = Math.toRadians(degrees.toDouble())
        return (x * cos(a) - y * sin(a)).toFloat() to (x * sin(a) + y * cos(a)).toFloat()
    }

    private fun scale(start: Box, hx: Int, hy: Int, dx: Int, dy: Int, limit: Int): Box {
        val w = start.w.toFloat()
        val h = start.h.toFloat()
        val smallest = min(1f, max(MIN_SIZE / w, MIN_SIZE / h))
        val largest = max(1f, min(limit / w, limit / h))
        val factor = (((w + hx * dx) * w + (h + hy * dy) * h) / (w * w + h * h)).coerceIn(smallest, largest)
        val newW = (w * factor).roundToInt().coerceAtLeast(1)
        val newH = (h * factor).roundToInt().coerceAtLeast(1)
        return Box(
            if (hx < 0) start.x + start.w - newW else start.x,
            if (hy < 0) start.y + start.h - newH else start.y,
            newW, newH,
        )
    }

    private data class Side(val at: Int, val size: Int, val guide: Int?)

    private fun resizeSide(at: Int, size: Int, direction: Int, delta: Int, total: Int, largest: Int): Side {
        if (direction == 0) return Side(at, size, null)
        val dragged = (if (direction > 0) at + size else at) + delta
        val target = intArrayOf(0, total / 2, total).minBy { abs(it - dragged) }
        val edge = if (abs(target - dragged) <= SNAP) target else dragged
        val newSize = (if (direction > 0) edge - at else at + size - edge).coerceIn(MIN_SIZE, largest)
        val newAt = if (direction > 0) at else at + size - newSize
        val reached = if (direction > 0) newAt + newSize else newAt
        return Side(newAt, newSize, target.takeIf { it == reached })
    }

    private fun snapPosition(at: Int, size: Int, total: Int, centerOnly: Boolean): Pair<Int, Int?> {
        val center = (total - size) / 2 to total / 2
        val options = if (centerOnly) listOf(center) else listOf(0 to 0, center, total - size to total)
        val (target, guide) = options.minBy { abs(it.first - at) }
        return if (abs(target - at) <= SNAP) target to guide else at to null
    }

    fun keepVisible(box: Box, width: Int, height: Int) = box.copy(
        x = box.x.coerceIn(KEEP_VISIBLE - box.w, width - KEEP_VISIBLE),
        y = box.y.coerceIn(KEEP_VISIBLE - box.h, height - KEEP_VISIBLE),
    )

    /** Andere maat, met het midden op dezelfde plek. */
    fun withSize(box: Box, w: Int, h: Int) = Box(box.x + (box.w - w) / 2, box.y + (box.h - h) / 2, w, h)

    fun turn(part: Part) = turnTo(part, part.degrees + 90)

    /** Bij een oneven aantal kwartslagen zijn breedte en hoogte van het vak verwisseld. */
    fun turnTo(part: Part, degrees: Int): Part {
        val d = degrees.mod(360)
        val turn = if (d % 90 == 0) d / 90 else 0
        val swap = turn % 2 != part.turn % 2
        return part.copy(
            box = if (swap) withSize(part.box, part.box.h, part.box.w) else part.box,
            turn = turn,
            angle = d - turn * 90,
        )
    }

    /** Draait onderdelen samen om hun gezamenlijke midden. */
    fun turnTogether(parts: List<Part>, delta: Int): List<Part> {
        if (parts.size == 1) return listOf(turnTo(parts[0], parts[0].degrees + delta))
        val xs = parts.map { it.box.x + it.box.w / 2f }
        val ys = parts.map { it.box.y + it.box.h / 2f }
        val centerX = (xs.min() + xs.max()) / 2
        val centerY = (ys.min() + ys.max()) / 2
        return parts.mapIndexed { i, part ->
            val turned = turnTo(part, part.degrees + delta)
            val (dx, dy) = rotate(xs[i] - centerX, ys[i] - centerY, delta)
            val b = turned.box
            turned.copy(
                box = b.copy(x = (centerX + dx - b.w / 2f).roundToInt(), y = (centerY + dy - b.h / 2f).roundToInt()),
            )
        }
    }

    /** Dichtstbijzijnde rasterlijn. */
    fun toGrid(at: Int) = (at / GRID.toFloat()).roundToInt() * GRID

    /** Dicht bij een achtste slag klikt een draaiing vast. */
    fun snapAngle(degrees: Int): Int {
        val near = (degrees / 45f).roundToInt() * 45
        return (if (abs(near - degrees) <= SNAP) near else degrees).mod(360)
    }

    /** Vergroot of verkleint een onderdeel met alles erop en verschuift het daarna. */
    fun scale(part: Part, factor: Float, dx: Int, dy: Int): Part {
        fun size(old: Int, largest: Int) = (old * factor).roundToInt().coerceIn(1, largest)
        val largest = if (part.isPicture) Part.MAX_PICTURE else Part.MAX_SIZE
        val b = part.box
        val w = size(b.w, largest)
        val h = size(b.h, largest)
        return part.copy(
            box = Box(
                (dx + (b.x + b.w / 2f) * factor - w / 2f).roundToInt(),
                (dy + (b.y + b.h / 2f) * factor - h / 2f).roundToInt(), w, h,
            ),
            // Naar beneden afgerond, zodat tekst die paste ook blijft passen.
            textSize = (part.textSize * factor).toInt().coerceIn(1, Part.MAX_SIZE),
            strokeWidth = size(part.strokeWidth, Part.MAX_STROKE),
        )
    }

    /** Past een onderdeel aan als de tag van liggend naar staand gaat of andersom. */
    fun refit(part: Part, oldW: Int, oldH: Int, newW: Int, newH: Int): Part {
        val b = part.box
        val w: Int
        val h: Int
        when (part.kind) {
            Part.TEXT -> {
                val largest = max(newW, newH)
                w = refitText(b.w, oldW, newW, largest)
                h = refitText(b.h, oldH, newH, largest)
            }
            // Een lijn wordt korter, maar niet dunner.
            Part.LINE -> {
                w = min(b.w, newW)
                h = min(b.h, newH)
            }
            else -> {
                val fit = min(1f, min(newW / b.w.toFloat(), newH / b.h.toFloat()))
                // Een afbeelding over het hele scherm blijft het hele scherm vullen.
                val covers = part.isPicture && b.x <= 0 && b.y <= 0 && b.x + b.w >= oldW && b.y + b.h >= oldH
                val factor = if (covers) max(newW / b.w.toFloat(), newH / b.h.toFloat()) else fit
                w = (b.w * factor).roundToInt().coerceAtLeast(1)
                h = (b.h * factor).roundToInt().coerceAtLeast(1)
            }
        }
        val centerX = (b.x + b.w / 2f) * newW / oldW
        val centerY = (b.y + b.h / 2f) * newH / oldH
        val box = Box((centerX - w / 2f).roundToInt(), (centerY - h / 2f).roundToInt(), w, h)
        return part.copy(box = keepVisible(box, newW, newH))
    }

    /** Een tekstvak over (bijna) het hele scherm groeit mee; een kleiner vak houdt zijn maat. */
    private fun refitText(size: Int, old: Int, new: Int, largest: Int) =
        if (size >= old * 0.8f) (size * new / old.toFloat()).roundToInt().coerceIn(1, largest)
        else min(size, new)

    /**
     * Raakt een vinger dit onderdeel? Bij tekst telt de getekende tekst [ink], bij een open vorm
     * alleen de rand. Zo blijft de foto daarachter te verslepen.
     */
    fun hits(part: Part, ink: Box?, x: Float, y: Float, slop: Float): Boolean {
        val box = if (part.isText) ink ?: part.box else part.box
        val centerX = part.box.x + part.box.w / 2f
        val centerY = part.box.y + part.box.h / 2f
        val (dx, dy) = rotate(x - centerX, y - centerY, -part.angle)
        val px = centerX + dx
        val py = centerY + dy
        if (!contains(box, px, py, slop)) return false
        return !part.isOpen || !contains(box, px, py, -(part.strokeWidth + slop))
    }

    private fun contains(b: Box, x: Float, y: Float, extra: Float) =
        x >= b.x - extra && x <= b.x + b.w + extra && y >= b.y - extra && y <= b.y + b.h + extra
}
