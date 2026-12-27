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

    internal fun mostrar(a: Activity, root: LinearLayout, expand: Boolean = false, cancelable: Boolean = true): BottomSheetDialog {   // [INTERFAZ-3] también la usa `Envios`
        val sheet = BottomSheetDialog(a)
        if (!cancelable) sheet.setCancelable(false)   // [INTERFAZ-1f] ni Atrás ni tocar fuera la cierran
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

    /** [MAS-ICONOS-2] Como [menu], con la vista que dé [icono] delante de cada fila. */
    fun menuIconos(a: Activity, title: String, items: List<Pair<String, String>>, icono: (Int) -> android.view.View,
                   onCancel: (() -> Unit)? = null, onPick: (Int) -> Unit) {
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, title))
        lateinit var sheet: BottomSheetDialog
        items.forEachIndexed { i, (label, detail) ->
            val row = Podcasts.action(a, label, detail) { sheet.dismiss(); onPick(i) }
            hide(row, detail)
            (row.getChildAt(0).layoutParams as LinearLayout.LayoutParams).marginStart = Podcasts.dp(a, 14)
            row.addView(icono(i), 0)
            root.addView(row)
        }
        sheet = mostrar(a, root)
        if (onCancel != null) sheet.setOnCancelListener { onCancel() }
    }

    /** [DESHACER-3] Fila «texto · Deshacer» para dentro de una hoja abierta (ahí el aviso con botón quedaría tapado). */
    fun filaDeshacer(a: Activity, texto: String, onUndo: () -> Unit): LinearLayout {
        val p = Podcasts.dp(a, 16)
        return LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = Podcasts.dp(a, 48)
            setPadding(p, 0, 0, 0)
            background = Tarjeta.fila(a, false)
            addView(TextView(a).apply {
                text = texto
                textSize = Tipo.SECUNDARIO
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(Podcasts.colr(a, R.color.vlc_muted))
            }, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(a).apply {
                text = "Deshacer"
                textSize = Tipo.SECUNDARIO
                setTypeface(null, android.graphics.Typeface.BOLD)
                gravity = android.view.Gravity.CENTER
                minHeight = Podcasts.dp(a, 48)
                setPadding(p, 0, p, 0)
                setTextColor(Themes.accentNow(a))
                setOnClickListener { onUndo() }
            })
        }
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

    /** [INTERFAZ-1f] Abre el teclado sobre un campo de texto de una hoja (igual que [input]). */
    internal fun teclado(a: Activity, et: EditText) {
        et.requestFocus()
        et.postDelayed({
            (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    /** [INTERFAZ-1e] Texto de mensaje dentro de una hoja (el cuerpo de un antiguo `setMessage`). */
    internal fun texto(a: Activity, msg: CharSequence): TextView {   // [INTERFAZ-1i] también la usan los avisos con progreso del reproductor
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

    /** [INTERFAZ-1f] Un botón de [panel]: una fila al pie de la hoja. [cierra] = false deja la hoja abierta (p. ej. para revisar algo antes). */
    class Boton(val texto: CharSequence, val cierra: Boolean = true, val accion: () -> Unit = {})

    /**
     * [INTERFAZ-1f] Sustituye a un `AlertDialog` con vista propia, tercer botón o que no se cierra tocando fuera: título, mensaje y [view]
     * opcionales y una fila por botón (el principal primero, «Cancelar» o «Cerrar» al final). La [view] va tal cual dentro de la hoja,
     * que ya se desliza: no meter otro `ScrollView`. [cancelable] = false: ni Atrás ni tocar fuera la cierran. [foco] abre el teclado
     * sobre ese campo. [onCancel] corre con Atrás o tocar fuera; [onDismiss] corre siempre al cerrarse. Devuelve la hoja ya abierta.
     */
    fun panel(a: Activity, title: CharSequence, message: CharSequence = "", view: android.view.View? = null,
              botones: List<Boton> = emptyList(), cancelable: Boolean = true, foco: EditText? = null,
              onCancel: (() -> Unit)? = null, onDismiss: (() -> Unit)? = null): BottomSheetDialog {
        val root = Podcasts.sheetRoot(a)
        if (title.isNotEmpty()) root.addView(Podcasts.title(a, "").also { it.text = title })   // el título puede llevar icono
        if (message.isNotEmpty()) root.addView(texto(a, message))
        if (view != null) root.addView(view)
        lateinit var sheet: BottomSheetDialog
        for (b in botones) {
            val row = Podcasts.action(a, b.texto.toString(), "") {
                if (b.cierra) sheet.dismiss()
                b.accion()
            }
            hide(row, "")
            root.addView(row)
        }
        sheet = mostrar(a, root, expand = foco != null, cancelable = cancelable)
        if (onCancel != null) sheet.setOnCancelListener { onCancel() }
        if (onDismiss != null) sheet.setOnDismissListener { onDismiss() }
        if (foco != null) teclado(a, foco)
        return sheet
    }

    /**
     * [INTERFAZ-1f] Varias opciones con casilla (sustituye a `setMultiChoiceItems`). [checked] se modifica al tocar y [onOk] lo lee al
     * «Guardar». Con [max] casillas marcadas, marcar otra no hace nada y llama a [onMax].
     */
    fun casillas(a: Activity, title: CharSequence, names: List<String>, checked: BooleanArray, max: Int = Int.MAX_VALUE,
                 onMax: (() -> Unit)? = null, okText: CharSequence = "Guardar", onCancel: (() -> Unit)? = null,
                 extra: List<Boton> = emptyList(), onToggle: ((Int, Boolean) -> Unit)? = null, onOk: () -> Unit) {
        val root = Podcasts.sheetRoot(a)
        if (title.isNotEmpty()) root.addView(Podcasts.title(a, title.toString()))
        lateinit var sheet: BottomSheetDialog
        names.forEachIndexed { i, n ->
            fun marca(): String = (if (checked[i]) "☑ " else "☐ ") + n
            lateinit var row: LinearLayout
            row = Podcasts.action(a, marca(), "") {
                if (!checked[i] && checked.count { it } >= max) {
                    onMax?.invoke()
                } else {
                    checked[i] = !checked[i]
                    ((row.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).text = marca()
                    onToggle?.invoke(i, checked[i])   // [INTERFAZ-1j] el orden en que se marcan (cola de la TV)
                }
            }
            hide(row, "")
            root.addView(row)
        }
        val ok = Podcasts.action(a, okText.toString(), "") { sheet.dismiss(); onOk() }
        hide(ok, "")
        root.addView(ok)
        for (b in extra) {   // [INTERFAZ-1j] filas de acción entre «Guardar» y «Cancelar» (p. ej. «Atajos…»)
            val row = Podcasts.action(a, b.texto.toString(), "") { if (b.cierra) sheet.dismiss(); b.accion() }
            hide(row, "")
            root.addView(row)
        }
        val c = Podcasts.action(a, "Cancelar", "") { sheet.cancel() }
        hide(c, "")
        root.addView(c)
        sheet = mostrar(a, root)
        if (onCancel != null) sheet.setOnCancelListener { onCancel() }
    }

    /**
     * [INTERFAZ-1i] Hoja con filas de texto (sustituye a un `AlertDialog` con `setItems`): cada fila conserva el icono que traiga su texto
     * y puede llevar un detalle debajo ([detalles], mismo orden). [extra] son filas de acción al pie. [seleccion] baja la hoja hasta esa fila.
     * Atrás o tocar fuera cierran ([onCancel] corre entonces). Con [title] vacío no se pinta título.
     */
    internal fun filas(a: Activity, title: CharSequence, rows: List<CharSequence>, detalles: List<String> = emptyList(),
                       extra: List<Boton> = emptyList(), seleccion: Int = -1, onCancel: (() -> Unit)? = null,
                       onPick: (Int) -> Unit): BottomSheetDialog {
        val root = Podcasts.sheetRoot(a)
        if (title.isNotEmpty()) root.addView(Podcasts.title(a, "").also { it.text = title })
        val primera = root.childCount
        lateinit var sheet: BottomSheetDialog
        rows.forEachIndexed { i, r ->
            val det = detalles.getOrElse(i) { "" }
            val row = Podcasts.action(a, r.toString(), det) { sheet.dismiss(); onPick(i) }
            hide(row, det)
            ((row.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).text = r   // conserva el icono del texto
            root.addView(row)
        }
        for (b in extra) {
            val row = Podcasts.action(a, b.texto.toString(), "") { if (b.cierra) sheet.dismiss(); b.accion() }
            hide(row, "")
            root.addView(row)
        }
        sheet = mostrar(a, root)
        if (onCancel != null) sheet.setOnCancelListener { onCancel() }
        if (seleccion in rows.indices) {
            root.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    root.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    (root.parent as? ScrollView)?.scrollTo(0, root.getChildAt(primera + seleccion).top)
                }
            })
        }
        return sheet
    }

    /** [INTERFAZ-1j] Da a un campo de texto (o a una etiqueta) los colores de la hoja, igual que [input]. Devuelve la misma vista. */
    fun <T : TextView> estilo(a: Activity, v: T): T {
        v.setTextColor(Podcasts.colr(a, R.color.vlc_text))
        v.setHintTextColor(Podcasts.colr(a, R.color.vlc_muted))
        return v
    }

    /** [INTERFAZ-1j] Campo de texto de una línea con los colores de la hoja; [texto] queda escrito y con el cursor al final. */
    fun campo(a: Activity, hint: String, texto: String = ""): EditText {
        val et = EditText(a)
        et.hint = hint
        et.setSingleLine(true)
        et.setText(texto)
        et.setSelection(et.text.length)
        return estilo(a, et)
    }

    /** [INTERFAZ-1j] Envuelve una vista con el margen lateral de la hoja (campos y contenidos propios dentro de [panel]). */
    fun caja(a: Activity, v: android.view.View): android.view.View {
        val box = android.widget.FrameLayout(a)
        val p = Podcasts.dp(a, 20)
        box.setPadding(p, 0, p, Podcasts.dp(a, 8))
        box.addView(v)
        return box
    }

    /** [INTERFAZ-1j] Hoja de progreso abierta: el texto se cambia con [setMessage] y se cierra con [dismiss] (sustituye a un `AlertDialog` con `setMessage`). */
    class Progreso internal constructor(private val sheet: BottomSheetDialog, private val tv: TextView) {
        val isShowing: Boolean get() = sheet.isShowing
        fun setMessage(m: CharSequence) { tv.text = m }
        fun dismiss() { sheet.dismiss() }
    }

    /**
     * [INTERFAZ-1j] Hoja de progreso con un solo botón, sin cerrarse al tocar fuera ni con Atrás. [onCancel] corre al tocar el botón;
     * con [cierra] = false la hoja sigue abierta (quien llama pone «Cancelando…» y la cierra cuando el trabajo termina).
     */
    fun progreso(a: Activity, title: CharSequence, message: CharSequence, cancelText: CharSequence = "Cancelar", cierra: Boolean = false,
                 onCancel: () -> Unit): Progreso {
        val tv = texto(a, message)
        val sheet = panel(a, title, view = tv, botones = listOf(Boton(cancelText, cierra, onCancel)), cancelable = false)
        return Progreso(sheet, tv)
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
