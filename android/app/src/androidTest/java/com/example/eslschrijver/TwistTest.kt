package com.example.eslschrijver

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.eslschrijver.design.Box
import com.example.eslschrijver.design.Part
import com.example.eslschrijver.ui.TagPreviewView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.cos
import kotlin.math.sin

/** Draaien met twee vingers in het voorbeeld. */
@RunWith(AndroidJUnit4::class)
class TwistTest {

    private val start = SystemClock.uptimeMillis()

    /** Twee vingers aan weerszijden van het midden van het voorbeeld, onder een hoek. */
    private fun event(action: Int, fingers: Int, degrees: Double): MotionEvent {
        val points = List(fingers) { i ->
            val a = Math.toRadians(degrees) + i * Math.PI
            MotionEvent.PointerCoords().apply {
                x = (500 + 120 * cos(a)).toFloat()
                y = (250 + 120 * sin(a)).toFloat()
                pressure = 1f
                size = 1f
            }
        }.toTypedArray()
        val ids = Array(fingers) { MotionEvent.PointerProperties().apply { id = it } }
        return MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, fingers, ids, points, 0, 0, 1f, 1f, 0, 0, 0, 0)
    }

    private fun twist(twistable: Boolean): Pair<List<Int>, List<Int?>> {
        val turns = mutableListOf<Int>()
        val selections = mutableListOf<Int?>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = TagPreviewView(instrumentation.targetContext, null)
            view.twistable = twistable
            view.onTurn = { _, degrees, _ -> turns += degrees }
            view.onSelect = { selections += it }
            val exact = View.MeasureSpec.EXACTLY
            view.measure(View.MeasureSpec.makeMeasureSpec(1000, exact), View.MeasureSpec.makeMeasureSpec(500, exact))
            view.layout(0, 0, 1000, 500)
            val part = Part(1, Part.STAR, Box(115, 51, 20, 20), fill = Part.RED, angle = 10)
            val bitmap = Bitmap.createBitmap(250, 122, Bitmap.Config.ARGB_8888)
            view.show(bitmap, 0, listOf(part), emptyMap(), 1, false)
            view.draw(android.graphics.Canvas(Bitmap.createBitmap(1000, 500, Bitmap.Config.ARGB_8888)))
            val second = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            val lifted = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            view.onTouchEvent(event(MotionEvent.ACTION_DOWN, 1, 180.0))
            view.onTouchEvent(event(second, 2, 180.0))
            view.onTouchEvent(event(MotionEvent.ACTION_MOVE, 2, 200.0))
            view.onTouchEvent(event(MotionEvent.ACTION_MOVE, 2, 214.0))
            view.onTouchEvent(event(MotionEvent.ACTION_MOVE, 2, 160.0))
            view.onTouchEvent(event(lifted, 2, 160.0))
            view.onTouchEvent(event(MotionEvent.ACTION_MOVE, 1, 90.0))
            view.onTouchEvent(event(MotionEvent.ACTION_UP, 1, 90.0))
        }
        return turns to selections
    }

    @Test
    fun twoFingersTurnTheChosenPart() {
        val (turns, selections) = twist(twistable = true)
        // 10 + 20, 10 + 34 klikt vast op 45, en 10 - 20.
        assertEquals(listOf(30, 45, 350), turns)
        assertEquals(emptyList<Int?>(), selections)
    }

    @Test
    fun simpleModeDoesNotTurn() = assertEquals(emptyList<Int>(), twist(twistable = false).first)
}
