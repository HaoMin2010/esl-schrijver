package com.example.eslschrijver.ble

import android.content.Context
import androidx.core.content.edit
import com.example.eslschrijver.design.Format
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Een gekoppelde tag. [code] is de naam die hij uitzendt (ATC_ of TLSR-), [name] de eigen naam of leeg. */
data class KnownTag(val address: String, val code: String, val name: String = "", val selected: Boolean = true) {
    val label get() = name.ifEmpty { code }
    val format get() = if (code.startsWith(LargeProtocol.NAME_PREFIX, ignoreCase = true)) Format.LARGE else Format.SMALL
}

/** Bewaart de gekoppelde tags, met hun eigen naam en vinkje. */
class TagStore(context: Context) {

    private val prefs = context.getSharedPreferences("tag", Context.MODE_PRIVATE)
    private val _tags = MutableStateFlow(load())
    val tags: StateFlow<List<KnownTag>> = _tags

    val selected get() = _tags.value.filter { it.selected }

    /** Een tag die al in de lijst staat, houdt zijn eigen naam. */
    fun add(address: String, code: String) {
        if (_tags.value.any { it.address == address }) {
            change(address) { it.copy(code = code, selected = true) }
        } else {
            save(_tags.value + KnownTag(address, code))
        }
    }

    fun select(address: String, on: Boolean) = change(address) { it.copy(selected = on) }

    fun rename(address: String, name: String) =
        change(address) { it.copy(name = if (name == it.code) "" else name) }

    fun remove(address: String) = save(_tags.value.filter { it.address != address })

    private fun change(address: String, edit: (KnownTag) -> KnownTag) =
        save(_tags.value.map { if (it.address == address) edit(it) else it })

    private fun save(tags: List<KnownTag>) {
        if (tags == _tags.value) return
        val json = JSONArray()
        for (tag in tags) {
            json.put(
                JSONObject().put("address", tag.address).put("code", tag.code)
                    .put("name", tag.name).put("selected", tag.selected)
            )
        }
        prefs.edit { putString("tags", json.toString()) }
        _tags.value = tags
    }

    private fun load(): List<KnownTag> {
        val stored = prefs.getString("tags", null) ?: return loadSingle()
        return try {
            val json = JSONArray(stored)
            List(json.length()) {
                val tag = json.getJSONObject(it)
                KnownTag(
                    tag.getString("address"), tag.getString("code"), tag.optString("name"),
                    tag.optBoolean("selected", true),
                )
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    /** Tot en met versie 1.0 onthield de app één tag. */
    private fun loadSingle(): List<KnownTag> {
        val address = prefs.getString("address", null) ?: return emptyList()
        return listOf(KnownTag(address, prefs.getString("name", null) ?: address))
    }
}