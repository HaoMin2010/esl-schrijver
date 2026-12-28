package com.example.eslschrijver

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Codes
import com.example.eslschrijver.design.Design
import com.example.eslschrijver.design.DesignRenderer
import com.example.eslschrijver.design.DesignStore
import com.example.eslschrijver.design.Drawing
import com.example.eslschrijver.design.Part
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class ExtrasDeviceTest {
    private fun render(vararg parts: Part) = DesignRenderer.render(Design(parts = parts.toList()), null)

    private fun Bitmap.count(color: Int): Int {
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        return pixels.count { it == color }
    }

    private fun scan(bitmap: Bitmap): String {
        val big = Bitmap.createScaledBitmap(bitmap, bitmap.width * 4, bitmap.height * 4, false)
        val pixels = IntArray(big.width * big.height)
        big.getPixels(pixels, 0, big.width, 0, 0, big.width, big.height)
        val source = RGBLuminanceSource(big.width, big.height, pixels)
        return MultiFormatReader()
            .decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
    }

    @Test
    fun codesCanBeScanned() {
        val link = "https://haomin2010.github.io/esl-schrijver/"
        val wifi = Codes.wifi("Thuis", "geheim;123")
        fun code(kind: Int, text: String, w: Int, h: Int, turn: Int = 0) =
            render(Part(1, Part.CODE, Box(40, 10, w, h), text = text, code = kind, turn = turn))
        assertEquals(link, scan(code(Codes.QR, link, 90, 90).bitmap))
        assertEquals(link, scan(code(Codes.QR, link, 90, 90, turn = 1).bitmap))
        assertEquals(wifi, scan(code(Codes.QR, wifi, 90, 90).bitmap))
        assertEquals("ABC-123", scan(code(Codes.CODE_128, "ABC-123", 180, 50).bitmap))
        assertEquals("4006381333931", scan(code(Codes.EAN, "4006381333931", 130, 50).bitmap))
        assertTrue(1 in code(Codes.QR, link, 30, 30).overflow)
        assertTrue(1 in code(Codes.EAN, "12", 130, 50).invalid)
    }

    @Test
    fun arcStaysInItsBoxAndReportsOverflow() {
        for (arc in listOf(60, 180, 300, -60, -180, -300)) {
            val part = Part(1, Part.TEXT, Box(25, 1, 200, 120), text = "ESL", textSize = 24, arc = arc)
            val result = render(part)
            assertTrue("boog $arc is leeg", result.bitmap.count(Color.BLACK) > 50)
            assertFalse("boog $arc past niet", 1 in result.overflow)
            val ink = result.ink.getValue(1)
            val columns = (ink.x - 2)..(ink.x + ink.w + 2)
            val rows = (ink.y - 2)..(ink.y + ink.h + 2)
            for (y in 0 until 122) for (x in 0 until 250) if (result.bitmap.getPixel(x, y) == Color.BLACK) {
                assertTrue("boog $arc: $x,$y buiten $ink", x in columns && y in rows)
            }
        }
        val small = Part(1, Part.TEXT, Box(0, 0, 40, 20), text = "Veel te lang", textSize = 30, arc = 90)
        assertTrue(1 in render(small).overflow)
    }

    @Test
    fun outlineAndShadowAddColor() {
        val plain = Part(1, Part.TEXT, Box(0, 0, 250, 122), text = "Test", textSize = 50)
        val before = render(plain).bitmap
        assertEquals(0, before.count(Color.RED))
        for (effect in listOf(Part.OUTLINE, Part.SHADOW)) {
            val result = render(plain.copy(effect = effect)).bitmap
            assertTrue(result.count(Color.RED) > 100)
            assertEquals(before.count(Color.BLACK), result.count(Color.BLACK))
        }
    }

    @Test
    fun drawingIsVisible() {
        val part = Drawing.part(1, listOf(listOf(20f to 20f, 120f to 20f), listOf(200f to 100f)), Part.RED, 5)
        val bitmap = render(part).bitmap
        assertEquals(Color.RED, bitmap.getPixel(70, 20))
        assertEquals(Color.RED, bitmap.getPixel(200, 100))
        assertEquals(Color.WHITE, bitmap.getPixel(70, 40))
    }

    private fun store(action: (DesignStore, File) -> Unit) {
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "deeltest")
        folder.deleteRecursively()
        try {
            action(DesignStore(folder), folder)
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun sharedDesignComesBackTheSame() = store { store, _ ->
        val picture = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val design = Design(
            name = "Deel mij",
            parts = listOf(
                Part(1, Part.PICTURE, Box(5, 5, 40, 20), picture = "foto-1"),
                Part(
                    2, Part.TEXT, Box(9, 9, 90, 30), text = "Hoi", effect = Part.SHADOW, arc = -40, group = 2,
                    locked = true,
                ),
                Part(3, Part.CODE, Box(9, 9, 90, 30), text = "123", code = Codes.CODE_128, group = 2),
            ),
        )
        val saved = store.save(design, null, mapOf("foto-1" to picture))
        val file = ByteArrayOutputStream().also { store.export(saved.id!!, it) }.toByteArray()
        val copy = store.import(ByteArrayInputStream(file))
        assertTrue(copy.id != saved.id)
        val loaded = store.load(copy.id!!)!!
        assertEquals(design.parts, loaded.parts)
        assertEquals("Deel mij", loaded.name)
        assertEquals(20, store.loadPictures(loaded).getValue("foto-1").width)
    }

    @Test
    fun strangeFilesDoNoHarm() = store { store, folder ->
        val before = folder.parentFile!!.parentFile!!.list()!!.toSet()
        val escape = zip("design.json" to "{}", "../../kwaad.img" to "x")
        val broken = listOf(ByteArray(0), "geen zip".toByteArray(), zip("design.json" to "{"), zip("x.txt" to "x"), escape)
        for (bytes in broken) {
            val accepted = try {
                store.import(ByteArrayInputStream(bytes))
                true
            } catch (_: IOException) {
                false
            }
            if (accepted) fail("Ongeldig bestand geaccepteerd")
        }
        val json = """{"name":"Raar","rotation":7,"parts":[
            {"id":1,"kind":11,"x":0,"y":0,"w":10,"h":10,"picture":"../../kwaad"},
            {"id":2,"kind":99,"x":0,"y":0,"w":10,"h":10},
            {"id":3,"kind":12,"x":0,"y":0,"w":10,"h":10,"sticker":500,"fill":77},
            {"id":4,"kind":5,"x":0,"y":0,"w":10,"h":10,"text":"a","font":9,"textSize":-4}]}"""
        val design = store.import(ByteArrayInputStream(zip("design.json" to json)))
        assertEquals(listOf(3, 4), design.parts.map { it.id })
        assertEquals(before, folder.parentFile!!.parentFile!!.list()!!.toSet())
        DesignRenderer.render(design, null)
        // Een kapotte invoer mag geen half ontwerp achterlaten.
        assertEquals(1, store.list().size)
    }
}
