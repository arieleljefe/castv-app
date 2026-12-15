package com.castv.app

/**
 * [FICHA-RED-1] Ficha de cualquier equipo de «Barrer la red»: qué es, qué puede y qué no puede hacer CASTV con él, y con
 * qué botón. Solo usa lo que el barrido ve (IP, puertos, nombre y fabricante); no abre nada ni cambia nada del equipo.
 */
object RedFicha {

    class Ficha(val que: String, val puede: List<String>, val noPuede: List<String>, val acciones: List<String>)

    /** ¿Es el router? Lo dice el DHCP (NetMeter.gateway); sin eso, el tipo «Router (probable)» del barrido. */
    fun esRouter(d: NetScan.Device, gateway: String?): Boolean =
        if (gateway != null) d.ip == gateway else d.type.startsWith("Router")

    /**
     * [ROUTER-PANEL-1] Dirección del panel del router según el puerto web que abrió, y si va por http (sin cifrar).
     * Prefiere https; sin puerto 80 ni 443 no hay dirección (puede usar otro puerto).
     */
    fun panelUrl(d: NetScan.Device): Pair<String, Boolean>? = when {
        443 in d.ports -> Pair("https://" + d.ip, false)
        80 in d.ports -> Pair("http://" + d.ip, true)
        else -> null
    }

    fun de(d: NetScan.Device, gateway: String?): Ficha {
        val p = d.ports
        val t = d.type
        val ip = "Copiar IP"
        return when {
            t.startsWith("Roku") || 8060 in p -> Ficha(
                "Roku (se maneja por su puerto de control 8060, ECP)",
                listOf("Usarlo como TV: música, video y fotos, con el receptor CASTV instalado",
                    "Mandarle teclas: encendido, inicio, volumen y flechas",
                    "Abrirle la biblioteca de CASTV en Roku Media Player",
                    "Probarlo: ficha, apps y reproductor"),
                listOf("Recibir archivos sin el receptor CASTV (sin él solo ve la biblioteca)",
                    "Reproducir lo que el Roku no soporta",
                    "Mostrar apps con DRM (Netflix y similares) desde CASTV"),
                listOf("Usar como TV", "Probar este Roku", "Instalar receptor CASTV", "Comprobar",
                    "Abrir biblioteca en el Roku", "mini mando", ip))
            d.dlna -> Ficha(
                "TV o reproductor con DLNA/UPnP",
                listOf("Recibir video, música y fotos de CASTV por DLNA",
                    "Pausa, volumen y posición desde CASTV",
                    "Leer su ficha (formatos que acepta) y probarla con un tono"),
                listOf("Encenderse sola desde apagada (depende de la TV, no es seguro)",
                    "Mostrar apps con DRM (Netflix y similares) desde CASTV",
                    "Reproducir lo que su ficha no acepta, salvo que CASTV lo convierta"),
                listOf("Usar como TV", "Ficha de la TV", "Probar esta TV", ip))
            t.startsWith("TV con DLNA") -> Ficha(
                "TV con DLNA que no contestó al SSDP",
                listOf("Probarla como TV DLNA desde Elegir TV"),
                listOf("Confirmar su nombre ni sus formatos: no contestó a la pregunta directa"),
                listOf("Elegir TV", ip))
            8008 in p || 8009 in p -> Ficha(
                "Chromecast o Google TV (Cast, puertos 8008 y 8009)",
                listOf("Recibir video, música y fotos por Cast: CASTV lo maneja con el SDK de Google (se elige en Elegir TV)"),
                listOf("Usar DLNA: no lo trae", "Asegurar que ya funcione: aún no se probó con un Chromecast real"),
                listOf("Elegir TV (camino Chromecast)", ip))
            (3000 in p || 3001 in p) && 80 !in p -> Ficha(
                "LG webOS (probable; puertos 3000 y 3001)",
                listOf("Recibir envíos tras emparejarse por red desde Elegir TV"),
                listOf("Recibir nada antes de emparejarse", "Asegurar que ya funcione: sin probar en una LG real",
                    "Confirmar el modelo: el barrido solo ve los puertos"),
                listOf("Elegir TV (camino LG)", ip))
            8001 in p || 9197 in p || 55000 in p -> Ficha(
                "Samsung Smart TV (probable; puertos 8001, 9197 o 55000)",
                listOf("Recibir envíos tras emparejarse por red desde Elegir TV"),
                listOf("Recibir nada antes de emparejarse", "Asegurar que ya funcione: sin probar en una Samsung real",
                    "Confirmar el modelo: el barrido solo ve los puertos"),
                listOf("Elegir TV (camino Samsung)", ip))
            554 in p -> Ficha(
                "Cámara o grabador (RTSP, puerto 554)",
                listOf("Añadirla como cámara y verla en CASTV y en la TV"),
                listOf("Verla desde fuera de tu casa", "Cambiar sus ajustes ni saber su clave"),
                listOf("Usar como cámara", ip))
            esRouter(d, gateway) -> {
                val panel = panelUrl(d)
                Ficha(
                    if (gateway != null) "Router (el que da la IP a tu teléfono)" else "Router (probable)",
                    listOfNotNull("Medir su respuesta con el «Medidor de red»",
                        if (panel != null) "Abrir su panel en el navegador del teléfono; CASTV no guarda ni pide usuario ni clave" else null),
                    listOfNotNull("Cambiar sus ajustes", "Saber ni guardar su usuario o su clave",
                        when {
                            panel == null -> "Abrir su panel desde aquí: no abrió puerto web (80 o 443); puede usar otro puerto"
                            panel.second -> "Cifrar la conexión: este router solo ofrece http y lo que escribas viaja sin cifrar por tu Wi-Fi"
                            else -> null
                        }),
                    listOfNotNull("Medidor de red (arriba)", if (panel != null) "Abrir panel del router" else null, ip))
            }
            5555 in p -> Ficha(
                "Android con ADB abierto (puerto 5555)",
                listOf("Mostrarlo en el barrido"),
                listOf("Controlarlo ni enviarle archivos: CASTV no usa ADB",
                    "Cerrar ese puerto por ti: si no lo usas, apaga la depuración inalámbrica en ese aparato"),
                listOf(ip))
            445 in p -> Ficha(
                "PC o NAS con archivos compartidos (puerto 445)",
                listOf("Añadirlo en Más › Mis equipos (carpetas de Windows)",
                    "Despertarlo por Wake-on-LAN desde el Panel de la casa, si ya está en Mis equipos"),
                listOf("Entrar sin su usuario y su clave", "Enviarlo a la TV como si fuera una TV"),
                listOf(ip))
            80 in p || 443 in p -> Ficha(
                "Equipo con página web (repetidor, cámara, impresora…)",
                listOf("Copiar su IP para abrir su página en el navegador"),
                listOf("Saber qué es exactamente: el barrido solo ve puertos y nombre"),
                listOf(ip))
            22 in p -> Ficha(
                "Equipo con SSH (puerto 22)",
                listOf("Mostrarlo en el barrido"),
                listOf("Conectarse a él ni enviarle archivos"),
                listOf(ip))
            else -> Ficha(
                "Responde, sin puertos conocidos (teléfono, TV en espera…)",
                listOf("Mostrarlo en el barrido"),
                listOf("Enviarle nada ni saber qué es: no muestra servicios"),
                listOf(ip))
        }
    }

    /** El texto de la ficha: nombre, qué es, qué puede, qué no puede y qué botones tiene la tarjeta. */
    fun texto(d: NetScan.Device, gateway: String?): String {
        val f = de(d, gateway)
        val sb = StringBuilder()
        val nombre = listOf(d.name, d.detail).filter { it.isNotBlank() }.joinToString(" · ")
        if (nombre.isNotEmpty()) sb.append(nombre.replace("&quot;", "\"")).append('\n')
        sb.append("Qué es: ").append(f.que).append('\n')
        sb.append("Puertos abiertos: ").append(if (d.ports.isEmpty()) "ninguno conocido" else d.ports.joinToString(", ")).append('\n')
        sb.append("\nCASTV puede:\n")
        for (x in f.puede) sb.append("  ✔ ").append(x).append('\n')
        sb.append("\nCASTV no puede:\n")
        for (x in f.noPuede) sb.append("  ✖ ").append(x).append('\n')
        sb.append("\nAcciones: ").append(f.acciones.joinToString(" · ")).append('\n')
        sb.append("\nEl barrido solo ve IP, puertos y lo que el equipo publica; lo demás no lo sabe.")
        return sb.toString()
    }
}
