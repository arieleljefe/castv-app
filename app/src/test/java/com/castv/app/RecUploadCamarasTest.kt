package com.castv.app

import org.junit.Assert.assertTrue
import org.junit.Test

class RecUploadCamarasTest {
    @Test fun elNombreEnLaPcLlevaLaCamaraYElTrozo() {   // [GRABAR-PC-1]
        val n = RecUpload.nombreEnLaPc("Sala", "2026-12-16_14.03.00.ts")
        assertTrue(n.startsWith("Sala"))
        assertTrue(n.endsWith("2026-12-16_14.03.00.ts"))
    }

    @Test fun sinNombreDeCamaraSeUsaCamara() {   // [GRABAR-PC-1]
        val n = RecUpload.nombreEnLaPc("  ", "2026-12-16_14.03.00.ts")
        assertTrue(n.endsWith("2026-12-16_14.03.00.ts"))
        assertTrue(n.length > "2026-12-16_14.03.00.ts".length)
    }

    @Test fun camarasDistintasNoChocan() {   // [GRABAR-PC-1]
        val a = RecUpload.nombreEnLaPc("Sala", "2026-12-16_14.03.00.ts")
        val b = RecUpload.nombreEnLaPc("Cocina", "2026-12-16_14.03.00.ts")
        assertTrue(a != b)
    }
}
