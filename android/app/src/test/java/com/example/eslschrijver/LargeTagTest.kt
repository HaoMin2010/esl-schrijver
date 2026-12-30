package com.example.eslschrijver

import com.example.eslschrijver.ble.EslProtocol
import com.example.eslschrijver.ble.KnownTag
import com.example.eslschrijver.ble.LargeProtocol
import com.example.eslschrijver.ble.LedColor
import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Design
import com.example.eslschrijver.design.Format
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PixelMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** De verwachte pakketten zijn berekend met de webpagina die bij de firmware van de grote tag hoort. */
class LargeTagTest {

    private fun image(color: (x: Int, y: Int) -> Int) =
        LargeProtocol.encodeImage(ByteArray(400 * 300) { color(it % 400, it / 400).toByte() })

    private val noise = image { x, y -> (x * 7 + y * 13 + (x * y shr 5)) % 3 }
    private val block = image { x, y -> if (x in 41..299 && y in 21..199) 1 else 0 }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun ByteArray.sha() = MessageDigest.getInstance("SHA-256").digest(this).hex()

    @Test
    fun imageMatchesWebPage() {
        assertEquals(29459, noise.size)
        assertEquals("ea1a3710ae87c19464803f8aeb304985c949f885d7328890d35dfacf0f4799c0", noise.sha())
        assertEquals(264, block.size)
        assertEquals("23be2e1e1d097eeffc93b230713b1d09744bd94e1e76190f10d172a9c9e61a59", block.sha())
    }

    @Test
    fun packetsMatchWebPage() {
        assertEquals("0000425a010190012c01ad39563900000000e067", LargeProtocol.packet(noise, 0).hex())
        assertEquals(1842, LargeProtocol.blockCount(noise))
        assertEquals("31078bc7e3ffffffffffffffffffffffffffdfbf", LargeProtocol.packet(noise, 1841).hex())
        assertEquals("10008100810081009f00ffffffffffffffffdce4", LargeProtocol.packet(block, 16).hex())
    }

    @Test
    fun commandsAndAnswers() {
        assertEquals("140300", LargeProtocol.prepare(3).hex())
        assertEquals("150101", LargeProtocol.commit(noise).hex())
        assertEquals("150100", LargeProtocol.commit(block).hex())
        assertEquals("1002", LargeProtocol.show(2).hex())
        // Rood wordt nooit aangezet.
        assertEquals("2003", LargeProtocol.led(LedColor.of(7)).hex())
        assertEquals("2000", LargeProtocol.led(LedColor.of(1)).hex())
        assertEquals("2002", LargeProtocol.led(LedColor.of(2)).hex())
        assertEquals("2001", LargeProtocol.led(LedColor.of(4)).hex())
        assertEquals(LargeProtocol.Received(0x7310, 2), LargeProtocol.parseReceived(byteArrayOf(0x10, 0x73, 2, 0)))
        assertNull(LargeProtocol.parseReceived(byteArrayOf(1)))
        val status = ByteArray(23).also { it[0] = 0x83.toByte() }
        assertEquals(false, LargeProtocol.isRefreshing(status))
        status[8] = 1
        assertEquals(true, LargeProtocol.isRefreshing(status))
        assertNull(LargeProtocol.isRefreshing(ByteArray(23)))
    }

    @Test
    fun rotationPutsTopLeftInTheRightCorner() {
        val corners = (0..3).map { rotation ->
            val d = Design(format = Format.LARGE, rotation = rotation)
            val pixels = IntArray(d.width * d.height) { PixelMapper.WHITE }.also { it[0] = PixelMapper.RED }
            val at = PixelMapper.toLargeTag(pixels, d.width, d.height, rotation).indexOf(EslProtocol.RED)
            at % 400 to at / 400
        }
        assertEquals(listOf(0 to 0, 399 to 0, 399 to 299, 0 to 299), corners)
    }

    @Test
    fun nameTellsTheFormat() {
        assertEquals(Format.LARGE, KnownTag("a", "TLSR-12AB34").format)
        assertEquals(Format.SMALL, KnownTag("a", "ATC_12AB34").format)
    }

    @Test
    fun designGrowsAndShrinksAsAWhole() {
        val part = Part(1, Part.TEXT, Box(25, 11, 100, 50), textSize = 24, strokeWidth = 5)
        val small = Design(parts = listOf(part))
        val large = small.convert(Format.LARGE)
        assertEquals(Box(0, 52, 400, 195), small.areaOn(Format.LARGE))
        assertEquals(Box(40, 70, 160, 80), large.parts[0].box)
        assertEquals(38, large.parts[0].textSize)
        assertEquals(8, large.parts[0].strokeWidth)

        // Van groot naar klein blijven links en rechts witte randen over.
        val area = large.areaOn(Format.SMALL)
        assertEquals(122, area.h)
        assertEquals(163, area.w)
        val back = large.convert(Format.SMALL)
        assertTrue(back.parts[0].box.let { it.x >= area.x && it.x + it.w <= area.x + area.w })
        for (rotation in 0..3) for (format in Format.entries) {
            val a = small.copy(rotation = rotation, format = format).areaOn(format.other)
            val d = Design(rotation = rotation, format = format.other)
            assertTrue(a.x >= 0 && a.y >= 0 && a.x + a.w <= d.width && a.y + a.h <= d.height)
            assertTrue(a.w == d.width || a.h == d.height)
        }
        assertEquals(small, small.convert(Format.SMALL))
    }

    @Test
    fun photoKeepsItsPlaceBetweenTheParts() {
        val d = Design(zoom = 1.5f, offsetX = 0.1f, offsetY = -0.2f)
        for ((w, h) in listOf(640 to 480, 300 to 900)) {
            val next = d.convert(Format.LARGE, w, h)
            fun left(x: Design) = maxOf(x.width / w.toFloat(), x.height / h.toFloat()).let {
                (x.width - w * it * x.zoom) / 2 + x.offsetX * x.width
            }
            assertEquals(left(d) * 1.6f, left(next), 0.1f)
        }
    }
}
