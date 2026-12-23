package com.castv.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.io.File
import kotlin.concurrent.thread

/**
 * [BUSCA-46] Más › Fotos › «Buscar por lo que se ve»: analiza en el teléfono las fotos de una carpeta elegida (ML Kit)
 * y las busca por tema o por caras. El índice queda en la carpeta privada de la app y solo se analizan las fotos nuevas.
 */
object BuscaFotos {
    private const val MAX = 5000

    private class Archivo(val uri: Uri, val cambio: Long)
    private class Dato(val cambio: Long, val foto: BuscaFotosLogica.Foto)

    @Volatile private var ocupado = false
    @Volatile private var parar = false
    private var ultima = ""

    private fun prefs(c: Context) = c.getSharedPreferences("castv_buscafotos", Context.MODE_PRIVATE)
    private fun indice(c: Context) = File(c.filesDir, "busca_fotos.tsv")

    fun abrir(a: MainActivity) {
        if (ocupado) { aviso(a, "Todavía se están analizando las fotos"); return }
        val carpeta = prefs(a).getString("carpeta", null)
        if (carpeta == null) elegir(a) else analizar(a, Uri.parse(carpeta))
    }

    private fun elegir(a: MainActivity) {
        var launcher: androidx.activity.result.ActivityResultLauncher<Uri?>? = null
        launcher = a.activityResultRegistry.register("busca_fotos", ActivityResultContracts.OpenDocumentTree()) { uri ->
            launcher?.unregister()
            if (uri != null) {
                try { a.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                catch (e: Exception) { DebugLog.err("BUSCA-46 permiso", e) }
                prefs(a).edit().putString("carpeta", uri.toString()).apply()
                analizar(a, uri)
            }
        }
        aviso(a, "Elige la carpeta de tus fotos (por ejemplo DCIM)")
        launcher.launch(null)
    }

    private fun aviso(a: MainActivity, m: String) = CastvToast.makeText(a, m, android.widget.Toast.LENGTH_LONG).show()

    /** Recorre la carpeta y sus subcarpetas (las ocultas no). Lanza una excepción si ya no hay permiso. */
    private fun listar(c: Context, arbol: Uri): List<Archivo> {
        val out = ArrayList<Archivo>()
        val cola = ArrayDeque<String>()
        cola.add(DocumentsContract.getTreeDocumentId(arbol))
        val columnas = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        while (cola.isNotEmpty() && out.size < MAX && !parar) {
            val hijos = DocumentsContract.buildChildDocumentsUriUsingTree(arbol, cola.removeFirst())
            c.contentResolver.query(hijos, columnas, null, null, null)?.use {
                while (it.moveToNext() && out.size < MAX) {
                    val id = it.getString(0) ?: continue
                    val nombre = it.getString(1) ?: ""
                    val tipo = it.getString(2) ?: ""
                    if (nombre.startsWith(".")) continue
                    if (tipo == DocumentsContract.Document.MIME_TYPE_DIR) cola.add(id)
                    else if (tipo.startsWith("image/")) out.add(Archivo(DocumentsContract.buildDocumentUriUsingTree(arbol, id), it.getLong(3)))
                }
            }
        }
        return out
    }

    private fun cargar(c: Context): HashMap<String, Dato> {
        val out = HashMap<String, Dato>()
        try {
            val f = indice(c)
            if (f.exists()) f.forEachLine { linea ->
                val p = linea.split('\t')
                if (p.size == 4) out[p[0]] = Dato(p[1].toLongOrNull() ?: 0L,
                    BuscaFotosLogica.Foto(p[2].toIntOrNull() ?: 0, p[3].split(';').filter { it.isNotEmpty() }.toSet()))
            }
        } catch (e: Exception) { DebugLog.err("BUSCA-46 índice", e) }
        return out
    }

    private fun guardar(c: Context, datos: Map<String, Dato>) {
        try {
            val part = File(c.filesDir, "busca_fotos.part")
            part.bufferedWriter().use { w ->
                for ((u, d) in datos) w.write("$u\t${d.cambio}\t${d.foto.caras}\t${d.foto.etiquetas.joinToString(";")}\n")
            }
            part.renameTo(indice(c))
        } catch (e: Exception) { DebugLog.err("BUSCA-46 guardar", e) }
    }

    private fun analizar(a: MainActivity, arbol: Uri) {
        if (ocupado) return
        ocupado = true
        parar = false
        val app = a.applicationContext
        val texto = Hojas.texto(a, "Buscando fotos nuevas…")
        val hoja = Hojas.panel(a, "Buscar por lo que se ve", view = texto, cancelable = false, botones = listOf(
            Hojas.Boton("Parar y buscar en lo analizado", cierra = false) { parar = true; texto.text = "Parando…" }))
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            var fotos: List<Archivo> = emptyList()
            val datos = cargar(app)
            var error: String? = null
            try {
                fotos = listar(app, arbol)
                val nuevas = fotos.filter { datos[it.uri.toString()]?.cambio != it.cambio }
                if (nuevas.isNotEmpty()) {
                    val etiquetador = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build())
                    val detector = FaceDetection.getClient()
                    try {
                        var fallos = 0
                        for ((i, f) in nuevas.withIndex()) {
                            if (parar) break
                            a.runOnUiThread { texto.text = "Analizando ${i + 1} de ${nuevas.size}…" }
                            try {
                                val b = PhotoViewer.decode(app, f.uri, 1024) ?: continue
                                val img = InputImage.fromBitmap(b, 0)
                                val etiquetas = Tasks.await(etiquetador.process(img)).map { it.text.lowercase(java.util.Locale.US) }.toSet()
                                val caras = Tasks.await(detector.process(img)).size
                                datos[f.uri.toString()] = Dato(f.cambio, BuscaFotosLogica.Foto(caras, etiquetas))
                                b.recycle()
                            } catch (e: Exception) {
                                if (fallos++ == 0) DebugLog.err("BUSCA-46 foto", e)
                            }
                            if (i % 50 == 49) guardar(app, datos)
                        }
                    } finally {
                        etiquetador.close()
                        detector.close()
                    }
                    guardar(app, datos)
                }
            } catch (e: Throwable) {
                DebugLog.add("BUSCA-46: falló (" + e.javaClass.simpleName + ")")
                error = "No se pudo leer la carpeta o analizar las fotos"
            }
            ocupado = false
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                try { hoja.dismiss() } catch (e: Exception) { }
                val listas = fotos.sortedByDescending { it.cambio }.mapNotNull { f -> datos[f.uri.toString()]?.let { f.uri to it.foto } }
                val e = error
                if (listas.isEmpty()) {
                    Hojas.panel(a, "Buscar por lo que se ve", e ?: "No hay fotos analizadas en esa carpeta.", botones = listOf(
                        Hojas.Boton("Elegir otra carpeta") { elegir(a) }, Hojas.Boton("Cerrar")))
                } else preguntar(a, listas)
            }
        }
    }

    private fun preguntar(a: MainActivity, fotos: List<Pair<Uri, BuscaFotosLogica.Foto>>) {
        val campo = Hojas.campo(a, "playa, cumpleaños, perro, personas…", ultima)
        Hojas.panel(a, "Buscar en ${fotos.size} fotos", view = Hojas.caja(a, campo), foco = campo, botones = listOf(
            Hojas.Boton("Buscar") { buscar(a, fotos, campo.text.toString()) },
            Hojas.Boton("Elegir otra carpeta") { elegir(a) },
            Hojas.Boton("Cancelar")))
    }

    private fun buscar(a: MainActivity, fotos: List<Pair<Uri, BuscaFotosLogica.Foto>>, consulta: String) {
        ultima = consulta.trim()
        val halladas = fotos.filter { BuscaFotosLogica.coincide(it.second, ultima) }.map { it.first }
        if (halladas.isEmpty()) {
            val raras = BuscaFotosLogica.desconocidas(ultima)
            val motivo = if (raras.isEmpty()) "No encontré fotos de «$ultima»."
                else "Todavía no sé buscar: " + raras.joinToString(", ") + ". Prueba con playa, comida, perro, boda o personas."
            Hojas.panel(a, "Sin resultados", motivo, botones = listOf(
                Hojas.Boton("Buscar otra cosa") { preguntar(a, fotos) }, Hojas.Boton("Cerrar")))
            return
        }
        aviso(a, "${halladas.size} fotos · 📺 las pasa a la TV")
        PhotoViewer.show(a, halladas, { preguntar(a, fotos) }, Colecciones.accionFoto(a)) { lista -> a.fotosVerToTv(lista) }
    }
}
