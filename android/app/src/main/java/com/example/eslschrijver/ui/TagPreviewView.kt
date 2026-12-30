package com.example.eslschrijver.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import com.example.eslschrijver.R
import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PartGeometry
import com.example.eslschrijver.design.Stroke
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Voorbeeld van de tag met behuizing. Het ontwerp staat altijd rechtop; de streepjescode op de
 * behuizing laat zien hoe je de tag dan vasthoudt.
 */
class TagPreviewView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** Verschuiving als deel van breedte en hoogte, en de zoomfactor sinds de vorige aanroep. */
    var onTransform: ((dx: Float, dy: Float, zoom: Float, gesture: Int) -> Unit)? = null

    /** Een onderdeel is aangetikt, of null bij een lege plek. */
    var onSelect: ((id: Int?) -> Unit)? = null

    /** Een onderdeel is versleept; alle aanroepen van een sleep hebben hetzelfde nummer. */
    var onPlace: ((id: Int, box: Box, gesture: Int) -> Unit)? = null
    var movable = false

    /** Met twee vingers is het gekozen onderdeel gedraaid; alleen als [twistable] aanstaat. */
    var onTurn: ((id: Int, degrees: Int, gesture: Int) -> Unit)? = null
    var twistable = false

    /** Raster van [PartGeometry.GRID] pixels, waarop slepen vastklikt. */
    private var grid = false

    /** Lijnen van een tekening in pixels van het ontwerp; null als er niet getekend wordt. */
    var strokes: List<Stroke>? = null
        set(value) {
            field = value
            invalidate()
        }
    var penColor = Color.BLACK
    var penWidth = 3
    var onStrokes: (() -> Unit)? = null

    private var bitmap: Bitmap? = null
    private var rotation = 0
    private var barcode = true
    private val screen = RectF()
    private val body = RectF()
    private val bitmapPaint = Paint().apply { isFilterBitmap = false }
    private val casePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(236, 236, 236) }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(160, 170, 176) }
    private val barPaint = Paint().apply { color = Color.rgb(40, 40, 40) }

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val selectionPaint = Paint().apply {
        color = context.getColor(R.color.selection)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(5 * density, 3 * density), 0f)
    }
    private val guidePaint = Paint().apply {
        color = context.getColor(R.color.selection)
        strokeWidth = 1.5f * density
    }
    private val gridPaint = Paint().apply { color = Color.argb(90, 0, 120, 200) }
    private val penPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.selection) }
    private val handleRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private var parts = emptyList<Part>()
    private var ink = emptyMap<Int, Box>()
    private var selectedId: Int? = null
    private var pixel = 0f

    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var gesture = 0
    private var dragged: Part? = null
    private var handle: Pair<Int, Int>? = null
    private var twisted: Part? = null
    private var twistStart = 0f
    private var guideX: Int? = null
    private var guideY: Int? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                onTransform?.invoke(0f, 0f, detector.scaleFactor, gesture)
                return true
            }
        },
    )

    /** Zonder [barcode] is de rand rondom even breed. */
    fun show(
        bitmap: Bitmap, rotation: Int, parts: List<Part>, ink: Map<Int, Box>, selectedId: Int?, grid: Boolean,
        barcode: Boolean = true,
    ) {
        this.barcode = barcode
        this.grid = grid
        this.bitmap = bitmap
        this.rotation = rotation
        this.parts = parts
        this.ink = ink
        this.selectedId = selectedId
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val b = bitmap ?: return
        val rim = b.width.coerceAtLeast(b.height) * 0.056f
        val side = if (barcode) rim / 0.35f else rim
        val landscape = b.width > b.height
        val totalW = b.width + if (landscape) 2 * side else 2 * rim
        val totalH = b.height + if (landscape) 2 * rim else 2 * side
        val scale = min(width / totalW, height / totalH)
        pixel = scale
        val w = b.width * scale
        val h = b.height * scale
        val cx = width / 2f
        val cy = height / 2f
        screen.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        body.set(cx - totalW * scale / 2, cy - totalH * scale / 2, cx + totalW * scale / 2, cy + totalH * scale / 2)
        val corner = 6 * scale
        canvas.drawRoundRect(body, corner, corner, casePaint)
        val border = 3 * scale
        canvas.drawRect(screen.left - border, screen.top - border, screen.right + border, screen.bottom + border, rimPaint)
        if (barcode) drawBarcode(canvas, side * scale)
        canvas.drawBitmap(b, null, screen, bitmapPaint)
        if (grid) drawGrid(canvas, b)
        if (strokes == null) drawSelection(canvas) else drawStrokes(canvas)
    }

    private fun drawGrid(canvas: Canvas, b: Bitmap) {
        for (x in PartGeometry.GRID until b.width step PartGeometry.GRID) {
            canvas.drawLine(screen.left + x * pixel, screen.top, screen.left + x * pixel, screen.bottom, gridPaint)
        }
        for (y in PartGeometry.GRID until b.height step PartGeometry.GRID) {
            canvas.drawLine(screen.left, screen.top + y * pixel, screen.right, screen.top + y * pixel, gridPaint)
        }
    }

    private fun drawStrokes(canvas: Canvas) {
        penPaint.color = penColor
        penPaint.strokeWidth = penWidth * pixel
        canvas.save()
        canvas.clipRect(screen)
        for (stroke in strokes.orEmpty()) {
            val path = Path()
            stroke.forEachIndexed { i, (x, y) ->
                val px = screen.left + x * pixel
                val py = screen.top + y * pixel
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            if (stroke.size == 1) path.rLineTo(0.1f, 0f)
            canvas.drawPath(path, penPaint)
        }
        canvas.restore()
    }

    private fun drawWithPen(event: MotionEvent) {
        val b = bitmap ?: return
        fun point(x: Float, y: Float) = ((x - screen.left) / pixel).coerceIn(0f, b.width.toFloat()) to
            ((y - screen.top) / pixel).coerceIn(0f, b.height.toFloat())
        val all = strokes.orEmpty()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> strokes = all + listOf(listOf(point(event.x, event.y)))
            MotionEvent.ACTION_MOVE -> {
                val line = all.lastOrNull()?.toMutableList() ?: return
                for (i in 0..event.historySize) {
                    val p = if (i < event.historySize) point(event.getHistoricalX(i), event.getHistoricalY(i))
                    else point(event.x, event.y)
                    if (hypot(p.first - line.last().first, p.second - line.last().second) >= 0.7f) line += p
                }
                strokes = all.dropLast(1) + listOf(line)
            }
        }
        onStrokes?.invoke()
    }

    private fun members(part: Part) = if (part.group == 0) listOf(part) else parts.filter { it.group == part.group }

    private fun isFree(part: Part) = members(part).none { it.locked }

    private fun drawBarcode(canvas: Canvas, side: Float) {
        val vertical = rotation % 2 == 0
        val length = (if (vertical) body.height() else body.width()) * 0.6f
        val start = (if (vertical) body.centerY() else body.centerX()) - length / 2
        val near = side * 0.25f
        val far = side * 0.65f
        val unit = length / BARS.sumOf { it.digitToInt() }
        var at = start
        BARS.forEachIndexed { i, c ->
            val size = c.digitToInt() * unit
            if (i % 2 == 0) {
                when (rotation) {
                    0 -> canvas.drawRect(body.left + near, at, body.left + far, at + size, barPaint)
                    1 -> canvas.drawRect(at, body.bottom - far, at + size, body.bottom - near, barPaint)
                    2 -> canvas.drawRect(body.right - far, at, body.right - near, at + size, barPaint)
                    else -> canvas.drawRect(at, body.top + near, at + size, body.top + far, barPaint)
                }
            }
            at += size
        }
    }

    private fun drawSelection(canvas: Canvas) {
        val part = selectedPart() ?: return
        for (member in members(part)) {
            val frame = onScreen(member.box)
            canvas.save()
            canvas.rotate(member.angle.toFloat(), frame.centerX(), frame.centerY())
            canvas.drawRect(frame, selectionPaint)
            canvas.restore()
        }
        val area = onScreen(part.box)
        if (isFree(part)) for ((hx, hy) in handles(part, area)) {
            val (x, y) = handlePoint(area, hx, hy, part.angle)
            canvas.drawCircle(x, y, 7 * density, handleRimPaint)
            canvas.drawCircle(x, y, 5.5f * density, handlePaint)
        }
        guideX?.let {
            val x = screen.left + it * pixel
            canvas.drawLine(x, body.top, x, body.bottom, guidePaint)
        }
        guideY?.let {
            val y = screen.top + it * pixel
            canvas.drawLine(body.left, y, body.right, y, guidePaint)
        }
    }

    private fun selectedPart() = parts.find { it.id == selectedId }

    private fun onScreen(b: Box) = RectF(
        screen.left + b.x * pixel, screen.top + b.y * pixel,
        screen.left + (b.x + b.w) * pixel, screen.top + (b.y + b.h) * pixel,
    )

    /** Hoeken en zijden die een greep krijgen; op kleine onderdelen alleen wat niet in de weg zit. */
    private fun handles(part: Part, area: RectF): List<Pair<Int, Int>> {
        if (part.kind == Part.LINE) {
            return if (area.width() >= area.height()) listOf(-1 to 0, 1 to 0) else listOf(0 to -1, 0 to 1)
        }
        val wide = area.width() / density
        val high = area.height() / density
        return buildList {
            for (hx in intArrayOf(-1, 1)) for (hy in intArrayOf(-1, 1)) add(hx to hy)
            if (high >= 56 && wide >= 36) { add(-1 to 0); add(1 to 0) }
            if (wide >= 56 && high >= 36) { add(0 to -1); add(0 to 1) }
        }
    }

    /** Grepen blijven binnen het voorbeeld, ook als het onderdeel er deels buiten valt. */
    private fun handlePoint(area: RectF, hx: Int, hy: Int, angle: Int): Pair<Float, Float> {
        val edge = 8 * density
        val (dx, dy) = PartGeometry.rotate(hx * area.width() / 2, hy * area.height() / 2, angle)
        val x = area.centerX() + dx
        val y = area.centerY() + dy
        return x.coerceIn(edge, width - edge) to y.coerceIn(edge, height - edge)
    }

    private fun findHandle(x: Float, y: Float): Pair<Int, Int>? {
        val part = selectedPart()?.takeIf(::isFree) ?: return null
        val area = onScreen(part.box)
        val nearest = handles(part, area).minByOrNull { (hx, hy) ->
            val (px, py) = handlePoint(area, hx, hy, part.angle)
            hypot(px - x, py - y)
        } ?: return null
        val (px, py) = handlePoint(area, nearest.first, nearest.second, part.angle)
        val distance = hypot(px - x, py - y)
        // Dichter bij het midden dan bij de greep betekent verplaatsen.
        val toCenter = hypot(area.centerX() - x, area.centerY() - y)
        return nearest.takeIf { distance <= 22 * density && distance < toCenter }
    }

    private fun partAt(x: Float, y: Float): Part? {
        val px = (x - screen.left) / pixel
        val py = (y - screen.top) / pixel
        return parts.lastOrNull { PartGeometry.hits(it, ink[it.id], px, py, 8 * density / pixel) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (pixel <= 0) return false
        if (strokes != null) {
            drawWithPen(event)
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            gesture++
            moved = false
            downX = event.x
            downY = event.y
            handle = findHandle(event.x, event.y)
            dragged = if (handle != null) selectedPart() else partAt(event.x, event.y)
            dragged?.let { if (it.id != selectedId) onSelect?.invoke(it.id) }
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 2 && twistable) {
            twisted = selectedPart()?.takeIf(::isFree)
            twistStart = fingerAngle(event)
        }
        if (twisted != null) twist(event) else if (dragged != null) dragPart(event) else dragPhoto(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (dragged == null && !moved && event.actionMasked == MotionEvent.ACTION_UP) onSelect?.invoke(null)
            dragged = null
            twisted = null
            handle = null
            guideX = null
            guideY = null
            invalidate()
        }
        return true
    }

    /** Na het draaien doet een achtergebleven vinger niets meer. */
    private fun twist(event: MotionEvent) {
        val part = twisted ?: return
        moved = true
        guideX = null
        guideY = null
        if (event.actionMasked != MotionEvent.ACTION_MOVE || event.pointerCount != 2) return
        val degrees = part.degrees + (fingerAngle(event) - twistStart).roundToInt()
        onTurn?.invoke(part.id, PartGeometry.snapAngle(degrees), gesture)
    }

    private fun fingerAngle(event: MotionEvent) = Math.toDegrees(
        atan2((event.getY(1) - event.getY(0)).toDouble(), (event.getX(1) - event.getX(0)).toDouble())
    ).toFloat()

    private fun dragPart(event: MotionEvent) {
        val part = dragged ?: return
        if (event.actionMasked != MotionEvent.ACTION_MOVE) return
        val dx = event.x - downX
        val dy = event.y - downY
        if (!moved && hypot(dx, dy) < touchSlop) return
        moved = true
        if (!isFree(part)) return
        val b = bitmap ?: return
        val grip = handle
        // Op het raster klikt de versleepte zijde vast, of bij verplaatsen de linkerbovenhoek.
        val snap = grid && part.angle == 0
        fun shift(delta: Float, at: Int, size: Int, side: Int?): Int {
            val edge = if (side == 1) at + size else at
            val target = edge + (delta / pixel).roundToInt()
            return (if (snap) PartGeometry.toGrid(target) else target) - edge
        }
        val x = shift(dx, part.box.x, part.box.w, grip?.first)
        val y = shift(dy, part.box.y, part.box.h, grip?.second)
        val placed = if (grip == null && snap) {
            val at = part.box.copy(x = part.box.x + x, y = part.box.y + y)
            PartGeometry.Placed(PartGeometry.keepVisible(at, b.width, b.height))
        } else if (grip == null) {
            PartGeometry.move(part.box, x, y, b.width, b.height, tilted = part.angle != 0)
        } else {
            PartGeometry.resize(
                part.box, grip.first, grip.second, x, y, b.width, b.height, proportional = !part.isText,
                angle = part.angle, largest = part.maxSize(b.width, b.height),
            )
        }
        guideX = placed.guideX
        guideY = placed.guideY
        onPlace?.invoke(part.id, placed.box, gesture)
        invalidate()
    }

    private fun dragPhoto(event: MotionEvent) {
        if (hypot(event.x - downX, event.y - downY) >= touchSlop || event.pointerCount > 1) moved = true
        if (!movable) return
        scaleDetector.onTouchEvent(event)
        // Bij een losgelaten vinger telt die niet meer mee voor het middelpunt.
        val lifted = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        var x = 0f
        var y = 0f
        var count = 0
        for (i in 0 until event.pointerCount) if (i != lifted) {
            x += event.getX(i)
            y += event.getY(i)
            count++
        }
        x /= count
        y /= count
        if (event.actionMasked == MotionEvent.ACTION_MOVE && moved) {
            onTransform?.invoke((x - lastX) / screen.width(), (y - lastY) / screen.height(), 1f, gesture)
        }
        lastX = x
        lastY = y
    }
    private companion object {
        const val BARS = "1211321112311213112123111"
    }
}