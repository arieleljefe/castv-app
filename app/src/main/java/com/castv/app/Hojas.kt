package com.castv.app

import android.app.Activity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * [INTERFAZ-e] Hojas inferiores para sustituir los `AlertDialog` clásicos (menú de opciones, elección única y cuadro de texto).
 * Reutiliza los apoyos `internal` de `Podcasts` (mismo aspecto que Podcasts, Radio y Más). El fondo de la hoja sigue
 * `castvSheetBg`, así que la transparencia de paneles de Ariel no se toca (R14).
 */
object Hojas {
    internal fun hide(row: LinearLayout, detail: String) {   // [INTERFAZ-3] también la usa `Envios`
        if (detail.isEmpty()) ((row.getChildAt(0) as? LinearLayout)?.getChildAt(1))?.visibility = android.view.View.GONE
    }

    internal fun mostrar(a: Activity, root: LinearLayout, expand: Boolean = false): BottomSheetDialog {   // [INTERFAZ-3] también la usa `Envios`
        val sheet = BottomSheetDialog(a)
        val sv = ScrollView(a); sv.addView(root)
        sheet.setContentView(sv)
        (sv.parent as? android.view.View)?.setBackgroundColor(0)   // [INTERFAZ-1c] sin marco opaco detrás: solo el fondo del panel
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED   // [INTERFAZ-1c] entero también en horizontal
        sheet.behavior.skipCollapsed = true
        if (expand) {
            sheet.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        sheet.show()
        return sheet
    }

    /** Lista de opciones; [onPick] recibe la posición tocada. Cada opción es (texto, detalle opcional). */
    fun menu(a: Activity, title: String, items: List<Pair<String, String>>, onCancel: (() -> Unit)? = null, onPick: (Int) -> Unit) {
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, title))
        lateinit var sheet: BottomSheetDialog
        items.forEachIndexed { i, (label, detail) ->
            val row = Podcasts.action(a, label, detail) { sheet.dismiss(); onPick(i) }
            hide(row, detail)
            root.addView(row)
        }
        sheet = mostrar(a, root)
        if (onCancel != null) sheet.setOnCancelListener { onCancel() }   // [INTERFAZ-1c] Atrás o tocar fuera
    }

    /** Elección única: marca con ✓ la actual y cierra al elegir. */
    fun choice(a: Activity, title: String, names: Array<String>, current: Int, onCancel: (() -> Unit)? = null, onPick: (Int) -> Unit) {
        menu(a, title, names.mapIndexed { i, n -> (if (i == current) "✓ $n" else n) to "" }, onCancel, onPick)
    }

    /** Cuadro de texto en una hoja: [okText] confirma (si el texto está vacío no cierra), «Cancelar» cierra. */
    fun input(a: Activity, title: String, hint: String, okText: String, onOk: (String) -> Unit): BottomSheetDialog {
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, title))
        val et = EditText(a).apply {
            this.hint = hint
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setTextColor(Podcasts.colr(a, R.color.vlc_text))
            setHintTextColor(Podcasts.colr(a, R.color.vlc_muted))
        }
        val box = android.widget.FrameLayout(a).apply {
            val p = Podcasts.dp(a, 20)
            setPadding(p, 0, p, Podcasts.dp(a, 8))
            addView(et)
        }
        root.addView(box)
        lateinit var sheet: BottomSheetDialog
        val ok = Podcasts.action(a, okText, "") { sheet.dismiss(); onOk(et.text.toString()) }
        hide(ok, "")
        root.addView(ok)
        val cancel = Podcasts.action(a, "Cancelar", "") { sheet.cancel() }   // [MAS-VOLVER-4] mismo aviso que Atrás
        hide(cancel, "")
        root.addView(cancel)
        sheet = mostrar(a, root, expand = true)
        et.requestFocus()
        et.postDelayed({
            (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }, 200)
        return sheet
    }

    /** [INTERFAZ-1e] Texto de mensaje dentro de una hoja (el cuerpo de un antiguo `setMessage`). */
    private fun texto(a: Activity, msg: CharSequence): android.view.View {
        val tv = TextView(a)
        tv.text = msg
        tv.setTextColor(Podcasts.colr(a, R.color.vlc_text))
        tv.textSize = Tipo.SECUNDARIO
        val p = Podcasts.dp(a, 20)
        tv.setPadding(p, Podcasts.dp(a, 4), p, Podcasts.dp(a, 12))
        return tv
    }

    /**
     * [INTERFAZ-1e] Sustituye a `AlertDialog` con mensaje y botones: [okText] confirma y [cancelText] cierra (null = sin botón de cancelar).
     * [onCancel] corre con «Cancelar», Atrás o tocar fuera (no al confirmar). Título o mensaje vacíos no se pintan.
     */
    fun confirm(a: Activity, title: CharSequence, message: CharSequence, okText: CharSequence,
                cancelText: CharSequence? = "Cancelar", onCancel: (() -> Unit)? = null, onOk: () -> Unit) {
        val root = Podcasts.sheetRoot(a)
        if (title.isNotEmpty()) root.addView(Podcasts.title(a, title.toString()))
        if (message.isNotEmpty()) root.addView(texto(a, message))
        lateinit var sheet: BottomSheetDialog
        val ok = Podcasts.action(a, okText.toString(), "") { sheet.dismiss(); onOk() }
        hide(ok, "")
        root.addView(ok)
        if (cancelText != null) {
            val c = Podcasts.action(a, cancelText.toString(), "") { sheet.cancel() }
            hide(c, "")
            root.addView(c)
        }
        sheet = mostrar(a, root)
        if (onCancel != null) sheet.setOnCancelListener { onCancel() }
    }

    /** [INTERFAZ-1e] Aviso con un solo botón; [onClose] corre al tocar el botón, Atrás o fuera. */
    fun aviso(a: Activity, title: CharSequence, message: CharSequence, okText: CharSequence = "OK", onClose: (() -> Unit)? = null) {
        confirm(a, title, message, okText, cancelText = null, onCancel = onClose) { onClose?.invoke() }
    }

    /** [INTERFAZ-1e] Como [menu] pero con textos sueltos (sustituye a `setItems` de un `AlertDialog`). */
    fun lista(a: Activity, title: CharSequence, items: Array<out CharSequence>, onCancel: (() -> Unit)? = null, onPick: (Int) -> Unit) {
        menu(a, title.toString(), items.map { it.toString() to "" }, onCancel, onPick)
    }

    /** [INTERFAZ-1e] Como [choice] pero con textos sueltos (sustituye a `setSingleChoiceItems`). */
    fun una(a: Activity, title: CharSequence, names: Array<out CharSequence>, current: Int, onCancel: (() -> Unit)? = null, onPick: (Int) -> Unit) {
        choice(a, title.toString(), names.map { it.toString() }.toTypedArray(), current, onCancel, onPick)
    }
}
