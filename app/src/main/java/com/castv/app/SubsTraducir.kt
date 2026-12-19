package com.castv.app

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

/**
 * [SUBS-TRADUCIR-1] Traduce las frases de los subtitulos con ML Kit Translate: el modelo de cada idioma (unos 30 MB)
 * se baja una sola vez y luego se traduce en el telefono, sin enviar el texto a ningun servidor.
 */
object SubsTraducir {

    class Idioma(val codigo: String, val nombre: String)

    val IDIOMAS = listOf(
        Idioma(TranslateLanguage.SPANISH, "Español"),
        Idioma(TranslateLanguage.ENGLISH, "Inglés"),
        Idioma(TranslateLanguage.PORTUGUESE, "Portugués"),
        Idioma(TranslateLanguage.FRENCH, "Francés"),
        Idioma(TranslateLanguage.ITALIAN, "Italiano"),
        Idioma(TranslateLanguage.GERMAN, "Alemán"))

    @Volatile var ocupado = false
        private set

    /**
     * Traduce [textos] de [de] a [a]. [fin] se llama una vez, en el hilo principal: la lista traducida (mismo orden y
     * tamano) o null con el motivo en palabras simples. Si alguna frase falla, queda la original.
     */
    fun traducir(textos: List<String>, de: String, a: String, fin: (List<String>?, String) -> Unit) {
        if (ocupado) { fin(null, "Ya se está traduciendo"); return }
        ocupado = true
        val tr = try {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(de).setTargetLanguage(a).build())
        } catch (e: Exception) {
            ocupado = false
            DebugLog.add("SUBS-TRADUCIR-1: no se pudo crear el traductor (" + e.javaClass.simpleName + ")")
            fin(null, "No se pudo preparar el traductor")
            return
        }
        fun cerrar(res: List<String>?, motivo: String) {
            try { tr.close() } catch (e: Exception) { }
            ocupado = false
            fin(res, motivo)
        }
        tr.downloadModelIfNeeded(DownloadConditions.Builder().requireWifi().build())
            .addOnFailureListener { e ->
                DebugLog.add("SUBS-TRADUCIR-1: modelo no disponible (" + e.javaClass.simpleName + ")")
                cerrar(null, "No se pudo bajar el idioma. Conéctate a Wi-Fi e inténtalo de nuevo")
            }
            .addOnSuccessListener {
                val out = ArrayList<String>(textos.size)
                var fallos = 0
                fun siguiente() {
                    val i = out.size
                    if (i >= textos.size) {
                        DebugLog.add("SUBS-TRADUCIR-1: " + textos.size + " frases, " + fallos + " sin traducir")
                        cerrar(out, "")
                        return
                    }
                    val t = textos[i]
                    if (t.isBlank()) { out.add(t); siguiente(); return }
                    tr.translate(t)
                        .addOnSuccessListener { out.add(it.ifBlank { t }); siguiente() }
                        .addOnFailureListener { fallos++; out.add(t); siguiente() }
                }
                siguiente()
            }
    }
}
