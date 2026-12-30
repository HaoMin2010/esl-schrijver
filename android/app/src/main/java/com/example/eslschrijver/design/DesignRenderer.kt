package com.example.eslschrijver.design

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.eslschrijver.ble.EslProtocol
import com.example.eslschrijver.ble.LargeProtocol
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Tekent een ontwerp precies zoals de tag het toont: alleen zwart, wit en rood. */
object DesignRenderer {
    /**
     * [ink] is waar tekst echt staat; [overflow] zijn vakken waar de tekst of code niet
     * in past, [invalid] codes waarvan de inhoud niet klopt.
     */
    class Result(val bitmap: Bitmap) {
        val ink = mutableMapOf<Int, Box>()
        val overflow = mutableSetOf<Int>()
        val invalid = mutableSetOf<Int>()
    }

    fun render(
        design: Design, photo: Bitmap?, pictures: Map<String, Bitmap> = emptyMap(),
        now: LocalDateTime = LocalDateTime.now(),
    ): Result {
        val bitmap = Bitmap.createBitmap(design.width, design.height, Bitmap.Config.ARGB_8888)
        val result = Result(bitmap)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        if (photo != null) {
            canvas.drawBitmap(photo, photoMatrix(design, photo), Paint(Paint.FILTER_BITMAP_FLAG))
            val pixels = bitmap.pixels()
            PixelMapper.quantize(pixels, bitmap.width, design.dither, design.photoRed)
            bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }
        design.parts.forEach { part ->
            if (part.isPicture) {
                pictures[part.picture]?.let { canvas.drawBitmap(pictureLayer(design, part, it), 0f, 0f, null) }
            } else {
                drawPart(canvas, part, result, now)
            }
        }
        val pixels = bitmap.pixels()
        PixelMapper.stipple(pixels, bitmap.width)
        bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return result
    }

    /** De pixels voor een tag van formaat [format]; een ontwerp voor een ander formaat krijgt witte randen. */
    fun pixelsFor(format: Format, design: Design, photo: Bitmap?, pictures: Map<String, Bitmap>): IntArray {
        val fitted = design.convert(format, photo?.width ?: 1, photo?.height ?: 1)
        val pixels = render(fitted, photo, pictures).bitmap.pixels()
        if (format == design.format) return pixels
        val area = design.areaOn(format)
        for (i in pixels.indices) {
            val x = i % fitted.width - area.x
            val y = i / fitted.width - area.y
            if (x !in 0 until area.w || y !in 0 until area.h) pixels[i] = PixelMapper.WHITE
        }
        return pixels
    }

    fun encode(format: Format, design: Design, photo: Bitmap?, pictures: Map<String, Bitmap>): ByteArray {
        val pixels = pixelsFor(format, design, photo, pictures)
        val size = design.copy(format = format)
        return if (format == Format.LARGE) {
            LargeProtocol.encodeImage(PixelMapper.toLargeTag(pixels, size.width, size.height, design.rotation))
        } else {
            EslProtocol.encodeImage(PixelMapper.toTag(pixels, size.width, size.height, design.rotation))
        }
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

    private fun drawPart(canvas: Canvas, part: Part, result: Result, now: LocalDateTime) {
        val (w, h) = ownSize(part)
        canvas.save()
        place(canvas, part, w, h)
        when (part.kind) {
            Part.TEXT -> drawText(canvas, part, w, h, result, now)
            Part.CODE -> drawCode(canvas, part, w, h, result)
            Part.DRAWING -> drawLines(canvas, part, w, h)
            else -> drawShape(canvas, part, w, h)
        }
        canvas.restore()
    }

    /** Breedte en hoogte voordat het onderdeel gedraaid is. */
    private fun ownSize(part: Part): Pair<Float, Float> {
        val w = part.box.w.toFloat()
        val h = part.box.h.toFloat()
        return if (part.turn % 2 == 1) h to w else w to h
    }

    private fun place(canvas: Canvas, part: Part, w: Float, h: Float) {
        canvas.translate(part.box.x + part.box.w / 2f, part.box.y + part.box.h / 2f)
        canvas.rotate(part.degrees.toFloat())
        canvas.translate(-w / 2, -h / 2)
    }

    /** Een afbeelding krijgt een eigen laag, want elke afbeelding heeft zijn eigen omzetting. */
    private fun pictureLayer(design: Design, part: Part, picture: Bitmap): Bitmap {
        val layer = Bitmap.createBitmap(design.width, design.height, Bitmap.Config.ARGB_8888)
        val (w, h) = ownSize(part)
        val look = part.look
        // De afbeelding vult het vak; wat er buiten valt, wordt aan beide kanten afgesneden.
        val scale = max(w / picture.width, h / picture.height)
        val matrix = Matrix().apply {
            setTranslate(-picture.width / 2f, -picture.height / 2f)
            postScale(if (look.mirror) -scale else scale, scale)
            postTranslate(w / 2, h / 2)
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            isAntiAlias = false
            shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
            colorFilter = ColorMatrixColorFilter(lookMatrix(look))
        }
        Canvas(layer).apply {
            place(this, part, w, h)
            drawPath(Shapes.path(look.mask, w, h), paint)
        }
        val pixels = layer.pixels()
        val visible = BooleanArray(pixels.size) { pixels[it] ushr 24 >= 128 }
        for (i in pixels.indices) if (!visible[i]) pixels[i] = PixelMapper.WHITE
        PixelMapper.quantize(pixels, layer.width, look.pattern, look.red)
        for (i in pixels.indices) if (!visible[i]) pixels[i] = Color.TRANSPARENT
        layer.setPixels(pixels, 0, layer.width, 0, 0, layer.width, layer.height)
        return layer
    }

    private fun lookMatrix(look: Part.Look): ColorMatrix {
        val contrast = if (look.contrast < 0) 1 + look.contrast / 100f else 1 + look.contrast / 50f
        val factor = if (look.invert) -contrast else contrast
        val shift = 127.5f * (1 - factor) + look.brightness * 1.5f
        return ColorMatrix(
            floatArrayOf(
                factor, 0f, 0f, 0f, shift,
                0f, factor, 0f, 0f, shift,
                0f, 0f, factor, 0f, shift,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    }

    private fun drawShape(canvas: Canvas, part: Part, w: Float, h: Float) {
        val path = Shapes.path(part.kind, w, h, part.sticker)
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

    /** Elk vakje is een heel aantal pixels, anders is de code niet te scannen. */
    private fun drawCode(canvas: Canvas, part: Part, w: Float, h: Float, result: Result) {
        val paint = Paint().apply { isAntiAlias = false }
        paint.color = PixelMapper.WHITE
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = PixelMapper.BLACK
        val matrix = Codes.matrix(part.code, part.text)
        val qr = part.code == Codes.QR
        val module = when {
            matrix == null -> 0
            qr -> min(w.toInt() / matrix.width, h.toInt() / matrix.height)
            else -> w.toInt() / matrix.width
        }
        if (matrix == null) result.invalid += part.id
        else if (module < if (qr) 2 else 1) result.overflow += part.id
        if (matrix == null || module == 0) {
            // Een leeg kader laat zien dat er nog geen code te maken is.
            paint.style = Paint.Style.STROKE
            canvas.drawRect(0f, 0f, w - 1, h - 1, paint)
            return
        }
        val tall = if (qr) module else h.toInt()
        val left = (w.toInt() - matrix.width * module) / 2
        val top = (h.toInt() - matrix.height * tall) / 2
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix.get(x, y)) {
            val px = (left + x * module).toFloat()
            val py = (top + y * tall).toFloat()
            canvas.drawRect(px, py, px + module, py + tall, paint)
        }
    }

    private fun drawLines(canvas: Canvas, part: Part, w: Float, h: Float) {
        val paint = Paint().apply {
            isAntiAlias = false
            style = Paint.Style.STROKE
            strokeWidth = part.strokeWidth.toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = color(part.stroke)
        }
        for (stroke in Drawing.strokes(part.lines)) {
            val path = Path()
            stroke.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * w, y * h) else path.lineTo(x * w, y * h) }
            // Een losse stip heeft ook een lijntje nodig.
            if (stroke.size == 1) path.rLineTo(0.01f, 0f)
            canvas.drawPath(path, paint)
        }
    }

    /** Tekent tekst, met zo nodig eerst de rand of schaduw erachter. */
    private fun withEffect(canvas: Canvas, part: Part, paint: Paint, draw: () -> Unit) {
        if (part.effect != Part.PLAIN && part.effectColor != Part.NONE) {
            paint.color = color(part.effectColor)
            canvas.save()
            if (part.effect == Part.OUTLINE) {
                paint.style = Paint.Style.STROKE
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeWidth = 2f * max(1, part.textSize / 14)
            } else {
                val shift = max(1, part.textSize / 14).toFloat()
                canvas.translate(shift, shift)
            }
            draw()
            canvas.restore()
            paint.style = Paint.Style.FILL
        }
        paint.color = color(part.textColor)
        draw()
    }

    /** Tekst langs een cirkel, met de hele boog in het midden van het vak. */
    private fun drawArc(canvas: Canvas, part: Part, text: String, paint: TextPaint, w: Float, h: Float): RectF {
        val sweep = abs(part.arc).toFloat()
        val turn = Math.toRadians(sweep.toDouble()).toFloat()
        val metrics = paint.fontMetrics
        val up = part.arc > 0
        // Naar beneden wijzen de letters naar het midden; korte tekst krijgt dan extra ruimte ertussen.
        val missing = -metrics.ascent * 1.2f * turn - paint.measureText(text)
        if (!up && missing > 0) paint.letterSpacing = missing / text.length / paint.textSize
        val radius = paint.measureText(text).coerceAtLeast(1f) / turn
        // Afstand van het midden van de cirkel tot de buitenste en binnenste rand van de letters.
        val outer = if (up) radius - metrics.ascent else radius + metrics.descent
        val inner = (if (up) radius - metrics.descent else radius + metrics.ascent).coerceAtLeast(0f)
        val half = Math.toRadians(min(sweep / 2, 180f).toDouble())
        val wide = if (sweep >= 180) outer else (outer * sin(half)).toFloat()
        val far = cos(half).toFloat().let { if (it > 0) inner * it else outer * it }
        // Gezien vanuit het midden van de cirkel; bij een boog naar beneden gespiegeld.
        val top = if (up) -outer else far
        val bottom = if (up) -far else outer
        val centerY = h / 2 - (top + bottom) / 2
        val circle = RectF(w / 2 - radius, centerY - radius, w / 2 + radius, centerY + radius)
        val path = Path().apply {
            if (up) addArc(circle, -90 - sweep / 2, sweep) else addArc(circle, 90 + sweep / 2, -sweep)
        }
        withEffect(canvas, part, paint) { canvas.drawTextOnPath(text, path, 0f, 0f, paint) }
        return RectF(w / 2 - wide, centerY + top, w / 2 + wide, centerY + bottom)
    }

    private fun drawText(canvas: Canvas, part: Part, w: Float, h: Float, result: Result, now: LocalDateTime) {
        if (part.text.isBlank()) return
        val text = DateText.fill(part.text, now)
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
        if (part.arc != 0) {
            val area = drawArc(canvas, part, text.trim().replace('\n', ' '), paint, w, h)
            if (area.width() > w + 1 || area.height() > h + 1) result.overflow += part.id
            result.ink[part.id] = inkBox(part, area, w, h)
            return
        }
        val alignment = when (part.horizontal) {
            0 -> Layout.Alignment.ALIGN_NORMAL
            2 -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, w.toInt().coerceAtLeast(1))
            .setAlignment(alignment)
            .setIncludePad(false)
            .build()
        val space = h.toInt() - layout.height
        val top = when {
            space < 0 || part.vertical == 0 -> 0
            part.vertical == 2 -> space
            else -> space / 2
        }
        if (space < 0) result.overflow += part.id
        val lines = 0 until layout.lineCount
        val area = RectF(
            lines.minOf { layout.getLineLeft(it) }, top.toFloat(),
            lines.maxOf { layout.getLineRight(it) }, (top + layout.height).toFloat(),
        )
        result.ink[part.id] = inkBox(part, area, w, h)
        canvas.translate(0f, top.toFloat())
        withEffect(canvas, part, paint) { layout.draw(canvas) }
    }

    /** Zet een gebied in het vak om naar pixels van het ontwerp, op de vrije hoek na. */
    private fun inkBox(part: Part, area: RectF, w: Float, h: Float): Box {
        val turned = Matrix().apply {
            setTranslate(-w / 2, -h / 2)
            postRotate(90f * part.turn)
            postTranslate(part.box.x + part.box.w / 2f, part.box.y + part.box.h / 2f)
        }
        turned.mapRect(area)
        return Box(area.left.toInt(), area.top.toInt(), area.width().toInt(), area.height().toInt())
    }

    fun color(index: Int) = when {
        index >= Part.CUSTOM -> index - Part.CUSTOM or PixelMapper.BLACK
        index == Part.RED -> PixelMapper.RED
        index == Part.WHITE -> PixelMapper.WHITE
        else -> PixelMapper.BLACK
    }
    private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
}