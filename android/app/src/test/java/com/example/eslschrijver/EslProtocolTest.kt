package com.example.eslschrijver

import com.example.eslschrijver.ble.EslProtocol
import com.example.eslschrijver.design.PixelMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** De verwachte waarden zijn berekend door de originele webpagina van ATC_BLE_OEPL. */
class EslProtocolTest {

    private val image = EslProtocol.encodeImage(ByteArray(128 * 250) { i ->
        val x = i % 128
        val y = i / 128
        ((x * 7 + y * 13 + (x * y shr 5)) % 3).toByte()
    })

    private fun ByteArray.hex() = joinToString("") { "%02X".format(it) }

    private fun ByteArray.sha() = MessageDigest.getInstance("SHA-256").digest(this).hex().lowercase()

    /** De webpagina rekent zonder de opdracht 0065 ervoor. */
    private fun packetsSha(block: Int) = EslProtocol.blockPackets(image, block)
        .map { it.copyOfRange(2, it.size) }.reduce { a, b -> a + b }.sha()

    @Test
    fun imageMatchesWebPage() {
        assertEquals(8000, image.size)
        assertEquals("04d29396a9c69aac248ce9b3c5cc05441b0c58586eecfd4cb6f832dbb79f3a94", image.sha())
    }

    @Test
    fun announcementMatchesWebPage() {
        assertEquals("0064FF1196C80600000000401F000021000000", EslProtocol.announceImage(image).hex())
    }

    @Test
    fun packetsMatchWebPage() {
        val first = EslProtocol.blockPackets(image, 0)
        assertEquals(18, first.size)
        assertTrue(first.all { it.size == 235 && it[0] == 0.toByte() && it[1] == 0x65.toByte() })
        assertEquals("79517bcbc859085181273622eeabee55c10e616e88067b5496e70059ed99bc2c", packetsSha(0))
        assertEquals(17, EslProtocol.blockPackets(image, 1).size)
        assertEquals("32bea08a7474bb5d625c6550eca6d177e0e6a850fa991aa0b1c0c3104c518d06", packetsSha(1))
        assertTrue(EslProtocol.blockPackets(image, 2).isEmpty())
        assertTrue(EslProtocol.blockPackets(image, -1).isEmpty())
    }

    @Test
    fun readsBlockRequestAndDisplaySize() {
        val request = ByteArray(19).also { it[1] = 0xC6.toByte(); it[11] = 1 }
        assertEquals(EslProtocol.MSG_BLOCK_REQUEST, EslProtocol.messageType(request))
        assertEquals(1, EslProtocol.requestedBlock(request))

        val info = ByteArray(60).also { it[1] = 0xCD.toByte(); it[11] = 250.toByte(); it[13] = 128.toByte() }
        assertEquals(EslProtocol.MSG_CONFIG, EslProtocol.messageType(info))
        assertEquals(EslProtocol.DisplaySize(128, 250), EslProtocol.parseDisplaySize(info))
        info[8] = 1
        assertEquals(EslProtocol.DisplaySize(250, 128), EslProtocol.parseDisplaySize(info))
        assertNull(EslProtocol.parseDisplaySize(ByteArray(10)))
    }

    @Test
    fun ledCommandsMatchWebPage() {
        assertEquals("001B35", EslProtocol.CMD_READ_PINS.hex())
        assertEquals("001B3120030100".dropLast(2), EslProtocol.setPin(0x0320, true).hex())
        assertEquals("001B31200300", EslProtocol.setPin(0x0320, false).hex())
        assertEquals("001B32200300010000", EslProtocol.configurePin(0x0320).hex())

        val pins = byteArrayOf(0, 0xD3.toByte(), 0x35, 0, 1, 2, 3, 4, 5, 1, 9, 9, 0x20, 8, 3, 0x21, 1, 1, 0x22, 0x80.toByte(), 0)
        val config = ByteArray(102)
        assertEquals(EslProtocol.LedPins(0x308, 0x101, 0x080, true), EslProtocol.parseLedPins(pins, config))
        config[81] = 1
        assertEquals(EslProtocol.LedPins(0x308, 0x101, 0x080, false), EslProtocol.parseLedPins(pins, config))
        assertNull(EslProtocol.parseLedPins(pins.copyOf(15), config))
        pins[3] = 2
        assertNull(EslProtocol.parseLedPins(pins, config))
    }
    @Test
    fun rotationPutsTopLeftInTheRightCorner() {
        fun position(rotation: Int): Pair<Int, Int> {
            val w = if (rotation % 2 == 0) 250 else 122
            val h = if (rotation % 2 == 0) 122 else 250
            val pixels = IntArray(w * h) { PixelMapper.WHITE }.also { it[0] = PixelMapper.BLACK }
            val at = PixelMapper.toTag(pixels, w, h, rotation).indexOf(EslProtocol.BLACK)
            return at % 128 to at / 128
        }
        assertEquals(121 to 0, position(0))
        assertEquals(121 to 249, position(1))
        assertEquals(0 to 249, position(2))
        assertEquals(0 to 0, position(3))
    }

    @Test
    fun quantizeOnlyLeavesTagColors() {
        val allowed = setOf(PixelMapper.WHITE, PixelMapper.BLACK, PixelMapper.RED)
        for (dither in listOf(true, false)) for (red in listOf(true, false)) {
            val pixels = IntArray(100 * 50) { 0xFF000000.toInt() or it * 3301 }
            PixelMapper.quantize(pixels, 100, dither, red)
            assertTrue(pixels.all { it in if (red) allowed else allowed - PixelMapper.RED })
        }
    }
}