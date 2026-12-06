# CASTV: PENDIENTES (puntos a cambiar en la app) · 6 dic 2026 · v906

Archivo hermano del `CHANGELOG.md`. Lleva versión como los otros dos (`PENDIENTES_v<N>.md` en Download, `PENDIENTES.md` en el repo). La IA lo lee al retomar, junto con el changelog, y sabe qué falta. Nada de esto se hace sin el «Dale» de Ariel (salvo «quiero todo», R2b). Antes de proponer algo, buscarlo en `HISTORIAL` y en el código (R13).

Estados: 🧪 entregado, sin probar · ⬜ por hacer · ⏳ en pausa · ⛔ descartado.

## 1. Por probar (🧪)
- **ESPEJO ✅ (6 dic, Ariel: «Ya funciona, va de maravilla»):** pasó al `HISTORIAL`. Nada por probar del espejo.
- **Nada por probar (Ariel, 6 dic: «Ya Radio está bien también»):** CAMARAS-PULIDO-4 y RADIO-2 ✅ pasaron al `HISTORIAL`.
- **CAMARAS-HABLAR-0 ✔ resultado (6 dic, `/log` de Ariel):** las 4 cámaras (Habitación `.8`, Cocina `.13`, Sherley y mariel `.18`, Sala `.6`) contestan 200 al DESCRIBE con `Require: backchannel` y anuncian solo video (H.265 las tres primeras, H.264 la Sala) y UNA pista de audio PCMA/16000 hacia nosotros; ninguna anuncia canal de voz. **CAMARAS-HABLAR-1 ⛔ por RTSP/ONVIF (R9):** sin camino limpio; la voz de Yoosee va por su protocolo propio (cerrado; no copiar ni extraer de la app). Solo si Ariel lo pide y hay una ruta legítima.
- **CAMARAS-AUDIO-1 ✅ (6 dic, Ariel: «todo funciona bien»):** pasó al `HISTORIAL`. **Cámaras CERRADO (R18):** las 4 son la misma marca y modelo; Habitación no ofrece ONVIF y ninguna anuncia canal de voz, así que PTZ, HABLAR-1, LUZ-1 y SD-1 quedan ⛔ por RTSP/ONVIF (R9). Solo se reabre si Ariel lo pide y hay una ruta legítima.
- **Nada por probar (Ariel, 5 dic: «todo lo que se ha subido se probó y funcionan todos los parches»).** Todo lo que estaba 🧪 pasó al `HISTORIAL` (sección «Confirmados el 5 dic»), incluidos RADIO, PODCASTS, FOTOS-APP, FOTOS-TV, ESPEJO, INTERFAZ-a a f, NAV-1 a 7, FTP/SMB/WOL, Cámaras (GRID-1/2, PULIDO-1/2/3, MINI-1, DIAG-1, PTZ-2) y los parches chicos de Ajustes, Desarrollo y Taller.
- **CAMARAS-PTZ-1 ⛔ en las 4 cámaras (6 dic):** mismo modelo que Habitación, que no ofrece ONVIF (ver `HISTORIAL`, DIAG-1); el botón «Mover» queda entregado y no se hace PTZ-3.
- **Etiqueta `v3.85` ✅ publicada por Ariel el 6 dic (R12)** con el lote Espejo, Cámaras, Radio, Podcasts y Fotos. Para la próxima: comprobar con `git ls-remote --tags origin`.
- **⬜ Siguiente (Ariel, 7 dic: «quiero todas, la 1, 2, 3, 4 y si quieres agregar más cosas mejor» = «Dale» a todo, R2b; orden R18, un tema entero cada vez):** **1) CAMARAS-TV-1 ⬜:** botón en el directo de la cámara para verla en la Hisense (relay RTSP → TS con el buffer de posiciones fijas del espejo; la Sala `.6` es H.264 y es la primera prueba; `.8`, `.13` y `.18` son H.265 y se prueba si la TV los decodifica; sin sonido al principio). **2) REC-REPETIR-1 ⬜:** «Grabar a una hora…» con repetición (todos los días o cada semana, canal y hora fijos); a ampliar con «grabar este programa» desde la guía. **3) REC-PC-1 ⬜:** al terminar una grabación, subirla sola a un equipo de Mis equipos (misma subida de SHARE-1) y opción de borrarla del teléfono. **4) La idea de Ariel ⬜:** falta que la diga («Otra idea mía»). Después, probar FTP-AUTO-1 y SHARE-1, y al final SYNC-1 e IDIOMA-1 (⏳). Archivos pedidos (línea A con bucle): los de cámaras, RTSP, grabación, transferencia y `MirrorTs`.

## 1b. EN COLA (⬜, después de lo anterior, en este orden)
- **FTP-AUTO-1 🧪 (7 dic; Ariel subió los archivos = «Dale»; entregado `FTP-AUTO-1.patch`, `EquipoScan.kt` NUEVO y `DevicesActivity.kt`):** Más › Mis equipos busca SOLO al abrir y con el botón «🔎 Buscar equipos en mi Wi-Fi»; barre la /24 (puertos 21, 2121 y 445; confirma FTP con el saludo «220» y prueba el usuario anónimo) y muestra «Encontrados en tu Wi-Fi» (los ya guardados no se repiten). Tocar un hallazgo: **celular con CASTV** (saludo «220 CASTV FTP») o **FTP abierto** se guarda y se abre en el acto (de CASTV solo pide la clave del momento); **Windows (445)** o un **FTP con usuario propio** abre «Añadir equipo» con IP, puerto y tipo ya escritos. Sin detección en segundo plano. **Probar:** en otro celular, Más › Compartir con PC › Encender; abrir Mis equipos en este: debe salir «Celular con CASTV · 192.168.100.x»; tocarlo y escribir la clave. Probar también con la PC con carpetas de Windows. Pasar el `/log` (línea «FTP-AUTO-1: N equipos…»). NetScan (el barrido de Ajustes) no se tocó.
- **SHARE-1 🧪 (7 dic; Ariel: «Sigamos y probamos al terminar»; entregado `SHARE-1.patch`, `DevicesActivity.kt` y `AndroidManifest.xml`; va DESPUÉS de FTP-AUTO-1):** en cualquier app, «Compartir › Enviar a mis equipos (CASTV)» con fotos, videos, audios o documentos (hasta 50). Se abre Mis equipos con el aviso «Elige a dónde enviar N archivos»; se toca un equipo, se entra a la carpeta y sale «📤 Enviar N archivos aquí» (misma subida con avance y aviso; no reemplaza lo que ya existe). El texto y los enlaces siguen yendo a la pantalla principal (SHARE-IN-1). En la raíz de un Windows (SMB) no se puede enviar: hay que entrar a una carpeta compartida. **Límite:** el permiso de Android para leer los archivos compartidos dura mientras la pantalla siga abierta; hay que dejar la app en primer plano hasta que termine. **Probar:** en la galería, «Compartir» de 2 fotos › «Enviar a mis equipos (CASTV)» › equipo › carpeta › «Enviar aquí».
- **SYNC-1 ⏳ en pausa (Ariel, 7 dic: «Vamos a dejar esa junto con idioma»):** sincronizar una carpeta del teléfono con un equipo al llegar a la Wi-Fi de casa (plan: Más › Mis equipos › mantener pulsado › «Sincronizar una carpeta…»; solo sube lo nuevo, nunca borra ni reemplaza; empieza apagado; tope por vez; «Sincronizar ahora»). Va al final, junto con IDIOMA-1: no proponer antes. Si se retoma hará falta `TransferService.kt` y `build.gradle` (ver si WorkManager está).
- **IDIOMA-1 ⏳ «el final de los finales» (Ariel, 6 dic):** solo cuando no quede NADA más pendiente, ni ideas nuevas. No proponer antes. **Va junto con SYNC-1 (Ariel, 7 dic).**
- **CÁMARAS, IDEAS NUEVAS (Ariel, 5 dic): ⛔ cerradas el 6 dic.** DIAG-1 ✅ ya hecho; AUDIO-1 ✅; HABLAR-1, LUZ-1 y SD-1 ⛔ (las 4 cámaras no ofrecen ONVIF ni canal de voz por RTSP; R9).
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
