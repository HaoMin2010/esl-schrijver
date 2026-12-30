package com.example.eslschrijver.design

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Design(
    val id: String? = null,
    val name: String = "",
    val format: Format = Format.SMALL,
    /** Alle onderdelen, achterste eerst. */
    val parts: List<Part> = emptyList(),
    /** Kwartslagen met de klok mee; 0 is liggend. */
    val rotation: Int = 0,
    val dither: Boolean = true,
    val photoRed: Boolean = true,
    /** 1 = foto vult precies het hele scherm. */
    val zoom: Float = 1f,
    /** Verschuiving als deel van de schermbreedte en -hoogte. */
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    val width get() = if (rotation % 2 == 0) format.longSide else format.shortSide
    val height get() = if (rotation % 2 == 0) format.shortSide else format.longSide

    val pictures get() = parts.filter { it.isPicture }.map { it.picture }.toSet()

    fun toJson(): String = JSONObject()
        .put("name", name).put("format", format.toString()).put("parts", JSONArray(parts.map(::partToJson)))
        .put("rotation", rotation).put("dither", dither).put("photoRed", photoRed)
        .put("zoom", zoom.toDouble()).put("offsetX", offsetX.toDouble()).put("offsetY", offsetY.toDouble())
        .toString()

    /** Het gebied dat dit ontwerp inneemt op een tag van formaat [target], met zijn eigen verhouding. */
    fun areaOn(target: Format): Box {
        val next = copy(format = target)
        val factor = factorTo(next)
        val w = (width * factor).roundToInt()
        val h = (height * factor).roundToInt()
        return Box((next.width - w) / 2, (next.height - h) / 2, w, h)
    }

    private fun factorTo(next: Design) = min(next.width / width.toFloat(), next.height / height.toFloat())

    /** Maakt het hele ontwerp passend voor een ander formaat. De maat van de foto is nodig om die mee te schalen. */
    fun convert(target: Format, photoWidth: Int = 1, photoHeight: Int = 1): Design {
        if (target == format) return this
        val next = copy(format = target)
        val factor = factorTo(next)
        val area = areaOn(target)
        fun cover(d: Design) = max(d.width / photoWidth.toFloat(), d.height / photoHeight.toFloat())
        return next.copy(
            parts = parts.map { PartGeometry.scale(it, factor, area.x, area.y) },
            zoom = zoom * factor * cover(this) / cover(next),
            offsetX = offsetX * width * factor / next.width,
            offsetY = offsetY * height * factor / next.height,
        )
    }

    /** Het onderdeel met de rest van zijn groep, van achter naar voren. */
    fun members(id: Int): List<Part> {
        val part = parts.find { it.id == id } ?: return emptyList()
        return if (part.group == 0) listOf(part) else parts.filter { it.group == part.group }
    }

    companion object {
        const val MIN_ZOOM = 0.2f
        const val MAX_ZOOM = 10f

        /** Rand rond de tekst in ontwerpen van voor de tekstvakken. */
        private const val OLD_MARGIN = 4
        private const val FAR = 5_000

        /** Een sleutel wordt een bestandsnaam. */
        val PICTURE_KEY = Regex("[A-Za-z0-9-]{1,64}")

        fun fromJson(id: String, json: String): Design {
            val o = JSONObject(json)
            val d = Design(
                id = id,
                name = o.optString("name"),
                format = Format.of(o.optString("format")),
                rotation = o.optInt("rotation").mod(4),
                dither = o.optBoolean("dither", true),
                photoRed = o.optBoolean("photoRed", true),
                zoom = o.optDouble("zoom", 1.0).toFloat().coerceIn(MIN_ZOOM, MAX_ZOOM),
                offsetX = o.optDouble("offsetX", 0.0).toFloat(),
                offsetY = o.optDouble("offsetY", 0.0).toFloat(),
            )
            val parts = o.optJSONArray("parts") ?: return d.copy(parts = oldText(o, d))
            return d.copy(parts = List(parts.length()) { partFromJson(parts.getJSONObject(it)) }.filterNotNull())
        }

        /** Een ontwerp van een eerdere versie had een vaste tekst; die wordt een tekstvak. */
        private fun oldText(o: JSONObject, d: Design): List<Part> {
            if (o.optString("text").isBlank()) return emptyList()
            val box = Box(OLD_MARGIN, OLD_MARGIN, d.width - 2 * OLD_MARGIN, d.height - 2 * OLD_MARGIN)
            return listOf(readText(o, Part(1, Part.TEXT, box, textSize = 32)))
        }

        private fun partToJson(p: Part) = JSONObject()
            .put("id", p.id).put("kind", p.kind).put("turn", p.turn)
            .put("x", p.box.x).put("y", p.box.y).put("w", p.box.w).put("h", p.box.h)
            .put("fill", p.fill).put("stroke", p.stroke).put("strokeWidth", p.strokeWidth)
            .put("text", p.text).put("textSize", p.textSize).put("textColor", p.textColor)
            .put("bold", p.bold).put("font", p.font)
            .put("horizontal", p.horizontal).put("vertical", p.vertical)
            .put("angle", p.angle).put("picture", p.picture).put("sticker", p.sticker)
            .put("pattern", p.look.pattern).put("red", p.look.red)
            .put("brightness", p.look.brightness).put("contrast", p.look.contrast)
            .put("mirror", p.look.mirror).put("invert", p.look.invert).put("mask", p.look.mask)
            .put("code", p.code).put("effect", p.effect).put("effectColor", p.effectColor).put("arc", p.arc)
            .put("lines", p.lines).put("locked", p.locked).put("group", p.group)

        /** Een ontwerp kan van iemand anders komen; vreemde waarden worden daarom begrensd. */
        private fun partFromJson(o: JSONObject): Part? {
            val kind = o.getInt("kind")
            val picture = o.optString("picture")
            if (kind !in Part.RECTANGLE..Part.DRAWING) return null
            if (kind == Part.PICTURE && !PICTURE_KEY.matches(picture)) return null
            val largest = if (kind == Part.PICTURE) Part.MAX_PICTURE else Part.MAX_SIZE
            val box = Box(
                o.getInt("x").coerceIn(-FAR, FAR), o.getInt("y").coerceIn(-FAR, FAR),
                o.getInt("w").coerceIn(1, largest), o.getInt("h").coerceIn(1, largest),
            )
            return readText(
                o,
                Part(
                    id = o.getInt("id"), kind = kind, box = box, turn = o.optInt("turn").mod(4),
                    fill = o.color("fill", Part.NONE), stroke = o.color("stroke", Part.NONE),
                    strokeWidth = o.optInt("strokeWidth", 3).coerceIn(1, Part.MAX_STROKE),
                    angle = o.optInt("angle").mod(360), picture = picture,
                    sticker = o.optInt("sticker").coerceIn(0, Shapes.stickerCount - 1),
                    look = Part.Look(
                        pattern = o.optInt("pattern", PixelMapper.FINE).coerceIn(PixelMapper.NO_PATTERN, PixelMapper.DOTS),
                        red = o.optBoolean("red", true),
                        brightness = o.optInt("brightness").coerceIn(-100, 100),
                        contrast = o.optInt("contrast").coerceIn(-100, 100),
                        mirror = o.optBoolean("mirror"), invert = o.optBoolean("invert"),
                        mask = o.optInt("mask", Part.NONE).coerceIn(Part.NONE, Part.HEXAGON),
                    ),
                    code = o.optInt("code").coerceIn(Codes.QR, Codes.EAN),
                    effect = o.optInt("effect").coerceIn(Part.PLAIN, Part.SHADOW),
                    effectColor = o.color("effectColor", Part.RED),
                    arc = o.optInt("arc").coerceIn(-Part.MAX_ARC, Part.MAX_ARC),
                    lines = o.optString("lines"), locked = o.optBoolean("locked"), group = o.optInt("group"),
                ),
            )
        }

        private fun readText(o: JSONObject, p: Part) = p.copy(
            text = o.optString("text"),
            textSize = o.optInt("textSize", p.textSize).coerceIn(1, Part.MAX_SIZE),
            textColor = o.color("textColor", p.textColor),
            bold = o.optBoolean("bold", p.bold),
            font = o.optInt("font", p.font).coerceIn(0, 2),
            horizontal = o.optInt("horizontal", p.horizontal).coerceIn(0, 2),
            vertical = o.optInt("vertical", p.vertical).coerceIn(0, 2),
        )

        private fun JSONObject.color(key: String, default: Int) =
            optInt(key, default).coerceIn(Part.NONE, Part.CUSTOM + 0xFFFFFF)
    }
}
