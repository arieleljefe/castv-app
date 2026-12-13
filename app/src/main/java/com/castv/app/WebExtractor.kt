package com.castv.app

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * [EXTRACTOR-1] Guion propio que corre en cada marco de la página (también en reproductores incrustados de otro
 * sitio) y avisa las direcciones de video que el reproductor tiene puestas: `<video>`, `<source>`, JW Player y
 * Video.js. Solo lee; no cambia la página. Lo que llega es texto de la página: se trata como no fiable.
 */
object WebExtractor {
    private const val NAME = "castvExtract"

    private const val SCRIPT = """
(function () {
  if (window.__castvScan || !window.castvExtract) return;
  window.__castvScan = true;
  var seen = {}, count = 0;
  function send(u) {
    try {
      if (!u || typeof u !== 'string' || count >= 30) return;
      var full = new URL(u, location.href).href;
      if (full.indexOf('http') !== 0 || full.length > 2000 || seen[full]) return;
      seen[full] = true;
      count++;
      window.castvExtract.postMessage(full);
    } catch (e) {}
  }
  function scan() {
    try {
      document.querySelectorAll('video, video source').forEach(function (e) {
        send(e.currentSrc);
        send(e.getAttribute('src'));
        send(e.getAttribute('data-src'));
      });
    } catch (e) {}
    try {
      if (typeof window.jwplayer === 'function') {
        (window.jwplayer().getPlaylist() || []).forEach(function (item) {
          send(item.file);
          (item.sources || []).forEach(function (s) { send(s.file); });
        });
      }
    } catch (e) {}
    try {
      if (window.videojs && window.videojs.getPlayers) {
        var players = window.videojs.getPlayers();
        Object.keys(players).forEach(function (k) { if (players[k]) send(players[k].currentSrc()); });
      }
    } catch (e) {}
  }
  document.addEventListener('loadedmetadata', scan, true);
  document.addEventListener('play', scan, true);
  document.addEventListener('DOMContentLoaded', scan);
  [1500, 4000, 10000].forEach(function (t) { setTimeout(scan, t); });
})();
"""

    /** Se llama al preparar la pestaña, antes de cargar la página. [found] recibe (dirección, origen del marco). */
    fun attach(w: WebView, found: (String, String) -> Unit) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            DebugLog.add("EXTRACTOR: este WebView no lo admite")
            return
        }
        try {
            WebViewCompat.addWebMessageListener(w, NAME, setOf("*")) { _, message, origin, _, _ ->
                val url = message.data
                if (url != null) found(url, origin.toString())
            }
            WebViewCompat.addDocumentStartJavaScript(w, SCRIPT, setOf("*"))
        } catch (e: Exception) { DebugLog.err("EXTRACTOR", e) }
    }
}
