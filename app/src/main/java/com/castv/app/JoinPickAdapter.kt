package com.castv.app

import android.Manifest
import android.app.NotificationManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContentUris
import android.content.Intent
import android.app.RecoverableSecurityException
import android.provider.MediaStore
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.view.ActionMode
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.content.res.ColorStateList
import android.net.Uri
import android.media.PlaybackParams
import android.media.audiofx.BassBoost
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Equalizer
import android.view.KeyEvent
import android.widget.AbsListView
import android.widget.PopupMenu
import android.os.PowerManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Button
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/** [UNIR-MINI-1] Filas de «Unir»: miniatura con duración, nombre, carpeta y fecha, y el número de orden al marcar. */
internal class JoinPickAdapter(private val a: MainActivity, private val chosen: List<MediaItem>) : BaseAdapter() {
    var items: List<MediaItem> = emptyList()

    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = items[position].id

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = (convertView as? android.widget.LinearLayout) ?: newRow(parent.context)
        val h = row.tag as JoinRow
        val item = items[position]
        h.icon.setImageResource(if (item.isMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
        a.bindThumb(item, h.thumb)
        h.time.text = if (item.durationSec > 0) a.fmt(item.durationSec) else ""
        h.time.visibility = if (item.durationSec > 0) View.VISIBLE else View.GONE
        h.name.text = a.prettyTitle(item)
        val info = ArrayList<String>()
        if (item.folder != "(raíz)") info.add(a.folderLabel(item.folder))   // [CARPETA-RUTA-1]
        if (item.dateAdded > 0) info.add(a.shortDate(item.dateAdded))
        h.info.text = info.joinToString("  ·  ")
        val n = chosen.indexOf(item) + 1
        h.mark.text = if (n > 0) n.toString() else ""
        h.mark.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            if (n > 0) setColor(a.accentColor())
            else setStroke((2 * a.resources.displayMetrics.density).toInt(), a.col(R.color.vlc_muted))
        }
        row.contentDescription = h.name.text.toString() + if (n > 0) ", marcado, número $n" else ", sin marcar"
        return row
    }

    private fun newRow(ctx: Context): android.widget.LinearLayout {
        fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
        val match = FrameLayout.LayoutParams.MATCH_PARENT
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        val icon = ImageView(ctx)
        val thumb = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val time = TextView(ctx).apply {
            textSize = Tipo.METADATO
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(0xB0000000.toInt())
            setPadding(dp(4), 0, dp(4), 0)
        }
        val pic = FrameLayout(ctx).apply {
            setBackgroundResource(R.drawable.bg_thumb)
            clipToOutline = true
            addView(icon, FrameLayout.LayoutParams(dp(28), dp(28), android.view.Gravity.CENTER))
            addView(thumb, FrameLayout.LayoutParams(match, match))
            addView(time, FrameLayout.LayoutParams(wrap, wrap, android.view.Gravity.BOTTOM or android.view.Gravity.END))
        }
        val name = TextView(ctx).apply {
            textSize = Tipo.SECUNDARIO
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val info = TextView(ctx).apply {
            textSize = Tipo.METADATO
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(a.col(R.color.vlc_muted))
        }
        val texts = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
            addView(name)
            addView(info)
        }
        val mark = TextView(ctx).apply {
            textSize = Tipo.SECUNDARIO
            gravity = android.view.Gravity.CENTER
            setTextColor(android.graphics.Color.BLACK)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        return android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            // los videos van con miniatura ancha; los audios, con carátula cuadrada
            addView(pic, android.widget.LinearLayout.LayoutParams(dp(if (a.showingMusic) 60 else 104), dp(60)))
            addView(texts, android.widget.LinearLayout.LayoutParams(0, wrap, 1f))
            addView(mark, android.widget.LinearLayout.LayoutParams(dp(28), dp(28)))
            tag = JoinRow(icon, thumb, time, name, info, mark)
        }
    }
}
