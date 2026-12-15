package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** [TRASPASO-TV-1] El punto desde el que se retoma, sin red ni Android. */
class TvTraspasoTest {
    @Test fun puntoUtil() {
        assertEquals(754, TvTraspaso.posicionUtil(754, 3600, false))
        assertEquals(0, TvTraspaso.posicionUtil(754, 3600, true))      // en vivo: sin punto
        assertEquals(0, TvTraspaso.posicionUtil(-1, 3600, false))      // la TV no dijo el punto
        assertEquals(0, TvTraspaso.posicionUtil(0, 3600, false))
        assertEquals(0, TvTraspaso.posicionUtil(3597, 3600, false))    // casi al final: desde el principio
        assertEquals(3590, TvTraspaso.posicionUtil(3590, 3600, false))
        assertEquals(120, TvTraspaso.posicionUtil(120, 0, false))      // sin duración conocida se respeta el punto
    }
}
