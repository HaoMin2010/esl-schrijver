package com.example.eslschrijver.ble

/** Het Bluetooth-protocol van de grote tag (tlsr-epaper-dual-stack), zonder Android-afhankelijkheden. */
object LargeProtocol {
    const val WIDTH = 400
    const val HEIGHT = 300
    const val NAME_PREFIX = "TLSR-"

    /** Andere tags met deze firmware hebben een ander scherm of te weinig ruimte per plek. */
    const val MODEL = "TLSR-420RN"

    /** Plekken voor eigen beelden; 0 is de infopagina van de tag. */
    val SLOTS = 1..4

    /** Na zoveel blokken vraagt de app wat er is aangekomen. */
    const val BLOCKS_PER_CHECK = 16
    const val BLOCK_SIZE = 16

    private const val LINE = WIDTH / 8
    private const val HEADER = 16
    private const val STATUS = 0x83
    private const val LED_BLUE = 1
    private const val LED_GREEN = 2

    fun prepare(slot: Int) = byteArrayOf(0x14, slot.toByte(), 0)

    /** Bewaart het beeld en laat het meteen zien. */
    fun commit(image: ByteArray) = byteArrayOf(0x15, 1, image[3])

    fun show(slot: Int) = byteArrayOf(0x10, slot.toByte())

    /** De rode lamp deelt een draad met het scherm en blijft daarom altijd uit. */
    fun led(color: LedColor): ByteArray =
        byteArrayOf(0x20, ((if (color.green) LED_GREEN else 0) or (if (color.blue) LED_BLUE else 0)).toByte())

    /** Is het scherm aan het verversen? null als dit geen statusbericht is. */
    fun isRefreshing(status: ByteArray): Boolean? =
        if (status.size < 9 || status[0].u() != STATUS) null else status[8].u() == 1

    /** [bytes] is wat de tag aaneengesloten heeft ontvangen. */
    data class Received(val bytes: Int, val error: Int)

    fun parseReceived(message: ByteArray): Received? {
        if (message.size < 3) return null
        val high = if (message.size > 3) message[3].u() shl 16 else 0
        return Received(message[0].u() or (message[1].u() shl 8) or high, message[2].u())
    }

    fun blockCount(image: ByteArray) = (image.size + BLOCK_SIZE - 1) / BLOCK_SIZE

    /** Bloknummer, zestien bytes en een controlegetal. */
    fun packet(image: ByteArray, block: Int): ByteArray {
        val packet = ByteArray(BLOCK_SIZE + 4) { 0xFF.toByte() }
        packet[0] = block.toByte()
        packet[1] = (block shr 8).toByte()
        val from = block * BLOCK_SIZE
        image.copyInto(packet, 2, from, minOf(from + BLOCK_SIZE, image.size))
        val crc = crc16(packet, BLOCK_SIZE + 2)
        packet[BLOCK_SIZE + 2] = crc.toByte()
        packet[BLOCK_SIZE + 3] = (crc shr 8).toByte()
        return packet
    }

    /** Zet kleuren (rij voor rij) om naar een kop met daarachter het zwarte en eventueel het rode vlak. */
    fun encodeImage(pixels: ByteArray): ByteArray {
        require(pixels.size == WIDTH * HEIGHT)
        val black = ByteArray(pixels.size / 8) { 0xFF.toByte() }
        val red = ByteArray(pixels.size / 8)
        pixels.forEachIndexed { i, color ->
            val bit = 0x80 shr (i % 8)
            when (color) {
                EslProtocol.BLACK -> black[i / 8] = (black[i / 8].u() and bit.inv()).toByte()
                EslProtocol.RED -> red[i / 8] = (red[i / 8].u() or bit).toByte()
            }
        }
        val first = compress(black)
        val second = if (red.any { it != 0.toByte() }) compress(red) else ByteArray(0)
        val header = ByteArray(HEADER)
        fun u16(at: Int, value: Int) {
            header[at] = value.toByte()
            header[at + 1] = (value shr 8).toByte()
        }
        u16(0, 0x5A42)
        header[2] = 1
        header[3] = if (second.isEmpty()) 0 else 1
        u16(4, WIDTH)
        u16(6, HEIGHT)
        u16(8, first.size)
        u16(10, second.size)
        return header + first + second
    }

    /** Bewaart per rij het verschil met de rij erboven, en pakt herhalingen in (PackBits). */
    private fun compress(plane: ByteArray): ByteArray {
        val data = ByteArray(plane.size) {
            if (it < LINE) plane[it] else (plane[it].u() xor plane[it - LINE].u()).toByte()
        }
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < data.size) {
            var run = 1
            while (i + run < data.size && run < 128 && data[i + run] == data[i]) run++
            if (run >= 3) {
                out.write(1 - run)
                out.write(data[i].toInt())
                i += run
                continue
            }
            val start = i
            while (i < data.size && i - start < 128) {
                if (i + 2 < data.size && data[i] == data[i + 1] && data[i] == data[i + 2]) break
                i++
            }
            out.write(i - start - 1)
            out.write(data, start, i - start)
        }
        return out.toByteArray()
    }

    private fun crc16(data: ByteArray, count: Int): Int {
        var crc = 0xFFFF
        for (i in 0 until count) {
            crc = crc xor data[i].u()
            repeat(8) { crc = if (crc and 1 != 0) (crc shr 1) xor 0xA001 else crc shr 1 }
        }
        return crc
    }

    private fun Byte.u() = toInt() and 0xFF
}
