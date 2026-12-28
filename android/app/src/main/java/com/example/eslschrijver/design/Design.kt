package com.example.eslschrijver.design

import org.json.JSONArray
import org.json.JSONObject

data class Design(
    val id: String? = null,
    val name: String = "",
    /** Vormen en tekstvakken, achterste eerst. */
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
    val width get() = if (rotation % 2 == 0) LONG_SIDE else SHORT_SIDE
    val height get() = if (rotation % 2 == 0) SHORT_SIDE else LONG_SIDE

    fun toJson(): String = JSONObject()
        .put("name", name).put("parts", JSONArray(parts.map(::partToJson)))
        .put("rotation", rotation).put("dither", dither).put("photoRed", photoRed)
        .put("zoom", zoom.toDouble()).put("offsetX", offsetX.toDouble()).put("offsetY", offsetY.toDouble())
        .toString()

    companion object {
        const val LONG_SIDE = 250
        const val SHORT_SIDE = 122

        /** Rand rond de tekst in ontwerpen van voor de tekstvakken. */
        private const val OLD_MARGIN = 4

        fun fromJson(id: String, json: String): Design {
            val o = JSONObject(json)
            val d = Design(
                id = id,
                name = o.optString("name"),
                rotation = o.optInt("rotation"),
                dither = o.optBoolean("dither", true),
                photoRed = o.optBoolean("photoRed", true),
                zoom = o.optDouble("zoom", 1.0).toFloat(),
                offsetX = o.optDouble("offsetX", 0.0).toFloat(),
                offsetY = o.optDouble("offsetY", 0.0).toFloat(),
            )
            val parts = o.optJSONArray("parts") ?: return d.copy(parts = oldText(o, d))
            return d.copy(parts = List(parts.length()) { partFromJson(parts.getJSONObject(it)) })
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

        private fun partFromJson(o: JSONObject): Part {
            val box = Box(
                o.getInt("x"), o.getInt("y"),
                o.getInt("w").coerceIn(1, Part.MAX_SIZE), o.getInt("h").coerceIn(1, Part.MAX_SIZE),
            )
            return readText(
                o,
                Part(
                    id = o.getInt("id"), kind = o.getInt("kind"), box = box, turn = o.optInt("turn"),
                    fill = o.optInt("fill", Part.NONE), stroke = o.optInt("stroke", Part.NONE),
                    strokeWidth = o.optInt("strokeWidth", 3),
                ),
            )
        }

        private fun readText(o: JSONObject, p: Part) = p.copy(
            text = o.optString("text"),
            textSize = o.optInt("textSize", p.textSize),
            textColor = o.optInt("textColor", p.textColor),
            bold = o.optBoolean("bold", p.bold),
            font = o.optInt("font", p.font),
            horizontal = o.optInt("horizontal", p.horizontal),
            vertical = o.optInt("vertical", p.vertical),
        )
    }
}
