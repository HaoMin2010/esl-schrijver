package com.example.eslschrijver.design

/** Plaats en maat in pixels van het ontwerp, gezien zoals het in beeld staat. */
data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

/** Een vorm of tekstvak. De volgorde in het ontwerp is de laagvolgorde, achterste eerst. */
data class Part(
    val id: Int,
    val kind: Int,
    val box: Box,
    /** Kwartslagen met de klok mee. */
    val turn: Int = 0,
    val fill: Int = NONE,
    val stroke: Int = NONE,
    val strokeWidth: Int = 3,
    val text: String = "",
    val textSize: Int = 24,
    val textColor: Int = BLACK,
    val bold: Boolean = false,
    val font: Int = 0,
    val horizontal: Int = 1,
    val vertical: Int = 1,
) {
    val isText get() = kind == TEXT

    companion object {
        const val RECTANGLE = 0
        const val ROUNDED = 1
        const val OVAL = 2
        const val LINE = 3
        const val TRIANGLE = 4
        const val TEXT = 5

        const val NONE = -1
        const val BLACK = 0
        const val RED = 1
        const val WHITE = 2

        const val MAX_SIZE = Design.LONG_SIDE
    }
}
