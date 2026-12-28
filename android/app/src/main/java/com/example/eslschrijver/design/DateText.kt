package com.example.eslschrijver.design

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Vult {datum}, {tijd} en {dag} in met het moment van tekenen, dus ook van versturen. */
object DateText {
    val TOKENS = listOf("{datum}", "{tijd}", "{dag}")
    private val DUTCH = Locale.forLanguageTag("nl")

    fun fill(text: String, now: LocalDateTime): String {
        if ('{' !in text) return text
        fun show(pattern: String) = now.format(DateTimeFormatter.ofPattern(pattern, DUTCH))
        return text.replace(TOKENS[0], show("dd-MM-yyyy"), true)
            .replace(TOKENS[1], show("HH:mm"), true)
            .replace(TOKENS[2], show("EEEE"), true)
    }
}
