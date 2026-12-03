package com.castv.app

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * [TV-DIAG-1b] «Probar esta TV»: pasos cortos que dicen qué sabe hacer una TV con la app, uno por uno, para saber
 * dónde falla sin adivinar. Lee la ficha, elige la TV (como «Usar como TV»), comprueba el control, la posición y el
 * volumen, reproduce un tono suave de prueba desde el teléfono (WAV generado aquí, sin archivos), mide si llega a
 * «reproduciendo», si la posición avanza, si pausa y continúa y si acepta buscar. No cambia el volumen de la TV.
 * El video (mp4/TS) no se prueba aquí: la app no genera video de prueba; la ficha dice si la TV declara aceptarlo.
 */
object TvPrueba {

    class Paso(val titulo: String, val ok: Boolean?, val detalle: String) {
        fun linea(): String =
            (if (ok == true) "✅" else if (ok == false) "❌" else "ℹ️") + " " + titulo + (if (detalle.isNotEmpty()) ": $detalle" else "")
    }

    @Volatile private var tonoCache: ByteArray? = null

    /** Tono de 440 Hz, 12 s, mono, 16 bits, 44,1 kHz, bajito y con entrada y salida suaves. Se genera una vez. */
    fun tono(): ByteArray {
        tonoCache?.let { return it }
        val rate = 44100
        val secs = 12
        val n = rate * secs
        val pcm = ByteArray(n * 2)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val fade = minOf(1.0, minOf(t / 0.2, (secs - t) / 0.2))
            val v = (Math.sin(2.0 * Math.PI * 440.0 * t) * 0.2 * fade * 32767.0).toInt()
            pcm[2 * i] = (v and 0xff).toByte()
            pcm[2 * i + 1] = ((v shr 8) and 0xff).toByte()
        }
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray(Charsets.US_ASCII))
        h.putInt(36 + pcm.size)
        h.put("WAVE".toByteArray(Charsets.US_ASCII))
        h.put("fmt ".toByteArray(Charsets.US_ASCII))
        h.putInt(16)
        h.putShort(1.toShort())
        h.putShort(1.toShort())
        h.putInt(rate)
        h.putInt(rate * 2)
        h.putShort(2.toShort())
        h.putShort(16.toShort())
        h.put("data".toByteArray(Charsets.US_ASCII))
        h.putInt(pcm.size)
        val out = h.array() + pcm
        tonoCache = out
        return out
    }

    private fun esperarEstado(querido: String, maxSeg: Int, vistos: MutableList<String>): Boolean {
        for (i in 1..maxSeg) {
            val s = TvController.getTransportState()
            if (vistos.isEmpty() || vistos.last() != s) vistos.add(s)
            if (s == querido) return true
            try { Thread.sleep(1000) } catch (e: InterruptedException) { return false }
        }
        return false
    }

    /** [TV-DIAG-1 C-3] Espera a que la TV deje de estar en [estado] (hasta [maxSeg] s). */
    private fun esperarDeja(estado: String, maxSeg: Int): Boolean {
        for (i in 1..maxSeg) {
            if (TvController.getTransportState() != estado) return true
            try { Thread.sleep(1000) } catch (e: InterruptedException) { return false }
        }
        return false
    }

    /** Hace la prueba completa (llamar desde un hilo de fondo). [onPaso] se llama al acabar cada paso. Devuelve el texto final. */
    fun run(ctx: Context, nombre: String, ip: String, port: Int, path: String, onPaso: (Paso) -> Unit): String {
        val pasos = ArrayList<Paso>()
        fun add(p: Paso) {
            pasos.add(p)
            DebugLog.add("PRUEBA TV $ip: " + p.linea())
            onPaso(p)
        }
        try {
            // 1. Ficha
            val f = TvFicha.read(ip, port, path)
            TvFicha.save(ctx, f)
            if (!f.leida) {
                add(Paso("Descripción de la TV", false, "no se pudo leer en $ip:$port (¿apagada o en otra red?)"))
                return cerrar(ctx, ip, pasos)
            }
            // [TV-MEMORIA-1] la TV probada queda guardada con su fabricante y modelo
            TvMemoria.remember(ctx, ip, port, path, f.nombre.ifEmpty { nombre },
                listOf(f.fabricante, f.modelo).filter { it.isNotEmpty() }.joinToString(" "), "", "prueba")
            add(Paso("Ficha de la TV", true,
                (f.fabricante.ifEmpty { "?" }) + " " + (f.modelo.ifEmpty { "?" }) + " · servicios: " + f.servicios.size + " · formatos: " + f.formatos))
            if (!f.tieneAvt) {
                add(Paso("AVTransport", false, "la TV no lo publica: no se le puede mandar video por DLNA"))
                return cerrar(ctx, ip, pasos)
            }

            // 2. Elegir la TV (como «Usar como TV»): así la protección de red (RED-1) deja pasar sus peticiones
            ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putString("tvIp", ip).apply()
            TvController.select(TvController.Tv(nombre, ip, port, path))
            add(Paso("Elegir la TV y leer rutas", true,
                "control " + TvController.controlPath + " · volumen " + (TvController.renderPath ?: "no publica") + " (queda elegida como salida)"))

            // 3. Control
            val st0 = TvController.getTransportState()
            add(Paso("Control (estado de reproducción)", st0 != "UNKNOWN", "estado: $st0"))

            // 4. Posición
            val pos0 = TvController.getPositionInfo()
            add(Paso("Posición", pos0 != null, if (pos0 == null) "sin respuesta" else "posición ${pos0.first}s de ${pos0.second}s"))

            // 5. Volumen (solo lectura)
            if (TvController.renderPath == null) {
                add(Paso("Volumen", null, "la TV no publica control de volumen"))
            } else {
                val v = TvController.getVolume()
                add(Paso("Volumen (lectura)", v != null,
                    if (v == null) "sin respuesta" else "volumen $v (algunas TVs dan 0 hasta el primer cambio)"))
            }

            // 6. Tono de prueba desde el teléfono
            val phoneIp = try { CastvNet.localIpAddress(ip) } catch (e: Exception) { null }
            if (phoneIp == null) {
                add(Paso("Tono de prueba", false, "el teléfono no tiene IP en esa red"))
                return cerrar(ctx, ip, pasos)
            }
            val url = "http://$phoneIp:${ServerPort.port}/diag/tono.wav"
            // [TV-DIAG-1 C-3] parar lo que la TV ya estuviera reproduciendo: si no, «PLAYING» puede ser de antes
            try { TvController.stop() } catch (e: Exception) { }
            esperarDeja("PLAYING", 5)
            val hits0 = MediaServer.diagHits
            val accepted = TvController.setUriAndPlay(url, "Prueba CASTV", "audio/wav", true, TvReceta.BASE)   // [TV-DIAG-1 C] siempre la normal primero
            val vistos = ArrayList<String>()
            var sonando = if (accepted) esperarEstado("PLAYING", 10, vistos) else false
            var pidio = MediaServer.diagHits > hits0
            var esp = 0
            while (!pidio && esp < 6) {   // [TV-DIAG-1 C-3] dar hasta 3 s a que la TV pida el archivo
                try { Thread.sleep(500) } catch (e: InterruptedException) { break }
                pidio = MediaServer.diagHits > hits0
                esp++
            }
            val wavDice = if (f.mimes.isEmpty()) "la TV no informó formatos" else if (f.acepta("wav")) "la TV dice aceptar WAV" else "la TV no dice aceptar WAV"
            val detalleTono = "estados: " + (if (vistos.isEmpty()) "-" else vistos.joinToString(" → ")) +
                " · la TV " + (if (pidio) "pidió" else "NO pidió") + " el archivo · " + wavDice
            if (!accepted) {
                add(Paso("Tono de prueba", false, "la TV rechazó SetAVTransportURI o Play (ver registro). $wavDice"))
            } else if (sonando) {
                if (pidio) add(Paso("Tono de prueba", true, detalleTono))
                else add(Paso("Tono de prueba", null, detalleTono + " · no se vio que la TV pidiera el archivo (el estado puede ser de antes)"))
            } else {
                val pista = if (!pidio) " · si no pidió el archivo: revisa «Proteger el servidor» o la red" else ""
                add(Paso("Tono de prueba", false, detalleTono + pista))
            }

            // [TV-DIAG-1 C] Buscar receta: si con la forma normal no suena, probar las otras (solo si la TV llegó a pedir el archivo o rechazó el envío)
            if (!sonando && (pidio || !accepted)) {
                val probadas = ArrayList<String>()
                var hallada: TvReceta.Receta? = null
                for (r in TvReceta.LADDER) {
                    if (r.id == "base") continue
                    if (r.alt && r.mimeFor("audio/wav") == "audio/wav") continue
                    probadas.add(r.id)
                    val okR = TvController.setUriAndPlay(url, "Prueba CASTV", "audio/wav", true, r)
                    if (okR && esperarEstado("PLAYING", 6, ArrayList<String>())) { hallada = r; break }
                }
                val h = hallada
                if (h != null) {
                    TvReceta.guardar(ctx, ip, h.id)
                    sonando = true
                    add(Paso("Buscar receta", true, "«" + h.texto + "» (" + h.id + ") hizo sonar el tono; queda guardada para esta TV y se usa al mandarle algo"))
                } else {
                    add(Paso("Buscar receta", false, "ninguna de ${probadas.size} recetas hizo sonar el tono (" + probadas.joinToString(", ") + ")"))
                }
            } else if (!sonando) {
                add(Paso("Buscar receta", null, "no se busca: la TV ni siquiera pidió el archivo (es de red o de la protección RED-1, no de formato)"))
            } else if (TvReceta.aprendida(ctx, ip) != null) {
                TvReceta.borrar(ctx, ip)
                add(Paso("Receta guardada", null, "la TV funciona con la receta normal; se borró la receta guardada"))
            }

            if (sonando) {
                // 7. La posición avanza
                val p1i = TvController.getPositionInfo()
                val p1 = p1i?.first ?: -1
                try { Thread.sleep(2500) } catch (e: InterruptedException) { }
                val p2i = TvController.getPositionInfo()
                val p2 = p2i?.first ?: -1
                // [TV-DIAG-1 C-3] algunas TVs (p. ej. Windows Media Player) dan posición y duración sin sentido: «sin dato», no fallo
                val durCorta = (p2i?.second?.toInt() ?: 0) <= 1
                val sinDato = p1 < 0 || p2 < 0 || (p2 == p1 && durCorta)
                add(Paso("La posición avanza", if (sinDato) null else p2 > p1,
                    if (p1 < 0 || p2 < 0) "la TV no informa la posición"
                    else if (sinDato) "de ${p1}s a ${p2}s: esta TV no informa bien la posición (no es grave)"
                    else "de ${p1}s a ${p2}s"))

                // 8. Pausa y continuar
                val pOk = TvController.pause()
                val v2 = ArrayList<String>()
                val pausada = pOk && esperarEstado("PAUSED", 4, v2)
                val cOk = TvController.play()
                val v3 = ArrayList<String>()
                val seguia = cOk && esperarEstado("PLAYING", 4, v3)
                add(Paso("Pausa y continuar", pausada && seguia,
                    "pausa " + (if (pausada) "sí" else "NO") + " · continuar " + (if (seguia) "sí" else "NO")))

                // 9. Buscar (opcional)
                val sk = TvController.seek(5)
                add(Paso("Buscar un punto (opcional)", if (sk) true else null,
                    if (sk) "la TV aceptó saltar a 0:05" else "la TV no lo acepta (no es grave)"))
            }

            // 10. Video: no se prueba aquí
            add(Paso("Video (mp4 / TS)", null,
                if (f.mimes.isEmpty()) "no se prueba aquí; la TV no informó formatos"
                else "no se prueba aquí; la TV dice: " + "mp4 " + (if (f.acepta("mp4")) "sí" else "NO") + " · ts " + (if (f.acepta("ts")) "sí" else "NO") + " · hls " + (if (f.acepta("hls")) "sí" else "NO")))
        } catch (e: Exception) {
            DebugLog.err("PRUEBA TV", e)
            add(Paso("Prueba interrumpida", false, e.javaClass.simpleName))
        } finally {
            try { TvController.stop() } catch (e: Exception) { }
        }
        return cerrar(ctx, ip, pasos)
    }

    private fun cerrar(ctx: Context, ip: String, pasos: List<Paso>): String {
        val malos = pasos.count { it.ok == false }
        val buenos = pasos.count { it.ok == true }
        val sb = StringBuilder()
        sb.append("Prueba de la TV\n")
        for (p in pasos) sb.append(p.linea()).append('\n')
        sb.append(if (malos == 0) "Resultado: $buenos pasos bien, ninguno falló" else "Resultado: $buenos bien, $malos con fallo")
        val t = sb.toString()
        TvFicha.saveTest(ctx, ip, t)
        DebugLog.add("PRUEBA TV $ip: resultado $buenos bien, $malos con fallo")
        return t
    }
}
