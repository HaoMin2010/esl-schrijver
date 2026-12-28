package com.example.eslschrijver.ble

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Bewaart lampjesprogramma's en waar je mee bezig was. */
class LedStore(context: Context) {
    private val prefs = context.getSharedPreferences("led", Context.MODE_PRIVATE)

    var current: LedProgram
        get() = prefs.getString("current", null)?.let(::parse) ?: LedProgram()
        set(value) = prefs.edit().putString("current", toJson(value).toString()).apply()

    fun list(): List<LedProgram> = try {
        val all = JSONArray(prefs.getString("programs", "[]"))
        List(all.length()) { parse(all.getJSONObject(it).toString()) }.filterNotNull()
    } catch (_: JSONException) {
        emptyList()
    }

    /** Een programma met dezelfde naam wordt vervangen. */
    fun save(program: LedProgram) = write(list().filter { it.name != program.name } + program)

    fun delete(name: String) = write(list().filter { it.name != name })

    private fun write(programs: List<LedProgram>) =
        prefs.edit().putString("programs", JSONArray(programs.sortedBy { it.name.lowercase() }.map(::toJson)).toString())
            .apply()

    private fun toJson(p: LedProgram) = JSONObject()
        .put("name", p.name).put("loop", p.loop).put("walk", p.walk)
        .put("blocks", JSONArray(p.blocks.map {
            JSONObject().put("kind", it.kind.name).put("color", it.color).put("amount", it.amount).put("text", it.text)
        }))

    private fun parse(json: String): LedProgram? = try {
        val o = JSONObject(json)
        val blocks = o.getJSONArray("blocks")
        LedProgram(
            o.optString("name"),
            List(blocks.length()) {
                val b = blocks.getJSONObject(it)
                LedBlock(
                    LedBlock.Kind.valueOf(b.getString("kind")), b.optInt("color", 1).coerceIn(1, LedBlock.RANDOM),
                    b.optInt("amount", 1).coerceIn(1, LedBlock.MAX_REPEAT), b.optString("text"),
                )
            },
            o.optBoolean("loop", true), o.optBoolean("walk"),
        ).takeIf { LedProgram.isValid(it.blocks) }
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
