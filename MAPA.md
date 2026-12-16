# CASTV: MAPA del código (arquitectura) · creado el 24 nov 2026; medidas de la v1045 con `wc -l app/src/main/java/com/castv/app/*.kt` (68.417 líneas de Kotlin; las líneas de abajo son las de `medidas_actual.txt`, «—» = no está entre los 40 archivos más largos)

Lo lee la IA para no pedir archivos de más. Se actualiza cuando cambia la estructura (no en cada parche).

## Pantallas (Activity) y qué hace cada una
| Archivo | Líneas | Qué es |
|---|---|---|
| `MainActivity.kt` | 7.119 | Pantalla principal: pestañas Video/Audio/Cola/Más, mini reproductor, música del teléfono, TV (DLNA), notificación, ecualizador. Recibe las órdenes `ACT_*`. Los 4 atajos del icono (`registerShortcuts`). Desde MAIN-DIV (14 dic, en prueba) buena parte de sus pantallas vive en archivos hermanos (ver «MainActivity dividida») |
| `VideoPlayerActivity.kt` | 2.502 | Reproductor de video del teléfono (también canales en vivo): gestos, barra propia, PiP, subtítulos, Herramientas, ★ de canal, ⏮ ⏭ por `Zap` |
| `M3uActivity.kt` | 3.554 | Canales: listas M3U/Xtream, regiones, ánimos, favoritos, Continuar, ocultos, ⚠ salud, 🔎 Revisar, guía EPG, QR, barra del canal en el TV. **Se arma todo por código (sin layout XML)** |
| `SettingsActivity.kt` | 2.640 | Ajustes (lista de entradas `Entry(sección, título, subtítulo, acción)`, buscador, subpáginas) |
| `AboutActivity.kt` | 290 | Acerca de |
| `BrowserActivity.kt` | 2.209 | Navegador propio: pestañas, favoritos y «Mis sitios», ⋮ › «Enviar al TV» (detecta el video de la página y lo manda por `TvSend`; usa `NavHeaders`) |

## Servidor, TV y red
- `MediaServer.kt` (2.803 líneas; nanohttpd, puerto 8001, rango 8000–8010): `/relay`, `/live` (HLS→TS con buffer 16 MB y recuperación), `/log`, `/qr/<clave>`, `/send/<clave>`. `TsMux.join` une el video y el audio de un HLS con el audio en una lista aparte.
- `TvController.kt` (DLNA/UPnP: buscar TV, `setUriAndPlay`, pausa, volumen), `TvSend.kt` (arma el enlace `/relay` o `/live`), `CastvUtils.kt` (`CastvNet.localIpAddress`, textos), `PortDialog.kt`, `CastvService.kt` (aloja el servidor en segundo plano).
- `Qr.kt` (`QrAdd`, `QrSend`, `QrImage`: QR de un solo uso, 5 min, red local).

## Envíos al TV del 11 dic 2026 (todo 🧪, sin confirmar por Ariel)
| Archivo | Líneas | Qué es |
|---|---|---|
| `Fmp4ToTs.kt` | 524 | NAV-TV-3b: convierte los trozos de un HLS en fMP4 (`#EXT-X-MAP`) a MPEG-TS (H.264 con AAC); lo usa `MediaServer.kt` en `/live` |
| `Mp4Diag.kt` | 107 | NAV-TV-3c: lee el inicio y el final de un MP4 que va por `/relay` y anota su códec real en el `/log` |
| `NavHeaders.kt` | 67 | NAV-TV-2: recuerda el `Referer` y el `Origin` con que el navegador pidió un video y los repite (con `User-Agent` y cookies, solo al mismo sitio) en `MediaServer.kt` |
| `SendHistory.kt` | 90 | ENVIOS-TV-1: últimos envíos aceptados por la TV (10 enlaces y 5 archivos), en las preferencias `castv_sends`; `MainActivity.kt` lo muestra en Más › «Últimos envíos a la TV» |
| `CrashLog.kt` | 156 | CRASH-1: registro de cierres inesperados (últimos 5, claves tapadas); se encadena con `CamCrash.kt` (40 líneas, el de Cámaras) y se ve en `DevToolsActivity.kt` |
La cola de enlaces para la TV (COLA-TV-1) no tiene archivo propio: vive en `MainActivity.kt` (`linkQueue`, `advanceAfterEnd`). El atajo «Cámaras» (ATAJOS-2) añadió el icono `ic_sc_cam.xml`.

## MainActivity dividida (MAIN-DIV D1 a D7, 14 dic, 🧪: 9.835 → 7.119 líneas; la app hace lo mismo)
Kotlin no deja partir una clase en archivos: lo movido son **funciones de extensión** `internal fun MainActivity.nombre(...)` (o clases `internal` que reciben la actividad). Lo que ellas usan y era `private` pasó a `internal`. **Lección (R13):** al mover código así, hay que calificar las constantes heredadas (`MODE_PRIVATE`, `*_SERVICE`, `RESULT_*`) y las anotaciones con paréntesis (`@Suppress("DEPRECATION")`) cuentan como parte de la función que las sigue.
| Archivo | Líneas | Qué tiene |
|---|---|---|
| `MainRows.kt` | — | `GroupRow` (Álbumes, Carpetas, Listas, Taller) y `JoinRow` (lista de «Unir») |
| `WorkCleanAdapter.kt`, `JoinPickAdapter.kt` | — | Adaptadores del Taller (limpiar antiguos, elegir para unir) |
| `WorkshopUi.kt` | 592 | Taller, parte 1: `showWorkshop`, imágenes, limpiar, tarjetas |
| `WorkshopPick.kt` | 619 | Taller, parte 2: `workNew`, elegir, unir, convertir |
| `WorkshopFiles.kt` | — | Taller, parte 3: vista previa, reutilizar, compartir, renombrar |
| `TvDialogs.kt` | — | Panel de TV, «Elegir TV», fotos a la TV, espejo, `showNoTvDialog` |
| `MoreSheet.kt` | — | Hoja «Más» (`showMoreSheet`) |
| `FullPlayer.kt` | 560 | Reproductor grande (`showFullPlayer`, `bindBigArt`, `styleBigArt`, `trimBars`) |
| `PartyLinks.kt` | — | Menú de la fiesta, `playLink` y `handleShareIn` |
Se quedan en `MainActivity.kt`: `onCreate`, `onActivityResult`, el ciclo de vida, `FileAdapter`, `GroupAdapter` y la reproducción local.

## Biblioteca en la TV, fiesta y mando (12 a 13 dic, 🧪)
| Archivo | Líneas | Qué es |
|---|---|---|
| `DlnaServer.kt` | 867 | DLNA-1: el teléfono se anuncia por SSDP (UDP 1900) y sirve `ContentDirectory`/`ConnectionManager` en `/dlna/*` (el control, en `MediaServer`); árbol Videos y Música, miniaturas y carátulas en `/dlna/art/`. Solo para las TVs de `NetGuard.isKnownTv`; se apaga a las 4 h |
| `Party.kt`, `Lrc.kt` | — | FIESTA-27a: cola de invitados (`/mando/fiesta`) y lector de letras `.lrc` |
| `PartyScreen.kt` | 744 | FIESTA-27b: dibuja la letra, el título, la carátula y el QR, lo codifica en H.264 y mezcla el audio en un flujo TS en vivo (reusa `MirrorTs`, `MirrorHub`, `MirrorFile`) |
| `MandoWeb.kt` | — | MANDO-WEB-1: mando en el navegador de otro celular (QR, clave de un solo uso de 10 min, ruta `/mando`) |
| `Automations.kt`, `BatteryGuard.kt`, `AvSync.kt` | — | Automatizaciones (AUTOMAT-28), guardián de batería y calor (GUARDIAN-26b) y desfase del audio por canal (DESFASE-26a) |

## Compatibilidad con internet (12 a 14 dic, 🧪; DASH-2b ✅)
| Archivo | Líneas | Qué es |
|---|---|---|
| `LinkRescue.kt` | — | COMPAT-1/MKV-1: si la TV rechaza o se queda parada, prueba directo y ofrece convertir; `.mkv`/`.webm` a MP4 |
| `TvConvert.kt` | — | Convertir y enviar (H.264 + AAC) y «Quemar y enviar» los subtítulos |
| `SubBurn.kt`, `TvSubs.kt` | — | TV-SUBS: subtítulo anunciado a la TV (`/sub/<n>.srt`) y subtítulo quemado |
| `DashHls.kt`, `DashDiag.kt` | — | DASH-2: diagnóstico y paso de `.mpd` sin DRM a `/live` |
| `WebExtractor.kt` | — | EXTRACTOR-1: guion propio del Navegador que anota los videos de `<video>`, JW Player y Video.js (usa `androidx.webkit`) |
| `Semaforo.kt`, `SemaforoAviso.kt` | — | SEMAFORO-1: avisa antes de enviar un MP4 que la TV quizá no lea |
| `NetMeter.kt` | — | MEDIDOR-RED-1: retraso, pérdida y enlace Wi-Fi hacia la TV; lo usa «Calidad en TV › Automática» |
| `ArtBlur.kt` | — | ARTE-DESENF-1: carátula con fondo desenfocado |
| `Updater.kt` | 460 | Actualizaciones; ACTUALIZACIONES-1 suma el canal «Último parche» (builds `build-N` de `main`) |

## TV universal (15 dic, 🧪; TV-UNIVERSAL-1 a 5)
- `TvLista.kt`: lista única de TV (SSDP + mDNS + sonda de puertos), `Via` (DLNA, Roku, Cast, LG, Samsung, AirPlay, Web), capacidades por TV, «Probar esta TV» y el aviso de las TV sin envío. Fire TV (`_amzn-wplay._tcp`) sale como `Via.WEB`; AirPlay se nombra y se explica, sin envío a propósito.
- `TvEncender.kt` (ENCENDER-TV-1): `antesDeEnviar` (lo llama `TvController.setUriAndPlay`) enciende la TV elegida si no contesta: Roku por ECP (`PowerOn` si está en `Ready` o `DisplayOff`) y DLNA, LG y Samsung por Wake-on-LAN (`WakeOnLan.send`); espera hasta 40 s y se cancela con el botón del aviso (`LinkJobReceiver`) o con Detener. MAC y interruptor por TV en `castv_tvwake` (fuera del respaldo); `aprender` lee la MAC al elegir la TV (ECP del Roku o tabla ARP). Chromecast despierta la TV por CEC; navegador, Fire TV y AirPlay no tienen encendido. «Encender al enviar…» está en el menú de mantener pulsada una TV de `TvElegir`.
- `TvElegir.kt` (selector, fila «Otra TV con navegador»), `TvController.kt` (reparte por camino: `esRoku`, `esCast`, `esWeb`), `TvMemoria.kt` (solo TV DLNA).
- `CastTv.kt`, `CastOptionsProvider.kt`, `CastArt.kt`: Chromecast y Google TV con el SDK de Google Cast (subtítulos WebVTT, carátula, vivo por HLS).
- `TvWebSocket.kt` (cliente WebSocket propio, solo direcciones privadas), `TvMarcas.kt` (emparejamiento LG y Samsung; claves en `castv_tvtoken`, fuera del respaldo; abre el navegador de la TV).
- `WebPlayer.kt` + rutas `/tv` de `MediaServer.kt`: reproductor web universal que la TV abre en su navegador; `Semaforo.kt` juzga también sus formatos.
- Pruebas por protocolo: ver «TV universal» en `README.md`. Regla R15: todo envío pasa por `TvController` y una URL nueva registra antes la IP de la TV con `NetGuard.noteTv`.

## Traspaso entre TVs (15 dic, 🧪; TRASPASO-TV-1)
- `TvTraspaso.kt`: `pasar` (guarda la TV vieja y el punto, elige la nueva, manda lo mismo con el minuto y solo si la nueva acepta pausa la vieja; si rechaza, `TvController.restaurar`), `Que` y `Plan` (lo que `TvElegir` pide a la pantalla principal) y tres funciones de `MainActivity` (`traspasoPlan`, `traspasoQue`, `traspasoEnviar`).
- `TvController.kt`: `guardar`, `restaurar`, `pausarEn` (directo a la IP de la vieja, sin `select`) e `inicioSeg` (minuto de arranque del próximo envío al receptor del Roku). `TvElegir.mostrarConTraspaso` ofrece «Pasar aquí lo que estoy viendo» (solo desde Más › Elegir TV).
- `playLink(..., desdeSeg, traspaso, alAceptar)` y `startPlayback(..., alAceptar)`: con `traspaso` no se vacía `linkQueue` ni se corta la TV vieja. El Roku recibe `&start=<seg>` y el receptor 1.1 (`CastvScene.brs`) lo aplica como `PlayStart`.

## Roku: receptor propio (14 dic, 🧪; ROKU-RECEPTOR-1 a 5b)
- `roku-receptor/` (canal BrightScript/SceneGraph, id `dev`, nodos Audio y Video; `tools/prueba.py` lo prueba sin la app). Solo acepta URLs de la red local.
- `RokuReceptor.kt` (¿instalado?, instalación guiada, «Guardar zip» en `Descargas/CASTV`), `RokuEcp.kt` (ECP: `/launch/dev`, `/input`, mando, `abrirBiblioteca` = Roku Media Player `2213`), `NetScanActivity.kt` (ficha del Roku en «Barrer la red»).
- `TvController.kt`: `rokuEnviarReceptor` manda música, video, foto, enlaces y en vivo al receptor (IP con `NetGuard.noteTv`, R15); sin receptor cae a la biblioteca DLNA. `Semaforo.kt`, `SemaforoAviso.kt`, `Mp4Diag.kt`: aviso de más de 60 fps.
- `MediaServer.kt`: `/relay/<enlace>.m3u8` (canal en vivo como lista HLS; clave, fragmentos y subtítulos por extensión) y `/mirror/pantalla.m3u8` + `/mirror/seg/<n>.ts`.
- `MirrorHls.kt` (NUEVO en el paso 5; corta el espejo en segmentos, pide un fotograma clave cada ~1 s y registra «ESPEJO-HLS» en el `/log`) junto con `MirrorService.kt`. El camino TS de la Hisense/JVC no cambia.
- Pruebas: `RokuReceptorEnvioTest.kt`, `MirrorHlsTest.kt`.

## Mis equipos, espejo y cámaras (dic)
`DevicesActivity.kt` (1.056; Mis equipos: FTP, SMB, Wake-on-LAN), `TransferService.kt` (bajadas y subidas en segundo plano), `RecUpload.kt` (guardar grabaciones en un equipo, REC-PC-1), `MirrorService.kt` (477), `MirrorTs.kt`, `MirrorFile.kt`, `ScreenMirror.kt`, `MirrorTile.kt` (Duplicar pantalla), `CamerasActivity.kt` (538), `CameraViewActivity.kt` (466), `CamRelay.kt` (CAMARAS-TV-1), `CamCrash.kt`. Otros grandes: `Podcasts.kt` (686), `Radio.kt`, `ImageEdit.kt` (1.857), `VideoEdit.kt` (1.252), `ImageTools.kt` (859), `VideoExtras.kt` (797), `VideoSplit.kt` (726), `AudioConvert.kt` (874), `CutAudio.kt` (533), `Themes.kt` (1.006), `ThemeEditorActivity.kt` (946), `PlayerCore.kt` (715), `TvController.kt` (673), `Store.kt` (1.433).

## TVs y diagnóstico (2 dic 2026)
- `TvElegir.kt` (selector «¿A qué TV?»), `TvMemoria.kt` (TVs guardadas, inventario, `DevReport`), `TvFicha.kt`, `TvPrueba.kt`, `TvReceta.kt`, `TvProfile.kt`.
- `NetGuard.kt` (quién puede pedirle cosas al servidor), `NetScan.kt` (barrido de la red).
- Desarrollo: `DevLogActivity.kt`, `NetScanActivity.kt`, `DevToolsActivity.kt`, `DevTabs.kt` (pestañas), `DevUi.kt`.

## Datos
- `Store.kt`: todo lo guardado (preferencias `castv`, `castv_lib`, `castv_subs`, `castv_stats`, `castv_xt`, `castv_bad`). Métodos `@Synchronized`; si un dato no se puede leer se guarda copia en `castv_bad`. Aparte de `Store`: `SendHistory.kt` usa `castv_sends` (fuera del respaldo, los enlaces pueden llevar clave) y `CrashLog.kt` sus propias preferencias.
- `Backup.kt` (+ parciales), `AutoBackup.kt` (copia diaria, últimas 3), `ShareProvider.kt`.
- `M3uParser.kt` (`M3uChannel`, `parse`, `url-tvg`), `Catalog.kt` (≈45 listas iptv-org), `Regions.kt`, `Logos.kt` (`bgFor` mide el brillo), `Xtream.kt`, `Epg.kt` (guía XMLTV, copia 12 h), `MediaScanner.kt` (`MediaItem`), `Thumbs.kt`, `Chapters.kt`.
- `PlayerCore.kt`: `MediaPlayer` del teléfono, su estado y «modo sin pantalla» (SERVICIO-1). `Zap.kt`: lista de canales para ⏮ ⏭ y **canal que está en el TV** (`nowTitle`, `nowUrl`).
- `Updater.kt` (actualiza desde Releases de GitHub), `DebugLog.kt` (`/log`, `redact()`), `ParentalPin.kt`.
- IA (cerrada): `WhisperLib.kt`, `WhisperModel.kt`, `SubtitleGen.kt`, `AudioExtractor.kt`; C++ en `app/src/main/cpp/`.

## Cómo se hablan las pantallas (broadcasts internos, `setPackage(packageName)`)
Definidos en `MainActivity` (companion) y registrados en su `notifReceiver`:
`ACT_PREV`, `ACT_TOGGLE`, `ACT_NEXT` (⏮ ⏯ ⏭; con canal en el TV cambian de canal vía `Zap`), `ACT_STOP_LOCAL` (detener lo del teléfono al mandar algo al TV), `ACT_FAV` (★ del canal que está en el TV), `ACT_CHANNEL_ON_TV` (extras `title`, `live`, `url`: un canal acaba de empezar en el TV; lo reciben `MainActivity` y `M3uActivity`).
Toda `ACT_*` nueva debe ir también en el `IntentFilter` de `MainActivity` (regla R1).
Extras de `Intent`: `M3uActivity` acepta `"q"` (texto a buscar al abrir).

## Layouts (`app/src/main/res/layout/`)
`activity_main.xml` (barra superior, buscador, atajo «Buscar en Canales», pestañas, lista, mensaje vacío + botón, 🔀, `player_bar`, navegación), `player_bar.xml` (mini reproductor y panel expandido), `item_file.xml`, `item_queue.xml`, `footer_credits.xml`. Canales, Ajustes y el reproductor de video no usan XML.
Estilos: `values/dimens.xml`, `styles.xml` (`TextAppearance.Castv.*`, tema Material oscuro, acento `?attr/castvAccent` con 4 overlays).

## Pruebas (GitHub Actions, antes de compilar; una prueba rota detiene el build)
`DebugLogRedactTest`, `M3uParserTest`, `BackupTest`, `QrAddTest`, `QrSendTest`, `EpgPickTest` y las que se fueron sumando según el changelog (`XtreamPortableTest`, `BackupRestoreTest`, `NetGuardTest`, `TvControllerTest`, `TsMuxCrcTest`, `EquipoShareTest`, `RutasRemotasTest`, `SmbClientTest`, `WakeOnLanTest`). En prueba: `Fmp4ToTsTest` y `NavHeadersTest` (TESTS-3) y `CrashLogTest` (CRASH-1). La lista exacta está en `app/src/test/java/com/castv/app/`.

## Build
`app/build.gradle` (Material 1.11, appcompat 1.6.1, core-ktx 1.12, nanohttpd 2.3.1, zxing 3.5.3), `.github/workflows/build.yml` (pruebas antes de compilar; etiqueta `v*` → Release firmado; cada subida a `main` → Release `build-N` marcado Pre-release; `versionCode` = n.º de ejecución). Dependencias añadidas: `androidx.webkit:1.9.0`, `jcifs-ng` (SMB), libvlc (cámaras) y Media3 (`transformer`, `effect`, `common`).
