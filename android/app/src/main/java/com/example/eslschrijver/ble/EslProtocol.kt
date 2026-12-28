package com.example.eslschrijver.ble

import java.util.zip.CRC32

/** Het Bluetooth-protocol van de ATC_BLE_OEPL-firmware, zonder Android-afhankelijkheden. */
object EslProtocol {
    const val WIDTH = 128
    const val HEIGHT = 250

    /** Van de 128 kolommen zitten de laatste 6 achter de rand van het scherm. */
    const val VISIBLE_WIDTH = 122

    const val WHITE: Byte = 0
    const val BLACK: Byte = 1
    const val RED: Byte = 2

    const val MSG_CONFIG = 0x00CD
    const val MSG_PART_ERROR = 0x00C4
    const val MSG_PART_OK = 0x00C5
    const val MSG_BLOCK_REQUEST = 0x00C6
    const val MSG_UPLOAD_DONE = 0x00C7
    const val MSG_ALREADY_PRESENT = 0x00C8
    const val MSG_DEBUG = 0x00D3

    /** 3 bytes ATT + 2 opdracht + 3 pakketkop + 230 gegevens. */
    const val MIN_MTU = 238

    private const val BLOCK_SIZE = 4096
    private const val PART_SIZE = 230
    private const val TYPE_IMAGE_TWO_COLORS = 0x21
    private const val DEBUG_PIN_SET: Byte = 0x31
    private const val DEBUG_PIN_CONFIG: Byte = 0x32
    private const val DEBUG_PINS: Byte = 0x35
    private const val ROLE_RED = 0x20
    private const val ROLE_GREEN = 0x21
    private const val ROLE_BLUE = 0x22

    val CMD_READ_CONFIG = byteArrayOf(0x00, 0x11)
    val CMD_BLOCK_ACCEPTED = byteArrayOf(0x00, 0x02)
    val CMD_FINISHED = byteArrayOf(0x00, 0x03)

    data class DisplaySize(val width: Int, val height: Int)

    fun messageType(message: ByteArray): Int =
        if (message.size < 2) -1 else (message[0].u() shl 8) or message[1].u()

    /** Zet kleuren (rij voor rij) om naar het zwarte vlak gevolgd door het rode vlak. */
    fun encodeImage(pixels: ByteArray): ByteArray {
        require(pixels.size == WIDTH * HEIGHT)
        val plane = pixels.size / 8
        val out = ByteArray(plane * 2)
        pixels.forEachIndexed { i, color ->
            val bit = 0x80 shr (i % 8)
            when (color) {
                BLACK -> out[i / 8] = (out[i / 8].u() or bit).toByte()
                RED -> out[plane + i / 8] = (out[plane + i / 8].u() or bit).toByte()
            }
        }
        return out
    }

    fun announceImage(image: ByteArray): ByteArray {
        val crc = CRC32().apply { update(withHeader(image)) }.value
        val body = ByteArray(12)
        for (i in 0 until 4) {
            body[i] = (crc shr (8 * i)).toByte()
            body[8 + i] = (image.size shr (8 * i)).toByte()
        }
        return availableData(body, TYPE_IMAGE_TWO_COLORS, 0)
    }

    fun requestedBlock(message: ByteArray): Int = if (message.size > 11) message[11].u() else -1

    fun blockPackets(image: ByteArray, block: Int): List<ByteArray> {
        val start = block * BLOCK_SIZE
        if (block < 0 || start >= image.size) return emptyList()
        val data = withHeader(image.copyOfRange(start, minOf(start + BLOCK_SIZE, image.size)))
        return (0 until (data.size + PART_SIZE - 1) / PART_SIZE).map { part ->
            val packet = ByteArray(5 + PART_SIZE)
            packet[1] = 0x65
            packet[3] = block.toByte()
            packet[4] = part.toByte()
            val from = part * PART_SIZE
            data.copyInto(packet, 5, from, minOf(from + PART_SIZE, data.size))
            var sum = 0
            for (i in 3 until packet.size) sum += packet[i].u()
            packet[2] = sum.toByte()
            packet
        }
    }

    /** Afmetingen zoals de tag ze meldt, of null als het antwoord te kort is. */
    fun parseDisplaySize(message: ByteArray): DisplaySize? {
        val p = 2
        if (message.size < p + 13) return null
        fun u16(at: Int) = message[p + at].u() or (message[p + at + 1].u() shl 8)
        val swapped = message[p + 6].u() != 0
        return if (swapped) DisplaySize(u16(9), u16(11)) else DisplaySize(u16(11), u16(9))
    }

    /** Pinnen van het lampje; [activeLow] betekent dat een lage pin het lampje aanzet. */
    data class LedPins(val red: Int, val green: Int, val blue: Int, val activeLow: Boolean)

    val CMD_READ_PINS = byteArrayOf(0x00, 0x1B, DEBUG_PINS)

    /** Zoekt de lampjespinnen in de pinlijst van de tag, of null als er geen lampje is. */
    fun parseLedPins(pins: ByteArray, config: ByteArray): LedPins? {
        if (!isDebugAnswer(pins, CMD_READ_PINS)) return null
        val found = HashMap<Int, Int>()
        // Vier bytes kop, vijf bytes met gebruikte pinnen, daarna steeds rol en pin.
        for (i in 9..pins.size - 3 step 3) {
            found[pins[i].u()] = pins[i + 1].u() or (pins[i + 2].u() shl 8)
        }
        return LedPins(
            found[ROLE_RED] ?: return null,
            found[ROLE_GREEN] ?: return null,
            found[ROLE_BLUE] ?: return null,
            ledIsActiveLow(config),
        )
    }

    /**
     * Zonder omkering brandt het lampje bij een lage pin; zo gemeten op de Stellar-M3N@.
     * De configuratie groeide een paar keer; de lengte zegt waar het lampjesblok staat.
     */
    private fun ledIsActiveLow(config: ByteArray): Boolean {
        val start = when (config.size) {
            102, 98 -> 75
            100, 96 -> 73
            95 -> 72
            94 -> 71
            else -> return true
        }
        return config[start + 6].u() == 0
    }

    fun configurePin(pin: Int): ByteArray =
        byteArrayOf(0x00, 0x1B, DEBUG_PIN_CONFIG, pin.toByte(), (pin shr 8).toByte(), 0, 1, 0, 0)

    fun setPin(pin: Int, high: Boolean): ByteArray =
        byteArrayOf(0x00, 0x1B, DEBUG_PIN_SET, pin.toByte(), (pin shr 8).toByte(), if (high) 1 else 0)

    /** Klopt het antwoord bij deze pinopdracht en is die gelukt? */
    fun isDebugAnswer(answer: ByteArray, command: ByteArray): Boolean =
        answer.size >= 4 && messageType(answer) == MSG_DEBUG && answer[2] == command[2] && answer[3].u() == 0
    private fun availableData(body: ByteArray, type: Int, argument: Int): ByteArray =
        byteArrayOf(0x00, 0x64, 0xFF.toByte()) + body +
            byteArrayOf(type.toByte(), argument.toByte(), 0, 0)

    private fun withHeader(data: ByteArray): ByteArray {
        val sum = data.sumOf { it.u() }
        return byteArrayOf(
            data.size.toByte(), (data.size shr 8).toByte(), sum.toByte(), (sum shr 8).toByte()
        ) + data
    }

    private fun Byte.u() = toInt() and 0xFF
}