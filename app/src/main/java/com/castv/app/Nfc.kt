package com.castv.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast

const val ACT_NFC = "com.castv.app.NFC"

/** [NFC-1] La etiqueta solo lleva un número al azar; la acción queda guardada en este teléfono (nada privado en la etiqueta). */
object Nfc {
    private fun sp(c: Context) = c.getSharedPreferences("castv_nfc", Context.MODE_PRIVATE)
    fun action(c: Context, id: String): List<String>? = sp(c).getString(id, null)?.split("\n")

    private fun aviso(a: Activity, t: String) = a.runOnUiThread { CastvToast.makeText(a, t, Toast.LENGTH_LONG).show() }

    /** Espera una etiqueta y la graba. El lector sigue activo hasta cerrar la hoja, para que no se dispare al grabarla. */
    fun grabar(a: Activity, accion: String) {
        val nfc = NfcAdapter.getDefaultAdapter(a) ?: run { aviso(a, "Este teléfono no tiene NFC"); return }
        if (!nfc.isEnabled) {
            aviso(a, "Enciende el NFC y vuelve a intentarlo")
            try { a.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) } catch (e: Exception) { DebugLog.err("NFC ajustes", e) }
            return
        }
        val id = java.util.UUID.randomUUID().toString().take(8)
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V
        nfc.enableReaderMode(a, { tag ->
            if (escribir(tag, NdefMessage(arrayOf(NdefRecord.createUri("castv://nfc/$id"))))) {
                sp(a).edit().putString(id, accion).apply()
                aviso(a, "✅ Etiqueta grabada. Aléjala y pulsa «Listo»")
            } else aviso(a, "No se pudo grabar: mantén la etiqueta quieta o prueba otra")
        }, flags, Bundle())
        val d = HojaAlerta(a)
            .setTitle("Grabar etiqueta NFC")
            .setMessage("Acerca la etiqueta a la parte de atrás del teléfono. Se borrará lo que tenga.")
            .setNegativeButton("Listo", null)
            .show()
        d.setOnDismissListener { nfc.disableReaderMode(a) }
    }

    private fun escribir(tag: Tag, msg: NdefMessage): Boolean = try {
        val ndef = Ndef.get(tag)
        if (ndef != null) ndef.use {
            it.connect()
            val cabe = it.isWritable && it.maxSize >= msg.toByteArray().size
            if (cabe) it.writeNdefMessage(msg)
            cabe
        } else NdefFormatable.get(tag)?.use { it.connect(); it.format(msg); true } ?: false
    } catch (e: Exception) { DebugLog.err("NFC grabar", e); false }
}

/** Recibe la etiqueta (sin pantalla propia) y la pasa a la pantalla principal. */
class NfcActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri: Uri? = intent?.data
        if (uri != null) startActivity(Intent(this, MainActivity::class.java).setAction(ACT_NFC).setData(uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
