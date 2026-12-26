package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream

/**
 * [CASA-FOTOS-1] Fotos para «Mi casa desde fuera»: SOLO las de la carpeta que se eligió en «Buscar por lo que se ve»
 * ([BuscaFotos]), sin las subcarpetas ocultas. Se entregan como JPEG reducido (sin los datos de ubicación del original).
 */
object CasaFotos {
    private const val MAX = 5000
    private const val VIGENCIA = 5 * 60_000L

    class Foto(val clave: String, val uri: Uri, val cambio: Long)

    private var lista: List<Foto> = emptyList()
    private var de = ""
    private var leida = 0L

    private fun carpeta(c: Context): String? =
        c.getSharedPreferences("castv_buscafotos", Context.MODE_PRIVATE).getString("carpeta", null)

    fun hayCarpeta(c: Context): Boolean = carpeta(c) != null

    /** Las más nuevas primero. La lista se reutiliza 5 min; cambia antes si cambian la carpeta o las ocultas. */
    @Synchronized
    fun listar(c: Context): List<Foto> {
        val elegida = carpeta(c) ?: return emptyList()
        val ocultas = DlnaServer.hiddenSet(c)
        val marca = elegida + "|" + ocultas.sorted().joinToString("|")
        val ahora = System.currentTimeMillis()
        if (marca == de && ahora - leida < VIGENCIA) return lista
        val out = ArrayList<Foto>()
        try {
            val arbol = Uri.parse(elegida)
            val raiz = DocumentsContract.getTreeDocumentId(arbol)
            val rutaRaiz = raiz.substringAfter(':', "").trim('/')
            val cola = ArrayDeque<Pair<String, String>>()
            if (!DlnaServer.isHidden(ocultas, rutaRaiz.substringAfterLast('/'), rutaRaiz)) cola.add(raiz to rutaRaiz)
            val columnas = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cola.isNotEmpty() && out.size < MAX) {
                val (id, ruta) = cola.removeFirst()
                val hijos = DocumentsContract.buildChildDocumentsUriUsingTree(arbol, id)
                c.contentResolver.query(hijos, columnas, null, null, null)?.use {
                    while (it.moveToNext() && out.size < MAX) {
                        val hijo = it.getString(0) ?: continue
                        val nombre = it.getString(1) ?: ""
                        val tipo = it.getString(2) ?: ""
                        if (nombre.startsWith(".")) continue
                        if (tipo == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val sub = if (ruta.isEmpty()) nombre else "$ruta/$nombre"
                            if (!DlnaServer.isHidden(ocultas, nombre, sub)) cola.add(hijo to sub)
                        } else if (tipo.startsWith("image/")) {
                            val uri = DocumentsContract.buildDocumentUriUsingTree(arbol, hijo)
                            out.add(Foto(Integer.toHexString(uri.toString().hashCode()), uri, it.getLong(3)))
                        }
                    }
                }
            }
        } catch (e: Exception) { DebugLog.err("CASA-FOTOS lista", e) }
        lista = out.sortedByDescending { it.cambio }
        de = marca
        leida = ahora
        return lista
    }

    private val unaALaVez = Any()

    /** JPEG de la foto con su lado mayor cerca de [lado]; null si ya no está. De una en una para no llenar la memoria. */
    fun jpeg(c: Context, clave: String, lado: Int): ByteArray? {
        val f = listar(c).firstOrNull { it.clave == clave } ?: return null
        synchronized(unaALaVez) {
            val b = PhotoViewer.decode(c.applicationContext, f.uri, lado) ?: return null
            val out = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.JPEG, 80, out)
            b.recycle()
            return out.toByteArray()
        }
    }
}
