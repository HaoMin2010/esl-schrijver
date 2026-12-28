package com.example.eslschrijver

import android.app.Application
import com.example.eslschrijver.ble.TagManager
import com.example.eslschrijver.design.DesignStore
import java.io.File

/** Houdt de onderdelen vast die beide schermen delen. */
class EslApp : Application() {
    val tags by lazy { TagManager(this) }
    val designs by lazy { DesignStore(File(filesDir, "designs")) }
}