D='app/src/main/java/com/castv/app/'
def sub(f,old,new):
    s=open(D+f).read(); assert s.count(old)==1,(f,old,s.count(old)); open(D+f,'w').write(s.replace(old,new))
T='TvConvert.kt'
sub(T,"private fun plan(m: VideoReduce.Meta, corto: Int, largo: Int): Plan {","private fun plan(ancho: Int, altura: Int, durMs: Long, corto: Int, largo: Int): Plan {")
sub(T,"val escala = minOf(1.0, corto.toDouble() / minOf(m.w, m.h), largo.toDouble() / maxOf(m.w, m.h))","val escala = minOf(1.0, corto.toDouble() / minOf(ancho, altura), largo.toDouble() / maxOf(ancho, altura))")
sub(T,"val w = m.w * escala\n        val h = m.h * escala","val w = ancho * escala\n        val h = altura * escala")
sub(T,"(bps + AUDIO_BPS) * m.durMs / 8000L","(bps + AUDIO_BPS) * durMs / 8000L")
sub(T,"""        val alta = plan(m, 1080, 1920)
        val media = plan(m, 720, 1280)
""","""        ask(act, uri, name, m.w.toInt(), m.h.toInt(), m.durMs.toLong(), listo)
    }

    /** [COMPAT-1] Lo mismo para un video de internet servido por /relay: el tamaño se lee fuera del hilo principal. */
    fun showLink(act: Activity, uri: Uri, name: String, listo: (Int) -> Unit) {
        val app = act.applicationContext
        if (Mp3Converter.running.get() || LinkDownload.running.get()) {
            Toast.makeText(app, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(app, "Leyendo el video…", Toast.LENGTH_SHORT).show()
        thread {
            var w = 0
            var h = 0
            var ms = 0L
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(uri.toString(), HashMap<String, String>())
                w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            } catch (e: Exception) {
                DebugLog.err("RESCATE leer video", e)
            } finally {
                try { r.release() } catch (e: Exception) { }
            }
            Handler(Looper.getMainLooper()).post {
                if (act.isFinishing || act.isDestroyed) return@post
                if (w <= 0 || h <= 0 || ms <= 0L) Toast.makeText(app, "No pude leer este video: no se puede convertir", Toast.LENGTH_LONG).show()
                else ask(act, uri, name, w, h, ms, listo)
            }
        }
    }

    private fun ask(act: Activity, uri: Uri, name: String, w: Int, h: Int, durMs: Long, listo: (Int) -> Unit) {
        val app = act.applicationContext
        val alta = plan(w, h, durMs, 1080, 1920)
        val media = plan(w, h, durMs, 720, 1280)
""")
M='MainActivity.kt'
sub(M,"        resetProgress()   // [PROG-1] barra en cero para el enlace nuevo\n","        val queued = fromQueueNow || linkQueue.isNotEmpty()   // [COMPAT-1] una cola no se detiene a preguntar\n        resetProgress()   // [PROG-1] barra en cero para el enlace nuevo\n")
sub(M,"        fromLinkQueue = false\n        Zap.nowTitle = null; linkOnTv = false   // [PAUSA-1] se vuelve","        val fromQueueNow = fromLinkQueue\n        fromLinkQueue = false\n        Zap.nowTitle = null; linkOnTv = false   // [PAUSA-1] se vuelve")
sub(M,"""                    else "❌ El TV no aceptó el enlace. ¿Está encendido y en el mismo Wi-Fi? Prueba otro enlace mp4.")
            }
""","""                    else "❌ El TV no aceptó el enlace. ¿Está encendido y en el mismo Wi-Fi? Prueba otro enlace mp4.")
                // [COMPAT-1] si la TV no lo reproduce, cadena de rescate
                if (phoneIp != null && !queued) {
                    linkOnTv = true   // así «Detener» durante la espera cancela el rescate
                    LinkRescue.watch(this, url, title, live, ok, phoneIp, { gen == linkGen && linkOnTv }) {
                        linkOnTv = true; linkStartedAt = SystemClock.elapsedRealtime()
                        tvNowPlaying.text = title; linkTitleNow = title; linkIsLive = live; linkUrlNow = url; lastNotifKey = ""
                        updateNowFav(); updateMiniCompact()
                        setStatus("✅ Enlace en el TV")
                    }
                }
            }
""")
B='BrowserActivity.kt'
sub(B,"""            } else toast("❌ El TV no aceptó el video. ¿Está encendida y en el mismo Wi-Fi?")
""","""            } else toast("❌ El TV no aceptó el video. ¿Está encendida y en el mismo Wi-Fi?")
            // [COMPAT-1] cadena de rescate
            LinkRescue.watch(this, url, title, live, ok, phoneIp, { true }) { played ->
                NavHandoff.set(NavHandoff.Item(url, title, played, live, priv))
                toast("✅ En el TV")
            }
""")
