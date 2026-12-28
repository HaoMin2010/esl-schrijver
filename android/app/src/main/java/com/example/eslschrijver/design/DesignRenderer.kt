package com.example.eslschrijver.design

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.eslschrijver.ble.EslProtocol
import kotlin.math.max
import kotlin.math.min

/** Tekent een ontwerp precies zoals de tag het toont: alleen zwart, wit en rood. */
object DesignRenderer {
    /** [ink] is waar tekst echt staat; [overflow] zijn tekstvakken waar de tekst niet in past. */
    data class Result(val bitmap: Bitmap, val ink: Map<Int, Box>, val overflow: Set<Int>)

    fun render(design: Design, photo: Bitmap?): Result {
        val bitmap = Bitmap.createBitmap(design.width, design.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        if (photo != null) {
            canvas.drawBitmap(photo, photoMatrix(design, photo), Paint(Paint.FILTER_BITMAP_FLAG))
            val pixels = bitmap.pixels()
            PixelMapper.quantize(pixels, bitmap.width, design.dither, design.photoRed)
            bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }
        val ink = mutableMapOf<Int, Box>()
        val overflow = mutableSetOf<Int>()
        design.parts.forEach { drawPart(canvas, it, ink, overflow) }
        return Result(bitmap, ink, overflow)
    }

    fun encode(design: Design, photo: Bitmap?): ByteArray {
        val bitmap = render(design, photo).bitmap
        return EslProtocol.encodeImage(
            PixelMapper.toTag(bitmap.pixels(), bitmap.width, bitmap.height, design.rotation)
        )
    }

    private fun photoMatrix(design: Design, photo: Bitmap): Matrix {
        val cover = max(design.width / photo.width.toFloat(), design.height / photo.height.toFloat())
        val scale = cover * design.zoom
        return Matrix().apply {
            setScale(scale, scale)
            postTranslate(
                (design.width - photo.width * scale) / 2 + design.offsetX * design.width,
                (design.height - photo.height * scale) / 2 + design.offsetY * design.height,
            )
        }
    }

    private fun drawPart(canvas: Canvas, part: Part, ink: MutableMap<Int, Box>, overflow: MutableSet<Int>) {
        val b = part.box
        val sideways = part.turn % 2 == 1
        val w = (if (sideways) b.h else b.w).toFloat()
        val h = (if (sideways) b.w else b.h).toFloat()
        canvas.save()
        canvas.translate(b.x + b.w / 2f, b.y + b.h / 2f)
        canvas.rotate(90f * part.turn)
        canvas.translate(-w / 2, -h / 2)
        if (part.isText) drawText(canvas, part, w, h, ink, overflow) else drawShape(canvas, part, w, h)
        canvas.restore()
    }

    private fun drawShape(canvas: Canvas, part: Part, w: Float, h: Float) {
        val path = Path().apply {
            when (part.kind) {
                Part.ROUNDED -> min(14f, min(w, h) / 3).let { addRoundRect(0f, 0f, w, h, it, it, Path.Direction.CW) }
                Part.OVAL -> addOval(0f, 0f, w, h, Path.Direction.CW)
                Part.TRIANGLE -> {
                    moveTo(w / 2, 0f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                else -> addRect(0f, 0f, w, h, Path.Direction.CW)
            }
        }
        val paint = Paint().apply { isAntiAlias = false }
        if (part.fill != Part.NONE) {
            paint.color = color(part.fill)
            canvas.drawPath(path, paint)
        }
        if (part.stroke != Part.NONE && part.kind != Part.LINE) {
            // Dubbel zo dik en beperkt tot de vorm: de rand valt dan altijd binnen de vorm.
            // Niet met clipPath, want dat verzacht de randen en geeft kleuren die de tag niet kent.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * part.strokeWidth
            val outline = Path()
            paint.getFillPath(path, outline)
            outline.op(path, Path.Op.INTERSECT)
            paint.style = Paint.Style.FILL
            paint.color = color(part.stroke)
            canvas.drawPath(outline, paint)
        }
    }

    private fun drawText(
        canvas: Canvas, part: Part, w: Float, h: Float, ink: MutableMap<Int, Box>, overflow: MutableSet<Int>,
    ) {
        if (part.text.isBlank()) return
        val family = when (part.font) {
            1 -> Typeface.SERIF
            2 -> Typeface.MONOSPACE
            else -> Typeface.SANS_SERIF
        }
        // Zonder anti-aliasing: grijze randen kan e-paper niet tonen.
        val paint = TextPaint().apply {
            isAntiAlias = false
            isSubpixelText = false
            textSize = part.textSize.toFloat()
            typeface = Typeface.create(family, if (part.bold) Typeface.BOLD else Typeface.NORMAL)
            color = color(part.textColor)
        }
        val alignment = when (part.horizontal) {
            0 -> Layout.Alignment.ALIGN_NORMAL
            2 -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }
        val layout = StaticLayout.Builder
            .obtain(part.text, 0, part.text.length, paint, w.toInt().coerceAtLeast(1))
            .setAlignment(alignment)
            .setIncludePad(false)
            .build()
        val space = h.toInt() - layout.height
        val top = when {
            space < 0 || part.vertical == 0 -> 0
            part.vertical == 2 -> space
            else -> space / 2
        }
        if (space < 0) overflow += part.id
        val lines = 0 until layout.lineCount
        val area = RectF(
            lines.minOf { layout.getLineLeft(it) }, top.toFloat(),
            lines.maxOf { layout.getLineRight(it) }, (top + layout.height).toFloat(),
        )
        val turned = Matrix().apply {
            setTranslate(-w / 2, -h / 2)
            postRotate(90f * part.turn)
            postTranslate(part.box.x + part.box.w / 2f, part.box.y + part.box.h / 2f)
        }
        turned.mapRect(area)
        ink[part.id] = Box(area.left.toInt(), area.top.toInt(), area.width().toInt(), area.height().toInt())
        canvas.translate(0f, top.toFloat())
        layout.draw(canvas)
    }

    private fun color(index: Int) = when (index) {
        Part.RED -> PixelMapper.RED
        Part.WHITE -> PixelMapper.WHITE
        else -> PixelMapper.BLACK
    }
    private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
}