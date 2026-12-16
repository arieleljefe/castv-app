package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [CAMARAS-REMOTO-1] Partes puras de CamRemoto: IPs, redes, dónde está el teléfono, motivos y el informe copiable. */
class CamRemotoTest {

    @Test fun aEntero_lee_ipv4_y_rechaza_lo_demas() {
        assertEquals(0xC0A80114L, CamRemoto.aEntero("192.168.1.20"))
        assertEquals(0L, CamRemoto.aEntero("0.0.0.0"))
        assertNull(CamRemoto.aEntero("micasa.duckdns.org"))
        assertNull(CamRemoto.aEntero("192.168.1"))
        assertNull(CamRemoto.aEntero("192.168.1.256"))
        assertNull(CamRemoto.aEntero("192.168.1.x"))
        assertNull(CamRemoto.aEntero(""))
    }

    @Test fun mismaRed_respeta_el_prefijo() {
        assertTrue(CamRemoto.mismaRed("192.168.1.50", "192.168.1.20", 24))
        assertFalse(CamRemoto.mismaRed("192.168.2.50", "192.168.1.20", 24))
        assertTrue(CamRemoto.mismaRed("192.168.2.50", "192.168.1.20", 16))
        assertFalse(CamRemoto.mismaRed("192.168.1.50", "192.168.1.20", 0))
        assertFalse(CamRemoto.mismaRed("192.168.1.50", "micasa.org", 24))
        assertFalse(CamRemoto.mismaRed("10.0.0.5", "10.0.0.6", 32))
    }

    @Test fun esPrivada_reconoce_redes_de_casa_y_de_vpn() {
        assertTrue(CamRemoto.esPrivada("192.168.100.14"))
        assertTrue(CamRemoto.esPrivada("10.1.2.3"))
        assertTrue(CamRemoto.esPrivada("172.16.0.9"))
        assertTrue(CamRemoto.esPrivada("172.31.255.1"))
        assertTrue(CamRemoto.esPrivada("100.101.102.103"))
        assertFalse(CamRemoto.esPrivada("172.32.0.1"))
        assertFalse(CamRemoto.esPrivada("8.8.8.8"))
        assertFalse(CamRemoto.esPrivada("micasa.duckdns.org"))
    }

    @Test fun routerDe_es_la_uno_de_la_red() {
        assertEquals("192.168.1.1", CamRemoto.routerDe("192.168.1.20"))
        assertNull(CamRemoto.routerDe("micasa.duckdns.org"))
    }

    @Test fun lugarDe_ordena_las_cuatro_situaciones() {
        assertEquals(CamRemoto.Lugar.EN_CASA, CamRemoto.lugarDe(true, false, true))
        assertEquals(CamRemoto.Lugar.EN_CASA, CamRemoto.lugarDe(true, true, true))
        assertEquals(CamRemoto.Lugar.FUERA_CON_VPN, CamRemoto.lugarDe(true, true, false))
        assertEquals(CamRemoto.Lugar.FUERA_SIN_VPN, CamRemoto.lugarDe(true, false, false))
        assertEquals(CamRemoto.Lugar.SIN_RED, CamRemoto.lugarDe(false, false, false))
    }

    @Test fun estado_mismaRedCon_usa_la_wifi_del_telefono() {
        val st = CamRemoto.Estado("192.168.1.50", 24, false, true, true)
        assertTrue(st.mismaRedCon("192.168.1.20"))
        assertFalse(st.mismaRedCon("192.168.2.20"))
        assertFalse(CamRemoto.Estado(null, 0, false, true, false).mismaRedCon("192.168.1.20"))
        assertTrue(CamRemoto.Estado("192.168.1.50", 0, false, true, true).mismaRedCon("192.168.1.20"))
    }

    @Test fun veredicto_todo_llega() {
        assertTrue(CamRemoto.veredicto(CamRemoto.Lugar.EN_CASA, 4, 0, 4, true, true, false).startsWith("🟢 Llego a todas (4 de 4)"))
        val v = CamRemoto.veredicto(CamRemoto.Lugar.FUERA_CON_VPN, 1, 0, 1, true, true, false)
        assertTrue(v.contains("por la VPN"))
        assertTrue(v.contains("calidad ligera"))
    }

    @Test fun veredicto_algunas_llegan() {
        assertTrue(CamRemoto.veredicto(CamRemoto.Lugar.FUERA_CON_VPN, 3, 0, 4, true, true, false).startsWith("🟢 Llego a 3 de 4"))
    }

    @Test fun veredicto_sin_vpn_dice_que_falta_la_vpn() {
        val v = CamRemoto.veredicto(CamRemoto.Lugar.FUERA_SIN_VPN, 0, 0, 2, false, true, false)
        assertTrue(v.contains("No hay VPN activa"))
        assertTrue(v.contains("Tailscale"))
        assertTrue(CamRemoto.veredicto(CamRemoto.Lugar.FUERA_SIN_VPN, 0, 0, 2, false, true, true).contains("dirección externa"))
        assertFalse(CamRemoto.veredicto(CamRemoto.Lugar.FUERA_SIN_VPN, 0, 0, 2, false, false, false).contains("VPN"))
    }

    @Test fun veredicto_vpn_activa_separa_ruta_de_camara_apagada() {
        val sinRuta = CamRemoto.veredicto(CamRemoto.Lugar.FUERA_CON_VPN, 0, 0, 1, false, true, false)
        assertTrue(sinRuta.contains("no llega a tu red de casa"))
        assertTrue(sinRuta.contains("subnet router"))
        val apagada = CamRemoto.veredicto(CamRemoto.Lugar.FUERA_CON_VPN, 0, 0, 1, true, true, false)
        assertTrue(apagada.contains("La VPN llega a tu casa"))
        assertTrue(apagada.contains("la cámara no contesta"))
    }

    @Test fun veredicto_puerto_rechazado_sin_conexion_y_sin_camaras() {
        assertTrue(CamRemoto.veredicto(CamRemoto.Lugar.EN_CASA, 0, 1, 1, true, true, false).contains("rechaza el puerto"))
        assertTrue(CamRemoto.veredicto(CamRemoto.Lugar.SIN_RED, 0, 0, 3, false, true, false).startsWith("🔴"))
        assertEquals("Aún no hay cámaras guardadas.", CamRemoto.veredicto(CamRemoto.Lugar.EN_CASA, 0, 0, 0, false, false, false))
    }

    @Test fun veredicto_en_casa_sin_respuesta_avisa_de_otra_wifi_con_la_misma_numeracion() {
        val v = CamRemoto.veredicto(CamRemoto.Lugar.EN_CASA, 0, 0, 2, false, true, false)
        assertTrue(v.contains("misma numeración"))
        assertTrue(v.contains("activa tu VPN"))
    }

    @Test fun informe_no_lleva_ips_ni_claves_ni_direcciones_externas() {
        val filas = listOf(
            CamRemoto.Fila("a", "Patio", CamRemoto.Resp.OK, 84, false),
            CamRemoto.Fila("b", "Cocina", CamRemoto.Resp.NADA, -1, false),
            CamRemoto.Fila("c", "Garaje", CamRemoto.Resp.OK, 120, true)
        )
        val d = CamRemoto.Diagnostico(CamRemoto.Lugar.FUERA_CON_VPN, true, false, filas, true, true, true)
        val t = CamRemoto.informe(d, "16/12/2026 10:00")
        assertTrue(t.contains("Patio: 🟢 contesta (84 ms)"))
        assertTrue(t.contains("Cocina: 🔴 sin respuesta"))
        assertTrue(t.contains("por su dirección externa"))
        assertTrue(t.contains("VPN: activa"))
        assertTrue(t.contains("datos móviles"))
        assertTrue(t.contains("Llego a 2 de 3"))
        assertFalse(Regex("\\d+\\.\\d+\\.\\d+\\.\\d+").containsMatchIn(t))
        assertFalse(t.contains("rtsp"))
        assertFalse(t.contains("duckdns"))
    }

    @Test fun informe_sin_camaras_y_sin_red() {
        val d = CamRemoto.Diagnostico(CamRemoto.Lugar.SIN_RED, false, false, emptyList(), false, false, false)
        val t = CamRemoto.informe(d, "16/12/2026 10:00")
        assertTrue(t.contains("Conexión: ninguna"))
        assertTrue(t.contains("Cámaras: ninguna guardada."))
        assertNotNull(t)
    }
}
