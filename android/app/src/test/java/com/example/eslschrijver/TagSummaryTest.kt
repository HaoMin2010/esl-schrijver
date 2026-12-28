package com.example.eslschrijver

import com.example.eslschrijver.ble.TagProgress
import com.example.eslschrijver.ble.TagProgress.Kind
import com.example.eslschrijver.ble.TagSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TagSummaryTest {
    private fun tag(kind: Kind, percent: Int? = null) = TagProgress(kind, "", percent)

    @Test
    fun percentIsTheAverageAndFinishedTagsCountFully() {
        val sum = TagSummary.of(listOf(tag(Kind.DONE), tag(Kind.FAILED), tag(Kind.BUSY, 40), tag(Kind.BUSY)))
        assertEquals(60, sum.percent)
        assertEquals(listOf(4, 2, 0, 1, 1), listOf(sum.total, sum.busy, sum.lit, sum.done, sum.failed))
    }

    @Test
    fun percentIsUnknownBeforeAnythingHappened() {
        assertNull(TagSummary.of(listOf(tag(Kind.BUSY), tag(Kind.BUSY))).percent)
    }
}