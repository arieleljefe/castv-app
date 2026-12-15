package com.castv.app

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build

/** [ATAJOS-43] Atajos al mantener pulsado el icono: hasta 4 a elegir entre 7 (Ajustes › Interfaz). */
object IconShortcuts {
    const val MAX = 4
    /** En el archivo "castv": el respaldo ya lo lleva. */
    private const val KEY = "icon_shortcuts"

    class Item(val id: String, val name: String, val short: Int, val long: Int, val icon: Int, val action: String)

    val all: List<Item> = listOf(
        Item("sc_browser", "Navegador", R.string.sc_web_short, R.string.sc_web_long, R.drawable.ic_sc_web, MainActivity.SC_BROWSER),
        Item("sc_channels", "Canales en vivo", R.string.sc_live_short, R.string.sc_live_long, R.drawable.ic_sc_tv, MainActivity.SC_CHANNELS),
        Item("sc_send", "Enviar a la TV", R.string.sc_send_short, R.string.sc_send_long, R.drawable.ic_sc_send, MainActivity.SC_SEND),
        Item("sc_cameras", "Cámaras", R.string.sc_cam_short, R.string.sc_cam_long, R.drawable.ic_sc_cam, MainActivity.SC_CAMERAS),
        Item("sc_resume", "Continuar video", R.string.sc_resume_short, R.string.sc_resume_long, R.drawable.ic_sc_video, MainActivity.SC_RESUME),
        Item("sc_music", "Música", R.string.sc_music_short, R.string.sc_music_long, R.drawable.ic_sc_music, MainActivity.SC_MUSIC),
        Item("sc_party", "Modo fiesta", R.string.sc_party_short, R.string.sc_party_long, R.drawable.ic_sc_party, MainActivity.SC_PARTY)
    )

    private val DEFAULT = listOf("sc_browser", "sc_channels", "sc_send", "sc_cameras")

    fun selected(ctx: Context): List<Item> {
        val saved = ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getString(KEY, null)
        val ids = saved?.split(",") ?: DEFAULT
        return all.filter { it.id in ids }.take(MAX)
    }

    fun save(ctx: Context, ids: List<String>) {
        ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putString(KEY, ids.take(MAX).joinToString(",")).apply()
        register(ctx)
    }

    /** Android 7.1+. No cambia nada si falla. */
    @android.annotation.TargetApi(Build.VERSION_CODES.N_MR1)
    fun register(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        try {
            val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
            sm.dynamicShortcuts = selected(ctx).mapIndexed { rank, it ->
                ShortcutInfo.Builder(ctx, it.id)
                    .setShortLabel(ctx.getString(it.short))
                    .setLongLabel(ctx.getString(it.long))
                    .setIcon(Icon.createWithResource(ctx, it.icon))
                    .setIntent(Intent(ctx, MainActivity::class.java).setAction(it.action))
                    .setRank(rank)
                    .build()
            }
        } catch (e: Exception) {
            DebugLog.add("ATAJOS no se pudieron registrar: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
