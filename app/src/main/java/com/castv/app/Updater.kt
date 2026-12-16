package com.castv.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * [UPDATE-1] Actualizar CASTV desde la propia app.
 * Lee el último Release público de GitHub (sin token), descarga el APK a la carpeta interna,
 * comprueba SHA-256, paquete, versión y firma, y abre el instalador de Android.
 * Solo acepta URLs de https://github.com/arieleljefe/castv-app/releases/download/ (y los
 * servidores de descarga de GitHub a los que redirige).
 *
 * [ACTUALIZADOR-1] La descarga se reanuda: el archivo parcial se conserva junto a una nota con la
 * etiqueta, el tamaño y la suma SHA-256 de ESE Release, y se sigue con el encabezado Range. Si se
 * corta la conexión se reintenta 2 veces más con espera creciente. La comprobación de SHA-256,
 * paquete, versión y firma al terminar no cambia.
 */
object Updater {

    private const val API_URL = "https://api.github.com/repos/arieleljefe/castv-app/releases/latest"
    private const val API_LIST_URL = "https://api.github.com/repos/arieleljefe/castv-app/releases?per_page=5"   // [ACTUALIZACIONES-1]
    private const val DOWNLOAD_PREFIX = "https://github.com/arieleljefe/castv-app/releases/download/"
    private const val MAX_APK_BYTES = 300L * 1024L * 1024L
    private const val MAX_JSON_BYTES = 1024 * 1024
    private const val APK_NAME = "CASTV-update.apk"
    private const val TIMEOUT_MS = 15000
    private const val DOWNLOAD_READ_TIMEOUT_MS = 45000   // [ACTUALIZADOR-1] el APK espera hasta 45 s sin recibir bytes; la consulta a la API sigue en 15 s
    private const val MAX_TRIES = 3                      // [ACTUALIZADOR-1] el intento inicial y 2 reintentos
    private val RETRY_WAITS_MS = longArrayOf(2000L, 5000L)
    private const val PART_MAX_AGE_MS = 3L * 24L * 3600L * 1000L   // un parcial sin tocar en 3 días se descarta

    class Release(
        val tag: String,
        val notes: String,
        val apkName: String,
        val apkUrl: String,
        val size: Long,
        val sha256: String?,
        val test: Boolean = false,   // [ACTUALIZACIONES-1] build de prueba de main (pre-release `build-N`)
        val code: Long = 0L          // [ACTUALIZACIONES-1] número del build (= versionCode) si la etiqueta es `build-N`; 0 si no
    )

    class CheckResult(
        val ok: Boolean,
        val message: String,
        val release: Release?,
        val newer: Boolean
    )

    class DownloadResult(
        val ok: Boolean,
        val message: String,
        val file: File?,
        val shaChecked: Boolean,
        val cancelled: Boolean
    )

    private fun updatesDir(ctx: Context): File = File(ctx.filesDir, "updates")

    // ------------------------------------------------------------ [ACTUALIZACIONES-1] Canal

    const val CHANNEL_STABLE = 0   // solo el último Release con etiqueta v* (como siempre)
    const val CHANNEL_LATEST = 1   // el más reciente de la lista: etiqueta v* o build de prueba de main

    /** Se guarda en `castv` › `update_channel` (por defecto Estable). */
    fun channel(ctx: Context): Int =
        if (ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("update_channel", CHANNEL_STABLE) == CHANNEL_LATEST) CHANNEL_LATEST else CHANNEL_STABLE

    fun setChannel(ctx: Context, c: Int) {
        ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).edit()
            .putInt("update_channel", if (c == CHANNEL_LATEST) CHANNEL_LATEST else CHANNEL_STABLE).apply()
    }

    // ------------------------------------------------------------ Consultar

    fun check(ctx: Context): CheckResult {
        if (channel(ctx) == CHANNEL_LATEST) {
            val r = checkLatest(ctx)
            if (r != null) return r
            // [ACTUALIZACIONES-1] la lista falló o vino vacía: se cae a la última estable, sin romper la comprobación
        }
        return checkStable(ctx)
    }

    /** [ACTUALIZACIONES-1] Canal «Último parche»: el Release más reciente de la lista (etiqueta v* o `build-N`). null = no se pudo, se usa la estable. */
    private fun checkLatest(ctx: Context): CheckResult? {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(API_LIST_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "CASTV-updater")
            if (conn.responseCode != 200) return null
            val text = conn.inputStream.use { readLimited(it, MAX_JSON_BYTES) }
            val arr = org.json.JSONArray(text)
            var rel: Release? = null
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                rel = parseRelease(j)
                if (rel != null) break
            }
            if (rel == null) return null
            val pi = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0) } catch (e: Exception) { return null }
            val installed = pi.versionName ?: ""
            val installedCode = codeOf(pi)
            // build-N: el número N es el versionCode del APK, así que se compara por código; una etiqueta v* se compara por nombre, como siempre
            val newer = if (rel.code > 0L) rel.code > installedCode else isNewer(rel.tag, installed)
            val what = if (rel.test) "build de prueba " + rel.tag else rel.tag
            return CheckResult(true, "Último parche: $what; instalada: $installed (código $installedCode); " + (if (newer) "hay nueva" else "al día"), rel, newer)
        } catch (e: Exception) {
            return null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /** [ACTUALIZACIONES-1] Un Release de la lista → [Release] con su primer APK válido (misma validación de URL y tamaño); null si es borrador o no tiene APK. */
    private fun parseRelease(j: JSONObject): Release? {
        if (j.optBoolean("draft", false)) return null
        val tag = j.optString("tag_name", "")
        if (tag.isEmpty()) return null
        val notes = if (j.isNull("body")) "" else j.optString("body", "")
        val assets = j.optJSONArray("assets") ?: return null
        val m = Regex("^build-(\\d+)$").find(tag)
        val code = m?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val test = j.optBoolean("prerelease", false) || m != null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            val url = a.optString("browser_download_url", "")
            val size = a.optLong("size", -1L)
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (!url.startsWith(DOWNLOAD_PREFIX)) continue
            if (size <= 0L || size > MAX_APK_BYTES) continue
            val digest = if (a.isNull("digest")) "" else a.optString("digest", "")
            val sha = if (digest.startsWith("sha256:")) digest.substring(7).lowercase(Locale.ROOT) else null
            return Release(tag, notes, name, url, size, sha, test, code)
        }
        return null
    }

    private fun checkStable(ctx: Context): CheckResult {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(API_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "CASTV-updater")
            val code = conn.responseCode
            if (code == 404) return CheckResult(false, "Todavía no hay ningún Release publicado.", null, false)
            if (code == 403 || code == 429) {
                return CheckResult(false, "GitHub limitó las consultas (máximo 60 por hora). Prueba más tarde.", null, false)
            }
            if (code != 200) return CheckResult(false, "GitHub respondió con el código $code.", null, false)

            val text = conn.inputStream.use { readLimited(it, MAX_JSON_BYTES) }
            val j = JSONObject(text)
            val tag = j.optString("tag_name", "")
            if (tag.isEmpty()) return CheckResult(false, "La respuesta de GitHub no trae la versión.", null, false)
            val notes = if (j.isNull("body")) "" else j.optString("body", "")

            var chosen: Release? = null
            val assets = j.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name", "")
                    val url = a.optString("browser_download_url", "")
                    val size = a.optLong("size", -1L)
                    if (!name.endsWith(".apk", ignoreCase = true)) continue
                    if (!url.startsWith(DOWNLOAD_PREFIX)) continue
                    if (size <= 0L || size > MAX_APK_BYTES) continue
                    val digest = if (a.isNull("digest")) "" else a.optString("digest", "")
                    val sha = if (digest.startsWith("sha256:")) digest.substring(7).lowercase(Locale.ROOT) else null
                    chosen = Release(tag, notes, name, url, size, sha)
                    break
                }
            }
            if (chosen == null) {
                return CheckResult(false, "El Release $tag no tiene un APK válido.", null, false)
            }
            val installed = try {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
            } catch (e: Exception) {
                ""
            }
            val newer = isNewer(tag, installed)
            return CheckResult(true, "Última: $tag; instalada: $installed; " + (if (newer) "hay nueva" else "al día"), chosen, newer)
        } catch (e: java.net.UnknownHostException) {
            return CheckResult(false, "Sin conexión a internet.", null, false)
        } catch (e: java.net.SocketTimeoutException) {
            return CheckResult(false, "GitHub tardó demasiado en responder.", null, false)
        } catch (e: Exception) {
            return CheckResult(false, "No se pudo consultar GitHub: " + (e.message ?: e.javaClass.simpleName), null, false)
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    private fun readLimited(ins: InputStream, max: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("Respuesta demasiado grande")
        }
        return out.toString("UTF-8")
    }

    private fun nums(s: String): List<Long> =
        Regex("\\d+").findAll(s).map { it.value.toLongOrNull() ?: 0L }.toList()

    /** true si [remote] (p. ej. "v3.2") es mayor que [local] (p. ej. "3.1"). */
    fun isNewer(remote: String, local: String): Boolean {
        val a = nums(remote)
        val b = nums(local)
        if (a.isEmpty()) return false
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = if (i < a.size) a[i] else 0L
            val y = if (i < b.size) b[i] else 0L
            if (x != y) return x > y
        }
        return false
    }

    // ------------------------------------------------------------ [VOLVER-1b] Volver atrás

    const val WORKFLOW_URL = "https://github.com/arieleljefe/castv-app/actions/workflows/build.yml"

    /** [previous]: builds anteriores al instalado. [ready]: una «Vuelta a…» ya compilada y sin instalar. */
    class Rollback(val previous: List<String>, val ready: Release?, val readyName: String)

    /** Se ejecuta en un hilo. null = no se pudo consultar GitHub. */
    fun rollback(ctx: Context): Rollback? {
        var conn: HttpURLConnection? = null
        return try {
            val installed = codeOf(ctx.packageManager.getPackageInfo(ctx.packageName, 0))
            conn = URL("https://api.github.com/repos/arieleljefe/castv-app/releases?per_page=20").openConnection() as HttpURLConnection
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "CASTV-updater")
            if (conn.responseCode != 200) return null
            val arr = org.json.JSONArray(conn.inputStream.use { readLimited(it, MAX_JSON_BYTES) })
            val previous = ArrayList<String>()
            var ready: Release? = null
            var readyName = ""
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                val r = parseRelease(j) ?: continue
                if (r.code <= 0L) continue
                val name = j.optString("name", "")
                if (name.startsWith("Vuelta a ")) {
                    if (ready == null && r.code > installed) { ready = r; readyName = name }
                } else if (r.code < installed && previous.size < 5) {
                    previous.add(r.tag)
                }
            }
            Rollback(previous, ready, readyName)
        } catch (e: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    // ------------------------------------------------------------ Descargar

    private fun allowedUrl(s: String): Boolean = try {
        val u = URL(s)
        u.protocol == "https" && (u.host == "github.com" || u.host.endsWith(".githubusercontent.com"))
    } catch (e: Exception) {
        false
    }

    /** [ACTUALIZADOR-1] El servidor no acepta seguir desde donde iba (416): el parcial se descarta y se baja entero. */
    private class RangeRefused(msg: String) : IOException(msg)
    /** [ACTUALIZADOR-1] GitHub respondió con un código que no es descarga. */
    private class HttpFail(val code: Int) : IOException("GitHub respondió con el código $code")
    /** [ACTUALIZADOR-1] La conexión se cerró antes de llegar al tamaño publicado. */
    private class Truncated(msg: String) : IOException(msg)
    /** [ACTUALIZADOR-1] Dato que no cuadra con el Release (tamaño distinto): no sirve reintentar. */
    private class Mismatch(msg: String) : IOException(msg)

    /**
     * Abre la descarga siguiendo redirecciones SOLO a github.com y *.githubusercontent.com (igual que antes).
     * [ACTUALIZADOR-1] Con [rangeFrom] mayor que 0 pide `Range: bytes=<rangeFrom>-` (y `If-Range` con el ETag guardado,
     * si lo hay) en cada salto; acepta 206 además de 200. [onConn] recibe cada conexión abierta para poder cortarla al cancelar.
     */
    private fun openFollowing(
        start: String,
        rangeFrom: Long = 0L,
        ifRange: String = "",
        readTimeout: Int = TIMEOUT_MS,
        onConn: ((HttpURLConnection) -> Unit)? = null
    ): HttpURLConnection {
        var url = start
        for (hop in 0..5) {
            val c = URL(url).openConnection() as HttpURLConnection
            onConn?.invoke(c)
            c.instanceFollowRedirects = false
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = readTimeout
            c.setRequestProperty("User-Agent", "CASTV-updater")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (rangeFrom > 0L) {
                c.setRequestProperty("Range", "bytes=$rangeFrom-")
                if (ifRange.isNotEmpty()) c.setRequestProperty("If-Range", ifRange)
            }
            val code = c.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrEmpty()) throw IOException("Redirección sin destino")
                val next = URL(URL(url), loc).toString()
                if (!allowedUrl(next)) throw IOException("Destino de descarga no permitido")
                url = next
                continue
            }
            if (code == 200 || (code == 206 && rangeFrom > 0L)) return c
            c.disconnect()
            if (code == 416 && rangeFrom > 0L) throw RangeRefused("El servidor no acepta seguir la descarga")
            throw HttpFail(code)
        }
        throw IOException("Demasiadas redirecciones")
    }

    private fun hex(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02x", x.toInt() and 0xff))
        return sb.toString()
    }

    private fun sha256Of(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun fail(msg: String) = DownloadResult(false, msg, null, false, false)

    // ------------------------------------------------------------ [ACTUALIZADOR-1] Parcial y reanudación

    private fun metaFile(dir: File) = File(dir, "$APK_NAME.meta")

    /** La nota del parcial solo vale si es de ESTE Release (etiqueta, nombre, tamaño y suma). */
    private fun metaFor(meta: File, r: Release): JSONObject? = try {
        val j = JSONObject(meta.readText())
        if (j.optString("tag") == r.tag && j.optString("name") == r.apkName &&
            j.optLong("size", -1L) == r.size && j.optString("sha") == (r.sha256 ?: "")) j else null
    } catch (e: Exception) {
        null
    }

    private fun writeMeta(meta: File, r: Release, etag: String) {
        try {
            meta.writeText(JSONObject().put("tag", r.tag).put("name", r.apkName)
                .put("size", r.size).put("sha", r.sha256 ?: "").put("etag", etag).toString())
        } catch (e: Exception) { }
    }

    private fun dropPart(part: File, meta: File) {
        try { part.delete() } catch (e: Exception) { }
        try { meta.delete() } catch (e: Exception) { }
    }

    /** `bytes 1000-2999/3000` → [1000, 2999, 3000]; el total es -1 si viene como `*`; null si no se entiende. */
    internal fun parseContentRange(h: String?): LongArray? {
        if (h == null) return null
        val m = Regex("^\\s*bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)\\s*$", RegexOption.IGNORE_CASE).find(h) ?: return null
        val a = m.groupValues[1].toLongOrNull() ?: return null
        val b = m.groupValues[2].toLongOrNull() ?: return null
        val t = if (m.groupValues[3] == "*") -1L else (m.groupValues[3].toLongOrNull() ?: return null)
        return longArrayOf(a, b, t)
    }

    /** Un corte de red o del servidor que merece reintento (no: disco lleno, destino no permitido, tamaño que no cuadra). */
    internal fun isRetryable(e: Throwable): Boolean {
        if (e is HttpFail) return e.code == 408 || e.code == 429 || e.code >= 500
        if (e is Mismatch || e is RangeRefused) return false
        if (e is IOException && (e.message ?: "").contains("No space left", ignoreCase = true)) return false
        return e is java.net.SocketTimeoutException || e is java.net.SocketException || e is EOFException ||
            e is java.net.UnknownHostException || e is javax.net.ssl.SSLException || e is Truncated
    }

    private fun pctOf(have: Long, total: Long): Int =
        if (total > 0L) ((have * 100L) / total).toInt().coerceIn(0, 100) else 0

    /** Espera [ms] por trozos cortos; false si se canceló. */
    private fun waitMs(ms: Long, isCancelled: () -> Boolean): Boolean {
        var left = ms
        try {
            while (left > 0L) {
                if (isCancelled()) return false
                val step = if (left < 250L) left else 250L
                Thread.sleep(step)
                left -= step
            }
        } catch (e: InterruptedException) {
            return false
        }
        return !isCancelled()
    }

    private class Flow(var resumed: Boolean = false)

    /**
     * Una conexión: añade al .part lo que falte hasta el tamaño publicado.
     * true = el .part está completo; false = se canceló. Lanza una excepción si se corta.
     */
    private fun transfer(
        r: Release, part: File, meta: File, flow: Flow,
        onProgress: (Int, Long) -> Unit, isCancelled: () -> Boolean, onStatus: (String) -> Unit
    ): Boolean {
        var have = if (part.exists()) part.length() else 0L
        if (have > r.size) { dropPart(part, meta); have = 0L }
        val saved = if (have > 0L) metaFor(meta, r) else null
        if (have > 0L && saved == null) { dropPart(part, meta); have = 0L }
        var etag = saved?.optString("etag", "") ?: ""
        if (have > 0L) {
            flow.resumed = true
            onProgress(pctOf(have, r.size), have / 1_000_000L)
            if (have < r.size) onStatus("Retomando desde ${pctOf(have, r.size)} %…")
        }
        if (have == r.size) return true

        val cur = AtomicReference<HttpURLConnection?>(null)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        // Al cancelar se corta la conexión: si no, un servidor mudo haría esperar hasta el tiempo límite.
        val watcher = Thread {
            while (!stop.get()) {
                if (isCancelled()) { try { cur.get()?.disconnect() } catch (e: Exception) { }; break }
                try { Thread.sleep(300L) } catch (e: InterruptedException) { break }
            }
        }
        watcher.isDaemon = true
        watcher.start()
        var conn: HttpURLConnection? = null
        try {
            conn = openFollowing(r.apkUrl, have, if (have > 0L) etag else "", DOWNLOAD_READ_TIMEOUT_MS) { cur.set(it) }
            var append = true
            val code = conn.responseCode
            if (have > 0L && code == 206) {
                val cr = parseContentRange(conn.getHeaderField("Content-Range"))
                if (cr == null || cr[0] != have || (cr[2] >= 0L && cr[2] != r.size)) {
                    throw RangeRefused("La respuesta no coincide con lo ya bajado")
                }
            } else {
                // 200: se baja entero (sin parcial, o el servidor ignoró el rango o el archivo cambió)
                if (have > 0L) {
                    onStatus("El servidor no deja seguir; empieza de nuevo…")
                    have = 0L
                    append = false
                }
                val len = conn.contentLengthLong
                if (len > 0L && len != r.size) {
                    dropPart(part, meta)
                    throw Mismatch("El archivo publicado cambió de tamaño. Vuelve a buscar la actualización.")
                }
                val e = conn.getHeaderField("ETag")
                etag = if (e != null && !e.startsWith("W/")) e else ""
                writeMeta(meta, r, etag)
            }
            var lastPct = -2
            conn.inputStream.use { ins ->
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) return false
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        if (have > r.size) {
                            dropPart(part, meta)
                            throw Mismatch("El archivo es demasiado grande")
                        }
                        val pct = pctOf(have, r.size)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct, have / 1_000_000L)
                        }
                    }
                }
            }
            if (isCancelled()) return false
            if (have < r.size) throw Truncated("La conexión se cerró antes de terminar")
            return true
        } finally {
            stop.set(true)
            try { watcher.interrupt() } catch (e: Exception) { }
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /**
     * Se ejecuta en un hilo. [onProgress] recibe (porcentaje o -1, MB descargados); al reanudar, el primer aviso ya trae lo bajado.
     * [onStatus] recibe avisos en palabras simples (reintento, reanudación).
     */
    fun download(
        ctx: Context,
        r: Release,
        onProgress: (Int, Long) -> Unit,
        isCancelled: () -> Boolean,
        onStatus: (String) -> Unit = {}
    ): DownloadResult {
        if (!r.apkUrl.startsWith(DOWNLOAD_PREFIX) || !r.apkName.endsWith(".apk", ignoreCase = true)) {
            return fail("La dirección de descarga no es de confianza.")
        }
        if (r.size <= 0L || r.size > MAX_APK_BYTES) return fail("El archivo es demasiado grande.")
        val dir = updatesDir(ctx)
        try { dir.mkdirs() } catch (e: Exception) { }
        val finalFile = File(dir, APK_NAME)
        val part = File(dir, "$APK_NAME.part")
        val meta = metaFile(dir)

        // Si ya se bajó antes y coincide exactamente con la suma publicada, se reutiliza.
        try {
            if (r.sha256 != null && finalFile.exists() && finalFile.length() == r.size &&
                sha256Of(finalFile) == r.sha256) {
                dropPart(part, meta)
                return DownloadResult(true, "Ya estaba descargada.", finalFile, true, false)
            }
        } catch (e: Exception) { }
        try { finalFile.delete() } catch (e: Exception) { }
        // Un parcial de otro Release (o sin su nota) no sirve: se borra aquí, antes de bajar.
        if (part.exists() || meta.exists()) {
            if (metaFor(meta, r) == null) dropPart(part, meta)
        }

        val flow = Flow()
        var tries = 0
        var refused = false
        var cleanRetry = false
        while (true) {
            if (isCancelled()) return DownloadResult(false, "Descarga cancelada. Lo ya bajado se conserva.", null, false, true)
            tries++
            try {
                if (!transfer(r, part, meta, flow, onProgress, isCancelled, onStatus)) {
                    return DownloadResult(false, "Descarga cancelada. Lo ya bajado se conserva.", null, false, true)
                }
                // El parcial llegó al tamaño publicado: comprobar la suma (igual que antes, sin atajos).
                if (r.sha256 != null) {
                    val got = sha256Of(part)
                    if (got != r.sha256) {
                        dropPart(part, meta)
                        if (flow.resumed && !cleanRetry) {
                            cleanRetry = true
                            flow.resumed = false
                            tries = 0
                            onStatus("Lo bajado no coincidía con lo publicado; empieza de nuevo…")
                            continue
                        }
                        return fail("La suma SHA-256 no coincide con la publicada en GitHub. No se instalará.")
                    }
                }
                try { meta.delete() } catch (e: Exception) { }
                if (!part.renameTo(finalFile)) {
                    dropPart(part, meta)
                    return fail("No se pudo guardar el APK en la carpeta interna.")
                }
                return DownloadResult(true, "Descargada (${r.size / 1_000_000L} MB).", finalFile, r.sha256 != null, false)
            } catch (e: Exception) {
                if (isCancelled()) return DownloadResult(false, "Descarga cancelada. Lo ya bajado se conserva.", null, false, true)
                if (e is RangeRefused) {
                    // el servidor no deja seguir: se descarta el parcial y se baja entero (una sola vez)
                    dropPart(part, meta)
                    if (!refused) { refused = true; tries--; onStatus("El servidor no deja seguir; empieza de nuevo…"); continue }
                    return fail("El servidor no aceptó la descarga. Prueba otra vez más tarde.")
                }
                val got = try { if (part.exists()) part.length() else 0L } catch (e2: Exception) { 0L }
                val pct = pctOf(got, r.size)
                try { DebugLog.add("ACTUALIZADOR-1: corte (${e.javaClass.simpleName}) en intento $tries de $MAX_TRIES, lo bajado: $pct %") } catch (e2: Exception) { }
                if (isRetryable(e) && tries < MAX_TRIES) {
                    val wait = RETRY_WAITS_MS[minOf(tries - 1, RETRY_WAITS_MS.size - 1).coerceAtLeast(0)]
                    onStatus("Se cortó la conexión. Reintentando en ${wait / 1000L} s (intento ${tries + 1} de $MAX_TRIES)" +
                        (if (got > 0L) "; sigue desde $pct %…" else "…"))
                    if (!waitMs(wait, isCancelled)) return DownloadResult(false, "Descarga cancelada. Lo ya bajado se conserva.", null, false, true)
                    continue
                }
                return fail(messageFor(e, got, pct))
            }
        }
    }

    /** El error en palabras simples: qué pasó y qué hacer. */
    private fun messageFor(e: Exception, got: Long, pct: Int): String {
        val keep = if (got > 0L) " Lo ya bajado ($pct %) se guardó: al tocar «Descargar e instalar» otra vez sigue desde donde iba." else ""
        val m = e.message ?: ""
        return when {
            e is java.net.UnknownHostException ->
                "Sin conexión a internet. Conéctate y vuelve a intentarlo.$keep"
            e is Mismatch -> m
            e is HttpFail && !isRetryable(e) -> "GitHub respondió con el código ${e.code}. Prueba más tarde."
            m.contains("No space left", ignoreCase = true) ->
                "No hay espacio suficiente en el teléfono para bajar la actualización. Libera espacio y vuelve a intentarlo.$keep"
            isRetryable(e) ->
                "Se cortó la conexión y no volvió tras $MAX_TRIES intentos. Revisa tu Wi-Fi o tus datos y vuelve a intentarlo.$keep"
            else -> "No se pudo descargar: " + (m.ifEmpty { e.javaClass.simpleName })
        }
    }

    // ------------------------------------------------------------ Comprobar

    @Suppress("DEPRECATION")
    private fun pkgFlags(): Int =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun codeOf(p: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signaturesOf(p: PackageInfo): Set<String>? {
        val arr: Array<android.content.pm.Signature>? = if (Build.VERSION.SDK_INT >= 28) {
            val si = p.signingInfo
            if (si == null) null else si.apkContentsSigners
        } else {
            p.signatures
        }
        if (arr == null || arr.isEmpty()) return null
        val set = HashSet<String>()
        for (s in arr) {
            set.add(hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())))
        }
        return set
    }

    /** null = el APK es válido para instalar encima; si no, el motivo. */
    fun verify(ctx: Context, f: File): String? {
        val pm = ctx.packageManager
        val flags = pkgFlags()
        val arch: PackageInfo? = try {
            pm.getPackageArchiveInfo(f.absolutePath, flags)
        } catch (e: Exception) {
            null
        }
        if (arch == null) return "Android no pudo leer el APK descargado."
        if (arch.packageName != ctx.packageName) return "El APK descargado no es de CASTV."
        val cur: PackageInfo = try {
            pm.getPackageInfo(ctx.packageName, flags)
        } catch (e: Exception) {
            return "No se pudo leer la versión instalada."
        }
        val newCode = codeOf(arch)
        val curCode = codeOf(cur)
        if (newCode <= curCode) {
            return "El APK no es más nuevo que el instalado (código $newCode; instalado $curCode)."
        }
        val a = signaturesOf(arch)
        val b = signaturesOf(cur)
        if (a != null && b != null && a != b) {
            return "La firma del APK no coincide con la de la app instalada. Android no la dejaría actualizar."
        }
        return null
    }

    /**
     * Borra descargas ya instaladas o inválidas.
     * [ACTUALIZADOR-1] El parcial NO se borra aquí si es reciente y tiene su nota: así se puede reanudar.
     * Se descarta si no tiene nota o lleva más de 3 días sin tocarse; si es de otro Release lo borra la propia descarga.
     */
    fun tidy(ctx: Context) {
        try {
            val f = File(updatesDir(ctx), APK_NAME)
            if (f.exists() && verify(ctx, f) != null) f.delete()
        } catch (e: Exception) { }
        try {
            val dir = updatesDir(ctx)
            val part = File(dir, "$APK_NAME.part")
            val meta = metaFile(dir)
            if (!part.exists()) {
                meta.delete()
            } else if (!meta.exists() || System.currentTimeMillis() - part.lastModified() > PART_MAX_AGE_MS) {
                dropPart(part, meta)
            }
        } catch (e: Exception) { }
    }

    // ------------------------------------------------------------ Instalar

    /** true = se abrió el instalador; false = falta permitir instalar desde CASTV (se abrió esa pantalla). */
    fun install(ctx: Context, f: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            val p = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            ctx.startActivity(p)
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(uri, "application/vnd.android.package-archive")
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(i)
        return true
    }
}
