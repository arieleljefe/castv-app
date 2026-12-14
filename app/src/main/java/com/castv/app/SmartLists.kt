package com.castv.app

import android.app.Activity
import android.content.Context
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * [LISTASMART-22] Listas inteligentes: se guardan solo el nombre y las reglas (`castv_smart`, viaja en el respaldo) y las canciones
 * se calculan cada vez que se abren, con las reproducciones y favoritas del perfil activo. Las reglas se suman (todas a la vez).
 */
object SmartLists {
    private const val MAX = 20
    private const val TOP = 50
    private const val DAY = 86_400_000L

    private const val OLD30 = 1
    private const val OLD90 = 2
    private const val NEVER = 4
    private const val FAV = 8
    private const val NEW = 16
    private const val MOST = 32

    private val LABELS = arrayOf(
        "Sin escuchar hace 30 días", "Sin escuchar hace 90 días", "Nunca escuchadas",
        "Favoritas", "Añadidas en los últimos 30 días", "Las $TOP más escuchadas")

    private class Smart(val name: String, val rules: Int)

    /** Lo que la pantalla principal sabe hacer con las canciones. [library] se llama fuera del hilo principal. */
    class Actions(
        val library: () -> List<MediaItem>,
        val title: (MediaItem) -> String,
        val play: (List<MediaItem>) -> Unit,
        val queue: (List<MediaItem>) -> Unit)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("castv_smart", Context.MODE_PRIVATE)

    private fun read(ctx: Context): List<Smart> {
        val raw = sp(ctx).getString("list", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Smart>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val n = o.optString("n")
                if (n.isNotEmpty()) out.add(Smart(n, o.optInt("r")))
            }
            out
        } catch (e: Exception) { DebugLog.err("LISTASMART leer", e); emptyList() }
    }

    private fun write(ctx: Context, list: List<Smart>) {
        val a = JSONArray()
        for (s in list) a.put(JSONObject().put("n", s.name).put("r", s.rules))
        sp(ctx).edit().putString("list", a.toString()).apply()
    }

    private fun songs(all: List<MediaItem>, rules: Int): List<MediaItem> {
        val now = System.currentTimeMillis()
        var l = all
        if (rules and OLD30 != 0) l = l.filter { Store.lastPlayed(it) < now - 30 * DAY }
        if (rules and OLD90 != 0) l = l.filter { Store.lastPlayed(it) < now - 90 * DAY }
        if (rules and NEVER != 0) l = l.filter { Store.playCount(it) <= 0 }
        if (rules and FAV != 0) l = l.filter { Store.isFav(it) }
        if (rules and NEW != 0) l = l.filter { it.dateAdded >= now / 1000L - 30L * 86_400L }
        return when {
            rules and MOST != 0 -> l.filter { Store.playCount(it) > 0 }.sortedByDescending { Store.playCount(it) }.take(TOP)
            rules and (NEVER or NEW) != 0 -> l.sortedByDescending { it.dateAdded }
            else -> l.sortedBy { Store.lastPlayed(it) }
        }
    }

    /** La primera pantalla: tus listas inteligentes y «Nueva». */
    fun show(a: Activity, actions: Actions, onBack: (() -> Unit)?) {
        val all = read(a)
        val labels = Array(all.size + 1) { if (it < all.size) "✨ " + all[it].name else "＋ Nueva lista inteligente…" }
        AlertDialog.Builder(a)
            .setTitle("Listas inteligentes")
            .setItems(labels) { _, i ->
                if (i < all.size) open(a, actions, all[i], onBack)
                else if (all.size >= MAX) Podcasts.toast(a, "Máximo $MAX listas inteligentes")
                else edit(a, actions, null, onBack)
            }
            .setOnCancelListener { onBack?.invoke() }
            .show()
    }

    private fun edit(a: Activity, actions: Actions, old: Smart?, onBack: (() -> Unit)?) {
        val checked = BooleanArray(LABELS.size) { old != null && old.rules and (1 shl it) != 0 }
        AlertDialog.Builder(a)
            .setTitle("Canciones que cumplan…")
            .setMultiChoiceItems(LABELS, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Seguir") { _, _ ->
                var rules = 0
                for (i in checked.indices) if (checked[i]) rules = rules or (1 shl i)
                if (rules == 0) { Podcasts.toast(a, "Marca al menos una regla"); edit(a, actions, old, onBack) }
                else askName(a, actions, old, rules, onBack)
            }
            .setNegativeButton("Cancelar") { _, _ -> show(a, actions, onBack) }
            .setOnCancelListener { show(a, actions, onBack) }
            .show()
    }

    private fun askName(a: Activity, actions: Actions, old: Smart?, rules: Int, onBack: (() -> Unit)?) {
        val input = EditText(a).apply {
            setSingleLine(true)
            setText(old?.name ?: LABELS.filterIndexed { i, _ -> rules and (1 shl i) != 0 }.joinToString(" + "))
            setSelectAllOnFocus(true)
        }
        val box = FrameLayout(a).apply {
            val pad = Podcasts.dp(a, 20)
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(a)
            .setTitle("Nombre de la lista")
            .setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val n = input.text.toString().trim().take(80)
                val others = read(a).filter { it.name != old?.name }
                if (n.isEmpty() || others.any { it.name.equals(n, ignoreCase = true) }) {
                    Podcasts.toast(a, if (n.isEmpty()) "Escribe un nombre" else "Ya hay una lista con ese nombre")
                    askName(a, actions, old, rules, onBack)
                } else {
                    val s = Smart(n, rules)
                    write(a, others + s)
                    open(a, actions, s, onBack)
                }
            }
            .setNegativeButton("Cancelar") { _, _ -> show(a, actions, onBack) }
            .setOnCancelListener { show(a, actions, onBack) }
            .show()
    }

    /** Calcula las canciones (fuera del hilo principal) y ofrece qué hacer con ellas. */
    private fun open(a: Activity, actions: Actions, s: Smart, onBack: (() -> Unit)?) {
        thread {
            val found = try { songs(actions.library(), s.rules) } catch (e: Exception) { DebugLog.err("LISTASMART calcular", e); emptyList() }
            a.runOnUiThread { if (!a.isFinishing && !a.isDestroyed) menu(a, actions, s, found, onBack) }
        }
    }

    private fun menu(a: Activity, actions: Actions, s: Smart, found: List<MediaItem>, onBack: (() -> Unit)?) {
        val labels = ArrayList<String>()
        val run = ArrayList<() -> Unit>()
        if (found.isNotEmpty()) {
            labels.add("▶ Reproducir"); run.add { actions.play(found) }
            labels.add("🔀 Mezclar"); run.add { actions.play(found.shuffled()) }
            labels.add("➕ Añadir a la cola"); run.add { actions.queue(found) }
            labels.add("📃 Ver canciones"); run.add { view(a, actions, s, found, onBack) }
        }
        labels.add("✏️ Cambiar reglas…"); run.add { edit(a, actions, s, onBack) }
        labels.add("🗑 Quitar lista"); run.add { confirmRemove(a, actions, s, onBack) }
        AlertDialog.Builder(a)
            .setTitle(s.name + " (" + found.size + ")")
            .setItems(labels.toTypedArray()) { _, i -> run[i]() }
            .setOnCancelListener { show(a, actions, onBack) }
            .show()
    }

    /** Las primeras 200; tocar una empieza por ella. */
    private fun view(a: Activity, actions: Actions, s: Smart, found: List<MediaItem>, onBack: (() -> Unit)?) {
        val top = found.take(200)
        AlertDialog.Builder(a)
            .setTitle(s.name)
            .setItems(Array(top.size) { actions.title(top[it]) }) { _, i -> actions.play(found.drop(i)) }
            .setOnCancelListener { menu(a, actions, s, found, onBack) }
            .show()
    }

    private fun confirmRemove(a: Activity, actions: Actions, s: Smart, onBack: (() -> Unit)?) {
        AlertDialog.Builder(a)
            .setTitle("Quitar «${s.name}»")
            .setMessage("Se quita la lista. Las canciones no se borran.")
            .setPositiveButton("Quitar") { _, _ -> write(a, read(a).filter { it.name != s.name }); show(a, actions, onBack) }
            .setNegativeButton("Cancelar") { _, _ -> show(a, actions, onBack) }
            .show()
    }
}
