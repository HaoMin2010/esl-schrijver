package com.example.eslschrijver.design

/** Schermformaat van een tag, en van het ontwerp dat ervoor gemaakt is. */
enum class Format(val longSide: Int, val shortSide: Int, private val key: String) {
    /** 2,13 inch, zoals de Stellar-M3N@ met ATC_BLE_OEPL. */
    SMALL(250, 122, "klein"),

    /** 4,2 inch, zoals de Stellar-XL3N@ met de TLSR-firmware. */
    LARGE(400, 300, "groot");

    val other get() = if (this == SMALL) LARGE else SMALL

    /** Zoveel groter dan op de kleine tag beginnen nieuwe onderdelen. */
    val scale get() = longSide / SMALL.longSide.toFloat()

    override fun toString() = key

    companion object {
        /** Ontwerpen van voor versie 1.7 hebben geen formaat en zijn klein. */
        fun of(key: String) = entries.find { it.key == key } ?: SMALL
    }
}
