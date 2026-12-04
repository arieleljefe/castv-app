# CASTV: PENDIENTES (puntos a cambiar en la app) · 4 dic 2026 · v851

Archivo hermano del `CHANGELOG.md`. Lleva versión como los otros dos (`PENDIENTES_v<N>.md` en Download, `PENDIENTES.md` en el repo). La IA lo lee al retomar, junto con el changelog, y sabe qué falta. Nada de esto se hace sin el «Dale» de Ariel (salvo «quiero todo», R2b). Antes de proponer algo, buscarlo en `HISTORIAL` y en el código (R13).

Estados: 🧪 entregado, sin probar · ⬜ por hacer · ⏳ en pausa · ⛔ descartado.

## 1. Por probar (🧪)
- **CAMARAS-PULIDO-1 🧪 (`CAMARAS-PULIDO-1.patch`, después de UI-VACIOS-1; `CamerasActivity.kt` y `CameraViewActivity.kt`):** tarjetas de Cámaras con icono, marca y calidad y estado en la red («Responde» / «No responde»); directo con rueda al conectar, etiqueta «En vivo» y botones en píldora. **Probar:** cámara encendida y otra apagada, Ver, girar, Reintentar, Calidad. Se prueba con Cámaras al final.
- **NAV-7 🧪 (`NAV-7.patch`, solo `BrowserActivity.kt`):** el ⋮ del Navegador es una hoja inferior con iconos y 4 grupos. **Probar:** abrir ⋮, tocar una opción de cada grupo, en pestaña privada no sale «Historial».
- **UI-VACIOS-1 🧪 (`UI-VACIOS-1.patch`, `DevicesActivity.kt` y `CamerasActivity.kt`):** pantallas vacías de Mis equipos y Cámaras con icono, título y pasos. **Probar:** abrirlas sin equipos ni cámaras, añadir uno y volver.
- **UI-MAS-2 🧪 (`UI-MAS-2.patch`, después de UI-TALLER-1; solo `MainActivity.kt`):** marca «NUEVO» en las 6 opciones recientes de Más las 3 primeras aperturas. **Probar:** abrir Más 4 veces.
- **UI-MAS-1 🧪 (`UI-MAS-1.patch`, solo `MainActivity.kt`):** hoja «Más» con buscador, grupos nuevos en este orden («Internet y equipos», «Ver», «Reproducir y TV», «Reproductor», «Organizar») y grupos plegables (se recuerda). **Probar:** orden, plegar/abrir y cerrar y abrir Más, buscar «cám», «tv», «favor», tocar una opción de cada grupo. Límites: «Organizar» sale plegado la primera vez; el buscador se desplaza con la hoja.
- **UI-TALLER-1 🧪 (`UI-TALLER-1.patch`, después de UI-MAS-1; solo `MainActivity.kt`):** Taller › «＋ Nuevo proyecto» con buscador y 4 apartados (Cortar y unir, Video y grabaciones, Audio y convertir, Fotos). **Probar:** buscar «mp3», «foto», «zzz»; tocar una herramienta de cada apartado.
- **ETIQUETAS-1 🧪 (`ETIQUETAS-1.patch`, `Thumbs.kt` y `MainActivity.kt`; versión reducida):** carátula propia por pista dentro de CASTV (⋮ › «Editar título, artista y álbum…» › «Elegir carátula…», «Cambiar», «Quitar»; «Restaurar original» también la quita). El archivo no se toca. **Probar:** elegir imagen (fila y «Reproduciendo»), cambiar, quitar, restaurar, reiniciar la app. Límites: no va en el respaldo; no se escribe dentro del MP3.
- **AUDIOLIBRO-1 🧪 (`AUDIOLIBRO-1.patch`, `Store.kt` y `MainActivity.kt`):** un audio de 20 min o más recuerda su velocidad (aviso «Velocidad guardada para este audio»); la velocidad y el «Continuar desde» ya existían. **Probar:** 1.5× en un audio largo, salir y volver; pasar a una canción corta (1×); elegir 1× (se borra); incógnito (no guarda). Límite: modo sin pantalla no la lee.
- **NAV-6 🧪 (`NAV-6.patch`, después de NAV-5; `BrowserActivity.kt` y `MainActivity.kt`):** ⋮ › «Enviar al TV»: manda a la TV el video de la página (los .mp4 y .m3u8 que carga y los `<video>` con dirección directa) por el mismo camino que los enlaces de la pantalla principal; al volver, la pantalla principal muestra título, ⏸/▶ y duración (de una pestaña privada no se anota nada en el historial de enlaces). **Probar:** enlace .mp4 directo, página con `<video>`, un .m3u8, YouTube (debe avisar que no se puede), pestaña privada, música sonando en el teléfono y TV apagada. Límites: sin DRM ni `blob:`; sitios que exigen Referer pueden fallar. **Con esto el tema NAVEGADOR queda entregado entero (R18); todo 🧪 hasta las pruebas de Ariel.**
- **NAV-5 🧪 (`NAV-5.patch`, después de NAV-4; `BrowserActivity.kt`, `NavStore.kt`, `AndroidManifest.xml`):** una página que pide cámara, micrófono o ubicación abre «Permiso del sitio» (esta vez / siempre solo en https y fuera de privadas / no); ⋮ › «Permisos del sitio» para ver y quitar. Ventanas emergentes: con toque tuyo van a pestaña nueva; sin toque se bloquean con la pastilla «Ventana emergente bloqueada · Abrir». Permisos nuevos en el manifest (cámara, micrófono, ubicación). **Probar:** página de prueba de cámara y micrófono (esta vez, siempre y recargar, no, privada), ubicación, `target=_blank` y un sitio con emergentes sin toque. Sigue: NAV-6.
- **NAV-4 🧪 (`NAV-4.patch`, después de NAV-3b; solo `BrowserActivity.kt`):** ⋮ › «Buscar en la página» (contador, anterior/siguiente, ✕), ⋮ › «Sitio de escritorio: sí/no» (solo la pestaña de ahora; no se recuerda) y ⋮ › «Tamaño del texto» (50 a 200 %, para todas las pestañas, se recuerda). **Probar:** buscar y recorrer resultados, atrás cierra la barra, cambiar de pestaña con la búsqueda abierta, Wikipedia en escritorio y en móvil, texto al 150 % y al 75 % y volver a entrar. Siguen: NAV-5 y NAV-6.
- **NAV-3b 🧪 (`NAV-3b.patch`, después de NAV-3; build rojo de NAV-2 y NAV-3 por `/*` en un comentario de `NavDownloads.kt`):** solo cambia ese comentario. Falta ver el build en verde.
- **NAV-3 🧪 (`NAV-3.patch`, después de NAV-2):** ⋮ › «Descargas»: descargas con avance, velocidad, Pausar, Reanudar (con `Range`), Cancelar y Reintentar; piden confirmación antes de bajar; mantener pulsada una imagen › «Descargar imagen». Se guardan en Descargas/CASTV (Android 10+). Servicio `NavDownloadService` con avisos. `NavDownloads.kt`, `NavDownloadService.kt`, `BrowserActivity.kt`, `AndroidManifest.xml`. Límites: lista en memoria; sin `blob:`/`data:`. **Probar:** pausar a medias y reanudar, salir del navegador, pantalla apagada, cancelar, modo avión (Reintentar), abrir y compartir lo bajado.
- **NAV-2 🧪 (`NAV-2.patch`, primero):** ⋮ › «Favoritos» (con buscador), «Agregar a favoritos» y «Historial» (solo pestañas normales; «Borrar todo»); las pestañas normales se recuerdan al salir y vuelven (las privadas jamás). Los favoritos viajan en el respaldo; el historial y las pestañas no. `NavStore.kt` nuevo, `BrowserActivity.kt`, `Backup.kt`. **Probar:** favoritos, historial sin privadas, cerrar y reabrir el navegador, exportar e importar respaldo.
- **NAV-1 🧪 (build en VERDE, 3 dic; falta su «ya funciona») (`NAV-1.patch`, 3 dic 23:00):** Más › Internet › «Navegador» y «Navegación privada»: WebView propio con barra de dirección y búsqueda, atrás/adelante/recargar, progreso, pestañas normales y privadas, enlaces con mantener pulsado, subir archivos y pantalla completa de video. `BrowserActivity.kt` nuevo, `MainActivity.kt`, `AndroidManifest.xml`, iconos `ic_web_*`. Límite: cookies compartidas entre pestañas normales y privadas. **Siguen (R18):** NAV-2 a NAV-6 entregados (arriba); no queda nada del navegador por entregar.
- **Orden (Ariel, 3 dic 22:42):** el build de CAMARAS-6 salió en verde; Cámaras y FTP se prueban **al final, de golpe**; mientras tanto se avanza con NAV.
- **PARA MAÑANA (anotado 3 dic, 22:35):** (1) ver si el build de CAMARAS-6 quedó en verde; (2) probar Cámaras y luego FTP; (3) `v3.79` sin publicar; (4) corregir lo que falle y seguir con NAV-1.
- **CAMARAS-6 🧪 (`CAMARAS-6.patch`):** Más › Cámaras: el directo usa libvlc (solo ahí). Probar la Yoosee en alta y ligera, clave mala, girar, subtítulos IA y convertir a MP3, y el peso del APK. FTP (1 a 6, WOL, SMB) sigue sin probar.
- **LIVE-VELOCIDAD-1 🧪 (`LIVE-VELOCIDAD-1.patch`, solo `MediaServer.kt`; ya sale en el `/log`, 3 dic 21:34):** el `/log` muestra «LIVE velocidad fragmento N: … KB/s» y «LENTO» cuando la fuente baja por debajo de lo que declara. Solo registro. Sirve para decidir FUENTE-VIVO-1.
- **TEMA EN CURSO: FTP / «Mis equipos» (R18).** Todas las partes entregadas; falta probar (FTP-1 a 6, WOL-1, SMB) y corregir lo que falle antes de pasar a Cámaras con libvlc y NAV-1.
- **FTP-6 🧪 (`FTP-6.patch`):** Mis equipos › tocar un video o audio › «Ver en la TV», sin copiarlo. Probar adelantar, pausa larga, mp3, FTP y SMB.
- **FTP-5 🧪 (build en verde 3 dic; falta su «ya funciona») (`FTP-5.patch`, después de FTP-4):** Mis equipos: bajadas y subidas en segundo plano con aviso (barra, «Cancelar»), siguen con la pantalla apagada o fuera de la app; aviso final con «Abrir ubicación». `TransferService.kt` nuevo, `DevicesActivity.kt`, `AndroidManifest.xml`.
- **FTP-4 🧪 (`FTP-4.patch`, después de SMB-3):** Mis equipos: mantener pulsado para elegir varios (carpetas completas), «Descargar N elegidos», subir varios archivos, avance «3 de 12 · …».
- **Orden (Ariel, 3 dic):** terminar primero lo de aquí (FTP-3 → WOL-1 → SMB-1 → Cámaras con libvlc) y solo después la cola de §1b. Ritual flexible, pero siguen R1, R4 y R9.
- **Para retomar (3 dic, 17:29):** probar DEV-PRO-3, DOCTOR-TV-1 y FTP-1 a 3; luego ver en la TV lo de la PC, transferencias de varios archivos, SMB/Wake-on-LAN y, de último, Cámaras con libvlc.
- **WOL-1 🧪 (`WOL-1.patch`):** Más › Mis equipos: mantener pulsada la tarjeta › «Encender (Wake-on-LAN)» (MAC opcional al editar). Sigue: SMB-1.
- **SMB-3 🧪 (`SMB-3.patch`, después de SMB-2):** quita un BouncyCastle repetido (el release fallaba por clases duplicadas). Mismo texto de prueba que SMB-1.
- **SMB-2 ✔ compila (`SMB-2.patch`, después de SMB-1):** arregla el único error del build rojo (`withGuestCredentials`). Mismo texto de prueba que SMB-1.
- **SMB-1 ❌→🧪 (`SMB-1.patch`, después de WOL-1; no compilaba, lo arregla SMB-2):** Mis equipos › casilla «Carpeta compartida de Windows (SMB)»; explorar, bajar y subir. Librería nueva `jcifs-ng` (+3 a +5 MB estimados). Si el build falla, revertir solo este commit. Sigue: Cámaras con libvlc.
- **FTP-3 🧪 (`FTP-3.patch`):** Más › Mis dispositivos › «Mis equipos». Sigue: ver en la TV lo de la PC.
- **FTP-2 🧪 (`FTP-2.patch`):** servidor en segundo plano, control total y todos los archivos. Sigue FTP-3: «Mis dispositivos» en tarjetas.
- **FTP-1 🧪 (`FTP-1.patch`):** Más › Mis dispositivos › «Compartir con PC».
- **DOCTOR-TV-1 🧪 (`DOCTOR-TV-1.patch`):** «¿No aparece tu TV?» en «¿A qué TV?», en el aviso de «No se encontró ninguna TV» y en Desarrollo › Red y TVs.
- **Plan aprobado (3 dic), en orden:** FTP-1 (teléfono como servidor), FTP-2 («Mis dispositivos» en tarjetas, celulares y PC), SMB y Wake-on-LAN si convienen y, de último, Cámaras con libvlc (permitido solo ahí).
- **DEV-PRO-3 🧪 (`DEV-PRO-3.patch`):** Desarrollo › Red y TVs: filtros Todos/TVs/Cámaras/Otros, puertos con nombre, punto de estado y orden por actividad. `NetScanActivity.kt`.
- **VERSION-6 🧪 (parche `VERSION-6.patch`, `build.yml`):** Acerca de ya no muestra «(build N)»: solo `3.78`. Luego, etiqueta `v3.79` (R12) con el build de `main` en verde.
- **ACERCA-3 🧪 (parche `ACERCA-3.patch`):** Ajustes › Acerca de abre directo la pantalla de Acerca de (logo, versión, redes…), sin otra lista dentro; la Guía de inicio es una fila de esa pantalla. `SettingsActivity.kt`, `AboutActivity.kt`. (ACERCA-2 ⛔ descartado por Ariel.)
- **DEV-ICONOS-2 🧪:** Desarrollo › Registro: el botón dice «Pausar»/«Seguir» sin emoji y se resalta en pausa.
- **LISTAS-INT-1 🧪:** Más › Biblioteca › «Recién añadidas» (últimos 30 días) y «Nunca reproducidas»: lista con artista/duración/fecha, tocar reproduce, «Reproducir todo» reproduce desde la primera. Funciona en música y en video.
- **PARTES-2 🧪:** dividir un video; el aviso de partes muestra «Parte N» y «peso · duración» alineados, el total, y tocar una parte la abre (ya no hay «Abrir 1.ª»; sí «Cerrar», «Carpeta» y «Compartir»).
- **AVISO-FIJO-1 🧪:** los avisos de estado («Buscando TV…», «Enviando al TV…», errores) salen como pastilla encima del mini reproductor; la pantalla ya no se mueve.
- **DEV-ICONOS-1 🧪:** Ajustes › Avanzado › Desarrollo: pestañas de abajo y botones de Servidor y Herramientas con iconos vectoriales en el color del tema (sin emojis).
- **CARPETA-3 🧪:** con una sola carpeta, Más › Carpetas no abre el recuadro y avisa «Todo está en una sola carpeta».
- **Etiqueta:** `v3.77` instalada; la siguiente sería `v3.78` (comprobar con `git ls-remote`, R12).
- ~~Avanzado → Desarrollo directo~~ ya abría el registro. Emoji de toasts en Registro/Barrido: se dejan a propósito.
- **ONDA-1 🧪 (parche `CORTAR-3.patch`; el ID CORTAR-3 ya existía):** Taller › Cortar audio: onda del audio sobre las barras (también al cortar video) y casilla «Subir el volumen al máximo (sin distorsionar)» (mide el pico del tramo y sube hasta −1 dB, tope +18 dB; solo audio). `CutAudio.kt` y `CutWave.kt` nuevo.
- **ONDA-2 🧪 (parche `CORTAR-4.patch`):** en el cortador, tocar o arrastrar la onda mueve el Inicio o el Fin (de a 1 s, con rayas en la onda). Va después de ONDA-1. `CutAudio.kt`, `CutWave.kt`.
- **ONDA-3 🧪:** cortador: botón «▶ Oír el final» (últimos 3 s del tramo, para comprobar el corte y el fundido de salida). Renombra las etiquetas del código. `CutAudio.kt`.
- **ONDA-4 🧪:** cortador: recuerda los fundidos y «Subir el volumen al máximo» de la última vez (`castv_cut`); el destino no se recuerda. `CutAudio.kt`.
- **Etiqueta:** Ariel (3 dic): no etiquetar hasta terminar los parches visuales y de lógica; luego subir y probar todo de golpe (mayor publicada: `v3.78`).
- **CAMARAS-1 a 5 🧪:** fuera de pausa (Ariel, 3 dic: «Sigamos con los parches»); el directo se rehízo en CAMARAS-6.
- **⬜ Siguiente:** el tema NAVEGADOR (NAV-1 a 6) está entregado entero; Ariel prueba CAMARAS-6, FTP y NAV al final, de golpe. Mientras tanto, la cola de §1b (LIVE-ATASCO-1 ⏳, LOG-RUIDO-1, RESPALDO-VER-1) o lo de §2 a §4 (con «Dale» o con capturas).

## 1b. EN COLA (⬜, después de lo anterior, en este orden)
- **LIVE-ATASCO-1 ⏳ (Ariel, 3 dic: «lo dejamos para más tarde, creo que es el Internet de mi pana»; falta el test de velocidad del teléfono; sin «Dale»; hipótesis):** en canales con audio aparte, no reabrir el canal por «sin datos 12 s» mientras el fragmento se esté bajando (contar los bytes de red, no solo los que llegan al hub). Antes de tocar, comprobar con el test de velocidad del teléfono y con otro `/log` si reabrir ayuda o estorba (tras reabrir, algunos fragmentos llegaron en 4–7 s). Toca el vigilante del hub y `joinAudio` en `MediaServer.kt` (R17).
- **LOG-RUIDO-1 🧪 (`LOG-RUIDO-1.patch`, solo `TvMemoria.kt`):** «TV MEMORIA: contestaron sin barrido» se anota solo cuando cambia quién contesta (antes, cada ~11 s). **Probar:** «Elegir TV» abierto 2 min con una TV recordada fuera del barrido (una sola línea en el `/log`); apagar y encender la TV (línea nueva).
- **RESPALDO-VER-1 🧪 (`RESPALDO-VER-1.patch`, solo `AutoBackup.kt`, después de LOG-RUIDO-1):** una copia diaria pequeña se descarta una vez (con las 3 claves más pesadas en el `/log`); si al día siguiente pesa parecido (±10 %), se guarda. **Probar:** `/log` «RESPALDO-AUTO» al abrir la app dos días seguidos.
- **NAV-1 a 6:** ✅ entregados todos (ver §1); solo falta probarlos.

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
- **ORDEN DE TRABAJO (Ariel, 4 dic):** pesados al final; ahora interfaz (UI-MAS-1 y UI-TALLER-1 🧪; siguen pantallas nuevas y PULIDO-TEXTOS-1 con capturas) › TV-DIAG-1 D, ESPEJO-1 › **IDIOMA-1 ⏳ al FINAL del proyecto, cuando no quede nada pendiente (Ariel, 4 dic)**. Para IDIOMA-1: `CastvActivity` no está en `CastvActivity.kt` (buscar con `grep -rn "class CastvActivity" app/src/main`); idea `Tr.t("texto")` en vez de mover ~2.200 textos a `strings.xml`.
- **Pulido de Cámaras:** tarjetas y directo entregados como CAMARAS-PULIDO-1 🧪 (§1). Queda ⬜ solo lo que Ariel vea con capturas del APK nuevo; el aviso «La app se cerró sola» del video era del directo viejo (ExoPlayer): confirmar con el APK nuevo.
- **FUENTE-VIVO-1 ⏳ (en pausa; Ariel, 3 dic: «No quiero tocar algo que ya funciona»):** cambio automático de fuente con el canal YA sonando (relay de `MediaServer.kt`). Ya existen AUTO-FUENTE-1 (al abrir o enviar un canal que no responde) y FUENTE-ALT-1 (a mano). No tocar sin que Ariel lo pida. **Evidencia (log 3 dic, 21:10 a 21:11):** una fuente alternativa del mismo canal llegó a ~10 KB/s para un flujo de 4,35 Mbps y luego dio `HTTP 400` en los fragmentos; la app se recuperó saltando fragmentos, pero sin cambiar de fuente.
- ~~TV-MEMORIA-3~~ (cubierto por TV-ELEGIR-1): que «Elegir TV» muestre también las TVs guardadas sin conexión como «sin ver desde…» (hoy solo se ven en el Centro de desarrollador). Requiere `MainActivity.kt` (`pickTv`, línea ~8043).
- **TV-DIAG-1 D ⬜ (sin «Dale»):** otros protocolos (Roku, Samsung, LG) solo con una TV real delante; cada uno es su propio parche y debe registrar su IP con `NetGuard.noteTv` (R15). TV-DIAG-1 A, B y C ya son ✅ (Lote 16).
- **Orientación horizontal:** ✅ video revisado (2 dic): todo se ve bien y hace scroll; solo se corrigió el botón mezclar (1d). Tableta sin ver.
- **Revisión del código (2 dic):** archivos enormes (`MainActivity.kt` 8.438 líneas, `M3uActivity.kt` 3.363, `VideoPlayerActivity.kt` 2.460, `SettingsActivity.kt` 2.358). Dividir poco a poco solo si Ariel lo pide. Los `InterruptedException` tragados en `MediaServer.kt` (ROBUSTEZ-2): ⛔ revisados el 3 dic y dejados a propósito (nada interrumpe esos hilos; tocarlos arriesga el relay en vivo). Los `catch` vacíos de `Xtream.kt`, `Backup.kt` y `Logos.kt` se dejan a propósito.

- **CAMARAS (ver §1):** en prueba. Cuadrícula 2×2 y enviar a la TV por DLNA: no antes de que el directo funcione.
- **ESPEJO-1 ⬜ (sin «Dale» de construir; solo anotada, 3 dic):** duplicar la pantalla del teléfono (Word u otra app) en la TV: `MediaProjection` → H.264 → muxer TS → endpoint en vivo → `TvController` con `NetGuard.noteTv` (R15). Retraso DLNA de varios segundos (medir); apps protegidas salen en negro. Para exponer con ritmo es mejor Smart View. Plan y archivos pedidos en el changelog.
- **Ideas ofrecidas, no elegidas (⬜ sin «Dale»):** RESUMEN-1 (ya entregado el 27 nov según notas; comprobar en el código antes de ofrecerlo), ETIQUETAS-1 escribir las etiquetas y la carátula DENTRO del MP3 (la versión reducida ya está 🧪 arriba; esto es lo pesado: permisos de escritura y escritor ID3, sin «Dale»).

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
