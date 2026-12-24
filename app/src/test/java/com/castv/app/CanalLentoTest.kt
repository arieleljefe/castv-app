package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CanalLentoTest {
    @Test fun marcaConTresLentos() {
        val c = CanalLento()
        assertNull(c.medir(true))
        assertNull(c.medir(true))
        assertEquals(true, c.medir(true))
    }

    @Test fun quitaConDiezBuenos() {
        val c = CanalLento()
        repeat(9) { assertNull(c.medir(false)) }
        assertEquals(false, c.medir(false))
    }
}
