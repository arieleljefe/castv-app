package com.castv.app

/** [RECEPTOR-52] Lo que se puede probar sin teléfono: leer pedidos SOAP, tiempos y la descripción de los servicios. */
object ReceptorLogica {

    private fun desescapar(s: String): String =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    fun valor(xml: String, nombre: String): String? {
        val m = Regex("<(?:\\w+:)?$nombre(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?$nombre>", RegexOption.DOT_MATCHES_ALL).find(xml)
        return m?.let { desescapar(it.groupValues[1].trim()) }
    }

    fun seguro(url: String): Boolean = url.startsWith("http://", true) || url.startsWith("https://", true)

    fun reloj(ms: Int): String {
        val s = maxOf(ms, 0) / 1000
        return "%d:%02d:%02d".format(java.util.Locale.US, s / 3600, s / 60 % 60, s % 60)
    }

    fun milis(texto: String): Int? {
        val p = texto.substringBefore('.').split(':').map { it.toIntOrNull() ?: return null }
        if (p.size != 3) return null
        return (p[0] * 3600 + p[1] * 60 + p[2]) * 1000
    }

    /** Cada acción como «Nombre entrada,entrada>salida,salida». */
    val servicios: Map<String, List<String>> = mapOf(
        "AVTransport" to listOf(
            "SetAVTransportURI InstanceID,CurrentURI,CurrentURIMetaData>", "Play InstanceID,Speed>", "Pause InstanceID>",
            "Stop InstanceID>", "Seek InstanceID,Unit,Target>",
            "GetTransportInfo InstanceID>CurrentTransportState,CurrentTransportStatus,CurrentSpeed",
            "GetPositionInfo InstanceID>Track,TrackDuration,TrackMetaData,TrackURI,RelTime,AbsTime,RelCount,AbsCount",
            "GetMediaInfo InstanceID>NrTracks,MediaDuration,CurrentURI,CurrentURIMetaData,NextURI,NextURIMetaData,PlayMedium,RecordMedium,WriteStatus"),
        "RenderingControl" to listOf(
            "GetVolume InstanceID,Channel>CurrentVolume", "SetVolume InstanceID,Channel,DesiredVolume>",
            "GetMute InstanceID,Channel>CurrentMute", "SetMute InstanceID,Channel,DesiredMute>"),
        "ConnectionManager" to listOf("GetProtocolInfo >Source,Sink", "GetCurrentConnectionIDs >ConnectionIDs"))

    fun scpd(servicio: String): String {
        val variables = LinkedHashSet<String>()
        val acciones = StringBuilder()
        for (linea in servicios[servicio].orEmpty()) {
            val (nombre, args) = linea.split(' ', limit = 2)
            val (entran, salen) = args.split('>')
            acciones.append("<action><name>$nombre</name><argumentList>")
            for ((lista, dir) in listOf(entran to "in", salen to "out")) for (a in lista.split(',').filter { it.isNotEmpty() }) {
                variables.add(a)
                acciones.append("<argument><name>$a</name><direction>$dir</direction><relatedStateVariable>V_$a</relatedStateVariable></argument>")
            }
            acciones.append("</argumentList></action>")
        }
        val estado = variables.joinToString("") { "<stateVariable sendEvents=\"no\"><name>V_$it</name><dataType>string</dataType></stateVariable>" }
        return "<?xml version=\"1.0\"?><scpd xmlns=\"urn:schemas-upnp-org:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>" +
            "<actionList>$acciones</actionList><serviceStateTable>$estado</serviceStateTable></scpd>"
    }
}
