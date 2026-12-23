package com.castv.app

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi

/**
 * [HUELLA-48] Huella en lugar del PIN para salir del modo invitado o de un perfil con permisos limitados (Android 9+).
 * Apagada de fábrica. Vale cualquier huella registrada en el teléfono; el PIN sigue sirviendo siempre.
 */
object Huella {
    private const val CLAVE = "pin_huella"

    private fun prefs(c: Context) = c.getSharedPreferences("castv", Context.MODE_PRIVATE)

    fun disponible(c: Context): Boolean =
        Build.VERSION.SDK_INT >= 28 && c.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)

    fun activada(c: Context): Boolean = disponible(c) && prefs(c).getBoolean(CLAVE, false)

    fun guardar(c: Context, si: Boolean) = prefs(c).edit().putBoolean(CLAVE, si).apply()

    /** Muestra el lector. [alFallar] corre si eligen el PIN o el lector no se puede usar; cerrar el cuadro no hace nada. */
    fun pedir(a: Activity, titulo: String, alFallar: () -> Unit, onOk: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 28) mostrar(a, titulo, alFallar, onOk) else alFallar()
    }

    @RequiresApi(28)
    private fun mostrar(a: Activity, titulo: String, alFallar: () -> Unit, onOk: () -> Unit) {
        try {
            val b = BiometricPrompt.Builder(a)
                .setTitle(titulo)
                .setNegativeButton("Usar PIN", a.mainExecutor) { _, _ -> alFallar() }
            if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            b.build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onOk() }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // cancelado por el usuario o por el sistema: no se abre nada más
                    if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) alFallar()
                }
            })
        } catch (e: Exception) {
            DebugLog.err("HUELLA-48", e)
            alFallar()
        }
    }
}
