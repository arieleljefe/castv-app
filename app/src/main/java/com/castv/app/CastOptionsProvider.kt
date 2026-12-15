package com.castv.app

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider

/**
 * [TV-UNIVERSAL-2] Opciones de Google Cast: el receptor por defecto de Google (reproduce lo que el teléfono sirve por HTTP).
 * Lo lee el SDK por el nombre de la clase, desde el AndroidManifest (OPTIONS_PROVIDER_CLASS_NAME).
 * Sin servicio de reconexión: CASTV abre la sesión al enviar y la cierra al cambiar de TV; no hay nada que retomar en segundo plano.
 */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .setStopReceiverApplicationWhenEndingSession(true)
            .setEnableReconnectionService(false)
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
