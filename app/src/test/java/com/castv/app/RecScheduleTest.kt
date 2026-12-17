package com.castv.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [GRABA-PALABRAS-1] */
class RecScheduleTest {
    private val min = 60_000L

    @Test
    fun dosQueSePisan() {
        assertTrue(RecSchedule.overlaps(0L, 30, 29 * min, 30))
        assertTrue(RecSchedule.overlaps(10 * min, 5, 0L, 60))
    }

    @Test
    fun unaDetrasDeOtraNoSePisa() {
        assertFalse(RecSchedule.overlaps(0L, 30, 30 * min, 30))
        assertFalse(RecSchedule.overlaps(60 * min, 30, 0L, 30))
    }
}
