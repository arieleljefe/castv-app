# CASTV: PENDIENTES (puntos a cambiar en la app) · 3 dic 2026 · v795

Archivo hermano del `CHANGELOG.md`. Lleva versión como los otros dos (`PENDIENTES_v<N>.md` en Download, `PENDIENTES.md` en el repo). La IA lo lee al retomar, junto con el changelog, y sabe qué falta. Nada de esto se hace sin el «Dale» de Ariel (salvo «quiero todo», R2b). Antes de proponer algo, buscarlo en `HISTORIAL` y en el código (R13).

Estados: 🧪 entregado, sin probar · ⬜ por hacer · ⏳ en pausa · ⛔ descartado.

## 1. Por probar (🧪)
- **Etiqueta:** la última es **`v3.74`** (Ariel la publicó; captura de Ajustes › Actualizaciones). La siguiente sería `v3.75`, solo con el «ya funciona» de Ariel y el build verde (R12); comprobar con `git ls-remote` antes de proponerla.
- **Pendiente de comprobar:** `git log --oneline -6` debe mostrar «DOCS-2», «VISUAL-2» y «VISUAL-5» (Ariel los estaba subiendo) y `CHANGELOG.md` del repo debe decir v795. Ya comprobado: TV-ELEGIR-2 subido (`90bf7d1`) y sin textos viejos de «Proteger el servidor» (queda solo `NetGuard.kt:11`, corregido en DOCS-2).
- **VISUAL-2/3/4 🧪:** `VISUAL-2.patch` (`M3uActivity.kt`, `VideoPlayerActivity.kt`, `StartGuide.kt`). Chips de Canales y del reproductor a 48 dp, botones −N/+N y ↩ a 48 dp, guía con «n/3» y «Atrás». Probar: Canales (cabecera y barra «ahora»), reproductor de video, Ajustes › Acerca de › «Guía de inicio». Si algo se corta, pasar captura.
- **VISUAL-5 🧪:** `VISUAL-5.patch` (después de VISUAL-2; `M3uActivity.kt` y `activity_main.xml`). Chip del filtro activo a 48 dp y 13 sp; «Grabar a una hora…» con botones en acento; enlaces QR y Enviar de «Añadir lista M3U» a 48 dp. Probar: abrir una carpeta o artista (chip), Canales › mantener pulsado un canal › «Grabar a una hora…», Canales › ＋ Lista M3U.
- **DOCS-2 🧪:** `DOCS-2.patch` (solo un comentario de `NetGuard.kt`). Nada que probar en el teléfono; el build en verde basta.
- **TV-ELEGIR-2 🧪 (subido, `90bf7d1`):** `TV-ELEGIR-2.patch` (solo `TvElegir.kt`). En «¿A qué TV?» las TVs que contestan suben y las que no bajan (una sola vez, al terminar las comprobaciones; la última usada siempre arriba). Probar con una TV apagada.
- **ORG-3 🧪:** `ORG-3.patch` (solo `M3uActivity.kt`). El aviso «TV no encontrado» de Canales dice «Más › Elegir TV en la pantalla principal». Era el último texto con «⋮ › Elegir TV». Probar: con la TV apagada, mandar un canal desde Canales.
- **ORG-2 🧪:** `ORG-2.patch`. Avisos de TV dicen «Más › Elegir TV» (no «⋮») y la búsqueda de Ajustes espera 150 ms a la última letra. Probar: escribir en el buscador de Ajustes; un aviso de «TV no encontrado». Ya no quedan textos viejos de «⋮ › Elegir TV» (ORG-3).
- **ORG-1 🧪 (build en verde):** orden nuevo: «Más» = lo que haces ahora, «Ajustes» = lo que configuras una vez. Más sin Informe, Guía ni Deslizar filas, con «Re-escanear biblioteca»; Ajustes en 4 bloques (Uso, Contenido, TV y red, Sistema), Red con IP, puerto y protección, «Canales ocultos» en Biblioteca, «Deslizar filas» en Interfaz, «Guía de inicio» en Acerca de; fuera «Re-escanear ahora» y «Ecualizador» de Ajustes. Probar: Más (música y video), los 4 bloques, buscar «ecualizador», «deslizar» y «guía», instalación nueva. Mirar el icono de «Re-escanear biblioteca» y `grep -rn "Emisión al TV" app/src/main README.md`.
- **VISUAL-1 🧪:** `VISUAL-1.patch`. Probar: selector de TV, las 4 pestañas, «Ver u ocultar detalles», tema claro y oscuro.
- **PULIDO-TEXTOS-1a:** botones táctiles a 48 dp en `player_bar.xml` e `item_file.xml`. Subido a `main` (commit `6c196ce`, sin etiqueta). Probar: mini reproductor y listas (⋮, ＋, favorito, −10/+10, silencio, mezclar, anterior, detener, siguiente).
- **PULIDO-TEXTOS-1b:** textos pequeños de Canales (`M3uActivity.kt`: 9f y 10f a 11f) y filas de grupo (`item_group.xml`: 17sp a 16sp). Subido a `main` (commit `17c190b`, build en verde). Probar: Canales y filas de grupo; si algo se corta, volver a 10f.
- **PULIDO-TEXTOS-1c:** «⋮» de los videos en cuadrícula (`item_video_grid.xml`: 36 a 48 dp, relleno 14 dp). `PULIDO-TEXTOS-1c.patch`. Probar: cuadrícula de videos, tocar el ⋮ de varios.
- **PULIDO-PRO-1a:** `pulidopro1.patch`. `vlc_muted` claro `#475569` (contraste), botón mezclar 48 dp a 56 dp del borde (menos tapa el nombre) y, en Canales, 👁 y 📤 con ancho justo. Probar: subtítulos en tema claro, botón mezclar en Música, fila de acciones de Canales.
- **PULIDO-PRO-1b:** `pulidopro2.patch`. Editor de video con etiquetas a 13 sp, iconos 26 dp y «Voltear ↔/↕» en una línea; buscador de Unir/Convertir sin cortarse; `vlc_muted` oscuro `#A3AFBB`. Probar: Editor de video, Taller › Unir y Convertir, tema oscuro.

- **PULIDO-PRO-1c:** `pulidopro3.patch`. Botones de todos los diálogos: 48 dp, más aire y color de acento (un solo estilo en `styles.xml`). Probar: abrir varios diálogos en tema claro y oscuro; si algo se corta, pasar captura.
- **DEV-LOG-1:** `DEV-LOG-1.patch`. Ajustes › Avanzado › «Ver registro» abre la pantalla «Desarrollador · registro» en vivo (filtros, búsqueda, pausa, copiar, compartir, limpiar, datos de IP y TV). Probar: mandar un canal al TV y ver entrar las líneas; cada filtro; Pausar y seleccionar texto; Copiar y Compartir; Limpiar. Con el «ya funciona» pasarlo a `HISTORIAL`.
- **NETSCAN-1 (build en verde, #637):** `NETSCAN-1.patch`. Ajustes › Avanzado › «Barrido de red»: lista los equipos de la Wi-Fi (IP, tipo, nombre, puertos), «Usar como TV» en los DLNA, copiar/compartir lista y comparación con barridos anteriores. Probar con las dos TVs encendidas: deben salir «Centro» (.88) y la del .79; usar la del .79 y mandarle video y canal en vivo. Si sale «RED-1: rechazado» en el `/log`, falta `NetGuard.noteTv` (R15).
- **TV-BUSCAR-2 (visto en el `/log`: salen «Centro» y «Sala familiar»; falta el «ya funciona» de Ariel):** `TV-BUSCAR-2.patch`. Barrido directo SSDP a las 254 IP de la red (la TV del .79 solo contesta así, no al multicast). Probar con las dos TVs encendidas: deben salir las dos en Elegir TV; si sale la segunda, mandarle un video y un canal en vivo.
- **TV-BUSCAR-1:** `TV-BUSCAR-1.patch`. Elegir TV pregunta 3 veces, lee los nombres después y acepta TVs sin puerto en el LOCATION; el `/log` anota «TV BUSCAR». Probar con las dos TVs encendidas: deben salir las dos.
- **TV-DIAG-1 C-3 🧪:** `TV-DIAG-C3.patch` (solo `TvPrueba.kt`): la prueba para lo que ya suene antes del tono, espera a que la TV pida el archivo y marca «sin dato» (no ❌) si la TV no informa bien la posición. Probar: «Probar esta TV» con la .79 (Sala familiar) y con «Centro».
- **ERR-RED-1 🧪 (subido, commit `0e6d9ce`):** `CastvNet.localIpAddress` ya no usa el socket UDP en el hilo principal (en `CastvUtils.kt`). Probar: que ya no salga «ERR RED ip-del-telefono» en el `/log`.
- **PULIDO-PRO-1d:** `pulidopro4.patch`. Botón mezclar a 108 dp del borde para no tapar el ＋ de la fila. Probar: Videos con el botón visible, tocar ＋ y ⋮.
- `MainActivity.kt` 4362 (`textSize = 19f`) = letra de canción, a propósito; no tocar.

- **TV-MEMORIA-2 🧪:** `TV-MEMORIA-2.patch` (solo `TvController.kt`): la reconexión automática pregunta directo a las TVs guardadas si el multicast no halla nada (para TVs como la del .79). Probar: sin TV elegida, que «Sala familiar» se reconecte sola.
- **TV-MEMORIA-1 y DEV-HUB-1 🧪:** `TV-HUB-1.patch` (después de `TV-DIAG-C3.patch`). TVs guardadas (reaparecen solas en Elegir TV), inventario de equipos del barrido, «Centro de desarrollador» en Ajustes › Avanzado e informe completo. Probar: ver el changelog (cómo probar 1 a 4). **TV-MEMORIA-1b 🧪:** `TV-MEMORIA-1b.patch` (solo `Backup.kt`): `castv_tvmem` y `castv_tvficha` en los respaldos. Probar: exportar e importar un respaldo y ver que siguen las TVs guardadas.

## 2. PULIDO-TEXTOS-1: lo que queda (⬜)
- **1c · colores fijos:** unos 64 colores puestos en código Kotlin fuera de los temas. Solo con capturas y respetando R14 (la transparencia de paneles es el estilo de Ariel, no se toca).
- **Tamaños de texto:** quedan 12 tamaños (casi todos entre 11 y 16 sp). NO unificar 13, 14, 15 y 16 sin capturas (unos 120 sitios). Sin ver todavía: `MainActivity.kt` línea 4362 (`textSize = 19f`). Dejados a propósito: `ImageTools.kt` 100f (medida de `Paint`), `MainActivity.kt` 34f (burbuja del índice A–Z), `widget_castv_big.xml` 17sp y el `setTextSize(... v * k)` de `ThemeEditorActivity.kt`.
- **Botones pequeños:** ✅ revisados (2 dic): solo faltaba `item_video_grid.xml` (1c). Dejados: `eqBars` (decoración) y chip `tvFilter` 32 dp (solo si Ariel lo pide).
- **Diálogos y avisos:** unos 280 `AlertDialog.Builder` (no Material) y 174 `Toast` (solo 3 `Snackbar`). Cambiarlos solo si Ariel lo pide con capturas.
- **Idioma:** `strings.xml` tiene solo 7 textos; para un idioma elegible en Ajustes habrá que mover textos del código al XML.

## 2b. PULIDO-PRO-1: lo que falta (⬜)
- ~~Botones de diálogos~~ → hecho como **PULIDO-PRO-1c** (ver §1). Flecha del mini reproductor: `ic_expand` es un chevron normal; esperar a que Ariel diga cuál es.

## 3. Pulido que solo se hace con captura o con «Dale» expreso (⬜)
Hecho el 3 dic (🧪, ver §1): chips de Canales y del reproductor, chip `tvFilter`, «Grabar a una hora…», enlaces QR y guía de inicio (VISUAL-2 y VISUAL-5). Siguen pendientes: colores fijos y tamaños de letra (solo con capturas).
Dejado a propósito por R14 y R13: chips de la cabecera de Canales, ánimos y chips de grupo; botones de diálogo con emoji («Xtream», «Desde otro dispositivo (QR)», «Enviar esta lista…»); las 3 pantallas de bienvenida; chips de la barra del reproductor de video y sus mensajes en pantalla; avisos (toasts) con emoji.
- **PULIDO-DIALOGOS-1 (resto):** solo «Grabar a una hora…» (`M3uActivity.kt`) puede seguir con el color estándar de Android.

## 4. Otras ideas anotadas (⬜)
- **MULTI-TV-1 ⬜ (sin «Dale»):** transmitir a dos TVs a la vez. Cambio grande: `TvController` maneja una sola.
- **FUENTE-VIVO-1 ⏳ (en pausa; Ariel, 3 dic: «No quiero tocar algo que ya funciona»):** cambio automático de fuente con el canal YA sonando (relay de `MediaServer.kt`). Ya existen AUTO-FUENTE-1 (al abrir o enviar un canal que no responde) y FUENTE-ALT-1 (a mano). No tocar sin que Ariel lo pida.
- ~~TV-MEMORIA-3~~ (cubierto por TV-ELEGIR-1): que «Elegir TV» muestre también las TVs guardadas sin conexión como «sin ver desde…» (hoy solo se ven en el Centro de desarrollador). Requiere `MainActivity.kt` (`pickTv`, línea ~8043).
- **TV-DIAG-1 A, B, C-1 y C-2 🧪 (A y B ya aplicadas; C en `TV-DIAG-C.patch`; etiqueta `v3.71` borrada por Ariel (sin etiqueta, falta confirmar build verde); D otros protocolos sigue ⬜ sin «Dale»):** ficha y prueba de TV, recetas por TV y reintento al ser rechazado. Probar al final con las dos TVs (ver changelog). la app diagnostica y se ajusta sola a cada TV: ficha (UPnP + `GetProtocolInfo`), «Probar esta TV» con clips de prueba, autoajuste con memoria por perfil, informe compartible y, al final, otros protocolos (Roku, Samsung, LG) solo con TV real. Detalle en el changelog (RETOMAR AQUÍ).
- **Orientación horizontal:** ✅ video revisado (2 dic): todo se ve bien y hace scroll; solo se corrigió el botón mezclar (1d). Tableta sin ver.
- **Revisión del código (2 dic):** archivos enormes (`MainActivity.kt` 8.438 líneas, `M3uActivity.kt` 3.363, `VideoPlayerActivity.kt` 2.460, `SettingsActivity.kt` 2.358). Dividir poco a poco solo si Ariel lo pide. Los `InterruptedException` tragados en `MediaServer.kt` serían otro ítem. Los `catch` vacíos de `Xtream.kt`, `Backup.kt` y `Logos.kt` se dejan a propósito.

## 5. En pausa o descartado (no tocar)
- **Clave al azar en las URL de la TV:** sin hacer (RED-1 ya filtra por dirección). No tocar sin que Ariel lo pida.
- ⛔ Ver «Descartado» del changelog: Android Auto y Android TV, libvlc y ffmpeg, subtítulos con IA (cerrado), catch-up, Chromecast y AirPlay, DRM.

## 6. Reglas que no se olvidan
- **R14:** la transparencia de paneles y diálogos es a propósito. No subir opacidad ni poner fondos sólidos.
- **R15:** todo lo de TV pasa por `TvController` y listas; cualquier protocolo o TV nuevo debe registrar su IP con `NetGuard.noteTv` antes de mandar una URL.
- **R2b:** «quiero todo» = todo lo pendiente, sin pedir «Dale».
- **R4:** no hay compilador de Kotlin aquí; el build de GitHub es la prueba (si falla, pasar el log con `e: file:`).
- **R8:** cada entrega lleva `CHANGELOG_v<N>.md`, `HISTORIAL_v<N>.md` (mismo número) y la línea B+C.

## 7. Cómo retomar
Ariel pasa `CHANGELOG_v<N>.md`, `HISTORIAL_v<N>.md` y `PENDIENTES_v<N>.md` (mismo número). El repo es público: la IA puede leer el código desde GitHub.
