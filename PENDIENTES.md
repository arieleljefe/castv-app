# CASTV: PENDIENTES (puntos a cambiar en la app) · 6 dic 2026 · v898

Archivo hermano del `CHANGELOG.md`. Lleva versión como los otros dos (`PENDIENTES_v<N>.md` en Download, `PENDIENTES.md` en el repo). La IA lo lee al retomar, junto con el changelog, y sabe qué falta. Nada de esto se hace sin el «Dale» de Ariel (salvo «quiero todo», R2b). Antes de proponer algo, buscarlo en `HISTORIAL` y en el código (R13).

Estados: 🧪 entregado, sin probar · ⬜ por hacer · ⏳ en pausa · ⛔ descartado.

## 1. Por probar (🧪)
- **ESPEJO ✅ (6 dic, Ariel: «Ya funciona, va de maravilla»):** pasó al `HISTORIAL`. Nada por probar del espejo.
- **CAMARAS-PULIDO-4 🧪 y RADIO-2 🧪** (5 dic): ver la pantalla Cámaras (tarjetas sin «Ver», una fila arriba) y Radio sin internet (mensaje en español y «↻ Reintentar»).
- **CAMARAS-HABLAR-0 ✔ resultado (6 dic, `/log` de Ariel):** las 4 cámaras (Habitación `.8`, Cocina `.13`, Sherley y mariel `.18`, Sala `.6`) contestan 200 al DESCRIBE con `Require: backchannel` y anuncian solo video (H.265 las tres primeras, H.264 la Sala) y UNA pista de audio PCMA/16000 hacia nosotros; ninguna anuncia canal de voz. **CAMARAS-HABLAR-1 ⛔ por RTSP/ONVIF (R9):** sin camino limpio; la voz de Yoosee va por su protocolo propio (cerrado; no copiar ni extraer de la app). Solo si Ariel lo pide y hay una ruta legítima.
- **CAMARAS-AUDIO-1 🧪** (5 dic): botón 🔊/🔇 en el directo; probar silenciar, salir y volver a entrar. CAMARAS-HABLAR-1 y LUZ-1 ⬜ (Ariel quiere hablar por las cámaras; falta saber si se puede fuera de Yoosee).
- **Nada por probar (Ariel, 5 dic: «todo lo que se ha subido se probó y funcionan todos los parches»).** Todo lo que estaba 🧪 pasó al `HISTORIAL` (sección «Confirmados el 5 dic»), incluidos RADIO, PODCASTS, FOTOS-APP, FOTOS-TV, ESPEJO, INTERFAZ-a a f, NAV-1 a 7, FTP/SMB/WOL, Cámaras (GRID-1/2, PULIDO-1/2/3, MINI-1, DIAG-1, PTZ-2) y los parches chicos de Ajustes, Desarrollo y Taller.
- **CAMARAS-PTZ-1 ⛔ en Habitación (5 dic 21:40):** el botón «Mover» está entregado, pero Habitación (`192.168.100.8`) no ofrece ONVIF: no contesta a WS-Discovery y el puerto 5000 corta ante 7 formas de petición (ver `HISTORIAL`, DIAG-1). Sin camino limpio (R9). Pendiente si Ariel lo prueba: «Mover» en Sala `.6`, Cocina `.13` o Sherley y mariel `.18`, y un ajuste ONVIF en la app Yoosee. No se hace PTZ-3 salvo que alguna cámara sí conteste.
- **Etiqueta:** `v3.79` sin publicar; solo cuando Ariel lo diga (R12; comprobar con `git ls-remote --tags origin`).
- **⬜ Siguiente:** (1) Ariel prueba CAMARAS-AUDIO-1 (🔊/🔇: silenciar, salir y volver a entrar); (2) Ariel prueba «Mover» (ya entregado) en Sala `.6`, Cocina `.13` o Sherley y mariel `.18` y pasa el `/log`; solo Habitación se sabe que no ofrece ONVIF. Con (2) se decide CAMARAS-LUZ-1 y CAMARAS-SD-1 (dependen de ONVIF). Si ninguna contesta ONVIF, el tema Cámaras queda cerrado en lo que ofrece RTSP (R18).

## 1b. EN COLA (⬜, después de lo anterior, en este orden)
- **CÁMARAS, IDEAS NUEVAS (Ariel, 5 dic; ⬜ sin «Dale»; después de probar CAMARAS-GRID-1 y PTZ-1):** CAMARAS-DIAG-1 (primero: qué servicios ONVIF anuncia cada Yoosee en el `/log`), CAMARAS-AUDIO-1 (🔊/🔇; el directo individual ya trae audio), CAMARAS-HABLAR-1 (backchannel; depende del modelo), CAMARAS-LUZ-1 (relé/Imaging; depende del modelo), CAMARAS-SD-1 (grabaciones de la SD por ONVIF Perfil G; depende del modelo). Ariel dice que sus cámaras captan sonido, se puede hablar por ellas, encienden luz y tienen SD con grabaciones viejas (hoy solo en la app Yoosee). Si no salen por ONVIF no hay camino limpio (R9).
- **CÁMARAS (Ariel, 5 dic):** **CAMARAS-GRID-1 🧪** y **CAMARAS-PTZ-1 🧪** entregados (§1). Queda ⬜ solo lo que salga de probarlos: si ONVIF no mueve la Yoosee, otro protocolo; posiciones guardadas; cuadrícula 3×3 o elegir cuáles ver. Las 4 cámaras de Ariel (Habitación .8, Cocina .13, Sherley y mariel .18, Sala .6) son Yoosee en calidad alta. Ver CAMARAS-6 en §1.
- **IDIOMA-1 ⏳ EN PAUSA hasta nuevo aviso (Ariel, 5 dic):** no proponer.
- **PLAN «hasta terminar todo» (Ariel, 5 dic, R2b):** RADIO-1c ✔ e INTERFAZ-e1/e2/e3 ✔ entregados › ETIQUETAS-2 ✔ entregado › IDIOMA-1 (`Tr.t`, muy pesado) › etiqueta `v3.79`. Fuera: lo ⛔ y ⏳ de §5, TV-DIAG-1 D (necesita TV real) y PULIDO-TEXTOS (solo con capturas, R14).
- **RADIO-1 🧪 (a, b y c entregados, §1):** nada por entregar.
- **FOTOS-TV-1 (R18): entregado entero.** 1a, 1b y 1c 🧪 (queda ⬜ solo ajustar calidad si el `/log` de la Hisense lo pide) y, con el «Dale» de Ariel (5 dic), podcasts, radio por internet y el visor de fotos en la app (FOTOS-APP-1), todos 🧪 en §1.
- **LIVE-ATASCO-1 ⏳ (Ariel, 3 dic: «lo dejamos para más tarde, creo que es el Internet de mi pana»; falta el test de velocidad del teléfono; sin «Dale»; hipótesis):** en canales con audio aparte, no reabrir el canal por «sin datos 12 s» mientras el fragmento se esté bajando (contar los bytes de red, no solo los que llegan al hub). Antes de tocar, comprobar con el test de velocidad del teléfono y con otro `/log` si reabrir ayuda o estorba (tras reabrir, algunos fragmentos llegaron en 4–7 s). Toca el vigilante del hub y `joinAudio` en `MediaServer.kt` (R17).
- **NAV-1 a 6:** ✅ entregados todos (ver §1); solo falta probarlos.

## 1c. INTERFAZ-REDISENO (⬜ tema nuevo, 5 dic; Ariel pasó un video y se revisó; sin «Dale» para cada paso, pero Ariel lo eligió como siguiente tema)
Conclusión: no hace falta reestructurar la app; la barra inferior, «Más», Ajustes y el Taller están bien. Pasos en este orden (R18, un parche cada uno, con archivos nuevos por R5):
- **a) Canales ✔ compila (build verde 5 dic; falta probar):** entregado como INTERFAZ-a (ver §1). Queda ⬜ solo lo que Ariel vea con capturas del APK nuevo (p. ej. si quiere «Revisar» también en el ⋮).
- **b) Pestaña «Taller» ⛔ (descartado, 5 dic):** al leer `activity_main.xml` las 4 pestañas miden lo mismo y no hay scroll; no estaba cortada, solo apagada sobre el fondo. Se atiende en d).
- **c) Panel «TV» 🧪:** entregado como INTERFAZ-c (ver §1).
- **d) Legibilidad 🧪:** pestañas = INTERFAZ-d y texto gris de Ajustes = INTERFAZ-d2 (ver §1); queda ⬜ solo lo que Ariel vea con capturas. Texto original del plan: el texto gris secundario de Ajustes › Interfaz y las pestañas inactivas (Videos/Carpetas/Listas/Taller, color `vlc_muted`, 12 sp) se pierden sobre el fondo; más contraste o sombra suave del TEXTO (p. ej. `setShadowLayer` en `updateTabs`), SIN tocar la transparencia (R14). Espera el «Dale» de Ariel.
- **e) Diálogos 🧪 (parcial):** Respaldo, Nueva lista y «Salida al abrir la app» entregados como INTERFAZ-e1/e2/e3 (§1). Los demás `AlertDialog` ⬜ poco a poco y solo con capturas.
- **Falta ver (pedir a Ariel):** solo la app con la TV conectada (la grabación del 5 dic ya mostró «Reproduciendo», el mini reproductor y el video en vertical; salió INTERFAZ-f, ver §1). Por decidir con Ariel: si el mini desplegado debe ocupar menos alto.
- **PODCASTS-1 🧪 (entregado entero, 1a a 1d; ver §1):** nada por entregar. Siguen sin «Dale»: radio por internet y visor de fotos en la app. Texto del plan original (en pausa por la interfaz): plan 1a (Más › Podcasts, pegar RSS, lista de episodios, reproducir como «Reproducir enlace»), 1b (suscripciones, nuevos y respaldo), 1c (descargas), 1d (continuar y velocidad, ver AUDIOLIBRO-1). Archivos pedidos y no subidos: `MainActivity`, `Store`, `Backup`, `NavStore`, `Link*.kt`, `grep_podcast.txt`. Después, sin «Dale»: radio por internet, visor de fotos, subtítulos en línea, letras automáticas.

## 2. PULIDO-TEXTOS-1: lo que queda (⬜)
- **1c · colores fijos:** unos 64 colores puestos en código Kotlin fuera de los temas. Solo con capturas y respetando R14 (la transparencia de paneles es el estilo de Ariel, no se toca).
- **Tamaños de texto:** quedan 12 tamaños (casi todos entre 11 y 16 sp). NO unificar 13, 14, 15 y 16 sin capturas (unos 120 sitios). Sin ver todavía: `MainActivity.kt` línea 4362 (`textSize = 19f`). Dejados a propósito: `ImageTools.kt` 100f (medida de `Paint`), `MainActivity.kt` 34f (burbuja del índice A–Z), `widget_castv_big.xml` 17sp y el `setTextSize(... v * k)` de `ThemeEditorActivity.kt`.
- **Botones pequeños:** ✅ revisados (2 dic): solo faltaba `item_video_grid.xml` (1c). Dejados: `eqBars` (decoración) y chip `tvFilter` 32 dp (solo si Ariel lo pide).
- **Diálogos y avisos:** unos 280 `AlertDialog.Builder` (no Material) y 174 `Toast` (solo 3 `Snackbar`). Cambiarlos solo si Ariel lo pide con capturas.
- **Idioma (⏳ al final del proyecto, Ariel 4 dic):** `strings.xml` tiene solo 7 textos; para un idioma elegible en Ajustes habrá que mover textos del código al XML.

## 2b. PULIDO-PRO-1: lo que falta (⬜)
- ~~Botones de diálogos~~ → hecho como **PULIDO-PRO-1c** (ver §1). Flecha del mini reproductor: `ic_expand` es un chevron normal; esperar a que Ariel diga cuál es.

## 3. Pulido que solo se hace con captura o con «Dale» expreso (⬜)
Hecho y ✅ el 3 dic (Lote 16): chips de Canales y del reproductor, chip `tvFilter`, «Grabar a una hora…», enlaces QR y guía de inicio (VISUAL-2 y VISUAL-5). Siguen pendientes: colores fijos y tamaños de letra (solo con capturas).
Dejado a propósito por R14 y R13: chips de la cabecera de Canales, ánimos y chips de grupo; botones de diálogo con emoji («Xtream», «Desde otro dispositivo (QR)», «Enviar esta lista…»); las 3 pantallas de bienvenida; chips de la barra del reproductor de video y sus mensajes en pantalla; avisos (toasts) con emoji.
- **PULIDO-DIALOGOS-1:** ✅ terminado (VISUAL-5: «Grabar a una hora…» con acento).

## 4. Otras ideas anotadas (⬜)
- **ORDEN DE TRABAJO (Ariel, 4 dic):** pesados al final; ahora interfaz (UI-MAS-1 y UI-TALLER-1 🧪; siguen pantallas nuevas y PULIDO-TEXTOS-1 con capturas) › TV-DIAG-1 D, ESPEJO-1 (1a a 1e entregados 5 dic) › **IDIOMA-1 ⏳ al FINAL del proyecto, cuando no quede nada pendiente (Ariel, 4 dic)**. Para IDIOMA-1: `CastvActivity` no está en `CastvActivity.kt` (buscar con `grep -rn "class CastvActivity" app/src/main`); idea `Tr.t("texto")` en vez de mover ~2.200 textos a `strings.xml`.
- **Pulido de Cámaras:** tarjetas y directo entregados como CAMARAS-PULIDO-1 🧪 (§1). Queda ⬜ solo lo que Ariel vea con capturas del APK nuevo; el aviso «La app se cerró sola» del video era del directo viejo (ExoPlayer): confirmar con el APK nuevo.
- **FUENTE-VIVO-1 ⏳ (en pausa; Ariel, 3 dic: «No quiero tocar algo que ya funciona»):** cambio automático de fuente con el canal YA sonando (relay de `MediaServer.kt`). Ya existen AUTO-FUENTE-1 (al abrir o enviar un canal que no responde) y FUENTE-ALT-1 (a mano). No tocar sin que Ariel lo pida. **Evidencia (log 3 dic, 21:10 a 21:11):** una fuente alternativa del mismo canal llegó a ~10 KB/s para un flujo de 4,35 Mbps y luego dio `HTTP 400` en los fragmentos; la app se recuperó saltando fragmentos, pero sin cambiar de fuente.
- ~~TV-MEMORIA-3~~ (cubierto por TV-ELEGIR-1): que «Elegir TV» muestre también las TVs guardadas sin conexión como «sin ver desde…» (hoy solo se ven en el Centro de desarrollador). Requiere `MainActivity.kt` (`pickTv`, línea ~8043).
- **TV-DIAG-1 D ⬜ (sin «Dale»):** otros protocolos (Roku, Samsung, LG) solo con una TV real delante; cada uno es su propio parche y debe registrar su IP con `NetGuard.noteTv` (R15). TV-DIAG-1 A, B y C ya son ✅ (Lote 16).
- **Orientación horizontal:** ✅ video revisado (2 dic): todo se ve bien y hace scroll; solo se corrigió el botón mezclar (1d). Tableta sin ver.
- **Revisión del código (2 dic):** archivos enormes (`MainActivity.kt` 8.438 líneas, `M3uActivity.kt` 3.363, `VideoPlayerActivity.kt` 2.460, `SettingsActivity.kt` 2.358). Dividir poco a poco solo si Ariel lo pide. Los `InterruptedException` tragados en `MediaServer.kt` (ROBUSTEZ-2): ⛔ revisados el 3 dic y dejados a propósito (nada interrumpe esos hilos; tocarlos arriesga el relay en vivo). Los `catch` vacíos de `Xtream.kt`, `Backup.kt` y `Logos.kt` se dejan a propósito.

- **CAMARAS (ver §1):** en prueba. Cuadrícula 2×2 y enviar a la TV por DLNA: no antes de que el directo funcione.
- **ESPEJO-1:** 1a a 1e entregados (§1); nada en cola.
- **Ideas ofrecidas, no elegidas (⬜ sin «Dale»):** RESUMEN-1 (ya entregado el 27 nov según notas; comprobar en el código antes de ofrecerlo), ETIQUETAS-1 ya entregado entero (ETIQUETAS-2 🧪, §1).

## 5. En pausa o descartado (no tocar)
- ⛔ **DESPERTADOR-1** (Ariel, 4 dic: «No quiero el despertador… puede ser que algún día lo pida»): no proponer; solo si él lo pide.
- ⛔ **MULTI-TV-1** (Ariel, 4 dic: «Mejor dejemos que la app siga igual, proyectando solo para 1 TV»): no proponer; solo si él lo pide. Plan guardado en el changelog.
- **Clave al azar en las URL de la TV:** sin hacer (RED-1 ya filtra por dirección). No tocar sin que Ariel lo pida.
- ⛔ Ver «Descartado» del changelog: Android Auto y Android TV, libvlc y ffmpeg, subtítulos con IA (cerrado), catch-up, Chromecast y AirPlay, DRM.

## 6. Reglas que no se olvidan
- **R14:** la transparencia de paneles y diálogos es a propósito. No subir opacidad ni poner fondos sólidos.
- **R18:** terminar un tema entero (todas sus partes, lo más potente posible) antes de pasar a otro; las ideas nuevas esperan en la cola §1b.
- **R15:** todo lo de TV pasa por `TvController` y listas; cualquier protocolo o TV nuevo debe registrar su IP con `NetGuard.noteTv` antes de mandar una URL.
- **R2b:** «quiero todo» = todo lo pendiente, sin pedir «Dale».
- **R4:** no hay compilador de Kotlin aquí; el build de GitHub es la prueba (si falla, pasar el log con `e: file:`).
- **R8:** cada entrega lleva `CHANGELOG_v<N>.md`, `HISTORIAL_v<N>.md` (mismo número) y la línea B+C.

## 7. Cómo retomar
Ariel pasa `CHANGELOG_v<N>.md`, `HISTORIAL_v<N>.md` y `PENDIENTES_v<N>.md` (mismo número). El repo es público: la IA puede leer el código desde GitHub.
