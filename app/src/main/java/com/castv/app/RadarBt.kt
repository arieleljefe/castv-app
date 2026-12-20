package com.castv.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * [RADAR-BT-1] Mi red › «📡 Radar Bluetooth»: escucha los anuncios Bluetooth de bajo consumo (BLE) de los aparatos cercanos y los ordena por
 * la fuerza de la señal, para encontrar audífonos, mandos o relojes («caliente» = más cerca). Solo escucha: no se conecta ni empareja nada.
 * No guarda nada en el teléfono ni sale a internet; las direcciones solo viven mientras el radar está abierto. Sin nada al `/log` (R9).
 * Solo oye lo que está anunciándose: un aparato apagado, dentro de su estuche o conectado a otro teléfono a menudo no sale.
 */
object RadarBt {
    fun disponible(ctx: Context): Boolean = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

    /** Android 12 o más: «Dispositivos cercanos» (buscar y leer nombres, un solo permiso para el usuario). Antes: la ubicación. */
    fun permisos(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hayPermisos(ctx: Context): Boolean =
        permisos().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    /** Una búsqueda. [error] queda en «apagado» si el Bluetooth está apagado, o con el motivo si falló. */
    class Sesion(private val ctx: Context) {
        private val vistos = LinkedHashMap<String, RadarBtLogica.Visto>()
        private val emparejados = HashMap<String, String>()
        private var scanner: BluetoothLeScanner? = null
        private var cb: ScanCallback? = null
        @Volatile var error: String = ""

        private fun oido(r: ScanResult) {
            val id = r.device?.address ?: return
            var nombre = r.scanRecord?.deviceName ?: ""
            if (nombre.isEmpty()) nombre = emparejados[id] ?: ""
            synchronized(vistos) {
                RadarBtLogica.actualizar(vistos, id, nombre, r.rssi, System.currentTimeMillis(), emparejados.containsKey(id))
            }
        }

        @SuppressLint("MissingPermission")
        fun iniciar(): Boolean {
            try {
                val bm = ctx.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                val ad = bm.adapter
                if (ad == null) { error = "sin Bluetooth"; return false }
                if (!ad.isEnabled) { error = "apagado"; return false }
                try {
                    for (d in ad.bondedDevices) emparejados[d.address] = d.name ?: ""
                } catch (e: SecurityException) { }
                val sc = ad.bluetoothLeScanner
                if (sc == null) { error = "sin escáner"; return false }
                val call = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) { oido(result) }
                    override fun onBatchScanResults(results: MutableList<ScanResult>?) { if (results != null) for (r in results) oido(r) }
                    override fun onScanFailed(errorCode: Int) { error = "el escaneo falló (código $errorCode)" }
                }
                sc.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), call)
                scanner = sc
                cb = call
                return true
            } catch (e: SecurityException) {
                error = "falta el permiso"
                return false
            } catch (e: Exception) {
                DebugLog.err("RADAR BT iniciar", e)
                error = "no se pudo iniciar"
                return false
            }
        }

        @SuppressLint("MissingPermission")
        fun detener() {
            try {
                val c = cb
                if (c != null) scanner?.stopScan(c)
            } catch (e: Exception) { }
            cb = null
            scanner = null
        }

        fun lista(ahora: Long): List<RadarBtLogica.Visto> = synchronized(vistos) {
            RadarBtLogica.ordenar(vistos, ahora).map { v ->
                RadarBtLogica.Visto(v.id, v.nombre, v.rssi, v.ultimo, v.emparejado, ArrayList(v.hist))
            }
        }
    }
}
