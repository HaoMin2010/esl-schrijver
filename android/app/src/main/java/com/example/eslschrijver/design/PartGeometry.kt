package com.example.eslschrijver.design

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Rekenwerk voor slepen, maat aanpassen en draaien, zonder Android zodat het te testen is. */
object PartGeometry {
    private const val SNAP = 4
    private const val MIN_SIZE = 4

    /** Zoveel pixels van een onderdeel blijven altijd in beeld. */
    private const val KEEP_VISIBLE = 8

    /** [guideX] en [guideY] zijn de hulplijnen waarop het onderdeel vastklikt. */
    data class Placed(val box: Box, val guideX: Int? = null, val guideY: Int? = null)

    fun move(start: Box, dx: Int, dy: Int, width: Int, height: Int): Placed {
        val (x, guideX) = snapPosition(start.x + dx, start.w, width)
        val (y, guideY) = snapPosition(start.y + dy, start.h, height)
        return Placed(keepVisible(start.copy(x = x, y = y), width, height), guideX, guideY)
    }

    /**
     * Versleept een greep. [hx] en [hy] zijn -1, 0 of 1 en wijzen naar de zijde of hoek.
     * Bij [proportional] houdt een hoekgreep de verhouding vast.
     */
    fun resize(
        start: Box, hx: Int, hy: Int, dx: Int, dy: Int, width: Int, height: Int, proportional: Boolean,
    ): Placed {
        if (proportional && hx != 0 && hy != 0) return Placed(scale(start, hx, hy, dx, dy))
        val x = resizeSide(start.x, start.w, hx, dx, width)
        val y = resizeSide(start.y, start.h, hy, dy, height)
        return Placed(Box(x.at, y.at, x.size, y.size), x.guide, y.guide)
    }

    private fun scale(start: Box, hx: Int, hy: Int, dx: Int, dy: Int): Box {
        val w = start.w.toFloat()
        val h = start.h.toFloat()
        val smallest = min(1f, max(MIN_SIZE / w, MIN_SIZE / h))
        val largest = max(1f, min(Part.MAX_SIZE / w, Part.MAX_SIZE / h))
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

    private fun resizeSide(at: Int, size: Int, direction: Int, delta: Int, total: Int): Side {
        if (direction == 0) return Side(at, size, null)
        val dragged = (if (direction > 0) at + size else at) + delta
        val target = intArrayOf(0, total / 2, total).minBy { abs(it - dragged) }
        val edge = if (abs(target - dragged) <= SNAP) target else dragged
        val newSize = (if (direction > 0) edge - at else at + size - edge).coerceIn(MIN_SIZE, Part.MAX_SIZE)
        val newAt = if (direction > 0) at else at + size - newSize
        val reached = if (direction > 0) newAt + newSize else newAt
        return Side(newAt, newSize, target.takeIf { it == reached })
    }

    private fun snapPosition(at: Int, size: Int, total: Int): Pair<Int, Int?> {
        val options = listOf(0 to 0, (total - size) / 2 to total / 2, total - size to total)
        val (target, guide) = options.minBy { abs(it.first - at) }
        return if (abs(target - at) <= SNAP) target to guide else at to null
    }

    fun keepVisible(box: Box, width: Int, height: Int) = box.copy(
        x = box.x.coerceIn(KEEP_VISIBLE - box.w, width - KEEP_VISIBLE),
        y = box.y.coerceIn(KEEP_VISIBLE - box.h, height - KEEP_VISIBLE),
    )

    /** Andere maat, met het midden op dezelfde plek. */
    fun withSize(box: Box, w: Int, h: Int) = Box(box.x + (box.w - w) / 2, box.y + (box.h - h) / 2, w, h)

    fun turn(part: Part) = part.copy(
        box = withSize(part.box, part.box.h, part.box.w),
        turn = (part.turn + 1) % 4,
    )

    /** Past een onderdeel aan als de tag van liggend naar staand gaat of andersom. */
    fun refit(part: Part, oldW: Int, oldH: Int, newW: Int, newH: Int): Part {
        val b = part.box
        val w: Int
        val h: Int
        when (part.kind) {
            Part.TEXT -> {
                w = refitText(b.w, oldW, newW)
                h = refitText(b.h, oldH, newH)
            }
            // Een lijn wordt korter, maar niet dunner.
            Part.LINE -> {
                w = min(b.w, newW)
                h = min(b.h, newH)
            }
            else -> {
                val factor = min(1f, min(newW / b.w.toFloat(), newH / b.h.toFloat()))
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
    private fun refitText(size: Int, old: Int, new: Int) =
        if (size >= old * 0.8f) (size * new / old.toFloat()).roundToInt().coerceIn(1, Part.MAX_SIZE)
        else min(size, new)

    /**
     * Raakt een vinger dit onderdeel? Bij tekst telt de getekende tekst [ink], bij een open vorm
     * alleen de rand. Zo blijft de foto daarachter te verslepen.
     */
    fun hits(part: Part, ink: Box?, x: Float, y: Float, slop: Float): Boolean {
        val box = if (part.isText) ink ?: part.box else part.box
        if (!contains(box, x, y, slop)) return false
        val open = !part.isText && part.kind != Part.LINE && part.fill == Part.NONE
        return !open || !contains(box, x, y, -(part.strokeWidth + slop))
    }

    private fun contains(b: Box, x: Float, y: Float, extra: Float) =
        x >= b.x - extra && x <= b.x + b.w + extra && y >= b.y - extra && y <= b.y + b.h + extra
}
