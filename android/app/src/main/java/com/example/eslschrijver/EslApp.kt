package com.example.eslschrijver

import android.app.Application
import androidx.core.content.edit
import com.example.eslschrijver.ble.LargeProtocol
import com.example.eslschrijver.ble.LedStore
import com.example.eslschrijver.ble.TagManager
import com.example.eslschrijver.ble.TagStore
import com.example.eslschrijver.design.DesignStore
import java.io.File

/** Houdt de onderdelen vast die beide schermen delen. */
class EslApp : Application() {
    val tags by lazy { TagManager(this, TagStore(this)) }
    val led by lazy { LedStore(this) }
    private val settings by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    /** Plek op de grote tag; zonder Advanced mode altijd de eerste. */
    var slot: Int
        get() = if (settings.getBoolean("advanced", false)) settings.getInt("slot", 1).coerceIn(LargeProtocol.SLOTS) else 1
        set(value) = settings.edit { putInt("slot", value) }

    val designs by lazy { DesignStore(File(filesDir, "designs")) }
}