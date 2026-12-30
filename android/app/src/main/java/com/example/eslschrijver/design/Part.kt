package com.example.eslschrijver.design

/** Plaats en maat in pixels van het ontwerp, gezien zoals het in beeld staat. */
data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

/** Een vorm, tekstvak, afbeelding of sticker. De volgorde in het ontwerp is de laagvolgorde, achterste eerst. */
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
    /** Extra draaiing in graden om het midden, boven op [turn]; nooit een heel aantal kwartslagen. */
    val angle: Int = 0,
    /** Sleutel van de afbeelding, of nummer van de sticker. */
    val picture: String = "",
    val sticker: Int = 0,
    val look: Look = Look(),
    /** Soort code, zie [Codes]. De inhoud staat in [text]. */
    val code: Int = 0,
    val effect: Int = PLAIN,
    val effectColor: Int = RED,
    /** Boog van de tekst in graden; negatief buigt naar beneden. */
    val arc: Int = 0,
    /** Lijnen van een tekening, zie [Drawing]. */
    val lines: String = "",
    val locked: Boolean = false,
    /** Onderdelen met hetzelfde getal horen bij elkaar; 0 is geen groep. */
    val group: Int = 0,
) {
    val isText get() = kind == TEXT
    val isPicture get() = kind == PICTURE

    /** Een open vorm heeft geen vulling; daar kun je doorheen tikken. */
    val isOpen get() = fill == NONE && (kind <= TRIANGLE && kind != LINE || kind in STAR..HEXAGON || kind == STICKER)

    /** Totale draaiing met de klok mee, 0 tot en met 359. */
    val degrees get() = (turn * 90 + angle) % 360

    /** Grootste maat op een scherm van [width] bij [height]. */
    fun maxSize(width: Int, height: Int) = if (isPicture) MAX_PICTURE else maxOf(width, height)

    /** Hoe een afbeelding wordt omgezet naar de kleuren van de tag. */
    data class Look(
        val pattern: Int = PixelMapper.FINE,
        val red: Boolean = true,
        /** -100 tot en met 100. */
        val brightness: Int = 0,
        val contrast: Int = 0,
        val mirror: Boolean = false,
        val invert: Boolean = false,
        /** Soort vorm waarin de afbeelding is uitgesneden, of [NONE]. */
        val mask: Int = NONE,
    )

    companion object {
        const val RECTANGLE = 0
        const val ROUNDED = 1
        const val OVAL = 2
        const val LINE = 3
        const val TRIANGLE = 4
        const val TEXT = 5
        const val STAR = 6
        const val HEART = 7
        const val ARROW = 8
        const val BUBBLE = 9
        const val HEXAGON = 10
        const val PICTURE = 11
        const val STICKER = 12
        const val CODE = 13
        const val DRAWING = 14

        const val PLAIN = 0
        const val OUTLINE = 1
        const val SHADOW = 2
        const val MAX_ARC = 300

        const val NONE = -1
        const val BLACK = 0
        const val RED = 1
        const val WHITE = 2

        /** Een eigen kleur is dit getal plus de RGB-waarde. */
        const val CUSTOM = 0x1000000
        const val MAX_PICTURE = 2500

        /** De lange kant van het grootste scherm. */
        const val MAX_SIZE = 400
        const val MAX_STROKE = 60
    }
}
