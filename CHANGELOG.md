# CASTV: CHANGELOG (cerebro) · v660

**Para retomar: Ariel pasa SOLO este archivo.** La IA lo lee completo y sigue sin preguntar datos fijos.
Archivos hermanos (solo si hacen falta): `HISTORIAL.md` (lo ya ✅), `CHANGELOG_ARCHIVO.md` (bullets viejos del 24 al 28 nov), `MAPA.md` (arquitectura del código, se crea cuando Ariel pase el código).

Estados: ✅ confirmado por Ariel · 🧪 entregado/pendiente de probar · ⏳ en pausa · ⬜ por hacer · ❌ falló · ⛔ descartado.

---

## 1. ENTORNO FIJO (la IA usa esto tal cual, nunca lo pregunta)

| Dato | Valor |
|---|---|
| Usuario GitHub | `arieleljefe` |
| Repo | `castv-app` (rama `main`) → https://github.com/arieleljefe/castv-app |
| Visibilidad del repo | **Público** (Ariel, 23 nov). La API de Releases se puede leer sin token |
| Carpeta local del repo (Termux) | `~/castv-nuevo/castv-fresh` |
| Código Kotlin | `app/src/main/java/com/castv/app/` |
| Layouts / drawables / values | `app/src/main/res/layout/`, `res/drawable/`, `res/values/` |
| Manifest / Gradle | `app/src/main/AndroidManifest.xml`, `app/build.gradle` |
| Workflow | `.github/workflows/build.yml` (compila `assembleRelease` firmado; etiqueta `v*` publica APK; paso de pruebas TESTS-1 antes de compilar) |
| **Carpeta de intercambio (Download del móvil)** | `~/storage/downloads/` |
| Teléfono | Android + Termux · **la IP cambia** (DHCP + MAC aleatoria; el 24 nov era `192.168.100.20`, antes `.43`). La app la detecta sola; verla en Ajustes › Emisión al TV › «IP del teléfono». Nunca dar una IP fija por sentada |
| App | puerto `8001` (rango 8000–8010) · log: `http://<IP del teléfono>:<puerto>/log` (el 26 nov el puerto era `8000`; probar 8000-8010) (`?clear` para limpiar) |
| TV | Hisense HL1 (JVC en pantalla, Vidaa) · IP `192.168.100.14` · código de servicio `VA0250UD1`, software `V0100.06.13J.N0711` (Ariel, 24 nov) · DLNA/UPnP puerto `38400` (solo MediaRenderer; XML en `/MediaServer/rendererdevicedesc.xml`). **Ignora `SetMute`: el silencio es `SetVolume 0`**; `GetVolume` da 0 hasta el primer `SetVolume` |
| Punto seguro | etiqueta `v2.1-estable` / commit `d7010ac` |
| Idioma | Español. Respuestas cortas (Ariel usa el móvil). |

**Reversión:** `git log --oneline -15` → `git revert HASH` → `git push origin main`.

---

## 2. PLANTILLAS DE TERMUX (SIEMPRE ESTAS, UNA SOLA LÍNEA, copiar y pegar)

Nunca cambiar la forma; solo sustituir lo que está en `<…>`.

**A. Pedir archivos de código** (la IA lista TODOS los que necesita para llegar al parche, en un solo pedido; ver regla R5):
```
cd ~/castv-nuevo/castv-fresh && cp app/src/main/java/com/castv/app/<A>.kt ~/storage/downloads/<A>_actual.kt && cp app/src/main/java/com/castv/app/<B>.kt ~/storage/downloads/<B>_actual.kt && ls -l ~/storage/downloads/*_actual.*
```
(Para manifest/layout/gradle usar su ruta de la tabla; el nombre destino siempre `<nombre>_actual.<ext>`.)

**B. Aplicar un parche y subirlo:**
```
cd ~/castv-nuevo/castv-fresh && git apply --check ~/storage/downloads/<parche>.patch && git apply ~/storage/downloads/<parche>.patch && git status --short && git add -A && git commit -m "<ID> <resumen>" && git push origin main
```

**B+C. Parche y changelog de golpe (LA QUE SE ENTREGA por defecto cuando hay parche; una sola línea, dos commits, un solo push):**
```
cd ~/castv-nuevo/castv-fresh && git apply --check ~/storage/downloads/<parche>.patch && git apply ~/storage/downloads/<parche>.patch && git add -A && git commit -m "<ID> <resumen>" && cp ~/storage/downloads/CHANGELOG_v<N>.md CHANGELOG.md && cp ~/storage/downloads/HISTORIAL_v<N>.md HISTORIAL.md && git add CHANGELOG.md HISTORIAL.md && git commit -m "Changelog <ID> (<resumen>)" && git push origin main && git status --short
```
(B y C sueltas se usan solo cuando hay parche sin changelog o changelog sin parche.)

**C. Subir changelog (en Download viene con versión: `CHANGELOG_v<N>.md` y `HISTORIAL_v<N>.md`, con el mismo número (el del título); en el repo se guardan siempre como `CHANGELOG.md` y `HISTORIAL.md`):**
```
cd ~/castv-nuevo/castv-fresh && git ls-files | grep -x CHANGELOG.md && cp ~/storage/downloads/CHANGELOG_v<N>.md CHANGELOG.md && cp ~/storage/downloads/HISTORIAL_v<N>.md HISTORIAL.md && git add CHANGELOG.md HISTORIAL.md && git commit -m "Changelog <ID> (<resumen>)" && git push origin main
```
(La primera vez, si `git ls-files` no lo encuentra, quitar solo el tramo `git ls-files | grep -x CHANGELOG.md &&` y avisar.)

**D. Empaquetar todo el código (solo si hace falta ver mucho):**
```
cd ~/castv-nuevo/castv-fresh && git archive --format=zip -o ~/storage/downloads/castv-src.zip HEAD && ls -l ~/storage/downloads/castv-src.zip
```

**E. Limpiar archivos de prueba de Download (opcional, al cerrar un parche):**
```
rm -f ~/storage/downloads/*_actual.*
```

---

## 3. REGLAS PARA LA IA (obligatorias)

- **R1 Cero rupturas:** cambios aditivos y verificados contra nombres reales del código; revisar que cualquier acción `ACT_*` nueva se registre en el `IntentFilter` de `MainActivity`.
- **R2b (Ariel, 28 nov: «cuando digo que quiero todo es totalmente todo, está de más decirte DALE»):** «quiero todo» = todo lo pendiente, sin pedir «Dale» ni confirmar; se entrega en parches encadenados y se avisan los límites técnicos. Lo que falte por falta de archivos se pide con UNA línea (R5).
- **R2 Detalle antes del código:** primero el plan en 🧪 (qué cambia, archivos, cómo probar, riesgos) y esperar el "Dale" de Ariel. Excepción: si Ariel pide "todo de golpe", se entrega en parches encadenados, un commit por parche.
- **R3 Nunca marcar ✅ sin el "ya funciona" de Ariel** (build en verde + prueba en el teléfono).
- **R4 Un cambio a la vez**, parches `.patch` sin incluir el changelog; se verifican con `git apply --check` antes de entregar. Aquí no hay compilador de Kotlin: decirlo y pedir el mensaje de GitHub Actions si falla.
- **R5 Pedir archivos de una sola vez:** al empezar un objetivo, la IA decide TODOS los archivos que necesitará hasta el parche final (código, manifest, layouts, gradle, ruta de recursos) y los pide en UNA línea con la plantilla A. Si más tarde necesita otro, lo dice una vez con una línea nueva. Nunca pedir capturas ni "pásame la conversación"; Ariel solo sube archivos.
- **R6 Todo en Download:** cualquier archivo que Ariel deba subir o bajar (código, `.patch`, changelog, recursos) vive en `~/storage/downloads/`. La app NO guarda nada ahí (el modelo de Whisper se queda en carpeta interna), salvo el MP3 que Ariel pide convertir (VIDEO-MP3-1, MediaStore › Descargas).
- **R7 VLC solo como inspiración (GPL):** no copiar código, iconos, textos largos, nombre ni logo. Todo propio.
- **R8 Mantenimiento del changelog:** en cada respuesta que cambie algo, entregar `CHANGELOG_v<N>.md` (el título sube de versión en cada entrega) y `HISTORIAL_v<N>.md` con el MISMO número (siempre se entregan los dos juntos) ya actualizados como archivos, más las líneas A/B/C que correspondan (si hay parche y changelog, UNA sola línea B+C). Al pasar a ✅: mover a `HISTORIAL.md` como UNA línea y borrar de la sección 4. **Ariel (27 nov): SIEMPRE con cada parche, sin excepción: `CHANGELOG_v<N>.md` + `HISTORIAL_v<N>.md` + la línea B+C (aunque el parche sea pequeño y no haya «ya funciona»).** El archivo lleva la versión en el nombre, pero no se crean notas por versión dentro del texto.
- **R9 Seguridad:** nunca guardar claves/certificados dentro del repo; no extraer ni copiar archivos de apps de terceros.
- **R10 Tono:** corto, directo, sin repetir lo ya dicho. Primero el resultado y el siguiente paso.

- **R11 Termux en el móvil:** comandos cortos; si una línea es muy larga el pegado se corta (queda un `>` esperando): partirla en 2 pasos (definir función, luego usarla) y recordar `CTRL`+`c` para salir. Las pruebas imprimen en pantalla (captura) o guardan en Download; Ariel NO borra Download hasta que la IA lo diga. Parche + changelog + historial = UNA sola línea (B+C), con `CHANGELOG_v<N>.md` y `HISTORIAL_v<N>.md` del mismo número.

- **R12 Versiones:** las etiquetas SÍ se proponen, pero agrupadas: no una por cada cambio pequeño, sino cuando se junta un lote de cambios (o al cerrar un objetivo) para instalarlos todos de una vez (aclaración de Ariel, 24 nov). La IA lo propone al terminar el lote, con la línea `git tag v<N> && git push origin v<N>` (para saber la mayor publicada: `git ls-remote --tags origin | awk '{print $2}' | sed 's#refs/tags/##' | grep -v '\^{}' | grep '^v' | sort -V | tail -3`; no sirve `| sort -V` a secas: ordena por el hash), solo con el build de `main` en verde; entre lotes, los parches van a `main` sin etiqueta.

- **R13 Comprobar antes de proponer (Ariel, 28 nov: «me propones cosas que ya se hicieron»):** antes de proponer, listar o dar por pendiente CUALQUIER idea, buscarla en `HISTORIAL` (por ID y por palabras) y en el código (`grep`) y consultar la lista «✅ YA EXISTE · NO PROPONER» de la sección 4. Si existe, no se propone: se dice «ya existe (ID)». Las notas viejas del changelog (⬜ «idea», «plan», «sin Dale») pueden estar superadas: no se fían. Cuando algo nuevo quede hecho o se compruebe que ya existía, se añade a esa lista en la misma entrega. Error repetido el 28 nov: CORTAR-1, colecciones de canales, «Ver más tarde», primer arranque guiado y Canales «cargado».

**Plantilla de entrada activa (sección 4):** `ID · estado · Qué · Archivos · Cómo probar · Siguiente paso`.

---

## 4. ESTADO VIVO

### ✅ YA EXISTE · NO PROPONER (comprobado en el código y en `HISTORIAL`, 28 nov; ampliar cada vez que algo se haga)
- **Lote `v3.52` ✅ (29 nov):** «Mis fondos» (FONDOS-1: galería de hasta 30 imágenes propias, un toque la pone, cambio al azar cada día; no se meten imágenes en el repo), TEMA-VISTA-2 (vista previa a pantalla completa, mini fija de 88 dp) y README-2. No proponer de nuevo.
- **Lote `v3.50` ✅ (29 nov):** índice A–Z (INDICE-AZ-1), videos en cuadrícula (VIDEO-GRID-1), deslizar filas (DESLIZAR-1), barras animadas del reproductor (BARRAS-1), vista previa grande y mini fija del editor de temas (VISTA-GRANDE-1), pantalla de Tema automático por hora (TEMA-HORA-2) y aviso final de Dividir/Cortar (NOTIF-FIN-1). No proponer de nuevo.
- **Fundido (crossfade) entre pistas (comprobado el 29 nov, tarde, leyendo `PlayerCore.kt`):** YA EXISTE dentro de GAPLESS-1 (27 nov): Ajustes › Reproducción › «Fundido entre canciones» (Apagado · 2 s · 4 s · 6 s, clave `xfade`; `PlayerCore.xfadeSec`, `startXfade`, `cancelXfade`, `NextTrack.tick`) y también en modo sin pantalla (`hlCrossfade`); con fundido activo tiene prioridad sobre «Sin pausa». `crossfade1` ⛔ sin parche: no proponerlo (R13).
- **Más ideas comprobadas el 29 nov:** volver al canal anterior, marcar visto a mano, cola reordenable con ↑ ↓ (`showQueue()`), siguiente automático de episodios, temporizador al fin de la pista, apagar la pantalla con audio en segundo plano. Dictado por voz en Canales (VOZ-1 ✅) y, desde el 29 nov, también en el buscador de Pistas/Videos (VOZ-BIBLIOTECA-1 ✅).
- **Las 5 ideas del cierre del 26 nov, comprobadas el 28 nov (noche):** REANUDAR-TV ya existe en `MainActivity.kt` (`pendingResume` + `TvController.seek`, toast «⏩ Retomando en …», `carryPos` al pasar del teléfono al TV, `Store.saveResume`/`resumeAt`); IMPORTAR-GRUPO-1, DESHACER-UNIR-1 y ACCESO-4 ✅ (líneas en `HISTORIAL`, TAG-3.22/3.24); 🧹 «Sin ver hace tiempo» solo en enero. Esa lista del 26 nov está SUPERADA: no volver a proponerla. Sin ideas nuevas en cola: pedir a Ariel capturas o ideas (R13).
- **Menús largos y reproductor expandido (comprobado el 28 nov, noche, leyendo `MainActivity.kt`, `VideoPlayerActivity.kt` y `player_bar.xml`):** MENUS-2 ✅ (hoja Más en 2 columnas con grupos e iconos, MAS-1/UI-1; ⋯ del video con submenú «✂️ Editar este video…») y PLAYER-ART-1/PLAYER-TIPS-1 ✅ (carátula centrada, nombre de cada botón con pulsación larga). Las notas ⬜ viejas «menús largos (Más ~20, ⋯ del video 11)» y «reproductor expandido: carátula 16:9 y 7 iconos sin etiqueta» están SUPERADAS: no proponerlas (R13). Sin captura que lo muestre, no se toca «el aleatorio tapa una fila» del panel (`btnShuffle` ya va en la misma fila que ⏮ ▶ ⏹ ⏭ 🔁). **TEMAS-8l (comprobado el 28 nov, noche, en `MainActivity.kt`):** las filas de grupo («＋» de Taller y Nuevo proyecto) YA se pintan con `accentColor()` = `Themes.accentNow` (hex exacto); el subtítulo de grupo es gris a propósito. Lo único que sigue con el color de la paleta más parecido son los botones e interruptores de los diálogos del sistema (~190 `AlertDialog.Builder`, sin gancho global, sin compilador): ⛔ sin parche, la diferencia es mínima; solo si Ariel lo pide con una captura donde se note.
- **Ver más tarde:** VER-DESPUES-1 (⋮ de un video; lista «🕓 Ver más tarde»; se quita al terminar o pasar del 90 %).
- **Primer arranque guiado:** BIENVENIDA-1 (3 pantallas, solo en instalación nueva; Más › «👋 Guía de inicio»).
- **Colecciones propias de canales:** FAV-GRUPOS-1 (grupos de favoritos con chips, «📁 Mover a grupo…»), con MULTI-FAV-1, GRUPOS-ORDEN-1, ACCESO-2/4 (acceso directo de un grupo), EXPORTA-GRUPO-1 e IMPORTAR-GRUPO-1.
- **Búsqueda:** BUSCA-1 (🔍 principal › «Buscar en Canales ›»), BUSCA-TODO-1 (todas mis listas), BUSCA-OTRA-1, BUSQ-RECIENTES-1, VOZ-1 (🎤), EPG-BUSCAR-1, BUSCAR-X-1, BUSCA-UNIR-1. Resultado unificado (aquí + otra biblioteca + canales): BUSCA-UNIF-1 ✅. Buscador del diálogo «Álbum» con «Sueltas»: ALBUM-3 ✅.
- **Cortar y editar:** CORTAR-1a/1b/2/3 (`CutAudio.kt`, `VideoCut.kt`), DIVIDIR-1/2, UNIR-1, REDUCIR-1, QUITAR-AUDIO-1, TONO-1, TALLER-1 y sus ideas (renombrar, compartir varios, nombre al unir, limpiar antiguos 🧪).
- **Canales (cabecera):** ya aligerada por CANALES-1/2 y VISTA-3 (acciones y ánimos dentro de la lista, se van al bajar). Sin captura nueva, no tocar.
- **Pasar entre teléfono y TV:** REANUDAR-TV (de la lista al TV retoma el punto), «📺 TV» del reproductor de video (desde el punto actual), TRAER-1 (TV → teléfono), TV-2 (buscar TVs), ESTADO-TV-1 (color del botón de salida), LLEVAR-TV-1 🧪 (música teléfono → TV).
- **Aspecto:** INTERFAZ-1/2 ✅ (color y tamaño de iconos de menús; barra inferior iconos/texto), TEMAS-8a a 8h ✅ (selector de acento con hex y barras, desenfoque del fondo, compartir/importar temas, tema automático por hora, aviso de contraste, acento al azar cada día, Mis colores), TEMAS-8a-2, TEMAS-8j y 8k ✅ (hex exacto y dibujos XML con hex exacto + «Restablecer apariencia» en Ajustes › Interfaz; no proponer de nuevo), FONDO-PANEL-1 ✅ (paneles translúcidos sobre la imagen de fondo + «Transparencia de paneles»), TEMAS-1 a 7, FONDO-IMG-1, FONDO-ARTE-1 y TEMAS-4 ✅, COMPACTO-1 (filas compactas), AJUSTES-FILAS-1 (iconos en Ajustes), SOFA-1, TEXTO-TAM-1, LOTE VISUAL 3 🧪 (carátula y nombres de botones del reproductor expandido).
- **Volumen:** VOLUMEN-1 ✅ (+3/+6/+9 dB) y VOLUMEN-2 ✅ (nivel «Parejo»: mide cada pista y la iguala; mismo toque de Más › «🔊 Volumen extra»). **Vocabulario:** «Lista M3U» y «Listas de reproducción» anotadas en `VOCABULARIO.md` (VOCAB-5 ✅).
- **Video: pasar solo al siguiente al terminar:** ya existe (`VideoPlayerActivity`, `setOnCompletionListener`: al acabar, `playAt(index + 1)`; con canales en vivo no, a propósito, ZAP-2; respeta «al terminar este video» del temporizador). Comprobado en el código el 28 nov.
- **Accesibilidad (TalkBack):** casi cubierta: 31 `contentDescription` en los layouts para 29 imágenes/botones de icono (comprobado el 28 nov). No proponer.
- **Errores al `/log`:** DIAG-2 ✅ (`DebugLog.err`; 47 `catch` que importan anotan «ERR dónde: Clase · mensaje»; los de limpieza siguen vacíos a propósito). **Editar título/artista/álbum de una pista:** EDITAR-TAG-1 ✅ (⋮ › «Editar título, artista y álbum…», dentro de CASTV, clave `tag|`). No proponer de nuevo.
- **Chips y buscador translúcidos con fondo:** FONDO-PANEL-2 ✅ (`castvChipBg`). **Copia de Google sin la clave Xtream:** RESPALDO-NUBE-1 ✅ (`castv_xt.xml` excluido). No proponer de nuevo.
- **Build:** OPT-BUILD-1 ✅ (R8 y `shrinkResources` ya activos en Release; no volver a proponerlo).
- **Sin tocar a propósito:** SERVIDOR-CLAVE-1 ⛔ (ver «Descartado»).
- **Descartado o en pausa:** GIRAR-1, CAPTURA-1, COLOR-ART-1, AMOLED-1 (⛔); COMPAT-TV-1 (⏳).

### ▶ RETOMAR AQUÍ (29 nov 2026)
- **ESTADO (29 nov, noche; Ariel: «todo funciona bien»).** ✅ y movidos a `HISTORIAL`: TEMA-VISTA-2, README-2, FONDOS-1 y la etiqueta `v3.52`. **🧪:** README-3, EDITOR-1 + FONDOS-2 (build #518 en verde), EDITOR-2 (build #519 en rojo por mi error, corregido con el commit `1609204`; build #520 en curso al cierre) EDITOR-3 (build en verde, falta probarlo) y TEMAS-9 (abajo).  **Sin ideas nuevas en cola:** antes de proponer, R13; pedir a Ariel capturas o ideas. **No proponer:** lo de la lista «YA EXISTE»; TV-BANNER-1 y optimizar la búsqueda siguen ⛔.
- **TEMAS-9 · 🧪 (29 nov, noche; Ariel: «los temas que he creado no mantienen la personalización… hice un respaldo y al cargarlo se borraron todos mis temas, solo quedó el nombre y los colores»; 1 parche `temas9` sobre `editor3`, verificado con `git apply --check`; sin compilador, R4: si el build sale en rojo, pasar el mensaje de Actions).** **Causas halladas en el código:** (1) `Backup.FILES` no incluía `castv_themes` (donde viven «Mis temas», clave `list`): ni el respaldo ni la copia diaria los llevaban, y restaurar no los devuelve; (2) un tema propio no guardaba el **acento exacto (hex)** (`applyValues` lo borraba, y el editor «Aplicar» también); (3) «Guardar el tema de ahora» y «Actualizar con lo de ahora» (Ajustes › Tema, `currentAsMy`) no copiaban **tamaño de texto ni iconos** (EDITOR-2 solo lo hacía desde el editor); (4) **renombrar** un tema desde Ajustes (`Themes.editMenu`) usaba el constructor viejo y perdía texto e iconos. **Qué cambia:** `castv_themes` entra en el respaldo completo y en la copia automática (un respaldo viejo sin ese archivo no toca los temas que haya); `MyTheme.hex` (clave JSON `hx`, también en el código `CASTV-TEMA`; los viejos se importan igual); el editor parte del hex actual, lo muestra en «Color de acento» y lo guarda/aplica con el tema (elegir un color de la paleta lo pone a 0); `currentAsMy` copia texto, iconos y hex; renombrar usa `withName`; el tema por hora aplica el hex del tema (con el acento diario encendido, no). **Archivos:** `Backup.kt`, `Themes.kt` (`MyTheme`, `okHex`, `currentAsMy`, `matchesMy`, `applyValues`, `autoTick`, `editMenu`, selector), `ThemeEditorActivity.kt`. **Probar:** (a) poner un acento exacto en Ajustes › Acento › «Usar este color exacto», guardarlo como tema («Guardar el tema de ahora»), cambiar a otro tema y volver: el hex vuelve; (b) crear un tema en el editor con texto Grande e iconos del acento, renombrarlo desde Ajustes: sigue igual; (c) Ajustes › Respaldo › Exportar, borrar un tema, Importar el respaldo: los temas vuelven. **Límites:** los respaldos hechos ANTES de este parche no llevan los temas (no se recuperan); los temas ya guardados sin hex hay que volver a guardarlos con «Actualizar»; la vista previa del editor sigue pintando con el color de paleta más cercano; **«Mi imagen» propia y «Mis fondos» (archivos de imagen) siguen sin viajar en el tema ni en el respaldo** (el respaldo es un JSON de máx. 5 MB): sería otro parche aparte (TEMAS-10). **Revertir:** `git revert` del commit `TEMAS-9`.
- **EDITOR-3 · 🧪 (29 nov, noche; Ariel: «sigamos con lo demás» y subió `styles`, `Themes` y `ThemeEditorActivity`; 1 parche `editor3` sobre `editor2`, verificado con `git apply --check`; sin compilador, R4).** **Qué:** 4 formas de esquina nuevas al final de la lista (Forma del editor y Ajustes › Interfaz › Forma): **Suave**, **Muy redondeada**, **Recta** (0 dp) y **Mixta** (chips y buscador en píldora, miniaturas casi rectas); las 3 de siempre (índices 0 a 2) no cambian, así que los temas guardados y los códigos `CASTV-TEMA` viejos siguen valiendo. Las vistas previas usan el mismo radio (`Themes.shapeRadius`, ahora con tabla `shapeRadii`). **Archivos:** `styles.xml` (4 `ShapeOverlay*`), `Themes.kt` (`shapeNames`, `shapeOverlays`, `shapeRadii`, `shapeRadius`, tarjeta de «Mis temas»), `ThemeEditorActivity.kt` (`shapeShort`). **Probar:** Editor › Forma y letra › Forma: elegir cada una y ver la vista previa; Aplicar y mirar chips, buscador, miniaturas y diálogos; guardar como mi tema y compartirlo. **Límite:** valor libre en píxeles sigue ⛔ (un tema de Android solo admite estilos fijos); un código con forma nueva no se importa en una versión anterior a esta. **Revertir:** `git revert` del commit `EDITOR-3`.
- **EDITOR-2 · 🧪 (29 nov, noche; Ariel: «sigamos con todo de golpe»; 1 parche `editor2` sobre `editor1`, verificado con `git apply --check`; sin compilador, R4).** **Qué:** un tema propio puede llevar dentro **tamaño del texto, color de los iconos y tamaño de los iconos** (`MyTheme` gana `txtSize`, `iconColor`, `iconSize`; -1 = «no cambia»). Editor › pestaña «Forma y letra» › «Texto e iconos del tema» (chips «No cambia» + las opciones de Ajustes). Se guardan en «Mis temas» (claves JSON `ts`, `ic`, `is`; los temas viejos siguen igual), viajan en el código `CASTV-TEMA` (los códigos viejos se importan igual; valores fuera de rango se ignoran), y se aplican al pulsar «Aplicar», al elegir el tema en Ajustes › Tema y con el tema automático por hora. Escriben las mismas claves de siempre (`text_size`, `icon_color`, `icon_size`). **Archivos:** `Themes.kt` (`MyTheme`, `okExtra`, `applyValues`, `shareCode`, `parseShared`, `autoTick`, `pickPack`), `ThemeEditorActivity.kt` (`extrasSummary`, `extraRow`). **Probar:** crear un tema con texto Grande e iconos del acento › Guardar como mi tema › cambiar a otro tema de fábrica › volver a «mi tema»: el texto y los iconos vuelven; compartir el tema e importarlo; uno viejo sin esos ajustes no debe tocar el texto. **Fallo del primer envío (29 nov):** el parche dejó `) {` dentro de un comentario (`if (Themes.addMy(this, t.withName(n), {})   // [EDITOR-2]) {`) y el build #519 salió en rojo; corregido con el commit `1609204`. **Esquinas:** ver EDITOR-3. **Revertir:** `git revert` del commit `EDITOR-2`.
- **EDITOR-1 + FONDOS-2 · 🧪 (29 nov, noche; Ariel: «haz lo que tengas que hacer para que la app sea lo más personalizable posible» y marcó las 4 mejoras del editor; 1 parche `editor1`, verificado con `git apply --check`; sin compilador, R4: si el build sale en rojo, pasar el mensaje de Actions).** **Qué:** (1) el editor de temas pasa a **4 pestañas fijas**: Inicio (empezar desde un tema, importar) · Colores (modo, acento) · Fondo (fondo, fondo ilustrado) · Forma y letra; (2) cada sección es **plegable** (toque en el título, ▾/▸) y muestra su **resumen de una línea** («Modo · Oscuro», «Fondo ilustrado · Sakura»…); (3) pestaña «Forma y letra» › **Más personalización**: atajos a los ajustes que valen para toda la app (Tamaño del texto, Iconos, Barra inferior, Paneles, Filas compactas, Miniaturas anchas, Mis fondos, Tema por hora, Acento diario); abren Ajustes ya filtrados (extra `q`); (4) **FONDOS-2:** «Mi imagen» y «Cambiar imagen…» ofrecen elegir de **Mis fondos** (cuadrícula) o «Otra imagen…»; sigue siendo borrador hasta «Aplicar» (`BgImage.useGallery(…, activate=false)`). **Archivos:** `ThemeEditorActivity.kt` (`drawTabs`, `fold`, `openSettings`, `changeImage`), `BgImage.kt`, `SettingsActivity.kt` (lee `q`). **Probar:** Ajustes › Tema › Editor: cambiar de pestaña, plegar/abrir secciones, ver los resúmenes; en Fondo › Fondo ilustrado tocar «＋/Mi imagen» con Mis fondos ya llena; en Forma y letra tocar un atajo y comprobar que Ajustes abre filtrado; Aplicar. **Límite técnico:** esquinas con valor libre, tamaño de texto e iconos **dentro de cada tema** (que viajen en «Mis temas» y en el código `CASTV-TEMA`) piden ampliar `Themes.MyTheme`, `applyValues` y el formato de compartir: es otro parche (EDITOR-2) que toca `Themes.kt` y conviene hacerlo aparte por el riesgo sin compilador. **Revertir:** `git revert` del commit `EDITOR-1`.
- **README-3 · 🧪 (29 nov; 1 parche `readme3`, solo texto de `README.md`, verificado con `git apply --check`).** «Estado: versión» 3.51 → 3.52 y la línea de aspecto menciona «Mis fondos» (varias imágenes y cambio diario). **Probar:** abrir el README en GitHub. **Revertir:** `git revert` del commit `README-3`. Con su «ya funciona» pasa a `HISTORIAL`.
- **Archivo (29 nov):** los bullets de ESTADO/CIERRE/LOTE del 24 al 28 nov (ya ✅ y en `HISTORIAL`) se movieron a `CHANGELOG_ARCHIVO.md`; solo se consulta si hace falta un detalle viejo. No se pasa al retomar.

### Cola de pendientes (uno a la vez, en este orden; ideas tomadas de `reproductor-IPTV` (MIT) y `kino-light` (Apache): solo ideas, código propio en Kotlin, sin nombre ni logo de Kino)
Lote v3.22 completo, ✅ y etiquetado (`v3.22` instalada). Lote v3.24 completo y ✅ (`v3.24` instalada). Lote v3.25 completo y ✅ (etiqueta `v3.25` propuesta, sin subir). Widget de favoritos y canal a una hora: ver LOTE v3.26 (🧪). COMPAT-TV-1 ⏳ espera la visita a la TV del amigo (no sugerirlo hasta que él lo diga).

### Notas de revisión (24 nov; salen de los videos, las capturas y el código; Ariel pidió hacerlo todo esa misma noche)
- **ALMAC-1 · ✅ verificado en código, sin parche** · `toggleTrash()` guarda la opción, muestra el aviso y vuelve a pintar la fila (`render()`); el desajuste del video se explica por dos toques seguidos (los avisos se ponen en cola). No es un fallo.

**Verificado en los videos (24 nov, v3.9):** sin cierres ni errores; Actualizaciones («Estás al día», 3.9 = GitHub v3.9), Respaldo y QR, Acerca de, Más, Ordenar, Artista/Álbum, Temporizador, Velocidad, Incógnito, reproductor de música y de video, canal en vivo con «● EN VIVO», Herramientas, revisión de 2235 canales y chips de ánimo. «Duplicados: ninguno» en esos videos es anterior a DUP-1 ✅.
**Lección (27 y 29 nov, repetida en EDITOR-2):** antes de entregar un parche, buscar en las líneas `+` cualquier `//` seguido de `)`, `{` o `}` en la misma línea (`grep -n "//.*[){}]"`): lo que quede después del `//` se comenta. En una línea de declaración, la `{` va ANTES del comentario `// [ID]`, nunca después (si no, queda comentada y el build falla). Antes de entregar un parche, revisar que ninguna llave quede dentro de un comentario. **Lecciones (24 nov):** (a) Si `cp` dice «No such file or directory» al subir el changelog, las tarjetas del chat aún no se descargaron a Descargas: comprobar con `ls -l ~/storage/downloads/*_v<N>.md` antes de repetir la línea. (b) La IP del teléfono cambia: usar la de Ajustes › Emisión al TV, nunca una fija. (c) Ariel puede pasar videos largos cortados en partes (`parte_000.mp4`…): se miran por fotogramas; si falta una parte, pedirla.
**Lección (29 nov, TEMAS-9):** cada archivo de preferencias nuevo se añade a `Backup.FILES` en la MISMA entrega que lo crea (se olvidó con `castv_themes` en TEMAS-6 y los temas no viajaban en los respaldos). Y al ampliar una clase de datos (como `MyTheme`), buscar TODAS las llamadas al constructor (`grep -n "MyTheme("`): una quedó con el constructor viejo y perdía datos al renombrar.
### Pendientes sueltos
- ✅ QR-1, EPG-1 y XTREAM-1 hechos (ver `HISTORIAL`). ✅ QR-2a y QR-2b hechos (ver `HISTORIAL`).
- ✅ EPG-1b hecho (24 nov; problema original: con Free-TV la cabecera trae más de 100 guías y la app lee solo las 3 primeras; idea: elegir las guías por el país de los `tvg-id` (`.it`, `.es`…), tope ~6 descargas).
- ⛔ Catch-up descartado (24 nov): Ariel no tiene cuenta Xtream y en listas M3U no existe archivo; si algún día usa Xtream, él avisa. Ya hechas: QR-1, FUENTES-1, ATOMIC-1, TESTS-1. Descartado: despliegue escalonado, espejos de descarga, telemetría, interfaz Compose/Android TV, paquetes webOS/Tizen/Roku.
- ⏳ COMPAT-TV-1: arreglo para la TV del amigo, solo cuando Ariel pruebe allá y pase el `/log` (el diagnóstico ya está ✅; el `/log` ya oculta claves con LOG-1 ✅).
- ✅ Modelo y versión de la TV: hecho (TV-INFO-1, ver `HISTORIAL`).
- ✅ WIDGET-1 hecho (24 nov, ver `HISTORIAL`).
- ✅ (hecho como SERVICIO-1) la reproducción de música del teléfono sobrevive a cerrar la app.
- ⛔ Android Auto / Android TV: descartado por el momento (Ariel, 24 nov); si algún día lo quiere, él avisa.
- ⛔ Pistas de audio/subtítulos embebidos con libvlc/ffmpeg: descartado (Ariel, 24 nov: no quiere meter libvlc ni ffmpeg).
- Verificado 23 nov: temporizador de apagado y velocidad ya existen en música (`MainActivity.kt`); el temporizador también en video (GESTO-2). Velocidad en video, verificado 23 nov: solo existe al mantener pulsado (1.5×/2×/3×), no hay selector (ver SPEED-1).

### Descartado (⛔)
SERVIDOR-CLAVE-1 (28 nov, decisión de Ariel: «Deja ese hueco, no quiero dañar nada y todo funciona bien»): el servidor del teléfono (`MediaServer.kt`) responde sin clave a cualquier equipo de la misma Wi-Fi (`/video/<id>`, `/audio/<id>`, `/relay/<enlace>` y `/log`). **No proponer ni tocar** salvo que Ariel lo pida. Plan que se había ofrecido, por si algún día lo quiere: (1) `/log` solo desde el propio teléfono; (2) clave al azar en las rutas del TV (`TvSend.kt` y donde se arman las URL).
Widget con la app cerrada (mover la reproducción a un servicio) y libvlc/ffmpeg/pistas embebidas (24 nov, decisión de Ariel): no proponer. WIDGET-1 se queda como está (✅).
Android Auto / Android TV (24 nov, decisión de Ariel: «por el momento»): no evaluar ni proponer; si lo quiere, él avisa.
Subtítulos con IA (Whisper), idioma «Automático» y mejoras: **CERRADO por Ariel (23 nov)**; no tocar ni proponer. Si algún día quiere mejorarlo, él avisa (al retomar, pedir antes `jni_whisper.cpp` y `WhisperLib.kt`).
`Platzi-Download` y `Youtube_Downloader` (23 nov): no aportan a castv y descargan contenido de terceros; no se toman ideas de ellos.
Catch-up (24 nov, sin cuenta Xtream), Chromecast/AirPlay, DRM, subtítulos con IA en segundo plano con servicio, guardar el modelo de Whisper en Download, control por 36669 con certificado ajeno, flechas/OK/teclas por DLNA (la TV no expone ese servicio), `SetMute` como silencio (la TV lo ignora).
LOG-1 ya no está descartado: se hizo y quedó ✅ el 23 nov (ver `HISTORIAL`).

---

## 5. REFERENCIA RÁPIDA DEL CÓDIGO (hasta que exista MAPA.md)

Archivos conocidos en `app/src/main/java/com/castv/app/`: `MainActivity.kt` (pantalla principal, mini reproductor, Más, ecualizador, `playLink`), `VideoPlayerActivity.kt` (reproductor de video, gestos, PiP, subtítulos, foco de audio), `M3uActivity.kt` + `M3uParser.kt` + `Catalog.kt` + `Regions.kt` + `Logos.kt` (canales), `MediaServer.kt` (servidor, `/relay`, `/live`, buffer), `TvController.kt` (DLNA), `TvSend.kt`, `Store.kt` (datos), `Backup.kt` (+ parciales para compartir), `AutoBackup.kt` (copia diaria), `ShareProvider.kt` (archivos para compartir), `SettingsActivity.kt`, `AboutActivity.kt`, `ParentalPin.kt`, `PortDialog.kt`, `CastvService.kt`, `CastvUtils.kt`, `Zap.kt` (ZAP-1/ZAP-2: lista de canales para ⏮ ⏭, en TV y en teléfono), `AltSource.kt` (AUTO-FUENTE-1: otras fuentes de un canal), `WeeklyCheck.kt` (REVISION-SEMANAL-1), `DebugLog.kt`, `Thumbs.kt`, `AudioExtractor.kt`, `LameEncoder.kt` + `Mp3Converter.kt` (VIDEO-MP3-1) + `LinkDownload.kt` (VIDEO-MP3-1b), `PlayerCore.kt` (dueño del MediaPlayer; SERVICIO-1; GAPLESS-1: `NextTrack`/`Xfade`), `CastvFavsWidget.kt` (FAV-WIDGET-1), `ChannelAlarm.kt` (CANAL-HORA-1), `Workshop.kt` (TALLER-1: reconoce por nombre lo generado y guarda los «quitados» en `castv_work`), `SavedFile.kt` (MP3-ABRIR-1; CARPETA-1: `inDownloads`, `openFolder`), `CutAudio.kt` (CORTAR-1a/2, TONO-1), `VideoCut.kt` (CORTAR-1b), `VideoSplit.kt` (DIVIDIR-1/2: plan por peso o por duración + partes .mp4; CARPETA-1b: botón 📂 Ubicación), `VideoJoin.kt` (UNIR-1), `VideoReduce.kt` (REDUCIR-1: Media3 Transformer), `VideoMute.kt` (QUITAR-AUDIO-1), `WhisperModel.kt`, `WhisperLib.kt`, `SubtitleGen.kt`; C++ en `app/src/main/cpp/` (whisper.cpp v1.9.3; `jni_lame.cpp` + `lame/` = LAME 3.100 para VIDEO-MP3-1).
Preferencias: `castv`, `castv_lib`, `castv_subs`, `castv_stats`, `castv_work` (TALLER-1), `castv_themes` («Mis temas»; desde TEMAS-9 va en el respaldo).
