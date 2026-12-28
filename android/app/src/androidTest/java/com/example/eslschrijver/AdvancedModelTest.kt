package com.example.eslschrijver

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.design.PixelMapper
import com.example.eslschrijver.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AdvancedModelTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun <T> onMain(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return result!!.getOrThrow()
    }

    private fun waitFor(condition: () -> Boolean) {
        repeat(100) { if (onMain(condition)) return else Thread.sleep(50) }
        throw AssertionError("Te lang gewacht")
    }

    private fun MainViewModel.black() = screen.value.preview.let { b ->
        val pixels = IntArray(b.width * b.height)
        b.getPixels(pixels, 0, b.width, 0, 0, b.width, b.height)
        pixels.count { it == PixelMapper.BLACK }
    }

    @Test
    fun picturesStayVisibleWithUndoAndSwitching() {
        val context = instrumentation.targetContext
        val file = File(context.cacheDir, "proef.png")
        val bitmap = Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(PixelMapper.BLACK) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = Uri.fromFile(file)
        val model = onMain { MainViewModel(context.applicationContext as Application) }
        val before = model.advanced
        try {
            onMain { model.switchAdvanced(true); model.addPicture(uri) }
            waitFor { model.screen.value.design.parts.size == 1 }
            val one = onMain { model.black() }
            assertTrue(one > 5_000)
            onMain { model.removePart() }
            assertEquals(0, onMain { model.black() })
            onMain { model.undo() }
            assertEquals(one, onMain { model.black() })
            onMain { model.addPicture(uri) }
            waitFor { model.screen.value.design.parts.size == 2 }
            assertTrue(onMain { model.black() } > one)

            // Een achtergrondfoto uit de simpele stand wordt een los onderdeel met hetzelfde beeld.
            onMain { model.switchAdvanced(false); model.setPhoto(uri) }
            waitFor { model.screen.value.hasPhoto }
            val simple = onMain { model.black() }
            onMain { model.switchAdvanced(true) }
            assertEquals(false, model.screen.value.hasPhoto)
            assertEquals(Part.PICTURE, model.screen.value.design.parts.first().kind)
            assertEquals(3, model.screen.value.design.parts.size)
            assertEquals(simple, onMain { model.black() })
        } finally {
            onMain { model.switchAdvanced(before) }
            file.delete()
        }
    }
}