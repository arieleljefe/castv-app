package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [VPN-DNS-TV-1] Mensaje DNS, bloqueo, veredicto, avisos e informe sin IPs. */
class DnsTvTest {

    /** Respuesta armada a mano: pregunta de [nombre] y una respuesta A por cada dirección. */
    private fun respuesta(id: Int, rcode: Int, nombre: String, dirs: List<IntArray>): ByteArray {
        val q = DnsTv.consulta(nombre, id)
        val out = java.io.ByteArrayOutputStream()
        out.write(q, 0, 2)
        out.write(0x81); out.write(0x80 or rcode)
        out.write(0); out.write(1)
        out.write(0); out.write(dirs.size)
        out.write(0); out.write(0); out.write(0); out.write(0)
        out.write(q, 12, q.size - 12)
        for (d in dirs) {
            out.write(0xC0); out.write(12)
            out.write(0); out.write(1); out.write(0); out.write(1)
            out.write(0); out.write(0); out.write(0); out.write(60)
            out.write(0); out.write(4)
            for (x in d) out.write(x)
        }
        return out.toByteArray()
    }

    @Test fun consulta_tiene_cabecera_y_nombre() {
        val q = DnsTv.consulta("example.com", 0x1234)
        assertEquals(0x12, q[0].toInt() and 255)
        assertEquals(0x34, q[1].toInt() and 255)
        assertEquals(1, q[5].toInt())
        assertEquals(7, q[12].toInt())
        assertEquals(3, q[12 + 8].toInt())
        assertEquals(12 + 1 + 7 + 1 + 3 + 1 + 4, q.size)
    }

    @Test fun leer_saca_las_direcciones() {
        val r = DnsTv.leer(respuesta(7, 0, "example.com", listOf(intArrayOf(93, 184, 216, 34))), 7)
        assertNotNull(r)
        assertEquals(0, r!!.rcode)
        assertEquals(listOf("93.184.216.34"), r.direcciones)
    }

    @Test fun leer_rechaza_otro_id_y_basura() {
        assertNull(DnsTv.leer(respuesta(7, 0, "example.com", emptyList()), 8))
        assertNull(DnsTv.leer(ByteArray(5), 1))
        val corta = respuesta(7, 0, "example.com", listOf(intArrayOf(1, 2, 3, 4)))
        assertNull(DnsTv.leer(corta.copyOf(corta.size - 2), 7))
    }

    @Test fun bloqueada_reconoce_las_formas_de_bloquear() {
        assertTrue(DnsTv.bloqueada(DnsTv.Resp(3, emptyList())))
        assertTrue(DnsTv.bloqueada(DnsTv.Resp(5, emptyList())))
        assertTrue(DnsTv.bloqueada(DnsTv.Resp(0, listOf("0.0.0.0"))))
        assertTrue(DnsTv.bloqueada(DnsTv.Resp(0, emptyList())))
        assertFalse(DnsTv.bloqueada(DnsTv.Resp(0, listOf("142.250.1.1"))))
    }

    @Test fun veredicto_cubre_los_cuatro_casos() {
        val normal = DnsTv.Resp(0, listOf("93.184.216.34"))
        val bloq = DnsTv.Resp(3, emptyList())
        val libre = DnsTv.Resp(0, listOf("142.250.1.1"))
        assertEquals(DnsTv.Estado.FILTRA, DnsTv.veredicto(normal, listOf(bloq, libre)))
        assertEquals(DnsTv.Estado.NO_FILTRA, DnsTv.veredicto(normal, listOf(libre, libre)))
        assertEquals(DnsTv.Estado.NO_CONTESTA, DnsTv.veredicto(null, listOf(null, null)))
        assertEquals(DnsTv.Estado.CONTROL_FALLA, DnsTv.veredicto(null, listOf(libre, null)))
        assertEquals(DnsTv.Estado.CONTROL_FALLA, DnsTv.veredicto(DnsTv.Resp(3, emptyList()), listOf(bloq, bloq)))
    }

    @Test fun direccion_de_cada_servicio() {
        assertEquals("94.140.14.14", DnsTv.direccion(DnsTv.ADGUARD))
        assertNull(DnsTv.direccion(DnsTv.DE_MI_RED))
        assertNull(DnsTv.direccion(DnsTv.OTRO))
    }

    @Test fun avisos_incluyen_advertencia_y_como_volver() {
        assertTrue(DnsTv.ADVERTENCIA.contains("romper"))
        assertTrue(DnsTv.VOLVER.contains("volver atrás"))
        assertTrue(DnsTv.VOLVER.contains("automático"))
        assertNull(DnsTv.avisoVpn(false))
        assertTrue(DnsTv.avisoVpn(true)!!.contains("las apps de la TV, no"))
    }

    @Test fun informe_no_lleva_ninguna_ip() {
        for (e in DnsTv.Estado.values()) {
            val t = DnsTv.informe(DnsTv.Resultado(DnsTv.ADGUARD, e, 45), true, "16/12/2026 10:00")
            assertFalse(Regex("\\d+\\.\\d+\\.\\d+\\.\\d+").containsMatchIn(t))
            assertTrue(t.contains("Servidor: AdGuard DNS"))
            assertTrue(t.contains("VPN del teléfono: activa"))
            assertTrue(t.contains("romper"))
        }
        val sin = DnsTv.informe(DnsTv.Resultado(DnsTv.OTRO, DnsTv.Estado.NO_CONTESTA, -1), false, "x")
        assertFalse(sin.contains("Tiempo:"))
        assertTrue(sin.contains("no detectada"))
    }
}
